package squareup.mobile

import androidx.compose.ui.window.ComposeUIViewController
import platform.Foundation.NSUserDefaults

fun MainViewController(serverAddress: String) = ComposeUIViewController {
    val preferences = NSUserDefaults.standardUserDefaults
    SquareUpApp(
        serverAddress = serverAddress,
        initialTheme = preferences.stringForKey("theme") ?: "SYSTEM",
        saveTheme = { preferences.setObject(it, "theme") }
    )
}
