package ch.lkmc.shutterweave

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.SoundEffectConstants
import android.view.accessibility.AccessibilityNodeInfo
import android.os.Bundle
import android.view.animation.OvershootInterpolator
import android.widget.SeekBar
import kotlin.math.*

/**
 * A second hand while the shutter is open, a native seek bar after it closes.
 * Each column samples the same vertical bands of a cumulative preview. Shapes are
 * decorative. Only the positions of the rivets and the needle represent time.
 */
internal class LightLoom(context: Context) : SeekBar(context) {
    private val unit = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fabricHeight = context.dp(48)
    private var fabric: Bitmap? = null
    private val mesh = FloatArray((DIVISIONS + 1) * 4)
    private var tension = 0f
    private var spring: ValueAnimator? = null
    private val palette = mutableListOf<Column>()
    private class Column(val ms: Long, val colors: IntArray)

    private val padding = context.dp(22)
    private val span get() = width - padding * 2f
    private var dirty = true
    private var tracking = false
    private var needle = 0f
    private val positions = mutableListOf<Int>()
    private var snap: ValueAnimator? = null
    var onSeek: (Int, Boolean) -> Unit = { _, _ -> }

    init {
        thumb = null
        background = null
        setPadding(padding, 0, padding, 0)
        layoutDirection = LAYOUT_DIRECTION_LTR
        contentDescription = "Exposure previews"
        interactive(false)
        setOnSeekBarChangeListener(object : OnSeekBarChangeListener {
            override fun onStartTrackingTouch(bar: SeekBar) {
                snap?.cancel()
                tracking = true
                pull(1f)
                invalidate()
            }
            override fun onProgressChanged(bar: SeekBar, value: Int, manual: Boolean) {
                needle = value.toFloat()
                if (manual) onSeek(value, tracking)
                invalidate()
            }
            override fun onStopTrackingTouch(bar: SeekBar) {
                tracking = false
                pull(0f)
                playSoundEffect(SoundEffectConstants.CLICK)
                onSeek(progress, false)
                invalidate()
            }
        })
    }

