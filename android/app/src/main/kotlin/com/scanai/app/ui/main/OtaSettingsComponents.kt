package com.scanai.app.ui.main

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.scanai.app.BuildConfig
import com.scanai.app.export.PdfToolkit
import com.scanai.app.ota.OtaReleaseInfo
import com.scanai.app.ota.OtaUpdateState
import java.io.File

@Composable
fun OtaSettingsSection(
  currentSource: String,
  currentToken: String,
  autoCheck: Boolean,
  otaState: OtaUpdateState,
  onSaveOtaConfig: (source: String, token: String, autoCheck: Boolean) -> Unit,
  onCheckNow: (source: String, token: String) -> Unit,
  onDownloadRelease: (OtaReleaseInfo) -> Unit,
  onCancelDownload: (OtaReleaseInfo) -> Unit = {},
  onOpenInBrowser: (OtaReleaseInfo) -> Unit = {},
  onInstallApk: (File) -> Unit,
) {
  var sourceInput by remember(currentSource) { mutableStateOf(currentSource) }
  var tokenInput by remember(currentToken) { mutableStateOf(currentToken) }
  var autoCheckInput by remember(autoCheck) { mutableStateOf(autoCheck) }
  var showOtaAdvanced by remember { mutableStateOf(false) }

  val tealPrimary = Color(0xFF0E6E6E)
  val tealBg = Color(0xFFE6F4F4)

  Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Box(
        modifier = Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(tealBg),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          Icons.Default.SystemUpdate,
          contentDescription = null,
          tint = tealPrimary,
          modifier = Modifier.size(20.dp),
        )
      }
      Spacer(Modifier.width(10.dp))
      Column(modifier = Modifier.weight(1f)) {
        Text(
          "Cập nhật ứng dụng (OTA)",
          style = MaterialTheme.typography.titleSmall,
          fontWeight = FontWeight.Bold,
          color = Color(0xFF0F172A),
        )
        Text(
          "Phiên bản hiện tại: v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})",
          style = MaterialTheme.typography.labelSmall,
          color = Color(0xFF64748B),
        )
      }
    }

    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Text(
        "Tự kiểm tra bản mới khi mở app",
        style = MaterialTheme.typography.bodySmall,
        color = Color(0xFF334155),
      )
      Switch(
        checked = autoCheckInput,
        onCheckedChange = { checked ->
          autoCheckInput = checked
          onSaveOtaConfig(sourceInput, tokenInput, checked)
        },
      )
    }

    // Live OTA Status Box
    when (otaState) {
      OtaUpdateState.Idle -> Unit
      OtaUpdateState.Checking -> {
        Row(verticalAlignment = Alignment.CenterVertically) {
          CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = tealPrimary)
          Spacer(Modifier.width(8.dp))
          Text("Đang kiểm tra bản cập nhật mới...", style = MaterialTheme.typography.bodySmall)
        }
      }
      is OtaUpdateState.UpToDate -> {
        Surface(
          color = Color(0xFFECFDF5),
          shape = RoundedCornerShape(10.dp),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Text(
            "✅ Bạn đang dùng phiên bản mới nhất (v${otaState.currentVersion}).",
            color = Color(0xFF15803D),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(10.dp),
          )
        }
      }
      is OtaUpdateState.UpdateAvailable -> {
        Surface(
          color = Color(0xFFEFF6FF),
          shape = RoundedCornerShape(12.dp),
          border = BorderStroke(1.dp, Color(0xFF93C5FD)),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
              "🎉 Có bản mới: ${otaState.release.releaseName}",
              fontWeight = FontWeight.Bold,
              color = Color(0xFF1D4ED8),
              style = MaterialTheme.typography.bodyMedium,
            )
            Text(
              otaState.release.releaseNotes.take(260),
              style = MaterialTheme.typography.bodySmall,
              color = Color(0xFF334155),
            )
            Button(
              onClick = { onDownloadRelease(otaState.release) },
              modifier = Modifier.fillMaxWidth(),
              shape = RoundedCornerShape(10.dp),
              colors = ButtonDefaults.buttonColors(containerColor = tealPrimary),
            ) {
              Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text("Tải & Cài đặt ngay")
            }
            OutlinedButton(
              onClick = { onOpenInBrowser(otaState.release) },
              modifier = Modifier.fillMaxWidth(),
              shape = RoundedCornerShape(10.dp),
            ) {
              Text("Tải trực tiếp qua Chrome", color = tealPrimary, style = MaterialTheme.typography.labelMedium)
            }
          }
        }
      }
      is OtaUpdateState.Downloading -> {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Text(
            "Đang tải ${otaState.release.tagName}: ${otaState.progressPercent}% (${PdfToolkit.formatSize(otaState.downloadedBytes)} / ${PdfToolkit.formatSize(otaState.totalBytes)})",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = tealPrimary,
          )
          if (otaState.statusNote.isNotBlank()) {
            Text(
              otaState.statusNote,
              style = MaterialTheme.typography.labelSmall,
              color = Color(0xFF475569),
            )
          }
          LinearProgressIndicator(
            progress = { otaState.progressPercent / 100f },
            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
            color = tealPrimary,
          )
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
              onClick = { onOpenInBrowser(otaState.release) },
              modifier = Modifier.weight(1f),
              shape = RoundedCornerShape(10.dp),
            ) {
              Text("Tải qua Chrome", style = MaterialTheme.typography.labelSmall, maxLines = 1)
            }
            OutlinedButton(
              onClick = { onCancelDownload(otaState.release) },
              shape = RoundedCornerShape(10.dp),
            ) {
              Text("Hủy", color = Color(0xFFDC2626), style = MaterialTheme.typography.labelSmall)
            }
          }
        }
      }
      is OtaUpdateState.ReadyToInstall -> {
        Button(
          onClick = { onInstallApk(otaState.apkFile) },
          modifier = Modifier.fillMaxWidth(),
          shape = RoundedCornerShape(10.dp),
          colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF15803D)),
        ) {
          Text("Cài đặt bản mới (${otaState.release.tagName})")
        }
      }
      is OtaUpdateState.Error -> {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Text(
            "⚠️ ${otaState.message}",
            style = MaterialTheme.typography.labelSmall,
            color = Color(0xFFDC2626),
          )
          otaState.release?.let { rel ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              Button(
                onClick = { onDownloadRelease(rel) },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(containerColor = tealPrimary),
              ) {
                Text("Thử lại", style = MaterialTheme.typography.labelSmall)
              }
              OutlinedButton(
                onClick = { onOpenInBrowser(rel) },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(10.dp),
              ) {
                Text("Tải qua Chrome", style = MaterialTheme.typography.labelSmall, maxLines = 1)
              }
            }
          }
        }
      }
    }

    TextButton(
      onClick = { showOtaAdvanced = !showOtaAdvanced },
      contentPadding = PaddingValues(0.dp),
    ) {
      Text(
        if (showOtaAdvanced) "Ẩn cấu hình nguồn OTA ▲" else "Cấu hình GitHub Repo / Manifest OTA ▼",
        color = tealPrimary,
        fontWeight = FontWeight.Medium,
      )
    }

    AnimatedVisibility(visible = showOtaAdvanced) {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
          value = sourceInput,
          onValueChange = { sourceInput = it },
          label = { Text("GitHub Repo (owner/repo) hoặc link ota-manifest.json") },
          placeholder = { Text("mrquynh91-cyber/scanai-pro") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
          value = tokenInput,
          onValueChange = { tokenInput = it },
          label = { Text("GitHub Token (chỉ cần nếu repo Private)") },
          visualTransformation = PasswordVisualTransformation(),
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        OutlinedButton(
          onClick = { onSaveOtaConfig(sourceInput, tokenInput, autoCheckInput) },
          modifier = Modifier.fillMaxWidth(),
          shape = RoundedCornerShape(10.dp),
        ) {
          Text("Lưu nguồn OTA")
        }
      }
    }

    OutlinedButton(
      onClick = {
        onSaveOtaConfig(sourceInput, tokenInput, autoCheckInput)
        onCheckNow(sourceInput, tokenInput)
      },
      enabled = otaState !is OtaUpdateState.Checking && otaState !is OtaUpdateState.Downloading,
      modifier = Modifier.fillMaxWidth().height(46.dp),
      shape = RoundedCornerShape(23.dp),
    ) {
      Icon(Icons.Default.SystemUpdate, contentDescription = null, modifier = Modifier.size(18.dp), tint = tealPrimary)
      Spacer(Modifier.width(6.dp))
      Text("Kiểm tra cập nhật OTA ngay", color = tealPrimary, fontWeight = FontWeight.SemiBold)
    }
  }
}

