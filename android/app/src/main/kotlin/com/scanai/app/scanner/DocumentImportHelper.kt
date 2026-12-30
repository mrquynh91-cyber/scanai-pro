package com.scanai.app.scanner

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.w3c.dom.Element
import org.w3c.dom.Node

sealed interface ImportedDocument {
  data class PdfPages(
    val fileName: String,
    val imagePaths: List<String>,
    val totalPdfPages: Int,
    val pageSizesPt: List<Pair<Int, Int>> = emptyList(),
  ) : ImportedDocument

  data class WordText(val fileName: String, val extractedText: String) : ImportedDocument
}

object DocumentImportHelper {

  suspend fun importDocument(
    context: Context,
    uri: Uri,
    maxPdfPages: Int = 200,
    onProgress: ((currentPage: Int, totalPages: Int) -> Unit)? = null,
  ): ImportedDocument =
    withContext(Dispatchers.IO) {
      val fileName = queryDisplayName(context, uri) ?: "TaiLieu"
      val mimeType = context.contentResolver.getType(uri).orEmpty().lowercase()
      val lowerName = fileName.lowercase()

      when {
        mimeType.contains("pdf") || lowerName.endsWith(".pdf") -> {
          importPdfAsImages(context, uri, fileName, maxPdfPages, onProgress)
        }
        mimeType.contains("wordprocessingml") || lowerName.endsWith(".docx") -> {
          val text = extractDocxText(context, uri)
          if (text.isBlank()) {
            error("File Word (.docx) không có nội dung văn bản đọc được.")
          }
          ImportedDocument.WordText(fileName = fileName, extractedText = text)
        }
        mimeType.startsWith("text/") || lowerName.endsWith(".txt") -> {
          val text =
            context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use {
              it.readText()
            }.orEmpty().trim()
          if (text.isBlank()) error("File văn bản trống.")
          ImportedDocument.WordText(fileName = fileName, extractedText = text)
        }
        else -> {
          error("Định dạng chưa hỗ trợ ($fileName). Vui lòng chọn file PDF (.pdf) hoặc Word (.docx).")
        }
      }
    }

  private fun queryDisplayName(context: Context, uri: Uri): String? {
    return runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
          ?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
          }
      }
      .getOrNull()
  }

  private fun importPdfAsImages(
    context: Context,
    uri: Uri,
    fileName: String,
    maxPages: Int,
    onProgress: ((currentPage: Int, totalPages: Int) -> Unit)? = null,
  ): ImportedDocument.PdfPages {
    val scanDir = File(context.cacheDir, "scans").apply { mkdirs() }
    val pfd =
      context.contentResolver.openFileDescriptor(uri, "r")
        ?: error("Không thể mở file PDF: $fileName")

    val paths = mutableListOf<String>()
    val pageSizes = mutableListOf<Pair<Int, Int>>()
    var totalCount = 0

    pfd.use { descriptor ->
      PdfRenderer(descriptor).use { renderer ->
        totalCount = renderer.pageCount
        if (totalCount == 0) error("File PDF không có trang nào.")
        val limit = minOf(totalCount, maxPages)
        val (targetWidth, jpegQuality) =
          when {
            limit > 50 -> 1240 to 82
            limit > 15 -> 1400 to 86
            else -> 1650 to 90
          }

        for (i in 0 until limit) {
          if (i == 0 || (i + 1) % 5 == 0 || i + 1 == limit) {
            onProgress?.invoke(i + 1, limit)
          }
          renderer.openPage(i).use { page ->
            val scale = targetWidth.toFloat() / maxOf(page.width, 1)
            val width = (page.width * scale).toInt().coerceIn(800, 2200)
            val height = (page.height * scale).toInt().coerceIn(800, 3200)

            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.WHITE)
            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)

            val outFile = File(scanDir, "pdf_${UUID.randomUUID()}_p${i + 1}.jpg")
            FileOutputStream(outFile).use { out ->
              bitmap.compress(Bitmap.CompressFormat.JPEG, jpegQuality, out)
            }
            bitmap.recycle()
            paths.add(outFile.absolutePath)
            pageSizes.add(page.width to page.height)
          }
        }
      }
    }

    return ImportedDocument.PdfPages(
      fileName = fileName,
      imagePaths = paths,
      totalPdfPages = totalCount,
      pageSizesPt = pageSizes,
    )
  }

  private fun extractDocxText(context: Context, uri: Uri): String {
    val input =
      context.contentResolver.openInputStream(uri) ?: error("Không thể mở file Word.")

    var documentXmlBytes: ByteArray? = null
    ZipInputStream(input).use { zis ->
      var entry = zis.nextEntry
      while (entry != null) {
        if (entry.name == "word/document.xml") {
          documentXmlBytes = zis.readBytes()
          break
        }
        entry = zis.nextEntry
      }
    }

    val xmlBytes =
      documentXmlBytes ?: error("File .docx không hợp lệ (không tìm thấy word/document.xml).")

    val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
    val doc = factory.newDocumentBuilder().parse(xmlBytes.inputStream())
    val bodyNodes = doc.getElementsByTagNameNS("*", "body")
    if (bodyNodes.length == 0) return ""

    val lines = mutableListOf<String>()
    val body = bodyNodes.item(0)
    val children = body.childNodes
    for (i in 0 until children.length) {
      val node = children.item(i)
      when (node.localName) {
        "p" -> {
          val text = extractParagraphText(node).trim()
          if (text.isNotEmpty()) lines.add(text)
        }
        "tbl" -> {
          extractTableRows(node, lines)
        }
      }
    }
    return lines.joinToString("\n")
  }

  private fun extractParagraphText(paragraphNode: Node): String {
    val sb = StringBuilder()
    collectTextNodes(paragraphNode, sb)
    return sb.toString()
  }

  private fun collectTextNodes(node: Node, sb: StringBuilder) {
    val name = node.localName
    when (name) {
      "t" -> sb.append(node.textContent.orEmpty())
      "tab" -> sb.append("\t")
      "br", "cr" -> sb.append("\n")
      else -> {
        val children = node.childNodes
        for (i in 0 until children.length) {
          collectTextNodes(children.item(i), sb)
        }
      }
    }
  }

  private fun extractTableRows(tableNode: Node, outputLines: MutableList<String>) {
    if (tableNode !is Element) return
    val rows = tableNode.getElementsByTagNameNS("*", "tr")
    for (r in 0 until rows.length) {
      val rowNode = rows.item(r)
      val cellTexts = mutableListOf<String>()
      val children = rowNode.childNodes
      for (c in 0 until children.length) {
        val cell = children.item(c)
        if (cell.localName == "tc") {
          val cellSb = StringBuilder()
          val cellChildren = cell.childNodes
          for (p in 0 until cellChildren.length) {
            if (cellChildren.item(p).localName == "p") {
              val pText = extractParagraphText(cellChildren.item(p)).trim()
              if (pText.isNotEmpty()) {
                if (cellSb.isNotEmpty()) cellSb.append(" ")
                cellSb.append(pText)
              }
            }
          }
          cellTexts.add(cellSb.toString())
        }
      }
      if (cellTexts.any { it.isNotBlank() }) {
        outputLines.add(cellTexts.joinToString(" | "))
      }
    }
  }
}
