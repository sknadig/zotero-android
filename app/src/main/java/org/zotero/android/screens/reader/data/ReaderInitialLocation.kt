package org.zotero.android.screens.reader.data

import com.google.gson.JsonObject

data class ReaderInitialLocation(
    val pageIndex: Int? = null,
    val pageLabel: String? = null,
    val position: JsonObject? = null,
    /** Key of an annotation to scroll to and select, e.g. from a zotero://open-pdf link. */
    val annotationID: String? = null,
)
