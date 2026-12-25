package squareup.mobile

import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts

class MainActivity : ComponentActivity() {
    private val localPermission = "android.permission.ACCESS_LOCAL_NETWORK"
    private var pendingConnection: ((Boolean) -> Unit)? = null
    private val requestLocalAccess = registerForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        val complete = pendingConnection
        pendingConnection = null
        complete?.invoke(allowed)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        val preferences = getSharedPreferences("squareup", MODE_PRIVATE)
        val sessions = SessionStorage(this)
        setContent {
            SquareUpApp(
                serverAddress = BuildConfig.SQUARE_UP_API_URL,
                initialTheme = preferences.getString("theme", "SYSTEM")!!,
                saveTheme = { preferences.edit().putString("theme", it).apply() },
                backHandler = { enabled, onBack -> BackHandler(enabled, onBack) },
                authorizeConnection = ::authorizeConnection,
                readSavedSession = sessions::read,
                writeSavedSession = sessions::write
            )
        }
    }
    private fun authorizeConnection(address: String, complete: (Boolean) -> Unit) {
        val host = Uri.parse(address.trim()).host.orEmpty().trim('[', ']').lowercase()
        val numbers = host.split('.').mapNotNull(String::toIntOrNull)
        val local = '.' !in host || host.endsWith(".local") || host.startsWith("fd") && ':' in host ||
            numbers.size == 4 && (
                numbers[0] in listOf(10, 127) ||
                numbers[0] == 192 && numbers[1] == 168 ||
                numbers[0] == 172 && numbers[1] in 16..31 ||
                numbers[0] == 169 && numbers[1] == 254
            )
        if (Build.VERSION.SDK_INT < 37 || !local || checkSelfPermission(localPermission) == PackageManager.PERMISSION_GRANTED) {
            complete(true)
        } else if (pendingConnection == null) {
            pendingConnection = complete
            requestLocalAccess.launch(localPermission)
        }
    }

}
