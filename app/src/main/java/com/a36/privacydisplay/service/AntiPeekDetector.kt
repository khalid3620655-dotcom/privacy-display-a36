package com.a36.privacydisplay.service

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.a36.privacydisplay.data.IntruderSensitivity
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetector
import com.google.mlkit.vision.face.FaceDetectorOptions
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

data class FaceGuardResult(
    val totalFaces: Int,
    val lookingFaces: Int,
    val intruderDetected: Boolean
)

/**
 * On-device front-camera intruder detector powered by CameraX + Google ML Kit Face Detection.
 * Frames are analyzed purely in memory and closed immediately; nothing is recorded or sent online.
 */
class AntiPeekDetector(
    private val context: Context,
    private val sensitivityProvider: () -> IntruderSensitivity,
    private val onResult: (FaceGuardResult) -> Unit,
    private val onError: (String) -> Unit = {}
) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var analysisExecutor: ExecutorService? = null
    private var cameraProvider: ProcessCameraProvider? = null
    private var imageAnalysis: ImageAnalysis? = null
    private var faceDetector: FaceDetector? = null

    private val isProcessing = AtomicBoolean(false)
    private var lastAnalyzeMs = 0L
    private var running = false
    private var consecutiveHits = 0

    fun isRunning(): Boolean = running

    fun start(lifecycleOwner: LifecycleOwner) {
        if (running) return
        running = true
        consecutiveHits = 0

        val options = FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_NONE)
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_NONE)
            .setMinFaceSize(0.12f)
            .build()

        faceDetector = FaceDetection.getClient(options)
        analysisExecutor = Executors.newSingleThreadExecutor()

        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            if (!running) return@addListener
            try {
                val provider = future.get()
                cameraProvider = provider

                val resolutionSelector = ResolutionSelector.Builder()
                    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                    .build()

                val analysis = ImageAnalysis.Builder()
                    .setResolutionSelector(resolutionSelector)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()

                val executor = analysisExecutor ?: return@addListener
                analysis.setAnalyzer(executor) { imageProxy ->
                    analyzeFrame(imageProxy)
                }

                imageAnalysis = analysis
                provider.unbindAll()

                val selector = if (provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)) {
                    CameraSelector.DEFAULT_FRONT_CAMERA
                } else {
                    running = false
                    mainHandler.post { onError("Front camera not available") }
                    return@addListener
                }

                provider.bindToLifecycle(lifecycleOwner, selector, analysis)
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to start CameraX anti-peek detector", t)
                running = false
                mainHandler.post { onError(t.message ?: "Camera start error") }
            }
        }, ContextCompat.getMainExecutor(context))
    }

    @OptIn(ExperimentalGetImage::class)
    private fun analyzeFrame(imageProxy: ImageProxy) {
        val now = SystemClock.elapsedRealtime()
        if (!running || now - lastAnalyzeMs < MIN_ANALYZE_INTERVAL_MS || !isProcessing.compareAndSet(false, true)) {
            imageProxy.close()
            return
        }

        val mediaImage = imageProxy.image
        if (mediaImage == null) {
            isProcessing.set(false)
            imageProxy.close()
            return
        }

        lastAnalyzeMs = now
        val inputImage = InputImage.fromMediaImage(mediaImage, imageProxy.imageInfo.rotationDegrees)
        val detector = faceDetector
        if (detector == null) {
            isProcessing.set(false)
            imageProxy.close()
            return
        }

        detector.process(inputImage)
            .addOnSuccessListener { faces ->
                if (!running) return@addOnSuccessListener
                val sensitivity = sensitivityProvider()
                val totalCount = faces.size
                val lookingCount = faces.count { isLookingAtScreen(it) }

                val rawIntruder = when (sensitivity) {
                    IntruderSensitivity.HIGH -> totalCount >= 2
                    IntruderSensitivity.NORMAL -> totalCount >= 2 && lookingCount >= 2
                }

                if (rawIntruder) {
                    consecutiveHits = (consecutiveHits + 1).coerceAtMost(3)
                } else {
                    consecutiveHits = 0
                }

                // High sensitivity triggers immediately; Normal waits for 2 fast hits to avoid flicker
                val confirmedIntruder = when (sensitivity) {
                    IntruderSensitivity.HIGH -> rawIntruder
                    IntruderSensitivity.NORMAL -> consecutiveHits >= 2
                }

                mainHandler.post {
                    onResult(
                        FaceGuardResult(
                            totalFaces = totalCount,
                            lookingFaces = lookingCount,
                            intruderDetected = confirmedIntruder
                        )
                    )
                }
            }
            .addOnFailureListener { e ->
                Log.w(TAG, "ML Kit face detection failed", e)
            }
            .addOnCompleteListener {
                isProcessing.set(false)
                imageProxy.close()
            }
    }

    private fun isLookingAtScreen(face: Face): Boolean {
        // Head yaw (left/right) and pitch (up/down) thresholds for facing the phone screen
        return abs(face.headEulerAngleY) <= 45f && abs(face.headEulerAngleX) <= 38f
    }

    fun stop() {
        running = false
        consecutiveHits = 0
        mainHandler.post {
            runCatching { imageAnalysis?.clearAnalyzer() }
            runCatching {
                val analysis = imageAnalysis
                if (analysis != null) {
                    cameraProvider?.unbind(analysis)
                } else {
                    cameraProvider?.unbindAll()
                }
            }
            imageAnalysis = null
            cameraProvider = null
            runCatching { faceDetector?.close() }
            faceDetector = null
            runCatching { analysisExecutor?.shutdownNow() }
            analysisExecutor = null
            isProcessing.set(false)
        }
    }

    companion object {
        private const val TAG = "AntiPeekDetector"
        private const val MIN_ANALYZE_INTERVAL_MS = 350L
    }
}
