package com.scanai.app

import androidx.compose.runtime.Composable
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import com.scanai.app.ui.main.MainScreen

@Composable
fun MainNavigation(
  sharedLinkText: String? = null,
  onSharedLinkConsumed: () -> Unit = {},
) {
  val backStack = rememberNavBackStack(Main)

  NavDisplay(
    backStack = backStack,
    onBack = { backStack.removeLastOrNull() },
    entryProvider =
      entryProvider {
        entry<Main> {
          MainScreen(
            sharedLinkText = sharedLinkText,
            onSharedLinkConsumed = onSharedLinkConsumed,
          )
        }
      },
  )
}
