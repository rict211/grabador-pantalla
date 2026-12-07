package com.grabador.pantalla

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View

/** Capa transparente donde el usuario dibuja con el dedo y coloca textos. */
class DrawingView(context: Context) : View(context) {

    private sealed class Item
    private class Stroke(val path: Path, val paint: Paint) : Item()
    private class TextItem(
        val text: String,
        var x: Float,
        var y: Float,
        val fill: Paint,
        val outline: Paint,
    ) : Item() {
        fun bounds(): RectF {
            val w = fill.measureText(text)
            val fm = fill.fontMetrics
            val pad = fill.textSize * 0.3f
            return RectF(x - pad, y + fm.ascent - pad, x + w + pad, y + fm.descent + pad)
        }
    }

    private val items = ArrayList<Item>()
    private val redoStack = ArrayList<Item>()
    private var lastX = 0f
    private var lastY = 0f
    private var currentStroke: Stroke? = null
    private var movingText: TextItem? = null

    var color: Int = Color.RED
    var strokeWidthPx: Float = 12f
    var eraser: Boolean = false

    /** Se llama cuando cambia lo que se puede deshacer o rehacer. */
    var onHistoryChanged: (() -> Unit)? = null

    val canUndo get() = items.isNotEmpty()
    val canRedo get() = redoStack.isNotEmpty()

    init {
        // Capa propia: el borrador (modo CLEAR) solo borra los trazos, no lo que hay debajo.
        setLayerType(LAYER_TYPE_HARDWARE, null)
    }

    private fun newPaint() = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
        if (eraser) {
            strokeWidth = strokeWidthPx * 3f
            color = Color.BLACK
            xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
        } else {
            strokeWidth = strokeWidthPx
            color = this@DrawingView.color
        }
    }

    private fun addItem(item: Item) {
        items.add(item)
        redoStack.clear()
        onHistoryChanged?.invoke()
    }

    /** Agrega un texto en el centro de la pantalla; luego se puede arrastrar con el dedo. */
    fun addText(text: String) {
        val density = resources.displayMetrics.density
        val size = maxOf(26f * density, strokeWidthPx * 3.5f)
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = this@DrawingView.color
            textSize = size
            typeface = Typeface.DEFAULT_BOLD
        }
        // Borde de contraste para que el texto se lea sobre cualquier fondo.
        val outline = Paint(fill).apply {
            style = Paint.Style.STROKE
            strokeWidth = size / 7f
            strokeJoin = Paint.Join.ROUND
            this.color = if (isLight(this@DrawingView.color)) Color.BLACK else Color.WHITE
        }
        val w = fill.measureText(text)
        val x = ((width - w) / 2f).coerceAtLeast(16f)
        val y = height / 2f
        addItem(TextItem(text, x, y, fill, outline))
        invalidate()
    }

    private fun isLight(c: Int): Boolean {
        val l = 0.299 * Color.red(c) + 0.587 * Color.green(c) + 0.114 * Color.blue(c)
        return l > 160
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val x = event.x
        val y = event.y
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // Si se toca un texto, se arrastra en lugar de dibujar.
                movingText = if (eraser) null else items.asReversed()
                    .firstOrNull { it is TextItem && it.bounds().contains(x, y) } as TextItem?
                if (movingText == null) {
                    val path = Path().apply { moveTo(x, y) }
                    currentStroke = Stroke(path, newPaint()).also { addItem(it) }
                }
                lastX = x
                lastY = y
            }
            MotionEvent.ACTION_MOVE -> {
                val text = movingText
                if (text != null) {
                    text.x += x - lastX
                    text.y += y - lastY
                    lastX = x
                    lastY = y
                } else {
                    val path = currentStroke?.path ?: return true
                    for (i in 0 until event.historySize) {
                        addPoint(path, event.getHistoricalX(i), event.getHistoricalY(i))
                    }
                    addPoint(path, x, y)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                // Un toque sin mover deja un punto.
                currentStroke?.path?.lineTo(x + 0.1f, y + 0.1f)
                currentStroke = null
                movingText = null
            }
        }
        invalidate()
        return true
    }

    private fun addPoint(path: Path, x: Float, y: Float) {
        path.quadTo(lastX, lastY, (x + lastX) / 2f, (y + lastY) / 2f)
        lastX = x
        lastY = y
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        for (item in items) {
            when (item) {
                is Stroke -> canvas.drawPath(item.path, item.paint)
                is TextItem -> {
                    canvas.drawText(item.text, item.x, item.y, item.outline)
                    canvas.drawText(item.text, item.x, item.y, item.fill)
                }
            }
        }
    }

    fun undo() {
        if (items.isNotEmpty()) {
            redoStack.add(items.removeAt(items.size - 1))
            invalidate()
            onHistoryChanged?.invoke()
        }
    }

    fun redo() {
        if (redoStack.isNotEmpty()) {
            items.add(redoStack.removeAt(redoStack.size - 1))
            invalidate()
            onHistoryChanged?.invoke()
        }
    }

    fun clear() {
        items.clear()
        redoStack.clear()
        currentStroke = null
        movingText = null
        invalidate()
        onHistoryChanged?.invoke()
    }
}
