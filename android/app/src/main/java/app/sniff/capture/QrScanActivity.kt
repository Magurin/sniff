package app.sniff.capture

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import app.sniff.appContainer
import app.sniff.core.extract.TokenExtractor
import app.sniff.core.model.CaptureSource
import app.sniff.ui.theme.SniffTheme
import com.google.mlkit.vision.barcode.BarcodeScanner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * QR scanner on CameraX + ML Kit barcode (on device). The first QR code with a token address
 * (plain, a link, or a `solana:` URI) opens the verdict sheet. Owner: stream C.
 * Start it with `Intent(context, QrScanActivity::class.java)`.
 */
class QrScanActivity : ComponentActivity() {

    private val hint = mutableStateOf("Point the camera at a QR code with a token address")
    private val handled = AtomicBoolean(false)
    private lateinit var executor: ExecutorService
    private lateinit var scanner: BarcodeScanner
    private var controller: LifecycleCameraController? = null

    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            startCamera()
        } else {
            Toast.makeText(this, "Camera permission is needed to scan QR codes", Toast.LENGTH_LONG).show()
            finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        executor = Executors.newSingleThreadExecutor()
        // The manifest removes ML Kit's start-up provider; start it here, before the first client.
        MlKitStartup.ensure(this)
        scanner = BarcodeScanning.getClient(
            BarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build(),
        )
        val previewView = PreviewView(this)
        setContent {
            SniffTheme {
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .background(Color(0xCC000000))
                            .navigationBarsPadding()
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(hint.value, color = Color.White, style = MaterialTheme.typography.bodyMedium)
                        OutlinedButton(onClick = ::finish, modifier = Modifier.padding(top = 12.dp)) {
                            Text("Cancel", color = Color.White)
                        }
                    }
                }
            }
        }
        controller = LifecycleCameraController(this).also { previewView.controller = it }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera()
        } else {
            permission.launch(Manifest.permission.CAMERA)
        }
    }

    private fun startCamera() {
        val controller = controller ?: return
        controller.setEnabledUseCases(LifecycleCameraController.IMAGE_ANALYSIS)
        controller.imageAnalysisBackpressureStrategy = ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST
        controller.setImageAnalysisAnalyzer(executor, ::analyze)
        controller.bindToLifecycle(this)
    }

    @androidx.annotation.OptIn(ExperimentalGetImage::class)
    private fun analyze(proxy: ImageProxy) {
        val media = proxy.image
        if (media == null || handled.get()) {
            proxy.close()
            return
        }
        val input = InputImage.fromMediaImage(media, proxy.imageInfo.rotationDegrees)
        scanner.process(input)
            .addOnSuccessListener { barcodes -> onBarcodes(barcodes.mapNotNull { it.rawValue }) }
            .addOnCompleteListener { proxy.close() }
    }

    private fun onBarcodes(values: List<String>) {
        if (values.isEmpty() || handled.get()) return
        val ownWallet = appContainer.wallet.session.value?.address
        val withAddress = values.firstOrNull { TokenExtractor.extract(it, ownWallet).isNotEmpty() }
        if (withAddress == null) {
            hint.value = "No token address in this QR code"
            return
        }
        if (!handled.compareAndSet(false, true)) return
        startActivity(CaptureIntents.checkText(this, withAddress, CaptureSource.QR))
        finish()
    }

    override fun onDestroy() {
        super.onDestroy()
        controller?.clearImageAnalysisAnalyzer()
        scanner.close()
        executor.shutdown()
    }
}
