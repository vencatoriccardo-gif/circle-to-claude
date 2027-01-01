package app.circletoclaude

import android.content.Context
import android.util.AttributeSet
import android.widget.ScrollView

/** A ScrollView that never grows taller than [maxHeight] (at first ~40% of the screen). */
class MaxHeightScrollView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : ScrollView(context, attrs) {

    val normalMax = (resources.displayMetrics.heightPixels * 0.4f).toInt()

    var maxHeight = normalMax
        set(value) {
            if (field == value) return
            field = value
            requestLayout()
        }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(maxHeight, MeasureSpec.AT_MOST))
    }
}
