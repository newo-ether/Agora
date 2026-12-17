package com.newoether.agora.ui.settings

import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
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

// Camera frames remain local. A decoded invitation still needs explicit approval before dialing.
@Composable
internal fun PeerScanner(onDismiss: () -> Unit, onFailure: () -> Unit, onCode: (String) -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val previewView = remember(context) {
        PreviewView(context).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE }
    }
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
                        if (value != null) launch { onCode(value) }
                    } catch (_: ReaderException) {
                        // A partial or unrelated frame is normal while lining up the camera.
                    } catch (_: Exception) {
                        launch { onFailure() }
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
        catch (_: Exception) { onFailure() }
        finally { executor.shutdown() }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.peer_scan), fontWeight = FontWeight.Bold) },
        text = { AndroidView(factory = { previewView }, modifier = Modifier.fillMaxWidth().aspectRatio(1f)) },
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
        .takeIf { it.length <= 4096 && it.startsWith("agora-pair-v1.") }
}
