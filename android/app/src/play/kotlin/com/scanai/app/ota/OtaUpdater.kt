package com.scanai.app.ota

import android.content.Context
import android.content.Intent
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.OkHttpClient

/**
 * Google Play flavor no-op stub.
 * App updates on Google Play are delivered exclusively through Google Play Store;
 * no APK download or self-installation code is compiled into the `play` flavor bytecode.
 */
@Suppress("UNUSED_PARAMETER")
class OtaUpdater(
  private val context: Context,
  private val httpClient: OkHttpClient = OkHttpClient(),
) {
  private val _state = MutableStateFlow<OtaUpdateState>(OtaUpdateState.Idle)
  val state: StateFlow<OtaUpdateState> = _state.asStateFlow()

  suspend fun checkForUpdate(
    source: String,
    currentVersion: String,
    githubToken: String = "",
    silentOnError: Boolean = false,
  ): Result<OtaUpdateState> = Result.success(OtaUpdateState.Idle)

  suspend fun downloadApk(
    release: OtaReleaseInfo,
    githubToken: String = "",
  ): Result<File> = Result.failure(UnsupportedOperationException("Updates are managed by Google Play."))

  fun cancelDownload(release: OtaReleaseInfo? = null) {
    _state.value = OtaUpdateState.Idle
  }

  fun createOpenBrowserDownloadIntent(release: OtaReleaseInfo): Intent? = null

  fun canRequestPackageInstalls(): Boolean = false

  fun createUnknownSourcesSettingsIntent(): Intent = Intent()

  fun createInstallApkIntent(apkFile: File): Intent = Intent()
}
