package computer.bake.well.widget

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView

private const val FILL = FrameLayout.LayoutParams.MATCH_PARENT

// Hands a view over, if it can without detaching it from the window: a WebView would spend a tenth
// of
// a second rebuilding its GPU state.
internal open class Host(context: Context) : FrameLayout(context) {
    fun give(view: View, to: Host, width: Int = FILL, height: Int = FILL) {
        val params = LayoutParams(width, height)
        if (isAttachedToWindow && to.isAttachedToWindow) {
            detachViewFromParent(view)
            to.attachViewToParent(view, 0, params)
            view.requestLayout()
            invalidate()
            to.invalidate()
        } else {
            removeView(view)
            to.addView(view, 0, params)
        }
    }
}

// Shows a widget's screenshot, until a tap or a sideways drag brings the browser in to take over.
@SuppressLint("ViewConstructor")
internal class Slot(context: Context, private val widgets: Widgets) : Host(context) {
    private val still = ImageView(context).apply { scaleType = ImageView.ScaleType.MATRIX }
    private val held = ArrayList<MotionEvent>()
    private var live = false
    private var entering = false

    var widget: Widget? = null
        private set

    init {
        addView(still, LayoutParams(FILL, FILL))
    }

    fun show(next: Widget) {
        if (widget !== next) reset()
        widget = next
        still.setImageBitmap(next.shot)
    }

    fun rest() {
        still.setImageBitmap(widget?.shot)
        still.visibility = VISIBLE
        live = false
    }

    fun wake() {
        still.visibility = INVISIBLE
        live = true
        entering = false
        held.forEach { super.dispatchTouchEvent(it) }
        drop()
    }

    fun reset() {
        widgets.leave(this)
        drop()
        entering = false
        widget = null
    }

    fun claim() {
        parent.requestDisallowInterceptTouchEvent(true)
        if (!live) enter()
    }

    private fun enter() {
        if (entering) return
        entering = true
        widgets.enter(this)
    }

    private fun drop() {
        held.forEach(MotionEvent::recycle)
        held.clear()
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (live) {
            widgets.touched()
            return super.dispatchTouchEvent(event)
        }
        if (widget?.shot == null || widgets.gone) return false
        if (event.actionMasked == MotionEvent.ACTION_CANCEL && !entering) {
            drop()
            return true
        }
        held += MotionEvent.obtain(event)
        if (event.actionMasked == MotionEvent.ACTION_UP) enter()
        return true
    }
}
