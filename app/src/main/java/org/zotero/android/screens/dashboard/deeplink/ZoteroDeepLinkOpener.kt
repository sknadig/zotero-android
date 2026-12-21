package org.zotero.android.screens.dashboard.deeplink

import android.net.Uri
import androidx.annotation.StringRes
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.zotero.android.architecture.Defaults
import org.zotero.android.architecture.coroutines.Dispatchers
import org.zotero.android.architecture.navigation.NavigationParamsMarshaller
import org.zotero.android.attachmentdownloader.AttachmentDownloader
import org.zotero.android.attachmentdownloader.AttachmentDownloaderEventStream
import org.zotero.android.database.DbError
import org.zotero.android.database.DbWrapperMain
import org.zotero.android.database.objects.Attachment
import org.zotero.android.database.objects.ItemTypes
import org.zotero.android.database.requests.ReadItemDbRequest
import org.zotero.android.database.requests.ReadLibraryDbRequest
import org.zotero.android.files.FileStore
import org.zotero.android.screens.itemdetails.data.DetailType
import org.zotero.android.screens.itemdetails.data.ItemDetailsArgs
import org.zotero.android.screens.reader.data.ReaderArgs
import org.zotero.android.screens.reader.data.ReaderInitialLocation
import org.zotero.android.sync.AttachmentCreator
import org.zotero.android.sync.Library
import org.zotero.android.uicomponents.Strings
import timber.log.Timber
import java.io.File
import javax.inject.Inject

/** Where a `zotero://` link leads, ready for the dashboard's navigation graph. */
sealed interface DeepLinkNavigation {
    data class ToReader(val params: String, val encodedFilePath: String) : DeepLinkNavigation
    data class ToItemDetails(val params: String) : DeepLinkNavigation
}

sealed interface DeepLinkResult {
    data class Navigate(val navigation: DeepLinkNavigation) : DeepLinkResult
    data class Failed(@StringRes val message: Int) : DeepLinkResult
}

/**
 * Resolves a parsed [ZoteroDeepLink] against the local database, downloading the attachment
 * (from Zotero storage or WebDAV, whichever the library uses) when the file is not on the device yet.
 * Follows `CustomURLController` in Zotero for iOS, and `AddNoteViewModel.showPdf()` here.
 */
