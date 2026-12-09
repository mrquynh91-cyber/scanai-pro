package com.scanai.app.ui.main

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.scanai.app.data.model.ExportFormat
import com.scanai.app.data.model.VectorDocumentResult
import com.scanai.app.export.DocumentExporter
import com.scanai.app.export.VectorPdfHelper

private tailrec fun Context.findHostActivity(): Activity? =
  when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findHostActivity()
    else -> null
  }

@Composable
fun VectorPdfPreviewSection(
  vectorResult: VectorDocumentResult,
  onRetry: () -> Unit,
  onShowStatus: (String) -> Unit,
  onShowError: (String) -> Unit,
) {
  val context = LocalContext.current
  var isEditMode by remember { mutableStateOf(false) }
  var isFullscreen by remember { mutableStateOf(false) }
  var webViewRef by remember { mutableStateOf<WebView?>(null) }

  val hydratedHtml =
    remember(vectorResult.rawHtml, vectorResult.isLandscape) {
      VectorPdfHelper.hydrateHtmlForWebView(vectorResult.rawHtml, vectorResult.isLandscape)
    }

  fun toggleEditMode(enabled: Boolean) {
    isEditMode = enabled
    webViewRef?.evaluateJavascript(
      "if (window.__scanAiSetEditable) window.__scanAiSetEditable(${if (enabled) "true" else "false"});",
      null,
    )
  }

  fun exportAndShareVectorPdf() {
    val wv =
      webViewRef
        ?: run {
          onShowError("Chưa sẵn sàng khung xem trước PDF.")
          return
        }
    isEditMode = false
    VectorPdfHelper.exportWebViewToPdfFile(
      context = context,
      webView = wv,
      isLandscape = vectorResult.isLandscape,
      onSuccess = { file ->
        onShowStatus("Đã xuất PDF Vector sắc nét: ${file.name}")
        DocumentExporter.shareOrOpenFile(context, file, ExportFormat.PDF.mimeType)
      },
      onError = { err -> onShowError(err) },
    )
  }

  fun printDirectly() {
    val wv = webViewRef ?: return
    val act = context.findHostActivity() ?: return
    isEditMode = false
    VectorPdfHelper.printWebViewDirectly(act, wv, vectorResult.isLandscape)
  }

  Card(
    modifier = Modifier.fillMaxWidth(),
    shape = RoundedCornerShape(16.dp),
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
  ) {
    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            "Bản Tái tạo PDF Vector AI",
            fontWeight = FontWeight.Bold,
            style = MaterialTheme.typography.titleMedium,
          )
          Text(
            "${if (vectorResult.isLandscape) "Khổ ngang (1050px)" else "Khổ dọc (794px)"} • Barcode/QR offline • ${vectorResult.modelUsed}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        Row {
          IconButton(onClick = onRetry) {
            Icon(Icons.Default.Refresh, contentDescription = "Tái tạo lại")
          }
          IconButton(onClick = { isFullscreen = true }) {
            Icon(Icons.Default.Fullscreen, contentDescription = "Xem toàn màn hình")
          }
        }
      }

      // Inline Edit Toggle + Guidance
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        FilterChip(
          selected = isEditMode,
          onClick = { toggleEditMode(!isEditMode) },
          leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(17.dp)) },
          label = { Text(if (isEditMode) "Đang bật: Sửa chữ nhanh" else "Sửa chữ nhanh") },
        )
        Text(
          if (isEditMode) "Chạm vào chữ để sửa trực tiếp" else "Chụm 2 ngón để phóng to",
          style = MaterialTheme.typography.labelSmall,
          color = if (isEditMode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }

      // WebView Preview Box — auto-scaled to fit 100% full page width from left to right!
      Surface(
        modifier =
          Modifier.fillMaxWidth()
            .height(if (vectorResult.isLandscape) 310.dp else 430.dp)
            .clip(RoundedCornerShape(12.dp)),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        color = Color(0xFFE5E7EB),
      ) {
        VectorDocumentWebView(
          hydratedHtml = hydratedHtml,
          isEditMode = isEditMode,
          onWebViewReady = { webViewRef = it },
        )
      }

      // Step 4 Action Buttons: wrap_content height (min 52dp), 13sp, zero clipped text
      VectorPdfActionButtonsRow(
        onSaveShare = { exportAndShareVectorPdf() },
        onPrint = { printDirectly() },
      )
    }
  }

  // Fullscreen Preview & Edit Modal
  if (isFullscreen) {
    var fsWebView by remember { mutableStateOf<WebView?>(null) }
    var fsEditMode by remember { mutableStateOf(isEditMode) }

    Dialog(
      onDismissRequest = { isFullscreen = false },
      properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
      Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
      ) {
        Column(modifier = Modifier.fillMaxSize().padding(12.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            FilterChip(
              selected = fsEditMode,
              onClick = {
                fsEditMode = !fsEditMode
                fsWebView?.evaluateJavascript(
                  "if (window.__scanAiSetEditable) window.__scanAiSetEditable(${if (fsEditMode) "true" else "false"});",
                  null,
                )
              },
              leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(17.dp)) },
              label = { Text(if (fsEditMode) "Đang sửa chữ" else "Sửa chữ nhanh") },
            )
            TextButton(onClick = { isFullscreen = false }) { Text("Đóng") }
          }

          Spacer(Modifier.height(8.dp))
          Box(
            modifier = Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(12.dp))
          ) {
            VectorDocumentWebView(
              hydratedHtml = hydratedHtml,
              isEditMode = fsEditMode,
              onWebViewReady = { fsWebView = it },
            )
          }
          Spacer(Modifier.height(10.dp))
          VectorPdfActionButtonsRow(
            onSaveShare = {
              val wv = fsWebView ?: return@VectorPdfActionButtonsRow
              fsEditMode = false
              VectorPdfHelper.exportWebViewToPdfFile(
                context = context,
                webView = wv,
                isLandscape = vectorResult.isLandscape,
                onSuccess = { file ->
                  onShowStatus("Đã xuất PDF Vector sắc nét: ${file.name}")
                  DocumentExporter.shareOrOpenFile(context, file, ExportFormat.PDF.mimeType)
                },
                onError = { err -> onShowError(err) },
              )
            },
            onPrint = {
              val wv = fsWebView ?: return@VectorPdfActionButtonsRow
              val act = context.findHostActivity() ?: return@VectorPdfActionButtonsRow
              fsEditMode = false
              VectorPdfHelper.printWebViewDirectly(act, wv, vectorResult.isLandscape)
            },
          )
        }
      }
    }
  }
}