@Composable
fun OtaStartupUpdateDialog(
  otaState: OtaUpdateState,
  onDismiss: () -> Unit,
  onDownload: (OtaReleaseInfo) -> Unit,
  onCancelDownload: (OtaReleaseInfo) -> Unit = {},
  onOpenInBrowser: (OtaReleaseInfo) -> Unit = {},
  onInstall: (File) -> Unit,
) {
  when (otaState) {
    is OtaUpdateState.UpdateAvailable -> {
      AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Có bản cập nhật mới (${otaState.release.tagName})") },
        text = {
          Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
              "Phiên bản hiện tại: v${BuildConfig.VERSION_NAME} → Mới: v${otaState.release.versionName}",
              fontWeight = FontWeight.SemiBold,
              style = MaterialTheme.typography.bodySmall,
            )
            Text(otaState.release.releaseNotes, style = MaterialTheme.typography.bodySmall)
          }
        },
        confirmButton = {
          Button(onClick = { onDownload(otaState.release) }) { Text("Cập nhật ngay") }
        },
        dismissButton = {
          Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = { onOpenInBrowser(otaState.release) }) { Text("Tải Chrome") }
            TextButton(onClick = onDismiss) { Text("Để sau") }
          }
        },
      )
    }
    is OtaUpdateState.Downloading -> {
      AlertDialog(
        onDismissRequest = {},
        title = { Text("Đang tải bản cập nhật ${otaState.release.tagName}...") },
        text = {
          Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            LinearProgressIndicator(
              progress = { otaState.progressPercent / 100f },
              modifier = Modifier.fillMaxWidth(),
            )
            Text(
              "${otaState.progressPercent}% (${PdfToolkit.formatSize(otaState.downloadedBytes)} / ${PdfToolkit.formatSize(otaState.totalBytes)})",
              style = MaterialTheme.typography.bodySmall,
            )
            if (otaState.statusNote.isNotBlank()) {
              Text(
                otaState.statusNote,
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFF475569),
              )
            }
          }
        },
        confirmButton = {
          TextButton(onClick = { onOpenInBrowser(otaState.release) }) {
            Text("Tải qua Chrome")
          }
        },
        dismissButton = {
          TextButton(onClick = { onCancelDownload(otaState.release) }) {
            Text("Hủy", color = Color(0xFFDC2626))
          }
        },
      )
    }
    is OtaUpdateState.ReadyToInstall -> {
      AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Đã tải xong bản ${otaState.release.tagName}") },
        text = { Text("Bấm Cài đặt để nâng cấp ScanAI Pro ngay (không mất dữ liệu).") },
        confirmButton = {
          Button(onClick = { onInstall(otaState.apkFile) }) { Text("Cài đặt ngay") }
        },
        dismissButton = {
          TextButton(onClick = onDismiss) { Text("Đóng") }
        },
      )
    }
    is OtaUpdateState.Error -> {
      AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Không tải được bản cập nhật") },
        text = { Text(otaState.message, style = MaterialTheme.typography.bodySmall) },
        confirmButton = {
          val rel = otaState.release
          if (rel != null) {
            Button(onClick = { onOpenInBrowser(rel) }) { Text("Tải qua Chrome") }
          } else {
            TextButton(onClick = onDismiss) { Text("Đóng") }
          }
        },
        dismissButton = {
          Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            otaState.release?.let { rel ->
              TextButton(onClick = { onDownload(rel) }) { Text("Thử lại") }
            }
            TextButton(onClick = onDismiss) { Text("Đóng") }
          }
        },
      )
    }
    else -> Unit
  }
}
