package io.github.billblueinnit.boxpilot.nodes

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.Settings
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.compose.CameraXViewfinder
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceRequest
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.MultiFormatReader
import com.google.zxing.NotFoundException
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import io.github.billblueinnit.boxpilot.design.ActionIcon
import io.github.billblueinnit.boxpilot.design.DetailScreen
import io.github.billblueinnit.boxpilot.design.EmptyState
import io.github.billblueinnit.boxpilot.design.LocalNotify
import io.github.billblueinnit.boxpilot.design.R
import io.github.billblueinnit.boxpilot.design.Space
import io.github.billblueinnit.boxpilot.design.string
import io.github.billblueinnit.boxpilot.design.text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors

/** Reads QR codes on the phone itself; nothing leaves it. */
private class CodeReader {
    private val reader = MultiFormatReader().apply {
        setHints(mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE), DecodeHintType.TRY_HARDER to true))
    }

    fun read(source: LuminanceSource): String? =
        attempt(source) ?: attempt(source.invert()) // Light on dark codes, too.

    private fun attempt(source: LuminanceSource): String? = try {
        reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))).text
    } catch (_: NotFoundException) {
        null
    } finally {
        reader.reset()
    }

    fun read(image: ImageProxy): String? {
        val plane = image.planes[0]
        val bytes = ByteArray(plane.buffer.remaining()).also(plane.buffer::get)
        return read(
            PlanarYUVLuminanceSource(bytes, plane.rowStride, image.height, 0, 0, image.width, image.height, false),
        )
    }
}

private suspend fun Context.readCode(uri: Uri): String? = withContext(Dispatchers.Default) {
    runCatching {
        val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            // A photo of a code needs no more than this, and memory is limited.
            val longest = maxOf(info.size.width, info.size.height)
            if (longest > 2048) decoder.setTargetSampleSize((longest + 2047) / 2048)
        }
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        CodeReader().read(RGBLuminanceSource(bitmap.width, bitmap.height, pixels))
    }.getOrNull()
}

@Composable
fun ScanScreen(onBack: () -> Unit, onCode: (String) -> Unit) {
    val context = LocalContext.current
    val notify = LocalNotify.current
    val scope = rememberCoroutineScope()
    var allowed by remember { mutableStateOf(context.cameraAllowed()) }
    var asked by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    // The permission may have been granted in system settings meanwhile.
    LifecycleResumeEffect(Unit) {
        allowed = context.cameraAllowed()
        onPauseOrDispose {}
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        allowed = it
        asked = true
    }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val code = context.readCode(uri)
            if (code != null) onCode(code) else notify(context.string(R.string.scan_no_code))
        }
    }
    LaunchedEffect(Unit) { if (!allowed) permission.launch(Manifest.permission.CAMERA) }

    DetailScreen(
        title = text(R.string.scan_title),
        onBack = onBack,
        actions = {
            ActionIcon(R.drawable.ic_folder_open, text(R.string.scan_from_image), {
                gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            })
        },
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding),
            contentAlignment = Alignment.Center,
        ) {
            if (failed) {
                EmptyState(R.drawable.ic_qr_code_scanner, text(R.string.scan_failed))
            } else if (allowed) {
                Viewfinder(onCode) { failed = true }
            } else {
                EmptyState(
                    R.drawable.ic_qr_code_scanner,
                    text(R.string.scan_permission),
                    action = {
                        Button({
                            // After a refusal the system no longer shows its dialog.
                            if (asked) context.openAppSettings() else permission.launch(Manifest.permission.CAMERA)
                        }) {
                            Text(text(if (asked) R.string.action_open_settings else R.string.scan_allow))
                        }
                    },
                )
            }
        }
    }
}

private fun Context.cameraAllowed() =
    ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

private fun Context.openAppSettings() =
    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:$packageName".toUri()))

@Composable
private fun Viewfinder(onCode: (String) -> Unit, onFailure: () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    var surface by remember { mutableStateOf<SurfaceRequest?>(null) }
    LaunchedEffect(lifecycle) {
        val executor = Executors.newSingleThreadExecutor()
        val main = ContextCompat.getMainExecutor(context)
        val reader = CodeReader()
        var found = false
        val preview = Preview.Builder().build().apply { setSurfaceProvider { surface = it } }
        val analysis = ImageAnalysis.Builder().build().apply {
            setAnalyzer(executor) { image ->
                val code = image.use { if (found) null else runCatching { reader.read(it) }.getOrNull() }
                if (code != null && !found) {
                    found = true
                    main.execute { onCode(code) }
                }
            }
        }
        var camera: ProcessCameraProvider? = null
        try {
            camera = ProcessCameraProvider.awaitInstance(context)
            // A tablet may only have the one at the front.
            val side = listOf(CameraSelector.DEFAULT_BACK_CAMERA, CameraSelector.DEFAULT_FRONT_CAMERA)
                .firstOrNull(camera::hasCamera)
            if (side == null) {
                onFailure()
            } else {
                camera.bindToLifecycle(lifecycle, side, preview, analysis)
                awaitCancellation()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Switched off by the owner of the phone, or broken.
            Log.w("BoxPilot", "camera", e)
            onFailure()
        } finally {
            camera?.unbindAll()
            executor.shutdown()
        }
    }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        surface?.let { CameraXViewfinder(it, Modifier.fillMaxSize()) }
        Canvas(Modifier.fillMaxSize()) {
            val side = size.minDimension * 0.68f
            val frame = RoundRect(
                Size(side, side).toRect().translate(Offset((size.width - side) / 2, (size.height - side) / 2)),
                CornerRadius(28.dp.toPx()),
            )
            val path = Path().apply { addRoundRect(frame) }
            clipPath(path, ClipOp.Difference) { drawRect(Color.Black.copy(alpha = 0.5f)) }
            drawPath(path, Color.White, style = Stroke(3.dp.toPx()))
        }
        Text(
            text(R.string.scan_hint),
            Modifier
                .align(Alignment.BottomCenter)
                .padding(Space.xxl),
            color = Color.White,
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
        )
    }
}