@Composable
private fun VectorPdfActionButtonsRow(
  onSaveShare: () -> Unit,
  onPrint: () -> Unit,
) {
  Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Button(
      onClick = onSaveShare,
      modifier = Modifier.weight(1.25f).heightIn(min = 52.dp),
      shape = RoundedCornerShape(12.dp),
      contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
    ) {
      Icon(Icons.Default.PictureAsPdf, contentDescription = null, modifier = Modifier.size(18.dp))
      Spacer(Modifier.width(6.dp))
      Text(
        text = "Lưu / Chia sẻ PDF",
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
    OutlinedButton(
      onClick = onPrint,
      modifier = Modifier.weight(1f).heightIn(min = 52.dp),
      shape = RoundedCornerShape(12.dp),
      contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
    ) {
      Icon(Icons.Default.Print, contentDescription = null, modifier = Modifier.size(18.dp))
      Spacer(Modifier.width(6.dp))
      Text(
        text = "In trực tiếp",
        fontSize = 13.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun VectorDocumentWebView(
  hydratedHtml: String,
  isEditMode: Boolean,
  onWebViewReady: (WebView) -> Unit,
) {
  var lastLoadedHtml by remember { mutableStateOf("") }

  AndroidView(
    modifier = Modifier.fillMaxSize(),
    factory = { ctx ->
      WebView(ctx).apply {
        setBackgroundColor(0xFFE5E7EB.toInt())
        setInitialScale(0)
        settings.apply {
          javaScriptEnabled = true
          domStorageEnabled = false
          allowFileAccess = true
          builtInZoomControls = true
          displayZoomControls = false
          useWideViewPort = true
          loadWithOverviewMode = true
          layoutAlgorithm = WebSettings.LayoutAlgorithm.NORMAL
          cacheMode = WebSettings.LOAD_NO_CACHE
        }
        webViewClient =
          object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
              view?.evaluateJavascript("if (window.__scanAiRenderCodes) window.__scanAiRenderCodes();", null)
              if (isEditMode) {
                view?.evaluateJavascript("if (window.__scanAiSetEditable) window.__scanAiSetEditable(true);", null)
              }
            }
          }
        loadDataWithBaseURL("file:///android_asset/", hydratedHtml, "text/html", "UTF-8", null)
        lastLoadedHtml = hydratedHtml
        onWebViewReady(this)
      }
    },
    update = { webView ->
      if (lastLoadedHtml != hydratedHtml) {
        lastLoadedHtml = hydratedHtml
        webView.setInitialScale(0)
        webView.loadDataWithBaseURL("file:///android_asset/", hydratedHtml, "text/html", "UTF-8", null)
      }
      onWebViewReady(webView)
    },
  )
}
