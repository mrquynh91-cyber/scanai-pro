package com.scanai.app.scanner

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.File
import java.io.FileOutputStream
import java.net.URI
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

sealed interface LinkImportResult {
  data class Images(
    val imagePaths: List<String>,
    val sourceLabel: String,
    val skippedCount: Int = 0,
    val partialHint: String? = null,
  ) : LinkImportResult

  data class PdfFile(
    val pdfFile: File,
    val fileName: String,
  ) : LinkImportResult
}

internal data class FacebookExtractResult(
  val urls: List<String>,
  val declaredTotalCount: Int? = null,
)

/**
 * Extracts and downloads document/scan images (or PDFs) from public URLs:
 * - Facebook public posts/albums (`facebook.com`, `m.facebook.com`, `fb.com`)
 * - Google Drive single files & public folders (`drive.google.com`)
 * - Google Photos shared albums (`photos.app.goo.gl`, `photos.google.com/share/...`)
 * - Direct image / PDF URLs (supports pasting multiple URLs separated by newlines)
 * - General web pages (extracts large content images, filters out tiny logos/avatars)
 */
object LinkImageImportHelper {
  private const val MAX_IMAGES_PER_IMPORT = 40
  private const val MIN_IMAGE_EDGE_PX = 280
  private const val DESKTOP_UA =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

  /** JS snippet executed inside the fallback in-app WebView to collect all rendered high-res images with dimensions. */
  const val WEBVIEW_EXTRACT_IMAGES_JS =
    """
    (function() {
      var items = [];
      var seen = {};
      function addImg(u, w, h) {
        if (!u || typeof u !== 'string') return;
        u = u.trim();
        if (!u.startsWith('http://') && !u.startsWith('https://')) return;
        var low = u.toLowerCase();
        if (low.indexOf('rsrc.php') !== -1 || low.indexOf('emoji.php') !== -1 || low.indexOf('/static/') !== -1) return;
        if (seen[u]) return;
        seen[u] = true;
        items.push({ u: u, w: w, h: h });
      }
      var imgs = document.querySelectorAll('img');
      for (var i = 0; i < imgs.length; i++) {
        var img = imgs[i];
        var w = Math.max(img.naturalWidth || 0, img.width || 0);
        var h = Math.max(img.naturalHeight || 0, img.height || 0);
        if (w >= 260 && h >= 260) {
          addImg(img.currentSrc || img.src || img.getAttribute('data-src'), w, h);
        }
      }
      return JSON.stringify(items);
    })();
    """

  private val client =
    OkHttpClient.Builder()
      .connectTimeout(15, TimeUnit.SECONDS)
      .readTimeout(25, TimeUnit.SECONDS)
      .followRedirects(true)
      .followSslRedirects(true)
      .build()

