package ch.lkmc.shutterweave.camera

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PointF
import android.util.Size
import android.view.Gravity
import android.view.MotionEvent
import android.view.TextureView
import android.widget.FrameLayout
import ch.lkmc.shutterweave.AMBER
import ch.lkmc.shutterweave.dp
import kotlin.math.roundToInt

/** Fit the capture rectangle without stretching it. The grid and focus marker share its coordinates. */
class Finder(context: Context) : FrameLayout(context) {
    val texture = TextureView(context)
    private var aspect = .75f
    private var angle = 0
    private var sourceAspect = aspect
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private var marker: PointF? = null
    private val clear = Runnable { marker = null; invalidate() }
    var grid = false
        set(value) { field = value; invalidate() }

    init {
        addView(texture, LayoutParams(-1, -1, Gravity.CENTER))
        texture.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> transform() }
        texture.contentDescription = "Focus and meter"
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_UP) {
            marker = PointF(((event.x - texture.left) / texture.width).coerceIn(0f, 1f),
                ((event.y - texture.top) / texture.height).coerceIn(0f, 1f))
        }
        return super.dispatchTouchEvent(event)
    }

    fun focusPoint(): PointF {
        val p = marker ?: PointF(.5f, .5f)
        marker = p
        removeCallbacks(clear)
        postDelayed(clear, 1300)
        invalidate()
        return when (angle) {
            90 -> PointF(p.y, 1 - p.x)
            180 -> PointF(1 - p.x, 1 - p.y)
            270 -> PointF(1 - p.y, p.x)
            else -> p
        }
    }

    fun configure(source: Size, target: Size, sensor: Int) {
        val rotation = texture.display.rotation * 90
        angle = (sensor - rotation + 360) % 360
        fun ratio(size: Size) = if (angle % 180 == 0) size.width.toFloat() / size.height
                               else size.height.toFloat() / size.width
        sourceAspect = ratio(source)
        aspect = ratio(target)
        requestLayout()
        transform()
    }

    override fun onMeasure(w: Int, h: Int) {
        val width = MeasureSpec.getSize(w)
        val height = MeasureSpec.getSize(h)
        texture.layoutParams.width = minOf(width, (height * aspect).roundToInt())
        texture.layoutParams.height = minOf(height, (width / aspect).roundToInt())
        super.onMeasure(w, h)
    }

    private fun transform() {
        val w = texture.width.toFloat()
        val h = texture.height.toFloat()
        if (w <= 0 || h <= 0) return
        val rotation = (texture.display?.rotation ?: 0) * 90
        val rotated = rotation % 180 != 0
        val matrix = Matrix()
        matrix.postRotate(-rotation.toFloat(), w / 2, h / 2)
        matrix.postScale(maxOf(w, h * sourceAspect) / (if (rotated) h else w),
            maxOf(h, w / sourceAspect) / (if (rotated) w else h), w / 2, h / 2)
        texture.setTransform(matrix)
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        canvas.save()
        canvas.translate(texture.left.toFloat(), texture.top.toFloat())
        val w = texture.width.toFloat()
        val h = texture.height.toFloat()
        canvas.clipRect(0f, 0f, w, h)
        if (grid) {
            line.strokeWidth = resources.displayMetrics.density * .6f
            line.color = 0x88FFFFFF.toInt()
            line.setShadowLayer(2f, 0f, 0f, Color.BLACK)
            for (i in 1..2) {
                canvas.drawLine(w*i/3, 0f, w*i/3, h, line)
                canvas.drawLine(0f, h*i/3, w, h*i/3, line)
            }
        }
        marker?.let {
            val r = context.dp(28).toFloat()
            line.strokeWidth = context.dp(2).toFloat()
            line.color = AMBER
            canvas.drawRoundRect(it.x*w-r, it.y*h-r, it.x*w+r, it.y*h+r, 8f, 8f, line)
        }
        canvas.restore()
    }
}
