package br.com.cdb.gestaoestoque.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.mlkit.vision.barcode.BarcodeScanner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScannerScreen(onCodigo: (String) -> Unit, onVoltar: () -> Unit) {
    val contexto = LocalContext.current
    var permitido by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(contexto, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED,
        )
    }
    var recusado by remember { mutableStateOf(false) }
    val pedirPermissao = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        permitido = ok
        recusado = !ok
    }
    LaunchedEffect(Unit) {
        if (!permitido) pedirPermissao.launch(Manifest.permission.CAMERA)
    }

    var camera by remember { mutableStateOf<Camera?>(null) }
    var lanterna by remember { mutableStateOf(false) }
    var erroCamera by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(camera, lanterna) {
        val atual = camera
        if (atual != null && atual.cameraInfo.hasFlashUnit()) {
            atual.cameraControl.enableTorch(lanterna)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                colors = coresBarraTopo(),
                title = { Text("Ler código de barras") },
                navigationIcon = {
                    IconButton(onClick = onVoltar) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Voltar") }
                },
                actions = {
                    if (camera?.cameraInfo?.hasFlashUnit() == true) {
                        TextButton(onClick = { lanterna = !lanterna }, colors = coresBotaoBarra()) { Text(if (lanterna) "Apagar luz" else "Lanterna") }
                    }
                },
            )
        },
    ) { padding ->
        val modificador = Modifier.padding(padding)
        when {
            erroCamera != null -> TelaMensagem("Câmera indisponível", erroCamera!!, modificador, acaoPrincipal = "Voltar" to onVoltar)
            permitido -> Box(modificador.fillMaxSize()) {
                LeitorCamera(
                    onCodigo = onCodigo,
                    onCamera = { camera = it },
                    onErro = { erroCamera = it },
                    modifier = Modifier.fillMaxSize(),
                )
                // Moldura de mira
                Box(
                    Modifier
                        .align(Alignment.Center)
                        .fillMaxWidth(0.85f)
                        .height(160.dp)
                        .border(3.dp, Amarelo, RoundedCornerShape(12.dp)),
                )
                Text(
                    "Aponte a câmera para o código de barras",
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(24.dp)
                        .background(Color(0x99000000), RoundedCornerShape(8.dp))
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                )
            }
            recusado -> TelaMensagem(
                "Permissão da câmera necessária",
                "Para ler o código de barras, o app precisa usar a câmera. Você também pode digitar o código no campo da tela anterior.",
                modificador,
                acaoPrincipal = "Permitir câmera" to { pedirPermissao.launch(Manifest.permission.CAMERA) },
                acaoSecundaria = "Abrir configurações do app" to {
                    contexto.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", contexto.packageName, null))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                },
            )
            else -> TelaCarregando("Aguardando permissão da câmera…", modificador)
        }
    }
}

/** Pré-visualização da câmera + leitura automática (ML Kit, sem internet). */
@Composable
private fun LeitorCamera(
    onCodigo: (String) -> Unit,
    onCamera: (Camera) -> Unit,
    onErro: (String) -> Unit,
    modifier: Modifier,
) {
    val contexto = LocalContext.current
    val dono = LocalLifecycleOwner.current
    val vibrar = LocalHapticFeedback.current
    val aoLer by rememberUpdatedState(onCodigo)
    val jaLeu = remember { AtomicBoolean(false) }
    val executor = remember { Executors.newSingleThreadExecutor() }
    val leitor = remember {
        BarcodeScanning.getClient(
            BarcodeScannerOptions.Builder()
                .setBarcodeFormats(
                    Barcode.FORMAT_EAN_13,
                    Barcode.FORMAT_EAN_8,
                    Barcode.FORMAT_UPC_A,
                    Barcode.FORMAT_UPC_E,
                    Barcode.FORMAT_CODE_128,
                    Barcode.FORMAT_ITF,
                )
                .build(),
        )
    }
    val analise = remember {
        ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()
            .also { analise ->
                analise.setAnalyzer(executor, AnalisadorCodigo(leitor) { codigo ->
                    // Usa só a primeira leitura; evita abrir a ficha duas vezes.
                    if (jaLeu.compareAndSet(false, true)) {
                        ContextCompat.getMainExecutor(contexto).execute {
                            vibrar.performHapticFeedback(HapticFeedbackType.LongPress)
                            aoLer(codigo)
                        }
                    }
                })
            }
    }

    DisposableEffect(Unit) {
        onDispose {
            analise.clearAnalyzer()
            executor.shutdown()
            leitor.close()
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            val visualizacao = PreviewView(ctx)
            val futuro = ProcessCameraProvider.getInstance(ctx)
            futuro.addListener({
                try {
                    val provedor = futuro.get()
                    val preview = Preview.Builder().build()
                    preview.setSurfaceProvider(visualizacao.surfaceProvider)
                    provedor.unbindAll()
                    val cam = provedor.bindToLifecycle(dono, CameraSelector.DEFAULT_BACK_CAMERA, preview, analise)
                    onCamera(cam)
                } catch (e: Exception) {
                    onErro("Não foi possível abrir a câmera traseira: ${e.message ?: e.javaClass.simpleName}")
                }
            }, ContextCompat.getMainExecutor(ctx))
            visualizacao
        },
    )
}

private class AnalisadorCodigo(
    private val leitor: BarcodeScanner,
    private val onCodigo: (String) -> Unit,
) : ImageAnalysis.Analyzer {

    @androidx.annotation.OptIn(ExperimentalGetImage::class)
    override fun analyze(imagem: ImageProxy) {
        val quadro = imagem.image
        if (quadro == null) {
            imagem.close()
            return
        }
        val entrada = InputImage.fromMediaImage(quadro, imagem.imageInfo.rotationDegrees)
        leitor.process(entrada)
            .addOnSuccessListener { codigos ->
                codigos.firstNotNullOfOrNull { it.rawValue?.trim()?.takeIf { valor -> valor.isNotEmpty() } }
                    ?.let(onCodigo)
            }
            .addOnCompleteListener { imagem.close() }
    }
}