    private fun pull(target: Float) {
        spring?.cancel()
        if (!ValueAnimator.areAnimatorsEnabled()) return
        spring = ValueAnimator.ofFloat(tension, target).apply {
            if (target == 0f) interpolator = OvershootInterpolator(1.6f)
            duration = if (target == 0f) 260 else 90
            addUpdateListener { tension = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    fun interactive(enabled: Boolean) {
        isEnabled = enabled
        isFocusable = enabled
        importantForAccessibility = if (enabled) IMPORTANT_FOR_ACCESSIBILITY_YES else IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun range(ms: Int) {
        max = ms.coerceAtLeast(1)
        dirty = true
    }

    fun showTime(ms: Int, settle: Boolean = false) {
        val from = needle
        snap?.cancel()
        progress = ms
        needle = progress.toFloat()
        if (settle && ValueAnimator.areAnimatorsEnabled() && from != needle) {
            snap = ValueAnimator.ofFloat(from, needle).apply {
                duration = 135
                addUpdateListener { needle = it.animatedValue as Float; invalidate() }
                start()
            }
        }
        invalidate()
    }

    fun mark(times: List<Int>) {
        positions.clear()
        positions.addAll(times)
        invalidate()
    }

    // TalkBack's default 5% step can snap right back onto the same recorded preview.
    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean {
        if (isEnabled) {
            val time = when (action) {
                AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> positions.firstOrNull { it > progress }
                AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> positions.lastOrNull { it < progress }
                else -> null
            }
            if (time != null) {
                onSeek(time, false)
                return true
            }
        }
        return super.performAccessibilityAction(action, arguments)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (!isEnabled) return super.onKeyDown(keyCode, event)
        val time = when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> positions.lastOrNull { it < progress } ?: 0
            KeyEvent.KEYCODE_DPAD_RIGHT -> positions.firstOrNull { it > progress } ?: max
            KeyEvent.KEYCODE_MOVE_HOME -> 0
            KeyEvent.KEYCODE_MOVE_END -> max
            else -> return super.onKeyDown(keyCode, event)
        }
        onSeek(time, false)
        return true
    }

    fun tick() {
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }

    fun sample(ms: Long, bitmap: Bitmap) {
        // Read a small, fixed grid. Favor colored light over gray midtones or clipped whites.
        val swatch = Bitmap.createScaledBitmap(bitmap, 48, THREADS, true)
        val colors = IntArray(THREADS)
        for (y in colors.indices) {
            var best = 0
            var score = -1
            for (x in 0 until swatch.width) {
                val pixel = swatch.getPixel(x, y)
                val r = Color.red(pixel)
                val g = Color.green(pixel)
                val b = Color.blue(pixel)
                val hi = maxOf(r, g, b)
                val light = hi + (hi - minOf(r, g, b)) * 2
                if (light > score) { score = light; best = pixel }
            }
            val hsv = FloatArray(3)
            Color.colorToHSV(best, hsv)
            if (hsv[1] < .14f) {
                hsv[0] = if (y < THREADS / 2) 201f else 35f
                hsv[1] = .3f
            }
            hsv[1] = (hsv[1] * 1.15f).coerceAtMost(.93f)
            hsv[2] = .54f + .46f * hsv[2]
            colors[y] = Color.HSVToColor(hsv)
        }
        palette.add(Column(ms, colors))
        dirty = true
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        dirty = true
    }

    // Rasterize only when the source changes. During a drag the mesh brings all
    // 24 strands through the eye without re-sampling the image or rebuilding paths.
    private fun spool() {
        dirty = false
        if (palette.isEmpty()) return
        val cloth = fabric?.takeIf { it.width == span.toInt() }
            ?: Bitmap.createBitmap(span.toInt(), fabricHeight, Bitmap.Config.ARGB_8888).also { fabric = it }
        cloth.eraseColor(Color.TRANSPARENT)
        val canvas = Canvas(cloth)
        val stops = FloatArray(palette.size) { palette[it].ms.toFloat() / max }
        val line = Path()
        paint.style = Paint.Style.STROKE
        for (i in 0 until THREADS) {
            line.rewind()
            val t = i.toFloat() / (THREADS - 1)
            val phase = t * PI
            for (j in 0..120) {
                val x = j / 120f
                val bend = 9 * sin(9 * x + phase * 1.4) + 4 * cos(16 * x - phase * .8)
                val y = (9 + t * 30 + bend * sqrt(sin(PI * x))).toFloat().coerceIn(1f, 47f)
                if (j == 0) line.moveTo(0f, unit * y) else line.lineTo(x * span, unit * y)
            }
            paint.color = palette.first().colors[i]
            paint.shader = if (palette.size < 2) null else LinearGradient(
                0f, 0f, span, 0f, IntArray(palette.size) { palette[it].colors[i] }, stops, Shader.TileMode.CLAMP
            )
            paint.alpha = 26
            paint.strokeWidth = 5.5f * unit
            canvas.drawPath(line, paint)
            paint.alpha = if (i % 4 == 0) 255 else 180
            paint.strokeWidth = if (i % 4 == 0) 1.35f * unit else .7f * unit
            canvas.drawPath(line, paint)
        }
        paint.shader = null
    }

    private fun drawThreads(canvas: Canvas, head: Float) {
        val cloth = fabric ?: return
        val center = fabricHeight * .5f
        val pinch = (if (isEnabled) .22f else .82f) + tension * .7f
        val spread = (42 + tension * 32) * unit
        val row = (DIVISIONS + 1) * 2
        for (i in 0..DIVISIONS) {
            val x = span * i / DIVISIONS
            val distance = (abs(x - head) / spread).coerceAtMost(1f)
            val ease = (1 - distance) * (1 - distance)
            val pull = center * pinch * ease
            mesh[2*i] = x
            mesh[2*i+1] = pull
            mesh[row+2*i] = x
            mesh[row+2*i+1] = fabricHeight - pull
        }
        canvas.save()
        canvas.clipRect(0f, 0f, if (isEnabled) span else head, fabricHeight.toFloat())
        paint.color = WHITE
        paint.isFilterBitmap = true
        canvas.drawBitmapMesh(cloth, DIVISIONS, 1, mesh, 0, null, 0, paint)
        if (isEnabled) {
            paint.color = 0xa80b1117.toInt()
            canvas.drawRect(head, 0f, span, fabricHeight.toFloat(), paint)
        }
        canvas.restore()
    }

    private fun scale(canvas: Canvas) {
        val d = unit
        val total = max / 1000f
        val step = STEPS.first { total / it <= span / (45 * d) || it == 60 }
        paint.textSize = 12 * d
        paint.textAlign = Paint.Align.CENTER
        fun tick(x: Float, text: String?) {
            paint.color = if (text != null) MUTED else 0xff688297.toInt()
            canvas.drawRect(x - .5f*d, 52*d, x + .5f*d, (if (text != null) 58 else 55)*d, paint)
            if (text != null) canvas.drawText(text, x, 71*d, paint)
        }
        tick(0f, "0")
        for (i in 1 until ceil(total).toInt()) {
            val x = span * i / total
            if (span - x > 3*d) tick(x, if (i % step == 0 && span - x >= 40*d) i.toString() else null)
        }
        val tenths = (total * 10).roundToInt()
        tick(span, if (tenths % 10 == 0) "${tenths / 10} s" else "${tenths / 10f} s")
        paint.color = WHITE
        for (ms in positions) canvas.drawCircle(ms.toFloat() / max * span, 48*d, 1.6f*d, paint)
    }

    override fun onDraw(canvas: Canvas) {
        if (span <= 0f) return
        if (dirty) spool()
        val head = needle / max * span
        val d = unit
        val center = fabricHeight * .5f
        canvas.save()
        canvas.translate(padding.toFloat(), d * 3)
        paint.style = Paint.Style.FILL
        paint.color = 0xff40505d.toInt()
        for (i in 0..4) {
            val y = (6 + i * 9) * d
            canvas.drawRect(0f, y, span, y + 1, paint)
        }
        drawThreads(canvas, head)
        scale(canvas)

        val grip = if (tracking || isFocused) 5f * d else 3f * d
        paint.color = 0xff0b1117.toInt()
        canvas.drawRoundRect(head - grip - d, -2*d, head + grip + d, 51*d, grip, grip, paint)
        paint.color = if (tracking || isFocused) WHITE else AMBER
        canvas.drawRoundRect(head - grip, -d, head + grip, 50*d, grip, grip, paint)
        paint.color = INK
        canvas.drawCircle(head, center, grip * .58f, paint)
        if (isFocused) {
            paint.color = AMBER
            paint.strokeWidth = d
            paint.style = Paint.Style.STROKE
            canvas.drawRoundRect(-padding + d, -2*d, span + padding - d, height - 4*d, 8*d, 8*d, paint)
        }
        canvas.restore()
    }

    private companion object {
        const val THREADS = 24
        const val DIVISIONS = 96
        val STEPS = intArrayOf(1, 2, 5, 10, 15, 30, 60)
    }
}
