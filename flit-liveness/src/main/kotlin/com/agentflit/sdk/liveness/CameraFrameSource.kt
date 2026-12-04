package com.agentflit.sdk.liveness

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.UseCase
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.agentflit.sdk.FrameSource
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.util.concurrent.Executors

/**
 * The front camera, for FLIT's built-in liveness check:
 *
 *     // on the main thread, with the CAMERA permission granted
 *     val camera = CameraFrameSource(context, lifecycleOwner, previewView)
 *     // then, off the main thread
 *     FlitLiveness.run(context, session, camera, integrity = playIntegrity) { prompt, _ -> show(prompt) }
 *     camera.close()
 *
 * Frames are upright and unmirrored, as the camera sees the person. The
 * [PreviewView] mirrors, as people expect to see themselves; FLIT reads the
 * frames, not the preview.
 *
 * Construct it on the main thread. The app asks for the camera permission
 * before; without it, [grab] fails and the capture reports a camera error.
 */
class CameraFrameSource @JvmOverloads constructor(
    context: Context,
    owner: LifecycleOwner,
    preview: PreviewView? = null,
    /** Frames are scaled to this width before they are sent. */
    private val width: Int = 480,
    /** JPEG quality, 0 to 100. */
    private val quality: Int = 80,
    /** How long [grab] waits for the camera's next frame. */
    private val frameTimeoutMillis: Long = 2000,
) : FrameSource, Closeable {

    private val app = context.applicationContext
    private val analysisThread = Executors.newSingleThreadExecutor()
    private val lock = Object()
    private var waiting = 0
    private var generation = 0L
    private var latest: ByteArray? = null
    private var failure: Exception? = null
    private var closed = false
    private var bound: List<UseCase> = emptyList()
    private var provider: ProcessCameraProvider? = null

    init {
        val future = ProcessCameraProvider.getInstance(app)
        future.addListener({
            try {
                val cameras = future.get()
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .build()
                    .also { it.setAnalyzer(analysisThread, ::analyze) }
                val useCases = listOfNotNull<UseCase>(
                    analysis,
                    preview?.let { view -> Preview.Builder().build().also { it.setSurfaceProvider(view.surfaceProvider) } },
                )
                synchronized(lock) {
                    if (closed) return@addListener
                    cameras.bindToLifecycle(owner, CameraSelector.DEFAULT_FRONT_CAMERA, *useCases.toTypedArray())
                    bound = useCases
                    provider = cameras
                }
            } catch (error: Exception) {
                synchronized(lock) {
                    failure = error
                    lock.notifyAll()
                }
            }
        }, ContextCompat.getMainExecutor(app))
    }

    /** The next frame the camera delivers, as a JPEG. Blocks; call it off the main thread. */
    @Throws(Exception::class)
    override fun grab(): ByteArray = synchronized(lock) {
        failure?.let { throw it }
        if (closed) throw IllegalStateException("closed")
        val asked = generation
        val deadline = System.currentTimeMillis() + frameTimeoutMillis
        waiting++
        try {
            while (generation == asked) {
                failure?.let { throw it }
                val left = deadline - System.currentTimeMillis()
                if (left <= 0 || closed) throw IllegalStateException("no_frame")
                lock.wait(left)
            }
            latest!!
        } finally {
            waiting--
        }
    }

    private fun analyze(image: ImageProxy) {
        image.use {
            // Only when a frame is asked for: converting every frame would
            // cost battery for nothing.
            if (synchronized(lock) { waiting == 0 }) return
            val jpeg = encode(it)
            synchronized(lock) {
                latest = jpeg
                generation++
                lock.notifyAll()
            }
        }
    }

    private fun encode(image: ImageProxy): ByteArray {
        val raw = image.toBitmap()
        val degrees = image.imageInfo.rotationDegrees
        // The frame's width once it is upright.
        val across = if (degrees % 180 == 0) raw.width else raw.height
        val matrix = Matrix().apply {
            postRotate(degrees.toFloat())
            if (across > width) postScale(width / across.toFloat(), width / across.toFloat())
        }
        val upright = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
        return ByteArrayOutputStream().use { out ->
            upright.compress(Bitmap.CompressFormat.JPEG, quality, out)
            if (upright !== raw) upright.recycle()
            raw.recycle()
            out.toByteArray()
        }
    }

    /** Release the camera. Safe from any thread, and more than once. */
    override fun close() {
        val unbind = synchronized(lock) {
            if (closed) return
            closed = true
            lock.notifyAll()
            provider to bound
        }
        ContextCompat.getMainExecutor(app).execute {
            unbind.first?.unbind(*unbind.second.toTypedArray())
            analysisThread.shutdown()
        }
    }
}
