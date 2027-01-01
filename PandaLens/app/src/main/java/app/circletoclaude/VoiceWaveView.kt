package app.circletoclaude

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View

/** Five little bars that move with your voice. */
class VoiceWaveView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private val shape = floatArrayOf(0.45f, 0.8f, 1f, 0.7f, 0.4f)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.coral_a)
        strokeCap = Paint.Cap.ROUND
    }
    private var level = 0f

    /** [v] goes from 0 (silence) to 1 (loud). */
    fun setLevel(v: Float) {
        level += (v.coerceIn(0f, 1f) - level) * 0.6f
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val step = width / shape.size.toFloat()
        paint.strokeWidth = step * 0.5f
        val minHalf = paint.strokeWidth * 0.35f
        val maxHalf = height / 2f - paint.strokeWidth / 2f
        for (i in shape.indices) {
            val x = step * (i + 0.5f)
            val half = (maxHalf * shape[i] * (0.2f + 0.8f * level)).coerceAtLeast(minHalf)
            canvas.drawLine(x, height / 2f - half, x, height / 2f + half, paint)
        }
    }
}