class ZoteroDeepLinkOpener @Inject constructor(
    private val dispatchers: Dispatchers,
    private val dbWrapperMain: DbWrapperMain,
    private val fileStore: FileStore,
    private val defaults: Defaults,
    private val attachmentDownloader: AttachmentDownloader,
    private val attachmentDownloaderEventStream: AttachmentDownloaderEventStream,
    private val navigationParamsMarshaller: NavigationParamsMarshaller,
) {

    suspend fun resolve(link: ZoteroDeepLink, onDownloadStarted: () -> Unit): DeepLinkResult {
        return when (link) {
            is ZoteroDeepLink.Select -> resolveSelect(link)
            is ZoteroDeepLink.Open -> resolveOpen(link, onDownloadStarted)
        }
    }

    private suspend fun resolveSelect(link: ZoteroDeepLink.Select): DeepLinkResult {
        val args = withContext(dispatchers.io) {
            try {
                val item = dbWrapperMain.realmDbStorage.perform(
                    request = ReadItemDbRequest(libraryId = link.libraryId, key = link.key),
                    refreshRealm = true
                )
                val parentKey = item.parent?.key
                val library = readLibrary(link)
                ItemDetailsArgs(
                    type = DetailType.preview(key = parentKey ?: item.key),
                    library = library,
                    childKey = if (parentKey != null) item.key else null,
                )
            } catch (e: DbError) {
                // DbError extends Throwable, not Exception: an unsynced or unknown key lands here.
                Timber.w(e, "ZoteroDeepLinkOpener: item ${link.key} in ${link.libraryId} not found")
                null
            } catch (e: Exception) {
                Timber.e(e, "ZoteroDeepLinkOpener: could not read item ${link.key} in ${link.libraryId}")
                null
            }
        } ?: return notFound()
        return DeepLinkResult.Navigate(
            DeepLinkNavigation.ToItemDetails(navigationParamsMarshaller.encodeObjectToBase64(args))
        )
    }

    private suspend fun resolveOpen(
        link: ZoteroDeepLink.Open,
        onDownloadStarted: () -> Unit,
    ): DeepLinkResult {
        val prepared = withContext(dispatchers.io) {
            try {
                val item = dbWrapperMain.realmDbStorage.perform(
                    request = ReadItemDbRequest(libraryId = link.libraryId, key = link.key),
                    refreshRealm = true
                )
                val attachment: Attachment?
                val parentKey: String?
                if (item.rawType == ItemTypes.attachment) {
                    attachment = AttachmentCreator.attachment(
                        item = item,
                        fileStorage = fileStore,
                        isForceRemote = false,
                        urlDetector = null,
                        defaults = defaults,
                    )
                    parentKey = item.parent?.key
                } else {
                    // A link to a parent item opens its main attachment, as desktop does.
                    attachment = AttachmentCreator.mainAttachment(
                        item = item,
                        fileStorage = fileStore,
                        defaults = defaults
                    )
                    parentKey = item.key
                }
                val library = readLibrary(link)
                val fileType = attachment?.type as? Attachment.Kind.file
                if (attachment == null || fileType == null) {
                    return@withContext PrepareResult.Failure(Strings.deep_link_no_file)
                }
                if (fileType.contentType !in readerContentTypes) {
                    return@withContext PrepareResult.Failure(Strings.deep_link_unsupported_file)
                }
                val file = fileStore.attachmentFile(
                    libraryId = link.libraryId,
                    key = attachment.key,
                    filename = fileType.filename
                )
                PrepareResult.Ready(attachment = attachment, parentKey = parentKey, library = library, file = file)
            } catch (e: DbError) {
                // DbError extends Throwable, not Exception: an unsynced or unknown key lands here.
                Timber.w(e, "ZoteroDeepLinkOpener: item ${link.key} in ${link.libraryId} not found")
                null
            } catch (e: Exception) {
                Timber.e(e, "ZoteroDeepLinkOpener: could not read item ${link.key} in ${link.libraryId}")
                null
            }
        } ?: return notFound()

        val ready = when (prepared) {
            is PrepareResult.Failure -> return DeepLinkResult.Failed(prepared.message)
            is PrepareResult.Ready -> prepared
        }

        if (!ready.file.exists()) {
            onDownloadStarted()
            if (!download(ready.attachment, ready.parentKey) || !ready.file.exists()) {
                Timber.w("ZoteroDeepLinkOpener: attachment ${ready.attachment.key} could not be downloaded")
                return DeepLinkResult.Failed(Strings.deep_link_download_failed)
            }
        }

        val location = if (link.pageIndex == null && link.annotationKey == null && link.position == null) {
            null
        } else {
            ReaderInitialLocation(
                pageIndex = link.pageIndex,
                annotationID = link.annotationKey,
                position = link.position,
            )
        }
        val readerArgs = ReaderArgs(
            key = ready.attachment.key,
            parentKey = ready.parentKey,
            library = ready.library,
            initialLocation = location,
        )
        return DeepLinkResult.Navigate(
            DeepLinkNavigation.ToReader(
                params = navigationParamsMarshaller.encodeObjectToBase64(readerArgs),
                encodedFilePath = Uri.encode(ready.file.absolutePath),
            )
        )
    }

    private fun readLibrary(link: ZoteroDeepLink): Library =
        dbWrapperMain.realmDbStorage.perform(
            request = ReadLibraryDbRequest(libraryId = link.libraryId),
            refreshRealm = true
        )

    private suspend fun download(attachment: Attachment, parentKey: String?): Boolean = coroutineScope {
        val update = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeoutOrNull(DOWNLOAD_TIMEOUT_MS) {
                attachmentDownloaderEventStream.flow().first {
                    it.key == attachment.key
                            && it.libraryId == attachment.libraryId
                            && it.kind !is AttachmentDownloader.Update.Kind.progress
                }
            }
        }
        attachmentDownloader.downloadIfNeeded(attachment = attachment, parentKey = parentKey)
        update.await()?.kind is AttachmentDownloader.Update.Kind.ready
    }

    private fun notFound() = DeepLinkResult.Failed(Strings.deep_link_item_not_found)

    private sealed interface PrepareResult {
        data class Ready(
            val attachment: Attachment,
            val parentKey: String?,
            val library: Library,
            val file: File,
        ) : PrepareResult

        data class Failure(@StringRes val message: Int) : PrepareResult
    }

    private companion object {
        const val DOWNLOAD_TIMEOUT_MS = 180_000L
        val readerContentTypes = setOf("application/pdf", "application/epub+zip", "text/html")
    }
}
