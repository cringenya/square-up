package squareup.mobile

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal actual fun rememberOpenDocument(receive: (LocalDocument) -> Unit, error: (String) -> Unit): () -> Unit {
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            try {
                val document = withContext(Dispatchers.IO) {
                    val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                        if (it.moveToFirst()) it.getString(0) else null
                    } ?: "Документ"
                    val bytes = requireNotNull(resolver.openInputStream(uri)).use { input ->
                        val buffer = ByteArray(MAX_FILE_SIZE + 1)
                        var size = 0
                        while (size < buffer.size) {
                            val count = input.read(buffer, size, buffer.size - size)
                            if (count < 0) break
                            size += count
                        }
                        require(size in 1..MAX_FILE_SIZE)
                        buffer.copyOf(size)
                    }
                    LocalDocument(name, resolver.getType(uri) ?: "application/octet-stream", bytes)
                }
                receive(document)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error(PICK_ERROR)
            }
        }
    }
    return { open.launch(arrayOf("*/*")) }
}

@Composable
internal actual fun rememberSaveDocument(result: (String?) -> Unit): (LocalDocument) -> Unit {
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    var file by remember { mutableStateOf<LocalDocument?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val selected = file
        file = null
        if (uri != null && selected != null) scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    requireNotNull(resolver.openOutputStream(uri)).use { it.write(selected.bytes) }
                }
                result(null)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                result(SAVE_ERROR)
            }
        }
    }
    return { document ->
        if (file == null) {
            file = document
            save.launch(document.name)
        }
    }
}
