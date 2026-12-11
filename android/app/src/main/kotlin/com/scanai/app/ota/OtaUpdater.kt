package com.scanai.app.ota

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request

data class OtaReleaseInfo(
  val tagName: String,
  val versionName: String,
  val releaseName: String,
  val releaseNotes: String,
  val apkUrl: String?,
  val apkFileName: String?,
  val apkSizeBytes: Long,
  val publishedAt: String,
  val htmlUrl: String,
)

sealed interface OtaUpdateState {
  data object Idle : OtaUpdateState

  data object Checking : OtaUpdateState

  data class UpToDate(val currentVersion: String, val latestTag: String) : OtaUpdateState

  data class UpdateAvailable(val release: OtaReleaseInfo) : OtaUpdateState

  data class Downloading(
    val release: OtaReleaseInfo,
    val progressPercent: Int,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val statusNote: String = "",
  ) : OtaUpdateState

  data class ReadyToInstall(val release: OtaReleaseInfo, val apkFile: File) : OtaUpdateState

  data class Error(
    val message: String,
    val release: OtaReleaseInfo? = null,
  ) : OtaUpdateState
}

/**
 * Native Android OTA Updater supporting BOTH:
 * 1. GitHub Releases (`owner/repo`, e.g. `mrquynh91-cyber/scanai-pro`)
 * 2. Lịch Việt style custom `ota-manifest.json` URL (`https://.../ota-manifest.json`)
 *
 * Uses resilient HTTP/1.1 streaming + 18s stall timeout + automatic HTTP Range resume (up to 6
 * attempts) so large APK downloads over international GitHub CDN never hang indefinitely at 9%.
 */
