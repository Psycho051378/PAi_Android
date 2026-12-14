package com.pai.android.agent.vision

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.pai.android.R
import com.pai.android.data.service.CameraService
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.launch

/**
 * Видимый экран съёмки для агента: пользователь подтверждает кадр, а навык
 * vision получает путь к файлу. Скрытая фоновая съёмка не используется.
 */
@AndroidEntryPoint
class CameraCaptureActivity : ComponentActivity() {

    @Inject
    lateinit var cameraService: CameraService

    private lateinit var previewView: PreviewView
    private lateinit var captureButton: Button
    private lateinit var switchButton: Button
    private lateinit var status: TextView
    private var initialized = false
    private var completed = false

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            startCamera()
        } else {
            CameraCaptureController.fail(
                getString(R.string.camera_no_permission)
            )
            finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = FrameLayout(this)
        previewView = PreviewView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        root.addView(previewView)

        status = TextView(this).apply {
            text = getString(R.string.camera_initializing)
            setTextColor(android.graphics.Color.WHITE)
            setPadding(24, 24, 24, 24)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL
            )
        }
        root.addView(status)

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setBackgroundColor(0x66000000)
            setPadding(16, 12, 16, 24)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            )
        }
        val close = Button(this).apply {
            text = getString(R.string.close)
            setOnClickListener {
                if (!completed) {
                    completed = true
                    CameraCaptureController.cancelPending()
                }
                finish()
            }
        }
        captureButton = Button(this).apply {
            text = getString(R.string.camera_capture)
            isEnabled = false
            setOnClickListener { takePhoto() }
        }
        val switch = Button(this).apply {
            text = getString(R.string.camera_switch)
            isEnabled = false
            setOnClickListener {
                lifecycleScope.launch {
                    runCatching { cameraService.switchCamera(previewView, this@CameraCaptureActivity) }
                        .onFailure { status.text = it.message }
                }
            }
        }
        switchButton = switch
        bar.addView(close)
        bar.addView(captureButton)
        bar.addView(switch)
        root.addView(bar)
        setContentView(root)

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            startCamera()
        } else {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun startCamera() {
        status.text = getString(R.string.camera_initializing)
        lifecycleScope.launch {
            runCatching {
                cameraService.initializeCamera(previewView, this@CameraCaptureActivity)
            }.onSuccess {
                initialized = true
                status.text = ""
                captureButton.isEnabled = true
                switchButton.isEnabled = true
            }.onFailure {
                status.text = it.message ?: getString(R.string.camera_initializing)
                CameraCaptureController.fail(it.message ?: "Ошибка камеры")
                finish()
            }
        }
    }

    private fun takePhoto() {
        if (!initialized) return
        captureButton.isEnabled = false
        status.text = getString(R.string.camera_capture)
        lifecycleScope.launch {
            runCatching { cameraService.captureImage() }
                .onSuccess { uri ->
                    val path = uri.path
                    if (path.isNullOrBlank()) {
                        CameraCaptureController.fail("Камера не вернула файл")
                    } else {
                        completed = true
                        CameraCaptureController.complete(path)
                    }
                    finish()
                }
                .onFailure {
                    status.text = it.message
                    CameraCaptureController.fail(it.message ?: "Ошибка съёмки")
                    finish()
                }
        }
    }

    /** Тестовый хук: не зависит от Espresso, который несовместим с новыми API. */
    internal fun isCameraReadyForTest(): Boolean = initialized

    internal fun triggerCaptureForTest() {
        takePhoto()
    }

    override fun onDestroy() {
        if (!completed) {
            completed = true
            CameraCaptureController.cancelPending()
        }
        super.onDestroy()
    }
}
