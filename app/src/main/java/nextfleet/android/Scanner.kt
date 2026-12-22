// SPDX-FileCopyrightText: 2026 Beat
// SPDX-License-Identifier: GPL-3.0-or-later

package nextfleet.android

import android.content.Context
import android.content.pm.PackageManager
import androidx.camera.compose.CameraXViewfinder
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraUnavailableException
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.InitializationException
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceRequest
import androidx.camera.core.TorchState
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Observer
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

object Camera {
    fun present(context: Context) = context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)

    fun allowed(context: Context) =
        context.checkSelfPermission(android.Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
}

/** Sucht im Kamerabild einen Aufkleber von NextFleet. Die Bilder verlassen das Gerät nicht. */
@Composable
fun ScannerDialog(onVehicle: (String) -> Unit, onFailed: () -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val vehicle by rememberUpdatedState(onVehicle)
    val failed by rememberUpdatedState(onFailed)
    var surface by remember { mutableStateOf<SurfaceRequest?>(null) }
    var other by remember { mutableStateOf(false) }
    var camera by remember { mutableStateOf<androidx.camera.core.Camera?>(null) }
    var torch by remember { mutableStateOf(false) }

    LaunchedEffect(owner) {
        val found = CompletableDeferred<String>()
        val preview = Preview.Builder().build().apply { setSurfaceProvider { surface = it } }
        val analysis = ImageAnalysis.Builder()
            .setResolutionSelector(
                // Die Vorgabe von 640 × 480 reicht für lange Adressen nur aus nächster Nähe.
                ResolutionSelector.Builder().setResolutionStrategy(
                    ResolutionStrategy(android.util.Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER),
                ).build(),
            )
            .build()
        analysis.setAnalyzer(Dispatchers.Default.limitedParallelism(1).asExecutor()) { image ->
            val text = image.use { it.readCode() } ?: return@setAnalyzer
            val uuid = Sticker.vehicleUuid(text)
            if (uuid != null) found.complete(uuid) else launch { other = true }
        }
        // Der gemeldete Zustand statt des getippten: Das System löscht die Lampe auch selbst, etwa im Hintergrund.
        val watchTorch = Observer<Int> { torch = it == TorchState.ON }
        var provider: ProcessCameraProvider? = null
        try {
            provider = ProcessCameraProvider.awaitInstance(context)
            val back = CameraSelector.DEFAULT_BACK_CAMERA
            val bound = provider.bindToLifecycle(owner, if (provider.hasCamera(back)) back else CameraSelector.DEFAULT_FRONT_CAMERA, preview, analysis)
            bound.cameraInfo.torchState.observe(owner, watchTorch)
            camera = bound
            vehicle(found.await())
        } catch (_: InitializationException) {
            failed()
        } catch (_: CameraUnavailableException) {
            failed()
        } catch (_: IllegalArgumentException) { // keine passende Kamera
            failed()
        } finally {
            analysis.clearAnalyzer()
            camera?.cameraInfo?.torchState?.removeObserver(watchTorch)
            camera = null
            provider?.unbind(preview, analysis)
        }
    }

    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            surface?.let { CameraXViewfinder(it, Modifier.fillMaxSize()) }
            Surface(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
                Column(Modifier.navigationBarsPadding().padding(16.dp), Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.scan_hint))
                    if (other) Text(
                        stringResource(R.string.scan_other), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        color = MaterialTheme.colorScheme.error,
                    )
                    Row(Modifier.fillMaxWidth()) {
                        camera?.takeIf { it.cameraInfo.hasFlashUnit() }?.let {
                            TextButton({ it.cameraControl.enableTorch(!torch) }) {
                                Text(stringResource(if (torch) R.string.torch_off else R.string.torch_on))
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        TextButton(onClose) { Text(stringResource(R.string.cancel)) }
                    }
                }
            }
        }
    }
}

private fun ImageProxy.readCode(): String? {
    val plane = planes[0] // Helligkeit
    val stride = plane.rowStride
    // Der letzten Zeile fehlt oft das Füllmaterial bis zur vollen Zeilenlänge.
    val bytes = ByteArray(stride * height)
    plane.buffer.run { rewind(); get(bytes, 0, minOf(remaining(), bytes.size)) }
    return Sticker.read(bytes, stride, width, height)
}
