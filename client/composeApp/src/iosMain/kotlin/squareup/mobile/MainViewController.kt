package squareup.mobile

import androidx.compose.ui.window.ComposeUIViewController
import platform.Foundation.NSUserDefaults

fun MainViewController(
    serverAddress: String,
    readSavedSession: (String) -> String?,
    writeSavedSession: (String, String?) -> Unit,
) = ComposeUIViewController {
    val preferences = NSUserDefaults.standardUserDefaults
    SquareUpApp(
        serverAddress = serverAddress,
        initialTheme = preferences.stringForKey("theme") ?: "SYSTEM",
        saveTheme = { preferences.setObject(it, "theme") },
        readSavedSession = readSavedSession,
        writeSavedSession = writeSavedSession
    )
}
