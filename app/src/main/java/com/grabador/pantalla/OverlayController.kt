package com.grabador.pantalla

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.animation.ValueAnimator
import android.graphics.Typeface
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast
import android.widget.TextView
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Muestra sobre las demás apps: el botón flotante (pausa, detener, lápiz), la capa de
 * dibujo y la barra de herramientas de dibujo.
 */
class OverlayController(
    private val context: Context,
    private val onPauseToggle: () -> Unit,
    private val onStop: () -> Unit,
    private val elapsedMs: () -> Long,
) {
    private val wm = context.getSystemService(WindowManager::class.java)
    private val density = context.resources.displayMetrics.density

    private lateinit var drawingView: DrawingView
    private lateinit var drawingParams: WindowManager.LayoutParams
    private lateinit var bubble: LinearLayout
    private lateinit var bubbleParams: WindowManager.LayoutParams
    private lateinit var btnPause: ImageButton
    private lateinit var btnPen: ImageButton
    private lateinit var menu: LinearLayout
    private lateinit var timeText: TextView
    private lateinit var ballBackground: GradientDrawable
    private val ticker = Handler(Looper.getMainLooper())
    private var snapAnimator: ValueAnimator? = null
    private var paused = false
    private var toolbar: View? = null
    private var shown = false
    private var drawingEnabled = false
    private var drawingAttached = false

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
    private var undoButton: ImageButton? = null
    private var redoButton: ImageButton? = null
    private var textInput: View? = null

    private fun dp(v: Int) = (v * density).roundToInt()

    companion object {
        private const val BALL_DP = 60

        fun formatTime(ms: Long): String {
            val total = ms / 1000
            val h = total / 3600
            val m = (total % 3600) / 60
            val sec = total % 60
            return if (h > 0) String.format("%d:%02d:%02d", h, m, sec)
            else String.format("%02d:%02d", m, sec)
        }
    }

    private fun overlayParams(w: Int, h: Int, flags: Int) = WindowManager.LayoutParams(
        w, h,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        flags,
        PixelFormat.TRANSLUCENT
    )

    fun show() {
        if (shown) return
        shown = true

        // 1) Capa de dibujo. Solo se pone sobre la pantalla mientras el lápiz está activo,
        // para no bloquear los toques ni los menús de la app que se está grabando.
        drawingView = DrawingView(context).apply { strokeWidthPx = 6 * density }
        drawingParams = overlayParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        ).apply {
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }

        // 2) Botón flotante.
        bubble = buildBubble()
        bubbleParams = overlayParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = dp(200)
        }
        wm.addView(bubble, bubbleParams)
        startTicker()
    }

    fun hide() {
        if (!shown) return
        shown = false
        ticker.removeCallbacksAndMessages(null)
        hideTextInput()
        toolbar?.let { runCatching { wm.removeView(it) } }
        toolbar = null
        runCatching { wm.removeView(bubble) }
        if (drawingAttached) runCatching { wm.removeView(drawingView) }
        drawingAttached = false
    }

    fun setPaused(paused: Boolean) {
        if (!shown) return
        this.paused = paused
        btnPause.setImageResource(if (paused) R.drawable.ic_play else R.drawable.ic_pause)
        btnPause.contentDescription = if (paused) "Continuar" else "Pausar"
        ballBackground.setColor(Color.parseColor(if (paused) "#616161" else "#E53935"))
        updateTime()
    }

    // ---------- Bola flotante con el tiempo ----------

    private fun updateTime() {
        timeText.text = formatTime(elapsedMs())
        // En pausa el tiempo parpadea.
        timeText.alpha = if (paused && (SystemClock.uptimeMillis() / 600) % 2 == 0L) 0.3f else 1f
    }

    private fun startTicker() {
        ticker.post(object : Runnable {
            override fun run() {
                if (!shown) return
                updateTime()
                ticker.postDelayed(this, 300)
            }
        })
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildBubble(): LinearLayout {
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }

        // La bola: círculo rojo con el tiempo de grabación.
        ballBackground = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor("#E53935"))
            setStroke(dp(2), Color.WHITE)
        }
        timeText = TextView(context).apply {
            text = formatTime(0)
            setTextColor(Color.WHITE)
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        }
        val ball = FrameLayout(context).apply {
            background = ballBackground
            elevation = dp(6).toFloat()
            contentDescription = "Tiempo de grabación. Toca para ver los controles"
            addView(
                timeText,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            )
        }
        layout.addView(ball, LinearLayout.LayoutParams(dp(BALL_DP), dp(BALL_DP)).apply {
            setMargins(dp(4), dp(4), dp(4), dp(4))
        })

        // Menú que se abre al tocar la bola.
        menu = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#E6212121"))
                cornerRadius = dp(26).toFloat()
            }
            // Abierto al empezar, para que los controles estén a la vista.
            visibility = View.VISIBLE
        }
        btnPause = iconButton(R.drawable.ic_pause, "Pausar") { onPauseToggle() }
        menu.addView(btnPause, LinearLayout.LayoutParams(dp(44), dp(44)))
        val btnStop = iconButton(R.drawable.ic_stop, "Detener") { onStop() }
        btnStop.imageTintList = ColorStateList.valueOf(Color.parseColor("#FF5252"))
        menu.addView(btnStop, LinearLayout.LayoutParams(dp(44), dp(44)))
        btnPen = iconButton(R.drawable.ic_edit, "Dibujar") { setDrawingEnabled(!drawingEnabled) }
        menu.addView(btnPen, LinearLayout.LayoutParams(dp(44), dp(44)))
        layout.addView(menu, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(2) })

        // Tocar la bola abre o cierra el menú; arrastrarla la mueve y al soltarla se pega al borde.
        val slop = ViewConfiguration.get(context).scaledTouchSlop * 2
        var startX = 0
        var startY = 0
        var touchX = 0f
        var touchY = 0f
        var dragging = false
        ball.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    snapAnimator?.cancel()
                    startX = bubbleParams.x
                    startY = bubbleParams.y
                    touchX = e.rawX
                    touchY = e.rawY
                    dragging = false
                    ball.animate().scaleX(0.92f).scaleY(0.92f).setDuration(80).start()
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - touchX
                    val dy = e.rawY - touchY
                    if (!dragging && (abs(dx) > slop || abs(dy) > slop)) dragging = true
                    if (dragging) {
                        bubbleParams.x = startX + dx.roundToInt()
                        bubbleParams.y = max(0, startY + dy.roundToInt())
                        runCatching { wm.updateViewLayout(layout, bubbleParams) }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    ball.animate().scaleX(1f).scaleY(1f).setDuration(80).start()
                    if (dragging) {
                        snapToEdge()
                    } else if (e.actionMasked == MotionEvent.ACTION_UP) {
                        toggleMenu()
                    }
                }
            }
            true
        }
        return layout
    }

    private fun toggleMenu() {
        menu.visibility = if (menu.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        // Forzar que la ventana flotante cambie de tamaño para mostrar u ocultar el menú.
        bubble.post { runCatching { wm.updateViewLayout(bubble, bubbleParams) } }
    }

    private fun screenWidth(): Int =
        if (Build.VERSION.SDK_INT >= 30) wm.currentWindowMetrics.bounds.width()
        else context.resources.displayMetrics.widthPixels

    private fun snapToEdge() {
        val width = screenWidth()
        val w = bubble.width
        val target = if (bubbleParams.x + w / 2 < width / 2) 0 else width - w
        snapAnimator = ValueAnimator.ofInt(bubbleParams.x, target).apply {
            duration = 220
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                if (!shown) return@addUpdateListener
                bubbleParams.x = it.animatedValue as Int
                runCatching { wm.updateViewLayout(bubble, bubbleParams) }
            }
            start()
        }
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
        if (enabled) {
            if (!drawingAttached) {
                runCatching { wm.addView(drawingView, drawingParams) }
                drawingAttached = true
                // La bola tiene que quedar por encima de la capa de dibujo.
                runCatching {
                    wm.removeView(bubble)
                    wm.addView(bubble, bubbleParams)
                }
            }
        } else {
            // Al apagar el lápiz se borran los trazos y se quita la capa: la app de abajo
            // vuelve a recibir todos los toques con normalidad.
            drawingView.clear()
            if (drawingAttached) runCatching { wm.removeView(drawingView) }
            drawingAttached = false
        }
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
        row1.addView(
            iconButton(R.drawable.ic_text, "Agregar texto") { showTextInput() },
            LinearLayout.LayoutParams(dp(40), dp(40))
        )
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
        row2.addView(seek, LinearLayout.LayoutParams(dp(150), dp(40)))
        undoButton = iconButton(R.drawable.ic_undo, "Deshacer") { drawingView.undo() }
        row2.addView(undoButton, LinearLayout.LayoutParams(dp(40), dp(40)))
        redoButton = iconButton(R.drawable.ic_redo, "Rehacer") { drawingView.redo() }
        row2.addView(redoButton, LinearLayout.LayoutParams(dp(40), dp(40)))
        drawingView.onHistoryChanged = { refreshHistoryButtons() }
        row2.addView(
            iconButton(R.drawable.ic_delete, "Borrar todo") { drawingView.clear() },
            LinearLayout.LayoutParams(dp(40), dp(40))
        )
        bar.addView(row2)
        refreshHistoryButtons()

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
        hideTextInput()
        toolbar?.let { runCatching { wm.removeView(it) } }
        toolbar = null
        eraserButton = null
        undoButton = null
        redoButton = null
        drawingView.onHistoryChanged = null
    }

    private fun refreshHistoryButtons() {
        undoButton?.let { it.isEnabled = drawingView.canUndo; it.alpha = if (drawingView.canUndo) 1f else 0.35f }
        redoButton?.let { it.isEnabled = drawingView.canRedo; it.alpha = if (drawingView.canRedo) 1f else 0.35f }
    }

    // ---------- Texto ----------

    /** Muestra un cuadro para escribir; esta ventana sí recibe el teclado. */
    private fun showTextInput() {
        if (textInput != null) return
        val input = EditText(context).apply {
            hint = "Escribe el texto"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#9E9E9E"))
            backgroundTintList = ColorStateList.valueOf(Color.WHITE)
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_DONE
        }
        fun accept() {
            val text = input.text.toString().trim()
            hideTextInput()
            if (text.isNotEmpty()) {
                drawingView.eraser = false
                refreshToolbar()
                drawingView.addText(text)
                Toast.makeText(context, "Arrastra el texto con el dedo para moverlo", Toast.LENGTH_SHORT).show()
            }
        }
        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) { accept(); true } else false
        }
        val buttons = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        buttons.addView(textButton("Cancelar") { hideTextInput() })
        buttons.addView(textButton("Agregar") { accept() })

        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(8))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F2212121"))
                cornerRadius = dp(16).toFloat()
            }
            addView(input, LinearLayout.LayoutParams(dp(260), ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(buttons, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }
        val params = overlayParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            0
        ).apply {
            gravity = Gravity.CENTER
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
        }
        runCatching { wm.addView(box, params) }.onFailure { return }
        textInput = box
        input.requestFocus()
        input.postDelayed({
            context.getSystemService(InputMethodManager::class.java)
                .showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
        }, 150)
    }

    private fun hideTextInput() {
        val box = textInput ?: return
        context.getSystemService(InputMethodManager::class.java)
            .hideSoftInputFromWindow(box.windowToken, 0)
        runCatching { wm.removeView(box) }
        textInput = null
    }

    private fun textButton(label: String, onClick: () -> Unit) = Button(context).apply {
        text = label
        setTextColor(Color.WHITE)
        setBackgroundColor(Color.TRANSPARENT)
        setOnClickListener { onClick() }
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
