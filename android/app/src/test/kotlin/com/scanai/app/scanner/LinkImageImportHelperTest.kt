package com.scanai.app.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkImageImportHelperTest {
  @Test
  fun extractUrlsFromText_handlesMultipleLinesAndSurroundingProse() {
    val raw =
      """
      Xem tài liệu tại https://drive.google.com/file/d/1AbCdEfGhIjKlMnOpQrStUvWxYz/view?usp=sharing,
      và ảnh thêm: https://example.com/page1.jpg
      https://example.com/page2.png.
      """.trimIndent()

    val urls = LinkImageImportHelper.extractUrlsFromText(raw)
    assertEquals(
      listOf(
        "https://drive.google.com/file/d/1AbCdEfGhIjKlMnOpQrStUvWxYz/view?usp=sharing",
        "https://example.com/page1.jpg",
        "https://example.com/page2.png",
      ),
      urls,
    )
  }

  @Test
  fun extractGoogleDriveIds_parsesFileAndFolderLinks() {
    val fileUrl = "https://drive.google.com/file/d/1AbCdEfGhIjKlMnOpQrStUvWxYz123/view?usp=drive_link"
    val openUrl = "https://drive.google.com/open?id=1ZzYyXxWwVvUuTtSsRrQqPpOoNn"
    val folderUrl = "https://drive.google.com/drive/folders/1FolderIdAbCdEfGhIjKlMnOpQr?usp=sharing"

    assertEquals("1AbCdEfGhIjKlMnOpQrStUvWxYz123", LinkImageImportHelper.extractGoogleDriveFileId(fileUrl))
    assertEquals("1ZzYyXxWwVvUuTtSsRrQqPpOoNn", LinkImageImportHelper.extractGoogleDriveFileId(openUrl))
    assertNull(LinkImageImportHelper.extractGoogleDriveFileId(folderUrl))
    assertEquals("1FolderIdAbCdEfGhIjKlMnOpQr", LinkImageImportHelper.extractGoogleDriveFolderId(folderUrl))
  }

  @Test
  fun extractGoogleDriveFolderFileIds_extractsImageEntries() {
    val folderId = "1FolderIdAbCdEfGhIjKlMnOpQr"
    val html =
      """
      [["1ImageFileId111111111111111",["$folderId"],"trang1.jpg","image/jpeg"],
       ["1ImageFileId222222222222222",["$folderId"],"trang2.png","image/png"]]
      """.trimIndent()

    val ids = LinkImageImportHelper.extractGoogleDriveFolderFileIds(html, folderId)
    assertEquals(listOf("1ImageFileId111111111111111", "1ImageFileId222222222222222"), ids)
  }

  @Test
  fun extractGooglePhotosUrls_appendsHighResSizeParameter() {
    val html =
      """
      <script>
        var a = "https://lh3.googleusercontent.com/pw/AP1GczM1234567890ABCDEFGHIJKLMN";
        var b = "https://lh3.googleusercontent.com/pw/AP1GczM1234567890ABCDEFGHIJKLMN";
        var c = "https://lh3.googleusercontent.com/pw/AP1GczN9876543210ZYXWVUTSRQPONM";
      </script>
      """.trimIndent()

    val urls = LinkImageImportHelper.extractGooglePhotosUrls(html)
    assertEquals(
      listOf(
        "https://lh3.googleusercontent.com/pw/AP1GczM1234567890ABCDEFGHIJKLMN=w1800-h2400",
        "https://lh3.googleusercontent.com/pw/AP1GczN9876543210ZYXWVUTSRQPONM=w1800-h2400",
      ),
      urls,
    )
  }

  @Test
  fun extractFacebookImages_prefersFirstAllSubattachmentsViewerImageAndIgnoresSidebar() {
    val html =
      """
      {"all_subattachments":{"count":10,"nodes":[
        {"media":{"image":{"uri":"https:\/\/scontent.fsgn5-3.fna.fbcdn.net\/v\/t39.99422-6\/111111_222222_333333_n.png?ctp=s590x590"},"viewer_image":{"height":1669,"width":1236,"uri":"https:\/\/scontent.fsgn5-3.fna.fbcdn.net\/v\/t39.99422-6\/111111_222222_333333_n.png?ctp=s1236x1669\u0026oe=AAA"}}},
        {"media":{"image":{"uri":"https:\/\/scontent.fsgn5-18.fna.fbcdn.net\/v\/t39.99422-6\/444444_555555_666666_n.png?ctp=s590x590"},"viewer_image":{"height":1728,"width":1238,"uri":"https:\/\/scontent.fsgn5-18.fna.fbcdn.net\/v\/t39.99422-6\/444444_555555_666666_n.png?ctp=s1238x1728\u0026oe=BBB"}}}
      ]}}
      {"all_subattachments":{"count":3,"nodes":[
        {"media":{"viewer_image":{"uri":"https:\/\/scontent.fsgn5-9.fna.fbcdn.net\/v\/t39.99422-6\/999999_888888_777777_n.png?ctp=s1200x1600"}}}
      ]}}
      """.trimIndent()

    val res = LinkImageImportHelper.extractFacebookImages(html)
    assertEquals(10, res.declaredTotalCount)
    assertEquals(2, res.urls.size)
    assertTrue(res.urls[0].contains("ctp=s1236x1669&oe=AAA"))
    assertTrue(res.urls[1].contains("ctp=s1238x1728&oe=BBB"))
  }

  @Test
  fun extractFacebookImages_fallsBackToOgImageOnCompactSharePage() {
    val html =
      """
      <html><head>
        <meta property="og:image" content="https://scontent.fsgn5-15.fna.fbcdn.net/v/t39.99422-6/971256730_29873545645616788_5214006493145425245_n.png?stp=dst-jpg_tt6&amp;ctp=p600x600" />
      </head></html>
      """.trimIndent()

    val res = LinkImageImportHelper.extractFacebookImages(html)
    assertNull(res.declaredTotalCount)
    assertEquals(1, res.urls.size)
    assertTrue(res.urls[0].contains("&ctp=p600x600"))
  }

  @Test
  fun extractFacebookImageUrls_unescapesFiltersAvatarsAndDeduplicates() {
    val html =
      """
      {"uri":"https:\/\/scontent.fhan5-1.fna.fbcdn.net\/v\/t39.30808-6\/111111_222222_333333_n.jpg?_nc_cat=101\u0026ccb=1-7"}
      {"uri":"https:\/\/scontent.fhan5-1.fna.fbcdn.net\/v\/t39.30808-6\/111111_222222_333333_n.jpg?_nc_cat=101\u0026oe=DIFF"}
      {"uri":"https:\/\/scontent.fhan5-1.fna.fbcdn.net\/v\/t39.30808-6\/p50x50\/444444_555555_666666_n.jpg"}
      {"uri":"https:\/\/scontent.fhan5-2.fna.fbcdn.net\/v\/t39.30808-6\/777777_888888_999999_n.jpg?_nc_cat=102"}
      """.trimIndent()

    val urls = LinkImageImportHelper.extractFacebookImageUrls(html)
    assertEquals(2, urls.size)
    assertTrue(urls[0].contains("111111_222222_333333_n.jpg?_nc_cat=101&ccb=1-7"))
    assertTrue(urls[1].contains("777777_888888_999999_n.jpg"))
  }

  @Test
  fun extractGenericWebImageUrls_resolvesRelativeAndSkipsLogos() {
    val html =
      """
      <img src="/assets/logo.png" />
      <img src="/uploads/nghi-dinh-trang-1.jpg" />
      <img data-src="//cdn.example.vn/docs/nghi-dinh-trang-2.webp?v=2" />
      """.trimIndent()

    val urls = LinkImageImportHelper.extractGenericWebImageUrls(html, "https://chinhphu.vn/bai-viet/123")
    assertEquals(
      listOf(
        "https://chinhphu.vn/uploads/nghi-dinh-trang-1.jpg",
        "https://cdn.example.vn/docs/nghi-dinh-trang-2.webp?v=2",
      ),
      urls,
    )
  }
}
