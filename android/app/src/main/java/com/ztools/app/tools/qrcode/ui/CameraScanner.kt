package com.ztools.app.tools.qrcode.ui

import android.util.Size
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.PlanarYUVLuminanceSource
import com.ztools.app.tools.qrcode.logic.QrDecoder
import java.nio.Buffer
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/** 逐帧识别用的单线程执行器。整个进程共用一个,避免每次打开相机都新建/关闭线程。 */
private val analysisExecutor: Executor by lazy { Executors.newSingleThreadExecutor() }

/**
 * 相机取景 + 逐帧识别二维码。调用前必须已经拿到相机权限。
 * 相机与本组合项的生命周期绑定:离开组合(关闭相机、切换标签、识别成功)或界面进入后台时会自动释放。
 * 识别完全在本机进行,画面不会保存、不会上传。
 */
@Composable
fun CameraScanner(
    modifier: Modifier = Modifier,
    torchEnabled: Boolean,
    onTorchAvailable: (Boolean) -> Unit,
    onQrDetected: (String) -> Unit,
    onCameraError: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val currentOnDetected by rememberUpdatedState(onQrDetected)
    val currentOnError by rememberUpdatedState(onCameraError)
    val currentOnTorchAvailable by rememberUpdatedState(onTorchAvailable)

    val previewView = remember {
        PreviewView(context).apply {
            // COMPATIBLE 使用 TextureView,放进圆角裁剪和滚动容器里显示正常
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }
    var camera by remember { mutableStateOf<Camera?>(null) }

    DisposableEffect(lifecycleOwner) {
        val mainExecutor = ContextCompat.getMainExecutor(context)
        val providerFuture = ProcessCameraProvider.getInstance(context)
        var provider: ProcessCameraProvider? = null
        var analysis: ImageAnalysis? = null
        var disposed = false

        providerFuture.addListener({
            if (disposed) return@addListener
            try {
                val cameraProvider = providerFuture.get()
                provider = cameraProvider

                val preview = Preview.Builder().build()
                preview.setSurfaceProvider(previewView.surfaceProvider)

                val resolutionSelector = ResolutionSelector.Builder()
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            Size(1280, 720),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                        ),
                    )
                    .build()
                val imageAnalysis = ImageAnalysis.Builder()
                    .setResolutionSelector(resolutionSelector)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                imageAnalysis.setAnalyzer(
                    analysisExecutor,
                    QrFrameAnalyzer { text ->
                        mainExecutor.execute {
                            if (!disposed) currentOnDetected(text)
                        }
                    },
                )
                analysis = imageAnalysis

                cameraProvider.unbindAll()
                val bound = cameraProvider.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    imageAnalysis,
                )
                camera = bound
                currentOnTorchAvailable(bound.cameraInfo.hasFlashUnit())
            } catch (e: Exception) {
                // 相机被占用、硬件异常等:交给上层提示用户,不让应用崩溃
                currentOnError()
            }
        }, mainExecutor)

        onDispose {
            disposed = true
            analysis?.clearAnalyzer()
            provider?.unbindAll()
        }
    }

    LaunchedEffect(camera, torchEnabled) {
        camera?.cameraControl?.enableTorch(torchEnabled)
    }

    AndroidView(factory = { previewView }, modifier = modifier)
}

/** 取每一帧的亮度平面交给 ZXing。找到二维码后只回调一次。 */
private class QrFrameAnalyzer(
    private val onFound: (String) -> Unit,
) : ImageAnalysis.Analyzer {

    @Volatile
    private var finished = false

    override fun analyze(image: ImageProxy) {
        try {
            if (finished) return
            val outcome = QrDecoder.decode(image.toLuminanceSource(), QrDecoder.Effort.QUICK)
            if (outcome is QrDecoder.Outcome.Found) {
                finished = true
                onFound(outcome.text)
            }
        } catch (e: Exception) {
            // 单帧出问题(缓冲区异常等)直接丢弃,等下一帧
        } finally {
            image.close()
        }
    }
}

/**
 * YUV_420_888 的第 0 个平面就是亮度(Y)。按 rowStride 逐行拷贝成紧凑数组。
 * 用 (buffer as Buffer) 调用 rewind/position:在 JDK 9+ 下直接调 ByteBuffer 的同名方法,
 * 编译出的字节码在 Android 7~12 上会找不到方法(NoSuchMethodError)。
 */
private fun ImageProxy.toLuminanceSource(): PlanarYUVLuminanceSource {
    val plane = planes[0]
    val buffer = plane.buffer
    val rowStride = plane.rowStride
    val frameWidth = width
    val frameHeight = height
    val data = ByteArray(frameWidth * frameHeight)

    (buffer as Buffer).rewind()
    if (rowStride == frameWidth) {
        buffer.get(data, 0, frameWidth * frameHeight)
    } else {
        for (row in 0 until frameHeight) {
            (buffer as Buffer).position(row * rowStride)
            buffer.get(data, row * frameWidth, frameWidth)
        }
    }
    return PlanarYUVLuminanceSource(data, frameWidth, frameHeight, 0, 0, frameWidth, frameHeight, false)
}
