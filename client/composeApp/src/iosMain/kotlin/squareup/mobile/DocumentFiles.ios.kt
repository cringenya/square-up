package squareup.mobile

import androidx.compose.runtime.*
import androidx.compose.ui.uikit.LocalUIViewController
import kotlinx.cinterop.*
import platform.Foundation.*
import platform.UIKit.*
import platform.UniformTypeIdentifiers.UTType
import platform.darwin.NSObject
import platform.posix.memcpy
import kotlin.uuid.Uuid

private class PickerDelegate(
    val selected: (List<*>) -> Unit,
    val cancelled: () -> Unit
) : NSObject(), UIDocumentPickerDelegateProtocol {
    override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) =
        selected(didPickDocumentsAtURLs)

    override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) = cancelled()
}

@OptIn(ExperimentalForeignApi::class)
@Composable
internal actual fun rememberOpenDocument(receive: (LocalDocument) -> Unit, error: (String) -> Unit): () -> Unit {
    val controller = LocalUIViewController.current
    val onReceive by rememberUpdatedState(receive)
    val onError by rememberUpdatedState(error)
    val delegate = remember {
        PickerDelegate({ urls ->
            val url = urls.firstOrNull() as? NSURL
            val name = url?.lastPathComponent
            val handle = url?.let { NSFileHandle.fileHandleForReadingFromURL(it, null) }
            val data = handle?.readDataOfLength((MAX_FILE_SIZE + 1).toULong())
            handle?.closeFile()
            if (data == null || name == null || data.length.toLong() !in 1..MAX_FILE_SIZE.toLong()) {
                onError(PICK_ERROR)
            } else {
                val mediaType = url.pathExtension?.let { UTType.typeWithFilenameExtension(it)?.preferredMIMEType }
                val bytes = ByteArray(data.length.toInt()).apply {
                    usePinned { memcpy(it.addressOf(0), data.bytes, data.length) }
                }
                onReceive(LocalDocument(name, mediaType ?: "application/octet-stream", bytes))
            }
        }, {})
    }
    return {
        val type = UTType.typeWithIdentifier("public.data")
        if (type != null) {
            val picker = UIDocumentPickerViewController(forOpeningContentTypes = listOf(type), asCopy = true)
            picker.delegate = delegate
            controller.presentViewController(picker, animated = true, completion = null)
        } else onError(PICK_ERROR)
    }
}

@OptIn(ExperimentalForeignApi::class)
@Composable
internal actual fun rememberSaveDocument(result: (String?) -> Unit): (LocalDocument) -> Unit {
    val controller = LocalUIViewController.current
    val onResult by rememberUpdatedState(result)
    val manager = NSFileManager.defaultManager
    var folder by remember { mutableStateOf<NSURL?>(null) }
    val delegate = remember {
        val cleanup = {
            folder?.let { manager.removeItemAtURL(it, null) }
            folder = null
        }
        PickerDelegate({ cleanup(); onResult(null) }, { cleanup() })
    }
    return { document ->
        if (folder == null) {
            val dir = NSURL.fileURLWithPath(NSTemporaryDirectory() + Uuid.random().toString(), isDirectory = true)
            val url = dir.URLByAppendingPathComponent(document.name)
            val data = document.bytes.usePinned { NSData.create(bytes = it.addressOf(0), length = document.bytes.size.toULong()) }
            if (url != null && manager.createDirectoryAtURL(dir, true, null, null) && data.writeToURL(url, atomically = true)) {
                folder = dir
                val picker = UIDocumentPickerViewController(forExportingURLs = listOf(url), asCopy = true)
                picker.delegate = delegate
                controller.presentViewController(picker, animated = true, completion = null)
            } else {
                manager.removeItemAtURL(dir, null)
                onResult(SAVE_ERROR)
            }
        }
    }
}
