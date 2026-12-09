package com.scanai.app.ota

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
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
import okhttp3.OkHttpClient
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
  ) : OtaUpdateState

  data class ReadyToInstall(val release: OtaReleaseInfo, val apkFile: File) : OtaUpdateState

  data class Error(val message: String) : OtaUpdateState
}

/**
 * Native Android OTA Updater supporting BOTH:
 * 1. GitHub Releases (`owner/repo`, e.g. `mrquynh91-cyber/scanai-pro`)
 * 2. Lịch Việt style custom `ota-manifest.json` URL (`https://.../ota-manifest.json`)
 */
class OtaUpdater(
  private val context: Context,
  private val httpClient: OkHttpClient =
    OkHttpClient.Builder()
      .connectTimeout(20, TimeUnit.SECONDS)
      .readTimeout(120, TimeUnit.SECONDS)
      .build(),
) {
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

      _state.value =
        OtaUpdateState.Downloading(
          release = release,
          progressPercent = 0,
          downloadedBytes = 0L,
          totalBytes = release.apkSizeBytes,
        )

      runCatching {
        val reqBuilder =
          Request.Builder().url(apkUrl).header("User-Agent", "ScanAIPro-Android-OTA")
        if (githubToken.isNotBlank() && apkUrl.contains("github.com", ignoreCase = true)) {
          reqBuilder.header("Authorization", "Bearer ${githubToken.trim()}")
          reqBuilder.header("Accept", "application/octet-stream")
        }

        val updatesDir =
          File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "updates").apply {
            mkdirs()
          }

        // Remove older cached APKs to free device storage
        updatesDir.listFiles()?.forEach { old -> if (old.name.endsWith(".apk")) old.delete() }

        val safeName =
          (release.apkFileName ?: "ScanAIPro-v${release.versionName}.apk")
            .replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val targetFile = File(updatesDir, safeName)

        httpClient.newCall(reqBuilder.build()).execute().use { resp ->
          if (!resp.isSuccessful) {
            throw IllegalStateException("Tải file APK thất bại (HTTP ${resp.code}).")
          }
          val body = resp.body ?: throw IllegalStateException("Phản hồi tải APK trống.")
          val totalBytes = body.contentLength().takeIf { it > 0 } ?: release.apkSizeBytes

          body.byteStream().use { input ->
            FileOutputStream(targetFile).use { output ->
              val buffer = ByteArray(16 * 1024)
              var downloaded = 0L
              var lastPercent = -1
              while (true) {
                val read = input.read(buffer)
                if (read == -1) break
                output.write(buffer, 0, read)
                downloaded += read
                val percent =
                  if (totalBytes > 0) ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100)
                  else 0
                if (percent != lastPercent) {
                  lastPercent = percent
                  _state.value =
                    OtaUpdateState.Downloading(
                      release = release,
                      progressPercent = percent,
                      downloadedBytes = downloaded,
                      totalBytes = totalBytes,
                    )
                }
              }
            }
          }
        }

        _state.value = OtaUpdateState.ReadyToInstall(release = release, apkFile = targetFile)
        targetFile
      }.onFailure { err ->
        _state.value = OtaUpdateState.Error(err.localizedMessage ?: "Lỗi tải bản cập nhật APK.")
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
