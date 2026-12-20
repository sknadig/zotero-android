package org.zotero.android.screens.dashboard.deeplink

import androidx.compose.runtime.mutableStateOf
import org.zotero.android.architecture.Consumable

/**
 * Hands a `zotero://select` request to the tablet dashboard's right pane, which sits inside a
 * nested NavHost. Passing the request down as a parameter is not enough: the destination's content
 * is captured when the outer graph is built, so the pane can keep the stale value. Snapshot state is
 * read by the pane directly, so it recomposes whenever a new request arrives.
 */
internal object TabletDeepLinkRequests {
    val itemDetails = mutableStateOf<Consumable<String>?>(null)
}