class OtaUpdater(
  private val context: Context,
  private val httpClient: OkHttpClient =
    OkHttpClient.Builder()
      .connectTimeout(15, TimeUnit.SECONDS)
      .readTimeout(25, TimeUnit.SECONDS)
      .build(),
) {
  private val downloadClient: OkHttpClient =
    httpClient
      .newBuilder()
      .connectTimeout(15, TimeUnit.SECONDS)
      .readTimeout(18, TimeUnit.SECONDS)
      .writeTimeout(15, TimeUnit.SECONDS)
      // HTTP/1.1 avoids OkHttp HTTP/2 flow-control window stalls on GitHub CDN in Vietnam
      .protocols(listOf(Protocol.HTTP_1_1))
      .retryOnConnectionFailure(true)
      .build()

  private val activeDownloadCall = AtomicReference<Call?>(null)
  private val downloadCancelled = AtomicBoolean(false)
  private val json = Json { ignoreUnknownKeys = true }

  private val _state = MutableStateFlow<OtaUpdateState>(OtaUpdateState.Idle)
  val state: StateFlow<OtaUpdateState> = _state.asStateFlow()

  suspend fun checkForUpdate(
    source: String,
    currentVersion: String,
    githubToken: String = "",
    silentOnError: Boolean = false,
  ): Result<OtaUpdateState> =
    withContext(Dispatchers.IO) {
      val cleanSource = source.trim()
      if (cleanSource.isEmpty()) {
        val err = "Chưa cấu hình nguồn OTA (GitHub repo dạng owner/repo hoặc URL ota-manifest.json)."
        if (!silentOnError) _state.value = OtaUpdateState.Error(err)
        return@withContext Result.failure(IllegalArgumentException(err))
      }

      if (!silentOnError) _state.value = OtaUpdateState.Checking

      val isManifestUrl =
        cleanSource.startsWith("https://", ignoreCase = true) &&
          cleanSource.lowercase().contains(".json")

      runCatching {
        val release =
          if (isManifestUrl) {
            fetchManifestJson(cleanSource)
          } else {
            fetchGitHubLatestRelease(cleanSource, githubToken)
          }

        val nextState =
          if (SemVerComparator.isNewerVersion(release.versionName, currentVersion)) {
            OtaUpdateState.UpdateAvailable(release)
          } else {
            OtaUpdateState.UpToDate(
              currentVersion = currentVersion,
              latestTag = release.tagName,
            )
          }
        if (!silentOnError || nextState is OtaUpdateState.UpdateAvailable) {
          _state.value = nextState
        }
        nextState
      }.onFailure { err ->
        if (!silentOnError) {
          _state.value = OtaUpdateState.Error(err.localizedMessage ?: "Không thể kiểm tra cập nhật OTA.")
        }
      }
    }

  private fun fetchManifestJson(manifestUrl: String): OtaReleaseInfo {
    val req =
      Request.Builder()
        .url(manifestUrl)
        .header("Accept", "application/json")
        .header("Cache-Control", "no-cache")
        .header("User-Agent", "ScanAIPro-Android-OTA")
        .build()
    httpClient.newCall(req).execute().use { resp ->
      val body = resp.body?.string().orEmpty()
      if (!resp.isSuccessful) {
        throw IllegalStateException("Không tải được manifest OTA (HTTP ${resp.code}).")
      }
      return parseCustomManifestJson(body, manifestUrl)
    }
  }

  private fun fetchGitHubLatestRelease(repoInput: String, githubToken: String): OtaReleaseInfo {
    val cleanRepo = repoInput.removePrefix("https://github.com/").trim('/')
    if (!cleanRepo.contains('/') || cleanRepo.split('/').size != 2) {
      throw IllegalArgumentException(
        "Nhập đúng định dạng GitHub Repo (owner/repo, vd: mrquynh91-cyber/scanai-pro) hoặc link HTTPS ota-manifest.json."
      )
    }

    val url = "https://api.github.com/repos/$cleanRepo/releases/latest"
    val reqBuilder =
      Request.Builder()
        .url(url)
        .header("Accept", "application/vnd.github+json")
        .header("User-Agent", "ScanAIPro-Android-OTA")
    if (githubToken.isNotBlank()) {
      reqBuilder.header("Authorization", "Bearer ${githubToken.trim()}")
    }

    httpClient.newCall(reqBuilder.build()).execute().use { resp ->
      val body = resp.body?.string().orEmpty()
      if (resp.code == 404) {
        throw IllegalStateException(
          "Chưa có bản Release nào tại '$cleanRepo' (404). Hãy tạo GitHub Release kèm file .apk trước."
        )
      }
      if (!resp.isSuccessful) {
        throw IllegalStateException("Lỗi kết nối GitHub API (HTTP ${resp.code}).")
      }
      return parseGitHubReleaseJson(body)
    }
  }

  fun cancelDownload(release: OtaReleaseInfo? = null) {
    downloadCancelled.set(true)
    runCatching { activeDownloadCall.getAndSet(null)?.cancel() }
    val rel = release ?: (_state.value as? OtaUpdateState.Downloading)?.release
    _state.value = if (rel != null) OtaUpdateState.UpdateAvailable(rel) else OtaUpdateState.Idle
  }

  suspend fun downloadApk(
    release: OtaReleaseInfo,
    githubToken: String = "",
  ): Result<File> =
    withContext(Dispatchers.IO) {
      val apkUrl =
        release.apkUrl
          ?: return@withContext Result.failure(
            IllegalStateException("Bản phát hành ${release.tagName} chưa đính kèm file .apk.")
          )
      if (!apkUrl.startsWith("https://", ignoreCase = true)) {
        return@withContext Result.failure(
          IllegalStateException("Bảo mật OTA: Chỉ chấp nhận tải file APK qua HTTPS.")
        )
      }

      downloadCancelled.set(false)
      _state.value =
        OtaUpdateState.Downloading(
          release = release,
          progressPercent = 0,
          downloadedBytes = 0L,
          totalBytes = release.apkSizeBytes,
          statusNote = "Đang kết nối máy chủ tải bản cập nhật...",
        )

      try {
        val updatesDir =
          File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "updates").apply {
            mkdirs()
          }

        val safeName =
          (release.apkFileName ?: "ScanAIPro-v${release.versionName}.apk")
            .replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val targetFile = File(updatesDir, safeName)
        val partFile = File(updatesDir, "$safeName.part")

        // Reuse already-complete APK if cached for this exact version & size!
        if (targetFile.exists() && release.apkSizeBytes > 0 && targetFile.length() == release.apkSizeBytes) {
          _state.value = OtaUpdateState.ReadyToInstall(release = release, apkFile = targetFile)
          return@withContext Result.success(targetFile)
        }

        // Clean unrelated older APKs / stale part files
        updatesDir.listFiles()?.forEach { old ->
          if (old != partFile && (old.name.endsWith(".apk") || old.name.endsWith(".part"))) {
            old.delete()
          }
        }

        var downloaded = if (partFile.exists()) partFile.length() else 0L
        var totalBytes = release.apkSizeBytes
        if (totalBytes > 0 && downloaded > totalBytes) {
          partFile.delete()
          downloaded = 0L
        }

        val maxAttempts = 6
        var attempt = 0
        var lastError: Throwable? = null

        while (attempt < maxAttempts) {
          if (downloadCancelled.get()) throw CancellationException("Đã hủy tải cập nhật")
          attempt++

          try {
            val reqBuilder =
              Request.Builder()
                .url(apkUrl)
                .header("User-Agent", "ScanAIPro-Android-OTA")
                .header("Connection", "close")
            if (githubToken.isNotBlank() && apkUrl.contains("github.com", ignoreCase = true)) {
              reqBuilder.header("Authorization", "Bearer ${githubToken.trim()}")
              reqBuilder.header("Accept", "application/octet-stream")
            }
            if (downloaded > 0L) {
              reqBuilder.header("Range", "bytes=$downloaded-")
            }

            val call = downloadClient.newCall(reqBuilder.build())
            activeDownloadCall.set(call)

            call.execute().use { resp ->
              if (resp.code == 416) {
                // Range not satisfiable -> restart cleanly from 0
                partFile.delete()
                downloaded = 0L
                throw IOException("Khởi động lại luồng tải từ đầu...")
              }
              if (!resp.isSuccessful) {
                throw IllegalStateException("Tải file APK thất bại (HTTP ${resp.code}).")
              }
              val body = resp.body ?: throw IllegalStateException("Phản hồi tải APK trống.")
              val isPartial = resp.code == 206
              if (!isPartial && downloaded > 0L) {
                // Server ignored Range and returned full file from byte 0
                downloaded = 0L
              }

              val contentLen = body.contentLength()
              if (contentLen > 0L) {
                totalBytes = if (isPartial) downloaded + contentLen else contentLen
              }

              val buffer = ByteArray(64 * 1024)
              var lastEmitMs = System.currentTimeMillis()
              var lastSpeedBytes = downloaded
              var speedNote = if (attempt > 1) "Đã nối lại kết nối (lần $attempt)..." else ""

              body.byteStream().use { input ->
                FileOutputStream(partFile, isPartial && downloaded > 0L).use { output ->
                  while (true) {
                    if (downloadCancelled.get()) throw CancellationException("Đã hủy tải cập nhật")
                    val read = input.read(buffer)
                    if (read == -1) break
                    output.write(buffer, 0, read)
                    downloaded += read

                    val now = System.currentTimeMillis()
                    val dtMs = now - lastEmitMs
                    if (dtMs >= 320L || (totalBytes > 0 && downloaded >= totalBytes)) {
                      val bytesDelta = (downloaded - lastSpeedBytes).coerceAtLeast(0L)
                      if (dtMs > 0L) {
                        val kbps = (bytesDelta * 1000.0 / dtMs) / 1024.0
                        speedNote =
                          if (kbps >= 1024.0) String.format(java.util.Locale.US, "%.1f MB/s", kbps / 1024.0)
                          else String.format(java.util.Locale.US, "%.0f KB/s", kbps)
                      }
                      lastEmitMs = now
                      lastSpeedBytes = downloaded
                      val percent =
                        if (totalBytes > 0) ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100)
                        else 0
                      _state.value =
                        OtaUpdateState.Downloading(
                          release = release,
                          progressPercent = percent,
                          downloadedBytes = downloaded,
                          totalBytes = totalBytes,
                          statusNote = speedNote,
                        )
                    }
                  }
                }
              }
            }

            activeDownloadCall.set(null)
            if (totalBytes <= 0L || downloaded >= totalBytes) {
              break // Download completed cleanly!
            }
            // Stream closed early before reaching totalBytes -> automatically resume via HTTP Range!
            lastError = IOException("Kết nối bị ngắt sớm ở ${downloaded / 1024} KB")
          } catch (ce: CancellationException) {
            throw ce
          } catch (e: Exception) {
            activeDownloadCall.set(null)
            if (downloadCancelled.get()) throw CancellationException("Đã hủy tải cập nhật")
            lastError = e
            if (attempt < maxAttempts) {
              val pct = if (totalBytes > 0) ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100) else 0
              _state.value =
                OtaUpdateState.Downloading(
                  release = release,
                  progressPercent = pct,
                  downloadedBytes = downloaded,
                  totalBytes = totalBytes,
                  statusNote = "Mạng chậm • Tự động nối tiếp từ $pct% (lần ${attempt + 1}/$maxAttempts)...",
                )
              delay(900L * attempt)
            }
          }
        }

        if (totalBytes > 0L && downloaded < totalBytes) {
          throw (lastError ?: IOException("Tải chưa đủ dung lượng APK ($downloaded / $totalBytes bytes)."))
        }

        if (targetFile.exists()) targetFile.delete()
        if (!partFile.renameTo(targetFile)) {
          partFile.copyTo(targetFile, overwrite = true)
          partFile.delete()
        }

        _state.value = OtaUpdateState.ReadyToInstall(release = release, apkFile = targetFile)
        Result.success(targetFile)
      } catch (ce: CancellationException) {
        activeDownloadCall.set(null)
        _state.value = OtaUpdateState.UpdateAvailable(release)
        Result.failure(ce)
      } catch (err: Throwable) {
        activeDownloadCall.set(null)
        val msg =
          "Mạng tải từ GitHub bị gián đoạn (${err.localizedMessage ?: "Timeout"}). Hãy bấm 'Tải qua trình duyệt' để tải nhanh bằng Chrome."
        _state.value = OtaUpdateState.Error(message = msg, release = release)
        Result.failure(err)
      }
    }

  fun createOpenBrowserDownloadIntent(release: OtaReleaseInfo): Intent? {
    val targetUrl = release.apkUrl?.takeIf { it.startsWith("https://", ignoreCase = true) }
      ?: release.htmlUrl.takeIf { it.startsWith("https://", ignoreCase = true) }
      ?: return null
    return Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl)).apply {
      addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
  }

  fun canRequestPackageInstalls(): Boolean = context.packageManager.canRequestPackageInstalls()

  fun createUnknownSourcesSettingsIntent(): Intent =
    Intent(
      Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
      Uri.parse("package:${context.packageName}"),
    ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }

  fun createInstallApkIntent(apkFile: File): Intent {
    val contentUri =
      FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
    return Intent(Intent.ACTION_VIEW).apply {
      setDataAndType(contentUri, "application/vnd.android.package-archive")
      addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
  }

  internal fun parseGitHubReleaseJson(rawJson: String): OtaReleaseInfo {
    val obj = json.parseToJsonElement(rawJson).jsonObject
    val tagName = obj["tag_name"]?.jsonPrimitive?.contentOrNull.orEmpty()
    val releaseName = obj["name"]?.jsonPrimitive?.contentOrNull?.ifBlank { tagName } ?: tagName
    val notes = obj["body"]?.jsonPrimitive?.contentOrNull.orEmpty()
    val publishedAt = obj["published_at"]?.jsonPrimitive?.contentOrNull.orEmpty()
    val htmlUrl = obj["html_url"]?.jsonPrimitive?.contentOrNull.orEmpty()

    val apkAsset =
      obj["assets"]?.jsonArray
        ?.map { it.jsonObject }
        ?.firstOrNull { asset ->
          asset["name"]?.jsonPrimitive?.contentOrNull?.endsWith(".apk", ignoreCase = true) == true
        }

    return OtaReleaseInfo(
      tagName = tagName,
      versionName = SemVerComparator.normalize(tagName),
      releaseName = releaseName,
      releaseNotes = notes.ifBlank { "Cải thiện độ ổn định, tốc độ quét và trải nghiệm người dùng." },
      apkUrl = apkAsset?.get("browser_download_url")?.jsonPrimitive?.contentOrNull,
      apkFileName = apkAsset?.get("name")?.jsonPrimitive?.contentOrNull,
      apkSizeBytes = apkAsset?.get("size")?.jsonPrimitive?.longOrNull ?: 0L,
      publishedAt = publishedAt,
      htmlUrl = htmlUrl,
    )
  }

  internal fun parseCustomManifestJson(rawJson: String, sourceUrl: String): OtaReleaseInfo {
    val obj = json.parseToJsonElement(rawJson).jsonObject
    val rawVer = obj["version"]?.jsonPrimitive?.contentOrNull.orEmpty()
    val normVer = SemVerComparator.normalize(rawVer)
    val tag = if (rawVer.startsWith("v", ignoreCase = true)) rawVer else "v$normVer"
    val apkUrl = obj["apkUrl"]?.jsonPrimitive?.contentOrNull
    val notes =
      obj["notes"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank {
        "Cập nhật bản mới ScanAI Pro $tag."
      }
    val sizeKb = obj["sizeKB"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull() ?: 0.0
    val fileName = apkUrl?.substringAfterLast('/')?.substringBefore('?')

    return OtaReleaseInfo(
      tagName = tag,
      versionName = normVer,
      releaseName = "ScanAI Pro $tag",
      releaseNotes = notes,
      apkUrl = apkUrl,
      apkFileName = fileName,
      apkSizeBytes = (sizeKb * 1024).toLong(),
      publishedAt = obj["updatedAt"]?.jsonPrimitive?.contentOrNull.orEmpty(),
      htmlUrl = sourceUrl,
    )
  }
}
