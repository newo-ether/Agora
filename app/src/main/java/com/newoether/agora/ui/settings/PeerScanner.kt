package com.newoether.agora.ui.settings

import android.Manifest
import android.graphics.Outline
import android.view.View
import android.view.ViewOutlineProvider
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BinaryBitmap
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.newoether.agora.R
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun PairingScanItem(
    enabled: Boolean,
    hint: String,
    onFailure: (String) -> Unit,
    onCode: (String) -> Unit,
) {
    var scanning by remember { mutableStateOf(false) }
    val denied = stringResource(R.string.scan_camera_permission)
    val unavailable = stringResource(R.string.scan_camera_unavailable)
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (enabled) {
            if (granted) scanning = true else onFailure(denied)
        }
    }
    SettingsItem(
        modifier = Modifier.clickable(enabled = enabled) { request.launch(Manifest.permission.CAMERA) },
        leadingContent = { Icon(Icons.Rounded.QrCodeScanner, null, tint = MaterialTheme.colorScheme.primary) },
        headlineContent = { Text(stringResource(R.string.peer_scan)) },
        supportingContent = { Text(hint) },
    )
    if (!enabled) SideEffect { scanning = false }
    if (scanning && enabled) {
        PeerScanner(
            onDismiss = { scanning = false },
            onFailure = {
                if (scanning) {
                    scanning = false
                    onFailure(unavailable)
                }
            },
            onCode = {
                if (scanning) {
                    scanning = false
                    onCode(it)
                }
            },
        )
    }
}

// Camera frames remain local. Each caller validates only its own invitation format.
@Composable
private fun PeerScanner(onDismiss: () -> Unit, onFailure: () -> Unit, onCode: (String) -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val codeReceived by rememberUpdatedState(onCode)
    val cameraFailed by rememberUpdatedState(onFailure)
    val previewView = remember(context) { scannerPreview(context) }
    LaunchedEffect(owner, previewView) {
        val executor = Executors.newSingleThreadExecutor()
        try {
            val provider = withContext(Dispatchers.IO) {
                ProcessCameraProvider.getInstance(context).get(10, TimeUnit.SECONDS)
            }
            val preview = Preview.Builder().build()
            preview.setSurfaceProvider(previewView.surfaceProvider)
            val reader = QRCodeReader()
            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
            try {
                analysis.setAnalyzer(executor) { frame ->
                    try {
                        val value = readInvitation(reader, frame)
                        if (value != null) launch { codeReceived(value) }
                    } catch (_: ReaderException) {
                        // A partial or unrelated frame is normal while lining up the camera.
                    } catch (_: Exception) {
                        launch { cameraFailed() }
                    } finally {
                        frame.close()
                    }
                }
                provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                awaitCancellation()
            } finally {
                analysis.clearAnalyzer()
                provider.unbind(preview, analysis)
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { cameraFailed() }
        finally { executor.shutdown() }
    }
    PeerScannerDialog(previewView, onDismiss)
}

private val previewRadius = 20.dp

internal fun scannerPreview(context: android.content.Context) = PreviewView(context).apply {
    implementationMode = PreviewView.ImplementationMode.COMPATIBLE
    scaleType = PreviewView.ScaleType.FILL_CENTER
    // CameraX transforms the texture inside the view, so clip the native layer too.
    outlineProvider = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) {
            val radius = previewRadius.value * view.resources.displayMetrics.density
            outline.setRoundRect(0, 0, view.width, view.height, radius)
        }
    }
    clipToOutline = true
}

@Composable
internal fun PeerScannerDialog(previewView: PreviewView, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.peer_scan), fontWeight = FontWeight.Bold) },
        text = {
            // Only the container spans the dialog. The square can shrink to the
            // remaining height once the title and action row have been measured.
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                AndroidView(
                    factory = { previewView },
                    modifier = Modifier.aspectRatio(1f)
                        .clip(RoundedCornerShape(previewRadius))
                        .testTag("PeerScannerPreview"),
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

private fun readInvitation(reader: QRCodeReader, image: ImageProxy): String? {
    val plane = image.planes.first()
    if (plane.pixelStride != 1) return null
    val data = ByteArray(image.width * image.height)
    val buffer = plane.buffer.duplicate()
    val start = buffer.position()
    for (row in 0 until image.height) {
        buffer.position(start + plane.rowStride * row)
        buffer.get(data, image.width * row, image.width)
    }
    val source = PlanarYUVLuminanceSource(data, image.width, image.height, 0, 0, image.width, image.height, false)
    return reader.decode(BinaryBitmap(HybridBinarizer(source))).text
        .takeIf { it.length <= 4096 }
}
