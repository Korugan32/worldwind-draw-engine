package com.tcsappdev.worldwinddraw.demomp

import androidx.compose.ui.window.ComposeUIViewController
import platform.UIKit.UIViewController

/** The whole demo as a UIViewController: what the Xcode app in iosApp/ puts on screen (from Swift: `MainViewControllerKt.MainViewController()`). */
@Suppress("FunctionName")
fun MainViewController(): UIViewController = ComposeUIViewController { App() }
