package app.circletoclaude

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.hypot

/**
 * Shows the frozen screenshot and lets the user draw a circle (or scribble) on it.
 * When the finger lifts, the bounding box of the drawing becomes the selection.
 */
@SuppressLint("ViewConstructor")
class SelectionView(
    context: Context,
    private val shot: Bitmap,
    private val onDrawStart: () -> Unit,
    private val onSelected: (Rect) -> Unit,
) : View(context) {

    private val d = resources.displayMetrics.density
    private val path = Path()
    private val hole = Path()
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var startX = 0f
    private var startY = 0f
    private var announced = false
    private var drawing = false
    private var selection: RectF? = null
    private val dst = Rect()

    private val dimPaint = Paint().apply { color = Color.argb(125, 10, 24, 22) }

    // The line you draw: white, with a teal-to-lavender glow around it.
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 15 * d
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 6 * d
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.WHITE
    }

    private val selPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4 * d
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val gradient = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), TEAL, LAVENDER, Shader.TileMode.CLAMP)
        glowPaint.shader = gradient
        selPaint.shader = gradient
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        dst.set(0, 0, width, height)
        canvas.drawBitmap(shot, null, dst, null)

        val sel = selection
        if (sel == null) {
            canvas.drawRect(0f, 0f, w, h, dimPaint)
        } else {
            canvas.save()
            hole.rewind()
            hole.addRoundRect(sel, 18 * d, 18 * d, Path.Direction.CW)
            canvas.clipOutPath(hole)
            canvas.drawRect(0f, 0f, w, h, dimPaint)
            canvas.restore()
            canvas.drawRoundRect(sel, 18 * d, 18 * d, selPaint)
        }
        if (drawing) {
            canvas.drawPath(path, glowPaint)
            canvas.drawPath(path, strokePaint)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                path.reset()
                path.moveTo(e.x, e.y)
                startX = e.x
                startY = e.y
                announced = false
                drawing = true
                invalidate()
            }

            MotionEvent.ACTION_MOVE -> if (drawing) {
                for (i in 0 until e.historySize) {
                    path.lineTo(e.getHistoricalX(i), e.getHistoricalY(i))
                }
                path.lineTo(e.x, e.y)
                // A simple tap is not a circle: react only once the finger really moves.
                if (!announced && hypot(e.x - startX, e.y - startY) > slop) {
                    announced = true
                    onDrawStart()
                }
                invalidate()
            }

            MotionEvent.ACTION_UP -> if (drawing) {
                drawing = false
                val b = RectF()
                path.computeBounds(b, true)
                path.reset()
                // Ignore taps / tiny marks
                if (b.width() < 32 * d && b.height() < 32 * d) {
                    invalidate()
                    return true
                }
                b.inset(-8 * d, -8 * d)
                if (!b.intersect(0f, 0f, width.toFloat(), height.toFloat())) {
                    invalidate()
                    return true
                }
                selection = b
                invalidate()
                onSelected(toBitmapRect(b))
            }

            MotionEvent.ACTION_CANCEL -> {
                drawing = false
                path.reset()
                invalidate()
            }
        }
        return true
    }

    /** Converts view coordinates to screenshot pixel coordinates. */
    private fun toBitmapRect(r: RectF): Rect {
        val sx = shot.width / width.toFloat()
        val sy = shot.height / height.toFloat()
        val left = (r.left * sx).toInt().coerceIn(0, shot.width - 1)
        val top = (r.top * sy).toInt().coerceIn(0, shot.height - 1)
        val right = (r.right * sx).toInt().coerceIn(left + 1, shot.width)
        val bottom = (r.bottom * sy).toInt().coerceIn(top + 1, shot.height)
        return Rect(left, top, right, bottom)
    }

    companion object {
        val TEAL = Color.rgb(94, 201, 189)
        val LAVENDER = Color.rgb(176, 156, 240)
    }
}
