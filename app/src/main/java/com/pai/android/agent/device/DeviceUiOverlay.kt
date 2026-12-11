package com.pai.android.agent.device

import android.accessibilityservice.AccessibilityService
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Небольшой индикатор поверх экрана на время сессии управления.
 *
 * Окно типа TYPE_ACCESSIBILITY_OVERLAY не требует разрешения overlay и не
 * перехватывает фокус: приложение под ним продолжает получать ввод.
 * «Стоп» завершает именно текущую задачу агента.
 */
class DeviceUiOverlay(
    private val service: AccessibilityService,
    private val onStop: () -> Unit
) {

    private val windowManager =
        service.getSystemService(WindowManager::class.java)

    private var view: View? = null

    fun show() {
        if (view != null) return
        val pill = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(7), dp(8), dp(7))
            background = GradientDrawable().apply {
                cornerRadius = dp(24).toFloat()
                setColor(0xE61B1B1F.toInt())
            }
            elevation = dp(6).toFloat()
        }
        val label = TextView(service).apply {
            text = "PAi управляет экраном"
            setTextColor(Color.WHITE)
            textSize = 12f
            setPadding(0, 0, dp(10), 0)
        }
        val stop = TextView(service).apply {
            text = "Стоп"
            setTextColor(0xFFFF6B6B.toInt())
            textSize = 12f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            isClickable = true
            isFocusable = true
            contentDescription = "Остановить задачу агента"
            setOnClickListener { onStop() }
        }
        pill.addView(label)
        pill.addView(stop)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(56)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_NEVER
            }
        }
        runCatching { windowManager.addView(pill, params) }
            .onSuccess { view = pill }
    }

    fun hide() {
        val current = view ?: return
        view = null
        runCatching { windowManager.removeView(current) }
    }

    private fun dp(value: Int): Int =
        (value * service.resources.displayMetrics.density).toInt()
}
