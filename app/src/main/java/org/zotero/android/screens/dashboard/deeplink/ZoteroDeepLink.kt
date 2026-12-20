package org.zotero.android.screens.dashboard.deeplink

import com.google.gson.JsonObject
import org.zotero.android.database.objects.RCustomLibraryType
import org.zotero.android.sync.LibraryIdentifier
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/**
 * A `zotero://` link, in the forms Zotero desktop (`ZoteroProtocolHandler.mjs`) and
 * Zotero for iOS (`CustomURLController.swift`) handle, so one link opens the same place everywhere:
 *
 *  - `zotero://select/library/items/<KEY>` and `zotero://select/groups/<GROUP_ID>/items/<KEY>`
 *  - `zotero://open-pdf/library/items/<KEY>?page=<N>&annotation=<ANNOTATION_KEY>`
 *  - `zotero://open-pdf/groups/<GROUP_ID>/items/<KEY>?page=<N>&annotation=<ANNOTATION_KEY>`
 *  - `zotero://open/...`, the desktop alias of `open-pdf`, also used for EPUB and HTML snapshots,
 *    with `cfi=` (EPUB) or `sel=` (HTML snapshot) giving a position
 *  - `zotero://open-pdf/<GROUP_ID or 0>_<KEY>/<PAGE>`, the legacy ZotFile form
 */
sealed interface ZoteroDeepLink {
    val key: String
    val libraryId: LibraryIdentifier

    data class Select(
        override val key: String,
        override val libraryId: LibraryIdentifier,
    ) : ZoteroDeepLink

    data class Open(
        override val key: String,
        override val libraryId: LibraryIdentifier,
        /** 0-based. Links carry 1-based page numbers, as on desktop and iOS. */
        val pageIndex: Int? = null,
        val annotationKey: String? = null,
        val position: JsonObject? = null,
    ) : ZoteroDeepLink
}

object ZoteroDeepLinkParser {
    const val SCHEME = "zotero"

    private val myLibrary = LibraryIdentifier.custom(RCustomLibraryType.myLibrary)
    private val keyPattern = Regex("^[A-Z0-9]{8}$")

    fun isZoteroLink(link: String?): Boolean =
        link != null && link.startsWith("$SCHEME:", ignoreCase = true)

    fun parse(link: String): ZoteroDeepLink? {
        val uri = try {
            URI(link)
        } catch (e: Exception) {
            return null
        }
        if (!SCHEME.equals(uri.scheme, ignoreCase = true)) {
            return null
        }
        val path = uri.rawPath ?: return null
        val parts = path.split("/")
        return when (uri.host) {
            "select" -> parseSelect(parts)
            "open-pdf", "open" -> parseOpen(parts, parseQuery(uri.rawQuery))
            else -> null
        }
    }

    private fun parseSelect(parts: List<String>): ZoteroDeepLink? {
        val (key, libraryId) = libraryAndKey(parts) ?: return null
        return ZoteroDeepLink.Select(key = key, libraryId = libraryId)
    }

    private fun parseOpen(parts: List<String>, query: Map<String, String>): ZoteroDeepLink? {
        libraryAndKey(parts)?.let { (key, libraryId) ->
            return ZoteroDeepLink.Open(
                key = key,
                libraryId = libraryId,
                pageIndex = query["page"]?.toIntOrNull()?.toPageIndex(),
                annotationKey = query["annotation"]?.takeIf { keyPattern.matches(it) },
                position = position(query),
            )
        }
        // ZotFile form: /<libraryID>_<KEY>/<page>. Like iOS, 0 means My Library, anything else a group.
        if (parts.size != 3) {
            return null
        }
        val zotfileParts = parts[1].split("_")
        if (zotfileParts.size != 2) {
            return null
        }
        val groupId = zotfileParts[0].toIntOrNull() ?: return null
        val key = zotfileParts[1].takeIf { keyPattern.matches(it) } ?: return null
        return ZoteroDeepLink.Open(
            key = key,
            libraryId = if (groupId == 0) myLibrary else LibraryIdentifier.group(groupId),
            pageIndex = parts[2].toIntOrNull()?.toPageIndex(),
        )
    }

    private fun libraryAndKey(parts: List<String>): Pair<String, LibraryIdentifier>? {
        return when {
            parts.size == 4 && parts[1] == "library" && parts[2] == "items" ->
                parts[3].takeIf { keyPattern.matches(it) }?.let { it to myLibrary }

            parts.size == 5 && parts[1] == "groups" && parts[3] == "items" -> {
                val groupId = parts[2].toIntOrNull() ?: return null
                parts[4].takeIf { keyPattern.matches(it) }?.let { it to LibraryIdentifier.group(groupId) }
            }

            else -> null
        }
    }

    /** As desktop: `cfi` selects an EPUB position, `sel` a CSS selector in an HTML snapshot. */
    private fun position(query: Map<String, String>): JsonObject? {
        query["cfi"]?.takeIf { it.isNotBlank() }?.let { cfi ->
            return JsonObject().apply {
                addProperty("type", "FragmentSelector")
                addProperty("conformsTo", "http://www.idpf.org/epub/linking/cfi/epub-cfi.html")
                addProperty("value", cfi)
            }
        }
        query["sel"]?.takeIf { it.isNotBlank() }?.let { selector ->
            return JsonObject().apply {
                addProperty("type", "CssSelector")
                addProperty("value", selector)
            }
        }
        return null
    }

    private fun Int.toPageIndex(): Int? = if (this > 0) this - 1 else null

    private fun parseQuery(rawQuery: String?): Map<String, String> {
        if (rawQuery.isNullOrEmpty()) {
            return emptyMap()
        }
        return rawQuery.split("&").mapNotNull { pair ->
            val separator = pair.indexOf('=')
            if (separator <= 0) {
                return@mapNotNull null
            }
            val name = pair.substring(0, separator)
            val value = try {
                URLDecoder.decode(pair.substring(separator + 1), StandardCharsets.UTF_8.name())
            } catch (e: Exception) {
                return@mapNotNull null
            }
            name to value
        }.toMap()
    }
}