  suspend fun importFromInput(
    context: Context,
    rawInput: String,
    onProgress: ((String) -> Unit)? = null,
  ): LinkImportResult =
    withContext(Dispatchers.IO) {
      val urls = extractUrlsFromText(rawInput)
      if (urls.isEmpty()) {
        error("Không tìm thấy đường dẫn hợp lệ (bắt đầu bằng https://...).")
      }

      if (urls.size > 1) {
        onProgress?.invoke("Đang tải ${urls.size} đường dẫn ảnh...")
        return@withContext downloadImageUrls(context, urls, "Danh sách ${urls.size} link", onProgress)
      }

      val url = urls.first()
      val lower = url.lowercase()

      // 1. Google Drive single file link -> direct download (could be Image or PDF)
      val driveFileId = extractGoogleDriveFileId(url)
      if (driveFileId != null) {
        onProgress?.invoke("Đang tải tài liệu từ Google Drive...")
        return@withContext downloadGoogleDriveFile(context, driveFileId, onProgress)
      }

      // 2. Google Drive public folder link -> extract child file IDs
      val driveFolderId = extractGoogleDriveFolderId(url)
      if (driveFolderId != null) {
        onProgress?.invoke("Đang đọc danh sách ảnh trong thư mục Google Drive...")
        val html = fetchPageHtml(url)
        val fileIds = extractGoogleDriveFolderFileIds(html, driveFolderId)
        if (fileIds.isEmpty()) {
          error("Không đọc được ảnh từ thư mục Google Drive (hãy đảm bảo thư mục đã bật chế độ công khai 'Bất kỳ ai có đường liên kết').")
        }
        val dlUrls = fileIds.take(MAX_IMAGES_PER_IMPORT).map { "https://drive.google.com/uc?export=download&id=$it" }
        return@withContext downloadImageUrls(context, dlUrls, "Google Drive (${dlUrls.size} tệp)", onProgress)
      }

      // 3. Direct image or PDF URL
      if (isDirectPdfUrl(lower)) {
        onProgress?.invoke("Đang tải file PDF từ đường dẫn...")
        val pdfFile = downloadToFile(context, url, "link_pdf_${UUID.randomUUID()}.pdf")
          ?: error("Không thể tải file PDF từ đường dẫn này.")
        val name = runCatching { Uri.parse(url).lastPathSegment }.getOrNull()?.ifBlank { null } ?: "TaiLieu_Link.pdf"
        return@withContext LinkImportResult.PdfFile(pdfFile, name)
      }
      if (isDirectImageUrl(lower)) {
        onProgress?.invoke("Đang tải ảnh từ đường dẫn...")
        return@withContext downloadImageUrls(context, listOf(url), "Ảnh từ link", onProgress)
      }

      // 4. Google Photos shared link / album
      if (lower.contains("photos.app.goo.gl") || lower.contains("photos.google.com")) {
        onProgress?.invoke("Đang đọc album ảnh từ Google Photos...")
        val html = fetchPageHtml(url)
        val photoUrls = extractGooglePhotosUrls(html)
        if (photoUrls.isEmpty()) {
          error("Không tìm thấy ảnh trong link Google Photos. Hãy dùng nút 'Mở trình duyệt lấy ảnh' nếu album cần đăng nhập.")
        }
        return@withContext downloadImageUrls(context, photoUrls, "Google Photos", onProgress)
      }

      // 5. Facebook post / album / share link (disabled on Google Play flavor for third-party ToS compliance)
      if (lower.contains("facebook.com") || lower.contains("fb.com") || lower.contains("fb.watch")) {
        if (com.scanai.app.BuildConfig.IS_PLAY_STORE_BUILD) {
          error("Phiên bản CH Play chỉ hỗ trợ nhập từ Google Drive, Google Photos và đường dẫn ảnh/PDF công khai trực tiếp.")
        }
        onProgress?.invoke("Đang quét ảnh tài liệu từ bài viết Facebook...")
        val html = fetchPageHtml(url)
        val extracted = extractFacebookImages(html)
        if (extracted.urls.isEmpty()) {
          error(
            "Facebook yêu cầu đăng nhập hoặc chặn tải trực tiếp bài viết này. Hãy bấm 'Mở trình duyệt lấy ảnh' ngay bên dưới để nạp toàn bộ ảnh từ bài viết!"
          )
        }
        val res = downloadImageUrls(context, extracted.urls, "Facebook", onProgress)
        val totalDeclared = extracted.declaredTotalCount
        val hint =
          if (totalDeclared != null && totalDeclared > res.imagePaths.size) {
            "Bài Facebook có $totalDeclared ảnh (tải nhanh được ${res.imagePaths.size} ảnh đầu). Để lấy đủ $totalDeclared ảnh, bấm icon Link → 'Mở trình duyệt lấy ảnh' và lướt qua các ảnh còn lại."
          } else {
            null
          }
        return@withContext res.copy(partialHint = hint)
      }

      // 6. Generic URL: inspect Content-Type first (could be image, PDF, or HTML page with images)
      onProgress?.invoke("Đang kiểm tra nội dung từ đường dẫn...")
      val req =
        Request.Builder()
          .url(url)
          .header("User-Agent", DESKTOP_UA)
          .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8")
          .header("Accept-Language", "vi-VN,vi;q=0.9,en-US;q=0.8")
          .header("Sec-Fetch-Dest", "document")
          .header("Sec-Fetch-Mode", "navigate")
          .header("Sec-Fetch-Site", "none")
          .header("Sec-Fetch-User", "?1")
          .header("Upgrade-Insecure-Requests", "1")
          .get()
          .build()

      client.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful) {
          error("Không truy cập được link (HTTP ${resp.code}). Hãy thử 'Mở trình duyệt lấy ảnh'.")
        }
        val contentType = resp.header("Content-Type").orEmpty().lowercase()
        val bytes = resp.body?.bytes() ?: error("Đường dẫn trả về dữ liệu trống.")
        when {
          contentType.contains("application/pdf") || startsWithPdfMagic(bytes) -> {
            val outFile = File(File(context.cacheDir, "scans").apply { mkdirs() }, "link_${UUID.randomUUID()}.pdf")
            FileOutputStream(outFile).use { it.write(bytes) }
            val name = runCatching { Uri.parse(url).lastPathSegment }.getOrNull()?.ifBlank { null } ?: "TaiLieu_Link.pdf"
            LinkImportResult.PdfFile(outFile, name)
          }
          contentType.startsWith("image/") || isValidImageBytes(bytes) -> {
            val path = saveValidatedImageBytes(context, bytes)
              ?: error("Ảnh từ link quá nhỏ hoặc không hợp lệ.")
            LinkImportResult.Images(listOf(path), "Ảnh từ link")
          }
          else -> {
            val html = bytes.toString(Charsets.UTF_8)
            val extracted = extractGenericWebImageUrls(html, url)
            if (extracted.isEmpty()) {
              error("Không tìm thấy ảnh tài liệu nào trên trang này. Hãy thử 'Mở trình duyệt lấy ảnh'.")
            }
            downloadImageUrls(context, extracted, "Trang web", onProgress)
          }
        }
      }
    }

  suspend fun downloadImageUrls(
    context: Context,
    urls: List<String>,
    sourceLabel: String,
    onProgress: ((String) -> Unit)? = null,
    cookieHeader: String? = null,
  ): LinkImportResult.Images =
    withContext(Dispatchers.IO) {
      val cleanUrls =
        urls
          .map { it.trim() }
          .filter { url ->
            if (com.scanai.app.BuildConfig.IS_PLAY_STORE_BUILD) {
              url.startsWith("https://", ignoreCase = true)
            } else {
              url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)
            }
          }
          .distinct()
          .take(MAX_IMAGES_PER_IMPORT)
      if (cleanUrls.isEmpty()) {
        error("Không có đường dẫn ảnh hợp lệ để tải.")
      }
      val savedPaths = mutableListOf<String>()
      var skipped = 0
      cleanUrls.forEachIndexed { idx, imgUrl ->
        onProgress?.invoke("Đang tải ảnh ${idx + 1}/${cleanUrls.size} từ $sourceLabel...")
        val bytes = fetchBytes(imgUrl, cookieHeader)
        if (bytes != null) {
          val saved = saveValidatedImageBytes(context, bytes)
          if (saved != null) {
            savedPaths.add(saved)
          } else {
            skipped++
          }
        } else {
          skipped++
        }
      }
      if (savedPaths.isEmpty()) {
        error("Không tải được ảnh rõ nét nào từ $sourceLabel. Hãy thử 'Mở trình duyệt lấy ảnh' hoặc kiểm tra quyền công khai của link.")
      }
      LinkImportResult.Images(
        imagePaths = savedPaths,
        sourceLabel = sourceLabel,
        skippedCount = skipped,
      )
    }

  private fun downloadGoogleDriveFile(
    context: Context,
    fileId: String,
    onProgress: ((String) -> Unit)?,
  ): LinkImportResult {
    val directUrl = "https://drive.google.com/uc?export=download&id=$fileId"
    val req =
      Request.Builder()
        .url(directUrl)
        .header("User-Agent", DESKTOP_UA)
        .get()
        .build()

    client.newCall(req).execute().use { resp ->
      if (!resp.isSuccessful) {
        error("Không tải được file Google Drive (HTTP ${resp.code}). Hãy kiểm tra file đã bật chia sẻ công khai chưa.")
      }
      val ct = resp.header("Content-Type").orEmpty().lowercase()
      val bytes = resp.body?.bytes() ?: error("File Google Drive trống.")
      if (ct.contains("application/pdf") || startsWithPdfMagic(bytes)) {
        val outFile = File(File(context.cacheDir, "scans").apply { mkdirs() }, "gdrive_${fileId}.pdf")
        FileOutputStream(outFile).use { it.write(bytes) }
        return LinkImportResult.PdfFile(outFile, "GoogleDrive_$fileId.pdf")
      }
      if (ct.startsWith("image/") || isValidImageBytes(bytes)) {
        val path = saveValidatedImageBytes(context, bytes) ?: error("Ảnh Google Drive không hợp lệ.")
        return LinkImportResult.Images(listOf(path), "Google Drive")
      }
      // Handle Google Drive virus-scan confirmation page for large PDFs/images
      val html = bytes.toString(Charsets.UTF_8)
      val confirmMatch = Regex("""confirm=([0-9A-Za-z_-]+)""").find(html)
      val uuidMatch = Regex("""name="uuid"\s+value="([^"]+)"""").find(html)
      val confirmUrl =
        if (uuidMatch != null) {
          "https://drive.usercontent.google.com/download?id=$fileId&export=download&confirm=t&uuid=${uuidMatch.groupValues[1]}"
        } else if (confirmMatch != null) {
          "https://drive.google.com/uc?export=download&confirm=${confirmMatch.groupValues[1]}&id=$fileId"
        } else {
          null
        }
      if (confirmUrl != null) {
        onProgress?.invoke("Đang tải file lớn từ Google Drive...")
        val bytes2 = fetchBytes(confirmUrl, null) ?: error("Không thể tải file lớn từ Google Drive.")
        if (startsWithPdfMagic(bytes2)) {
          val outFile = File(File(context.cacheDir, "scans").apply { mkdirs() }, "gdrive_${fileId}.pdf")
          FileOutputStream(outFile).use { it.write(bytes2) }
          return LinkImportResult.PdfFile(outFile, "GoogleDrive_$fileId.pdf")
        }
        val path2 = saveValidatedImageBytes(context, bytes2)
        if (path2 != null) return LinkImportResult.Images(listOf(path2), "Google Drive")
      }
      error("File Google Drive đang ở chế độ riêng tư hoặc không phải ảnh/PDF. Hãy bật chia sẻ công khai hoặc dùng 'Mở trình duyệt lấy ảnh'.")
    }
  }

  private fun fetchPageHtml(url: String): String {
    val req =
      Request.Builder()
        .url(url)
        .header("User-Agent", DESKTOP_UA)
        .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8")
        .header("Accept-Language", "vi-VN,vi;q=0.9,en-US;q=0.8")
        .header("Sec-Fetch-Dest", "document")
        .header("Sec-Fetch-Mode", "navigate")
        .header("Sec-Fetch-Site", "none")
        .header("Sec-Fetch-User", "?1")
        .header("Upgrade-Insecure-Requests", "1")
        .get()
        .build()
    client.newCall(req).execute().use { resp ->
      if (!resp.isSuccessful) {
        error("Không truy cập được trang (HTTP ${resp.code}).")
      }
      return resp.body?.string().orEmpty()
    }
  }

  private fun fetchBytes(url: String, cookieHeader: String?): ByteArray? =
    runCatching {
      val b =
        Request.Builder()
          .url(url)
          .header("User-Agent", DESKTOP_UA)
          .header("Accept", "image/avif,image/webp,image/apng,image/*,*/*;q=0.8")
          .get()
      if (!cookieHeader.isNullOrBlank()) {
        b.header("Cookie", cookieHeader)
      }
      client.newCall(b.build()).execute().use { resp ->
        if (!resp.isSuccessful) null else resp.body?.bytes()
      }
    }.getOrNull()

  private fun downloadToFile(context: Context, url: String, fileName: String): File? {
    val bytes = fetchBytes(url, null) ?: return null
    val outFile = File(File(context.cacheDir, "scans").apply { mkdirs() }, fileName)
    FileOutputStream(outFile).use { it.write(bytes) }
    return outFile
  }

  private fun saveValidatedImageBytes(context: Context, bytes: ByteArray): String? {
    if (bytes.size < 4096) return null
    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    if (opts.outWidth < MIN_IMAGE_EDGE_PX || opts.outHeight < MIN_IMAGE_EDGE_PX) return null
    val ext =
      when {
        opts.outMimeType?.contains("png") == true -> "png"
        opts.outMimeType?.contains("webp") == true -> "webp"
        else -> "jpg"
      }
    val outFile = File(File(context.cacheDir, "scans").apply { mkdirs() }, "link_${UUID.randomUUID()}.$ext")
    FileOutputStream(outFile).use { it.write(bytes) }
    return outFile.absolutePath
  }

  private fun startsWithPdfMagic(bytes: ByteArray): Boolean =
    bytes.size >= 4 && bytes[0] == '%'.code.toByte() && bytes[1] == 'P'.code.toByte() &&
      bytes[2] == 'D'.code.toByte() && bytes[3] == 'F'.code.toByte()

  private fun isValidImageBytes(bytes: ByteArray): Boolean {
    if (bytes.size < 16) return false
    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    return opts.outWidth > 0 && opts.outHeight > 0
  }

  // -------------------- Pure URL & HTML Parsers (Unit-Tested) --------------------

  internal fun extractUrlsFromText(raw: String): List<String> =
    Regex("""https?://[^\s<>"'\]\)]+""")
      .findAll(raw)
      .map { it.value.trimEnd('.', ',', ';') }
      .distinct()
      .toList()

  internal fun extractGoogleDriveFileId(url: String): String? {
    if (!url.contains("drive.google.com", ignoreCase = true)) return null
    val patterns =
      listOf(
        Regex("""/file/d/([a-zA-Z0-9_-]{15,})"""),
        Regex("""[?&]id=([a-zA-Z0-9_-]{15,})"""),
      )
    for (p in patterns) {
      val m = p.find(url)
      if (m != null) return m.groupValues[1]
    }
    return null
  }

  internal fun extractGoogleDriveFolderId(url: String): String? {
    if (!url.contains("drive.google.com", ignoreCase = true)) return null
    return Regex("""/folders/([a-zA-Z0-9_-]{15,})""").find(url)?.groupValues?.get(1)
  }

  internal fun extractGoogleDriveFolderFileIds(html: String, folderId: String): List<String> {
    val ids = LinkedHashSet<String>()
    // Match public Drive folder embedded entries like ["<fileId>",["<folderId>"],"name.jpg","image/jpeg"]
    val mimePattern = Regex("""\["([a-zA-Z0-9_-]{20,})",\["$folderId"\][^]]*?"image/(?:jpeg|png|webp)""")
    mimePattern.findAll(html).forEach { ids.add(it.groupValues[1]) }
    if (ids.isEmpty()) {
      Regex("""data-id="([a-zA-Z0-9_-]{20,})"""").findAll(html).forEach {
        val id = it.groupValues[1]
        if (id != folderId) ids.add(id)
      }
    }
    return ids.toList()
  }

  internal fun extractGooglePhotosUrls(html: String): List<String> {
    val found = LinkedHashSet<String>()
    val regex = Regex("""https://lh3\.googleusercontent\.com/pw/[a-zA-Z0-9_-]{25,}""")
    regex.findAll(html).forEach { m ->
      val base = m.value
      found.add("$base=w1800-h2400")
    }
    return found.toList()
  }

  internal fun facebookPhotoDedupKey(url: String): String =
    Regex("""/(\d+_\d+_\d+_[no]\.[a-z]+)""", RegexOption.IGNORE_CASE).find(url)?.groupValues?.get(1) ?: url

  internal fun extractFacebookImageUrls(html: String): List<String> = extractFacebookImages(html).urls

  internal fun extractFacebookImages(html: String): FacebookExtractResult {
    fun unescapeFbUrl(raw: String): String =
      raw
        .replace("\\/", "/")
        .replace("\\u0025", "%")
        .replace("\\u0026", "&")
        .replace("&amp;", "&")
        .trim()

    fun isUsefulFbImage(url: String): Boolean {
      val low = url.lowercase()
      if (!low.contains("fbcdn.net")) return false
      return !(low.contains("rsrc.php") ||
        low.contains("emoji.php") ||
        low.contains("s50x50") ||
        low.contains("p50x50") ||
        low.contains("s100x100") ||
        low.contains("p100x100") ||
        low.contains("s160x160") ||
        low.contains("p160x160") ||
        low.contains("cp0_dst-jpg_p") ||
        low.contains("c0.0."))
    }

    // Tier 1: Target post's first "all_subattachments":{...} Relay JSON block (prefers full-res viewer_image)
    val subIdx = html.indexOf("\"all_subattachments\":{")
    if (subIdx >= 0) {
      val braceStart = html.indexOf('{', subIdx)
      val block = extractBalancedJsonObject(html, braceStart, maxLen = 120_000)
      if (!block.isNullOrBlank()) {
        val declaredCount = Regex(""""count"\s*:\s*(\d+)""").find(block)?.groupValues?.get(1)?.toIntOrNull()
        val found = LinkedHashSet<String>()
        val seenKeys = HashSet<String>()

        // Prefer high-resolution viewer_image URIs first
        Regex(""""viewer_image"\s*:\s*\{[^{}]*?"uri"\s*:\s*"([^"]+)"""")
          .findAll(block)
          .forEach { m ->
            val u = unescapeFbUrl(m.groupValues[1])
            if (isUsefulFbImage(u) && seenKeys.add(facebookPhotoDedupKey(u))) {
              found.add(u)
            }
          }

        // Fall back to media.image URIs for any node without viewer_image
        if (found.isEmpty()) {
          Regex(""""image"\s*:\s*\{[^{}]*?"uri"\s*:\s*"([^"]+)"""")
            .findAll(block)
            .forEach { m ->
              val u = unescapeFbUrl(m.groupValues[1])
              if (isUsefulFbImage(u) && seenKeys.add(facebookPhotoDedupKey(u))) {
                found.add(u)
              }
            }
        }

        if (found.isNotEmpty()) {
          return FacebookExtractResult(
            urls = found.toList(),
            declaredTotalCount = declaredCount,
          )
        }
      }
    }

    // Tier 2: Single-photo post ("photo_image" or "viewer_image" in main Relay payload)
    val singleFound = LinkedHashSet<String>()
    val singleSeen = HashSet<String>()
    Regex(""""(?:viewer_image|photo_image)"\s*:\s*\{[^{}]*?"uri"\s*:\s*"([^"]+)"""")
      .findAll(html)
      .take(10)
      .forEach { m ->
        val u = unescapeFbUrl(m.groupValues[1])
        if (isUsefulFbImage(u) && singleSeen.add(facebookPhotoDedupKey(u))) {
          singleFound.add(u)
        }
      }
    if (singleFound.isNotEmpty()) {
      return FacebookExtractResult(urls = singleFound.toList())
    }

    // Tier 3: og:image / twitter:image meta tags (compact Facebook share shell pages)
    val metaFound = LinkedHashSet<String>()
    val metaSeen = HashSet<String>()
    Regex("""<meta[^>]+(?:property|name)=["'](?:og:image|twitter:image)["'][^>]+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
      .findAll(html)
      .forEach { m ->
        val u = unescapeFbUrl(m.groupValues[1])
        if (isUsefulFbImage(u) && metaSeen.add(facebookPhotoDedupKey(u))) {
          metaFound.add(u)
        }
      }
    if (metaFound.isNotEmpty()) {
      return FacebookExtractResult(urls = metaFound.toList())
    }

    // Tier 4: Generic scontent fallback
    val unescaped = unescapeFbUrl(html)
    val fallback = LinkedHashSet<String>()
    val fallbackSeen = HashSet<String>()
    Regex("""https://scontent[^"'\s<>\\]+\.(?:jpg|jpeg|png|webp)(?:\?[^"'\s<>\\]*)?""", RegexOption.IGNORE_CASE)
      .findAll(unescaped)
      .forEach { m ->
        val u = m.value.trim()
        if (isUsefulFbImage(u) && fallbackSeen.add(facebookPhotoDedupKey(u))) {
          fallback.add(u)
        }
      }
    return FacebookExtractResult(urls = fallback.toList())
  }

  private fun extractBalancedJsonObject(source: String, startIndex: Int, maxLen: Int): String? {
    if (startIndex < 0 || startIndex >= source.length || source[startIndex] != '{') return null
    var depth = 0
    var inString = false
    var escaped = false
    val limit = minOf(source.length, startIndex + maxLen)
    for (i in startIndex until limit) {
      val ch = source[i]
      if (inString) {
        if (escaped) {
          escaped = false
        } else if (ch == '\\') {
          escaped = true
        } else if (ch == '"') {
          inString = false
        }
      } else {
        when (ch) {
          '"' -> inString = true
          '{' -> depth++
          '}' -> {
            depth--
            if (depth == 0) return source.substring(startIndex, i + 1)
          }
        }
      }
    }
    return null
  }

  internal fun extractGenericWebImageUrls(html: String, baseUrl: String): List<String> {
    val found = LinkedHashSet<String>()
    val base = runCatching { URI(baseUrl) }.getOrNull()
    val imgRegex =
      Regex("""(?:src|data-src|data-original)=["']([^"']+\.(?:jpg|jpeg|png|webp)(?:\?[^"']*)?)["']""", RegexOption.IGNORE_CASE)
    imgRegex.findAll(html).forEach { m ->
      val raw = m.groupValues[1].replace("&amp;", "&").trim()
      val resolved =
        when {
          raw.startsWith("http://") || raw.startsWith("https://") -> raw
          raw.startsWith("//") -> "https:$raw"
          base != null -> runCatching { base.resolve(raw).toString() }.getOrNull()
          else -> null
        }
      if (!resolved.isNullOrBlank()) {
        val low = resolved.lowercase()
        if (!low.contains("logo") && !low.contains("icon") && !low.contains("avatar") && !low.contains("favicon")) {
          found.add(resolved)
        }
      }
    }
    return found.toList()
  }

  private fun isDirectImageUrl(lowerUrl: String): Boolean {
    val path = lowerUrl.substringBefore('?')
    return path.endsWith(".jpg") || path.endsWith(".jpeg") || path.endsWith(".png") || path.endsWith(".webp")
  }

  private fun isDirectPdfUrl(lowerUrl: String): Boolean = lowerUrl.substringBefore('?').endsWith(".pdf")
}
