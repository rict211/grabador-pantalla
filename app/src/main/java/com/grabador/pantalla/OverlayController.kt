package com.grabador.pantalla

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Muestra sobre las demás apps: el botón flotante (pausa, detener, lápiz), la capa de
 * dibujo y la barra de herramientas de dibujo.
 */
class OverlayController(
    private val context: Context,
    private val onPauseToggle: () -> Unit,
    private val onStop: () -> Unit,
) {
    private val wm = context.getSystemService(WindowManager::class.java)
    private val density = context.resources.displayMetrics.density

    private lateinit var drawingView: DrawingView
    private lateinit var drawingParams: WindowManager.LayoutParams
    private lateinit var bubble: LinearLayout
    private lateinit var bubbleParams: WindowManager.LayoutParams
    private lateinit var btnPause: ImageButton
    private lateinit var btnPen: ImageButton
    private var toolbar: View? = null
    private var shown = false
    private var drawingEnabled = false

    private val colors = intArrayOf(
        Color.parseColor("#F44336"), // rojo
        Color.parseColor("#FFEB3B"), // amarillo
        Color.parseColor("#4CAF50"), // verde
        Color.parseColor("#2196F3"), // azul
        Color.WHITE,
        Color.BLACK,
    )
    private val colorViews = ArrayList<View>()
    private var eraserButton: ImageButton? = null

    private fun dp(v: Int) = (v * density).roundToInt()

    private fun overlayParams(w: Int, h: Int, flags: Int) = WindowManager.LayoutParams(
        w, h,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        flags,
        PixelFormat.TRANSLUCENT
    )

    fun show() {
        if (shown) return
        shown = true

        // 1) Capa de dibujo a pantalla completa. Mientras el lápiz está apagado deja pasar
        // los toques. Android 12+ solo deja pasar toques si la capa tiene opacidad <= 0.8.
        drawingView = DrawingView(context).apply { strokeWidthPx = 6 * density }
        drawingParams = overlayParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        ).apply {
            alpha = 0.8f
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        wm.addView(drawingView, drawingParams)

        // 2) Botón flotante.
        bubble = buildBubble()
        bubbleParams = overlayParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(8)
            y = dp(200)
        }
        wm.addView(bubble, bubbleParams)
    }

    fun hide() {
        if (!shown) return
        shown = false
        toolbar?.let { runCatching { wm.removeView(it) } }
        toolbar = null
        runCatching { wm.removeView(bubble) }
        runCatching { wm.removeView(drawingView) }
    }

    fun setPaused(paused: Boolean) {
        if (!shown) return
        btnPause.setImageResource(if (paused) R.drawable.ic_play else R.drawable.ic_pause)
        btnPause.contentDescription = if (paused) "Continuar" else "Pausar"
    }

    // ---------- Botón flotante ----------

    @SuppressLint("ClickableViewAccessibility")
    private fun buildBubble(): LinearLayout {
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#E6212121"))
                cornerRadius = dp(28).toFloat()
            }
        }

        val handle = ImageView(context).apply {
            setImageResource(R.drawable.ic_drag)
            imageTintList = ColorStateList.valueOf(Color.parseColor("#BDBDBD"))
            contentDescription = "Mover"
            setPadding(dp(10), dp(4), dp(10), dp(4))
        }
        layout.addView(handle, LinearLayout.LayoutParams(dp(44), dp(28)))

        btnPause = iconButton(R.drawable.ic_pause, "Pausar") { onPauseToggle() }
        layout.addView(btnPause, LinearLayout.LayoutParams(dp(44), dp(44)))

        val btnStop = iconButton(R.drawable.ic_stop, "Detener") { onStop() }
        btnStop.imageTintList = ColorStateList.valueOf(Color.parseColor("#FF5252"))
        layout.addView(btnStop, LinearLayout.LayoutParams(dp(44), dp(44)))

        btnPen = iconButton(R.drawable.ic_edit, "Dibujar") { setDrawingEnabled(!drawingEnabled) }
        layout.addView(btnPen, LinearLayout.LayoutParams(dp(44), dp(44)))

        // Arrastrar desde la manija para mover el botón.
        var startX = 0
        var startY = 0
        var touchX = 0f
        var touchY = 0f
        handle.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = bubbleParams.x
                    startY = bubbleParams.y
                    touchX = e.rawX
                    touchY = e.rawY
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - touchX
                    val dy = e.rawY - touchY
                    if (abs(dx) > 2 || abs(dy) > 2) {
                        bubbleParams.x = startX + dx.roundToInt()
                        bubbleParams.y = startY + dy.roundToInt()
                        runCatching { wm.updateViewLayout(layout, bubbleParams) }
                    }
                }
            }
            true
        }
        return layout
    }

    private fun iconButton(icon: Int, desc: String, onClick: () -> Unit) = ImageButton(context).apply {
        setImageResource(icon)
        imageTintList = ColorStateList.valueOf(Color.WHITE)
        contentDescription = desc
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.TRANSPARENT)
        }
        setPadding(dp(10), dp(10), dp(10), dp(10))
        scaleType = ImageView.ScaleType.FIT_CENTER
        setOnClickListener { onClick() }
    }

    private fun setDrawingEnabled(enabled: Boolean) {
        drawingEnabled = enabled
        drawingParams.flags = if (enabled) {
            drawingParams.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        } else {
            drawingParams.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
        runCatching { wm.updateViewLayout(drawingView, drawingParams) }
        (btnPen.background as GradientDrawable).setColor(
            if (enabled) Color.parseColor("#D32F2F") else Color.TRANSPARENT
        )
        if (enabled) showToolbar() else hideToolbar()
    }

    // ---------- Barra de dibujo ----------

    private fun showToolbar() {
        if (toolbar != null) return
        val bar = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(6))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#E6212121"))
                cornerRadius = dp(16).toFloat()
            }
        }

        // Fila 1: colores + borrador
        val row1 = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        colorViews.clear()
        for (c in colors) {
            val swatch = View(context).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(c)
                }
                contentDescription = "Color"
                setOnClickListener {
                    drawingView.color = c
                    drawingView.eraser = false
                    refreshToolbar()
                }
            }
            row1.addView(swatch, LinearLayout.LayoutParams(dp(30), dp(30)).apply {
                setMargins(dp(4), dp(4), dp(4), dp(4))
            })
            colorViews.add(swatch)
        }
        val eraser = iconButton(R.drawable.ic_eraser, "Borrador") {
            drawingView.eraser = !drawingView.eraser
            refreshToolbar()
        }
        eraserButton = eraser
        row1.addView(eraser, LinearLayout.LayoutParams(dp(40), dp(40)))
        bar.addView(row1)

        // Fila 2: grosor + deshacer + borrar todo
        val row2 = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val seek = SeekBar(context).apply {
            max = 36
            progress = (drawingView.strokeWidthPx / density).roundToInt().coerceIn(2, 38) - 2
            progressTintList = ColorStateList.valueOf(Color.WHITE)
            thumbTintList = ColorStateList.valueOf(Color.WHITE)
            contentDescription = "Grosor"
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, value: Int, fromUser: Boolean) {
                    drawingView.strokeWidthPx = (value + 2) * density
                }
                override fun onStartTrackingTouch(sb: SeekBar) {}
                override fun onStopTrackingTouch(sb: SeekBar) {}
            })
        }
        row2.addView(seek, LinearLayout.LayoutParams(dp(170), dp(40)))
        row2.addView(
            iconButton(R.drawable.ic_undo, "Deshacer") { drawingView.undo() },
            LinearLayout.LayoutParams(dp(40), dp(40))
        )
        row2.addView(
            iconButton(R.drawable.ic_delete, "Borrar todo") { drawingView.clear() },
            LinearLayout.LayoutParams(dp(40), dp(40))
        )
        bar.addView(row2)

        val params = overlayParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(32)
        }
        wm.addView(bar, params)
        toolbar = bar
        refreshToolbar()
    }

    private fun hideToolbar() {
        toolbar?.let { runCatching { wm.removeView(it) } }
        toolbar = null
        eraserButton = null
    }

    private fun refreshToolbar() {
        for ((i, v) in colorViews.withIndex()) {
            val selected = !drawingView.eraser && colors[i] == drawingView.color
            (v.background as GradientDrawable).setStroke(
                if (selected) dp(3) else dp(1),
                if (selected) Color.WHITE else Color.parseColor("#757575")
            )
        }
        (eraserButton?.background as? GradientDrawable)?.setColor(
            if (drawingView.eraser) Color.parseColor("#D32F2F") else Color.TRANSPARENT
        )
    }
}
