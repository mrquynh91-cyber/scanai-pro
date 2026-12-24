package com.scanai.app.ota

import java.io.File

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
