package com.grabador.pantalla

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.view.MotionEvent
import android.view.View

/** Capa transparente donde el usuario dibuja con el dedo. */
class DrawingView(context: Context) : View(context) {

    private class Stroke(val path: Path, val paint: Paint)

    private val strokes = ArrayList<Stroke>()
    private var lastX = 0f
    private var lastY = 0f

    var color: Int = Color.RED
    var strokeWidthPx: Float = 12f
    var eraser: Boolean = false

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

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val x = event.x
        val y = event.y
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val path = Path().apply { moveTo(x, y) }
                strokes.add(Stroke(path, newPaint()))
                lastX = x
                lastY = y
            }
            MotionEvent.ACTION_MOVE -> {
                val path = strokes.lastOrNull()?.path ?: return true
                for (i in 0 until event.historySize) {
                    addPoint(path, event.getHistoricalX(i), event.getHistoricalY(i))
                }
                addPoint(path, x, y)
            }
            MotionEvent.ACTION_UP -> {
                val path = strokes.lastOrNull()?.path ?: return true
                // Un toque sin mover deja un punto.
                path.lineTo(x + 0.1f, y + 0.1f)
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
        for (s in strokes) canvas.drawPath(s.path, s.paint)
    }

    fun undo() {
        if (strokes.isNotEmpty()) {
            strokes.removeAt(strokes.size - 1)
            invalidate()
        }
    }

    fun clear() {
        strokes.clear()
        invalidate()
    }
}
