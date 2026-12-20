package org.zotero.android.screens.dashboard.deeplink

import org.amshove.kluent.shouldBeEqualTo
import org.amshove.kluent.shouldBeNull
import org.junit.Test
import org.zotero.android.database.objects.RCustomLibraryType
import org.zotero.android.sync.LibraryIdentifier

class ZoteroDeepLinkParserTest {

    private val myLibrary = LibraryIdentifier.custom(RCustomLibraryType.myLibrary)

    @Test
    fun `select an item in my library`() {
        ZoteroDeepLinkParser.parse("zotero://select/library/items/FMYFF6WN") shouldBeEqualTo
                ZoteroDeepLink.Select(key = "FMYFF6WN", libraryId = myLibrary)
    }

    @Test
    fun `select an item in a group`() {
        ZoteroDeepLinkParser.parse("zotero://select/groups/4884996/items/ABCD2345") shouldBeEqualTo
                ZoteroDeepLink.Select(key = "ABCD2345", libraryId = LibraryIdentifier.group(4884996))
    }

    @Test
    fun `open a pdf at an annotation, with the 1-based page made 0-based`() {
        ZoteroDeepLinkParser.parse(
            "zotero://open-pdf/library/items/XANJAZAV?page=1&annotation=NNKNCGQB"
        ) shouldBeEqualTo ZoteroDeepLink.Open(
            key = "XANJAZAV",
            libraryId = myLibrary,
            pageIndex = 0,
            annotationKey = "NNKNCGQB",
        )
    }

    @Test
    fun `open a pdf at a page only`() {
        val link = ZoteroDeepLinkParser.parse("zotero://open-pdf/library/items/XANJAZAV?page=3")
        link shouldBeEqualTo ZoteroDeepLink.Open(key = "XANJAZAV", libraryId = myLibrary, pageIndex = 2)
    }

    @Test
    fun `open without a location`() {
        ZoteroDeepLinkParser.parse("zotero://open-pdf/groups/12/items/ABCD2345") shouldBeEqualTo
                ZoteroDeepLink.Open(key = "ABCD2345", libraryId = LibraryIdentifier.group(12))
    }

    @Test
    fun `open is an alias of open-pdf`() {
        ZoteroDeepLinkParser.parse("zotero://open/library/items/XANJAZAV?page=2") shouldBeEqualTo
                ZoteroDeepLink.Open(key = "XANJAZAV", libraryId = myLibrary, pageIndex = 1)
    }

    @Test
    fun `page zero, negative or junk is ignored`() {
        (ZoteroDeepLinkParser.parse("zotero://open-pdf/library/items/XANJAZAV?page=0") as ZoteroDeepLink.Open)
            .pageIndex.shouldBeNull()
        (ZoteroDeepLinkParser.parse("zotero://open-pdf/library/items/XANJAZAV?page=-4") as ZoteroDeepLink.Open)
            .pageIndex.shouldBeNull()
        (ZoteroDeepLinkParser.parse("zotero://open-pdf/library/items/XANJAZAV?page=abc") as ZoteroDeepLink.Open)
            .pageIndex.shouldBeNull()
    }

    @Test
    fun `an annotation that is not a key is ignored`() {
        (ZoteroDeepLinkParser.parse("zotero://open-pdf/library/items/XANJAZAV?annotation=nope") as ZoteroDeepLink.Open)
            .annotationKey.shouldBeNull()
    }

    @Test
    fun `epub cfi becomes a fragment selector position`() {
        val link = ZoteroDeepLinkParser.parse(
            "zotero://open/library/items/XANJAZAV?cfi=epubcfi(%2F6%2F4!%2F4%2F2)"
        ) as ZoteroDeepLink.Open
        link.position!!.get("type").asString shouldBeEqualTo "FragmentSelector"
        link.position!!.get("value").asString shouldBeEqualTo "epubcfi(/6/4!/4/2)"
    }

    @Test
    fun `html sel becomes a css selector position`() {
        val link = ZoteroDeepLinkParser.parse(
            "zotero://open/library/items/XANJAZAV?sel=%23intro%20p"
        ) as ZoteroDeepLink.Open
        link.position!!.get("type").asString shouldBeEqualTo "CssSelector"
        link.position!!.get("value").asString shouldBeEqualTo "#intro p"
    }

    @Test
    fun `zotfile form`() {
        ZoteroDeepLinkParser.parse("zotero://open-pdf/0_XANJAZAV/5") shouldBeEqualTo
                ZoteroDeepLink.Open(key = "XANJAZAV", libraryId = myLibrary, pageIndex = 4)
        ZoteroDeepLinkParser.parse("zotero://open-pdf/77_XANJAZAV/1") shouldBeEqualTo
                ZoteroDeepLink.Open(key = "XANJAZAV", libraryId = LibraryIdentifier.group(77), pageIndex = 0)
    }

    @Test
    fun `malformed links are rejected`() {
        ZoteroDeepLinkParser.parse("zotero://select/library/items").shouldBeNull()
        ZoteroDeepLinkParser.parse("zotero://select/library/items/short").shouldBeNull()
        ZoteroDeepLinkParser.parse("zotero://select/groups/abc/items/ABCD2345").shouldBeNull()
        ZoteroDeepLinkParser.parse("zotero://select/users/1/items/ABCD2345").shouldBeNull()
        ZoteroDeepLinkParser.parse("zotero://open-pdf/x_XANJAZAV/1").shouldBeNull()
        ZoteroDeepLinkParser.parse("zotero://report/library/items/XANJAZAV").shouldBeNull()
        ZoteroDeepLinkParser.parse("https://www.zotero.org/library/items/XANJAZAV").shouldBeNull()
        ZoteroDeepLinkParser.parse("not a uri at all %%").shouldBeNull()
    }

    @Test
    fun `isZoteroLink`() {
        ZoteroDeepLinkParser.isZoteroLink("zotero://select/library/items/FMYFF6WN") shouldBeEqualTo true
        ZoteroDeepLinkParser.isZoteroLink("ZOTERO://select/library/items/FMYFF6WN") shouldBeEqualTo true
        ZoteroDeepLinkParser.isZoteroLink("content://downloads/1") shouldBeEqualTo false
        ZoteroDeepLinkParser.isZoteroLink(null) shouldBeEqualTo false
    }
}
