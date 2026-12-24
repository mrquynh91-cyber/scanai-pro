package com.scanai.app.ui.main

import android.annotation.SuppressLint
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Link
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.scanai.app.scanner.LinkImageImportHelper
import org.json.JSONArray
import org.json.JSONTokener

@Composable
fun ImportFromLinkDialog(
  initialText: String,
  isBusy: Boolean,
  progressMessage: String?,
  browserFallbackHintUrl: String?,
  onDismiss: () -> Unit,
  onImportDirect: (String) -> Unit,
  onOpenWebView: (String) -> Unit,
) {
  val context = LocalContext.current
  var inputText by remember(initialText) { mutableStateOf(initialText) }
  val detectedUrls = remember(inputText) { LinkImageImportHelper.extractUrlsFromText(inputText) }
  val firstUrl = detectedUrls.firstOrNull()

  AlertDialog(
    onDismissRequest = { if (!isBusy) onDismiss() },
    icon = {
      Icon(
        Icons.Default.Link,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
      )
    },
    title = {
      Text(
        text = "Nhập ảnh từ Link",
        fontWeight = FontWeight.Bold,
      )
    },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
          text =
            if (com.scanai.app.BuildConfig.IS_PLAY_STORE_BUILD) {
              "Dán link file/thư mục Google Drive công khai, album Google Photos, hoặc nhiều link PDF/ảnh trực tiếp (mỗi link 1 dòng). Sau khi nạp, bạn có thể xuất PDF hoặc chuyển Word tùy ý."
            } else {
              "Dán link bài viết Facebook, file/thư mục Google Drive, album Google Photos, hoặc nhiều link ảnh (mỗi link 1 dòng). Sau khi nạp, bạn có thể xuất PDF hoặc chuyển Word tùy ý."
            },
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        OutlinedTextField(
          value = inputText,
          onValueChange = { inputText = it },
          modifier = Modifier.fillMaxWidth(),
          enabled = !isBusy,
          minLines = 3,
          maxLines = 5,
          label = { Text("Đường dẫn (URL)") },
          placeholder = {
            Text(
              if (com.scanai.app.BuildConfig.IS_PLAY_STORE_BUILD) {
                "https://drive.google.com/... hoặc link ảnh/PDF trực tiếp"
              } else {
                "https://www.facebook.com/... hoặc https://drive.google.com/..."
              }
            )
          },
        )

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          TextButton(
            enabled = !isBusy,
            onClick = {
              val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
              val clip = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty().trim()
              if (clip.isNotBlank()) {
                inputText = clip
              }
            },
          ) {
            Icon(Icons.Default.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Dán từ bộ nhớ tạm")
          }
          if (inputText.isNotBlank() && !isBusy) {
            TextButton(onClick = { inputText = "" }) {
              Text("Xóa")
            }
          }
        }

        if (isBusy) {
          Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
          ) {
            Row(
              modifier = Modifier.padding(10.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
              Text(
                text = progressMessage?.takeIf { it.isNotBlank() } ?: "Đang tải ảnh từ đường dẫn...",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
              )
            }
          }
        } else if (!browserFallbackHintUrl.isNullOrBlank()) {
          Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(10.dp),
            color = Color(0xFFF59E0B).copy(alpha = 0.12f),
            border = BorderStroke(1.dp, Color(0xFFF59E0B).copy(alpha = 0.45f)),
          ) {
            Text(
              text =
                if (com.scanai.app.BuildConfig.IS_PLAY_STORE_BUILD) {
                  "Đường dẫn này yêu cầu đăng nhập hoặc không công khai. Vui lòng dùng link công khai (Google Drive / ảnh / PDF trực tiếp) hoặc tải file về máy rồi chọn từ thư viện."
                } else {
                  "Trang này yêu cầu trình duyệt hoặc đăng nhập (ví dụ Facebook / Drive riêng tư). Bấm \"Mở trình duyệt lấy ảnh\" bên dưới để xem trang và nạp toàn bộ ảnh!"
                },
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurface,
              modifier = Modifier.padding(10.dp),
            )
          }
        }

        if (!com.scanai.app.BuildConfig.IS_PLAY_STORE_BUILD) {
          OutlinedButton(
            onClick = { firstUrl?.let { onOpenWebView(it) } },
            enabled = !isBusy && firstUrl != null,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
          ) {
            Icon(Icons.Default.Language, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Mở trình duyệt lấy ảnh (FB / Riêng tư)")
          }
        }
      }
    },
    confirmButton = {
      Button(
        onClick = { onImportDirect(inputText) },
        enabled = !isBusy && firstUrl != null,
      ) {
        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text("Nạp ảnh tự động")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss, enabled = !isBusy) {
        Text("Đóng")
      }
    },
  )
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebViewLinkImageExtractorDialog(
  initialUrl: String,
  onDismiss: () -> Unit,
  onImagesExtracted: (urls: List<String>, sourceLabel: String, cookieHeader: String?) -> Unit,
) {
  var currentUrl by remember { mutableStateOf(initialUrl) }
  var isLoading by remember { mutableStateOf(true) }
  var feedbackMsg by remember {
    mutableStateOf("Cuộn hoặc lướt qua tất cả các ảnh tài liệu (đăng nhập nếu cần) — app tự gom ảnh và hiện số lượng ở nút 'Lấy ảnh'.")
  }
  var webViewRef by remember { mutableStateOf<WebView?>(null) }
  // Accumulate unique photos across scrolls / Facebook lightbox slides, keeping highest-res URL per photo stem
  val collectedByKey = remember { LinkedHashMap<String, Pair<String, Long>>() }
  var collectedCount by remember { mutableStateOf(0) }

  fun mergeExtractedItems(items: List<WebViewImageCandidate>) {
    var changed = false
    for (item in items) {
      val key = LinkImageImportHelper.facebookPhotoDedupKey(item.url)
      val area = item.width.toLong() * item.height.toLong()
      val existing = collectedByKey[key]
      if (existing == null || area > existing.second) {
        collectedByKey[key] = item.url to area
        changed = true
      }
    }
    if (changed) {
      collectedCount = collectedByKey.size
    }
  }

  LaunchedEffect(webViewRef) {
    while (true) {
      delay(1200)
      val wv = webViewRef ?: continue
      wv.evaluateJavascript(LinkImageImportHelper.WEBVIEW_EXTRACT_IMAGES_JS) { rawResult ->
        val items = parseJsImageCandidates(rawResult)
        if (items.isNotEmpty()) {
          mergeExtractedItems(items)
        }
      }
    }
  }

  DisposableEffect(Unit) {
    onDispose {
      webViewRef?.stopLoading()
      webViewRef?.destroy()
      webViewRef = null
    }
  }

  Dialog(
    onDismissRequest = onDismiss,
    properties = DialogProperties(usePlatformDefaultWidth = false),
  ) {
    Surface(
      modifier = Modifier.fillMaxSize(),
      color = MaterialTheme.colorScheme.background,
    ) {
      Column(modifier = Modifier.fillMaxSize()) {
        // Top bar
        Surface(
          color = MaterialTheme.colorScheme.surface,
          tonalElevation = 2.dp,
        ) {
          Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            IconButton(onClick = onDismiss) {
              Icon(Icons.Default.Close, contentDescription = "Đóng")
            }
            Column(modifier = Modifier.weight(1f).padding(horizontal = 4.dp)) {
              Text(
                text = "Trình duyệt lấy ảnh",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              Text(
                text = currentUrl,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
            Button(
              onClick = {
                val wv = webViewRef ?: return@Button
                feedbackMsg = "Đang gom tất cả ảnh văn bản đã xem..."
                wv.evaluateJavascript(LinkImageImportHelper.WEBVIEW_EXTRACT_IMAGES_JS) { rawResult ->
                  mergeExtractedItems(parseJsImageCandidates(rawResult))
                  val urls = collectedByKey.values.map { it.first }
                  if (urls.isEmpty()) {
                    feedbackMsg = "Chưa tìm thấy ảnh lớn trên trang. Hãy cuộn xuống hoặc mở xem ảnh rồi bấm lại!"
                  } else {
                    val cookies = runCatching { CookieManager.getInstance().getCookie(wv.url ?: currentUrl) }.getOrNull()
                    val hostLabel =
                      when {
                        currentUrl.contains("facebook.com", ignoreCase = true) ||
                          currentUrl.contains("fb.com", ignoreCase = true) -> "Facebook"
                        currentUrl.contains("drive.google.com", ignoreCase = true) -> "Google Drive"
                        currentUrl.contains("photos.google.com", ignoreCase = true) ||
                          currentUrl.contains("photos.app.goo.gl", ignoreCase = true) -> "Google Photos"
                        else -> "Trình duyệt"
                      }
                    onImagesExtracted(urls, hostLabel, cookies)
                  }
                }
              },
              contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
              shape = RoundedCornerShape(10.dp),
            ) {
              Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(4.dp))
              Text(
                if (collectedCount > 0) "Lấy ảnh ($collectedCount)" else "Lấy ảnh",
                fontWeight = FontWeight.SemiBold,
              )
            }
          }
        }

        if (isLoading) {
          LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        Box(
          modifier =
            Modifier.fillMaxWidth()
              .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f))
              .padding(horizontal = 12.dp, vertical = 6.dp),
        ) {
          Text(
            text = feedbackMsg,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
          )
        }

        AndroidView(
          modifier = Modifier.fillMaxWidth().weight(1f),
          factory = { ctx ->
            WebView(ctx).apply {
              CookieManager.getInstance().setAcceptCookie(true)
              CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
              settings.javaScriptEnabled = true
              settings.domStorageEnabled = true
              settings.loadWithOverviewMode = true
              settings.useWideViewPort = true
              settings.builtInZoomControls = true
              settings.displayZoomControls = false
              webViewClient =
                object : WebViewClient() {
                  override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val u = request?.url?.toString() ?: return false
                    return !(u.startsWith("http://") || u.startsWith("https://"))
                  }

                  override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                    isLoading = true
                    if (!url.isNullOrBlank()) currentUrl = url
                  }

                  override fun onPageFinished(view: WebView?, url: String?) {
                    isLoading = false
                    if (!url.isNullOrBlank()) currentUrl = url
                  }
                }
              loadUrl(initialUrl)
              webViewRef = this
            }
          },
        )
      }
    }
  }
}

internal data class WebViewImageCandidate(
  val url: String,
  val width: Int,
  val height: Int,
)

internal fun parseJsImageCandidates(rawJsResult: String?): List<WebViewImageCandidate> {
  if (rawJsResult.isNullOrBlank() || rawJsResult == "null") return emptyList()
  return runCatching {
    val first = JSONTokener(rawJsResult).nextValue()
    val arr =
      when (first) {
        is JSONArray -> first
        is String -> JSONArray(first)
        else -> return emptyList()
      }
    buildList {
      for (i in 0 until arr.length()) {
        val elem = arr.opt(i)
        when (elem) {
          is org.json.JSONObject -> {
            val u = elem.optString("u").trim()
            if (u.startsWith("http://") || u.startsWith("https://")) {
              add(WebViewImageCandidate(u, elem.optInt("w", 0), elem.optInt("h", 0)))
            }
          }
          is String -> {
            val u = elem.trim()
            if (u.startsWith("http://") || u.startsWith("https://")) {
              add(WebViewImageCandidate(u, 0, 0))
            }
          }
        }
      }
    }
  }.getOrDefault(emptyList())
}
