package ch.lkmc.shutterweave

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.LinearGradient
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import ch.lkmc.shutterweave.core.CaptureMode
import kotlin.math.roundToInt

internal const val INK = 0xFF15222E.toInt()
internal const val WHITE = 0xFFF3F6F8.toInt()
internal const val MUTED = 0xFFB0C1CE.toInt()
internal const val AMBER = 0xFFFFD386.toInt()
internal const val STOP = 0xFFFF816E.toInt()
internal const val FILL = ViewGroup.LayoutParams.MATCH_PARENT
internal const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

internal val CaptureMode.title get() = when (this) {
    CaptureMode.NIGHT_HDR -> "Night HDR"
    CaptureMode.LONG_EXPOSURE -> "Long Exposure"
    CaptureMode.LIGHT_TRAILS -> "Light Trails"
}

internal fun Context.dp(value: Int) = (resources.displayMetrics.density * value).roundToInt()
internal fun Context.column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
internal fun Context.row() = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
internal fun LinearLayout.add(v: View, width: Int = FILL, height: Int = WRAP, weight: Float = 0f) =
    addView(v, LinearLayout.LayoutParams(width, height, weight))

internal fun Context.label(value: String, sp: Int, color: Int = WHITE) = TextView(this).apply {
    text = value
    textSize = sp.toFloat()
    setTextColor(color)
    gravity = Gravity.CENTER
    includeFontPadding = false
    setPadding(dp(4), dp(4), dp(4), dp(4))
}

internal fun Context.surface(color: Int, radius: Int) = GradientDrawable().also {
    it.setColor(color)
    it.cornerRadius = dp(radius).toFloat()
}

internal fun Context.feedback(color: Int = 0, radius: Int = 12) =
    RippleDrawable(ColorStateList.valueOf(0x55FFD386), surface(color, radius), surface(WHITE, radius))

internal fun Context.icon(id: Int, name: String, action: () -> Unit) = ImageButton(this).apply {
    setImageResource(id)
    contentDescription = name
    tooltipText = name
    background = feedback(radius = 24)
    minimumWidth = dp(48)
    minimumHeight = dp(48)
    setOnClickListener { action() }
}

internal fun Context.action(value: String, primary: Boolean = false, click: () -> Unit) = Button(this).apply {
    text = value
    textSize = 15f
    isAllCaps = false
    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    minHeight = dp(48)
    minimumHeight = dp(48)
    setPadding(dp(12), dp(8), dp(12), dp(8))
    setTextColor(if (primary) INK else WHITE)
    stateListAnimator = null
    background = feedback(if (primary) AMBER else INK, 24)
    setOnClickListener { click() }
}

/** The stop target stays inside the same ring as the shutter. The arc follows elapsed capture time. */
internal class Shutter(context: Context, private val stop: Boolean = false) : ImageButton(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private lateinit var cap: Shader
    private lateinit var bezel: Shader
    var cancelling = false
    var progress = 0f
        set(value) { field = value.coerceIn(0f, 1f); invalidate() }

    init {
        background = context.feedback(radius = 48)
        contentDescription = if (stop) "Stop capture" else "Take photo"
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w == 0 || h == 0) return
        cap = RadialGradient(-w * .08f, -h * .12f, h * .51f, intArrayOf(
            0xfffffcf5.toInt(), 0xffe9ecf0.toInt(), 0xff9facb7.toInt()
        ), floatArrayOf(0f, .8f, 1f), Shader.TileMode.CLAMP)
        bezel = LinearGradient(-w * .4f, -h * .4f, w * .4f, h * .4f, intArrayOf(
            WHITE, 0xff58687a.toInt(), 0xff273443.toInt(), MUTED
        ), null, Shader.TileMode.CLAMP)
    }

    override fun onDraw(canvas: Canvas) {
        val d = resources.displayMetrics.density
        val r = minOf(width, height) / 2f - 3*d
        val active = stop || cancelling
        canvas.save()
        canvas.translate(width / 2f, height / 2f)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2*d
        paint.shader = bezel
        canvas.drawCircle(0f, 0f, r, paint)
        paint.shader = null
        paint.color = AMBER
        paint.strokeWidth = 3*d
        canvas.drawArc(-r, -r, r, r, -90f, 360 * progress, false, paint)
        canvas.save()
        for (i in 0 until 60) {
            val major = i % 5 == 0
            paint.color = when {
                i < progress * 60 || (i == 0 && !active) -> AMBER
                major -> MUTED
                else -> 0xff586979.toInt()
            }
            paint.strokeWidth = if (major) 1.6f*d else d
            canvas.drawLine(0f, 3*d-r, 0f, (if (major) 7 else 5)*d-r, paint)
            canvas.rotate(6f)
        }
        canvas.restore()
        paint.style = Paint.Style.FILL
        val face = r - (if (isPressed) 12 else 9)*d
        paint.color = if (active) INK else AMBER
        if (!active && !isPressed && !isFocused) paint.shader = cap
        canvas.drawCircle(0f, 0f, face, paint)
        paint.shader = null
        if (active) {
            paint.color = if (isPressed || isFocused) WHITE else STOP
            val half = face * .48f
            canvas.drawRoundRect(-half, -half, half, half, 4*d, 4*d, paint)
        }
        canvas.restore()
    }
}

/** Keep controls beside the finder on a wide screen. Only the controls scroll at large text sizes. */
internal fun Activity.workspace(finder: View, controls: View): LinearLayout {
    val wide = resources.configuration.run { screenWidthDp > screenHeightDp && screenWidthDp >= 560 }
    val strip = ScrollView(this).apply {
        isFillViewport = true
        addView(controls, ViewGroup.LayoutParams(FILL, WRAP))
    }
    return if (wide) row().apply {
        add(finder, 0, FILL, 1f)
        add(strip, dp(minOf(380, resources.configuration.screenWidthDp / 2)), FILL)
    } else object : LinearLayout(this) {
        init {
            orientation = VERTICAL
            add(finder, FILL, 0, 1f)
            add(strip)
        }
        override fun onMeasure(w: Int, h: Int) {
            // Always leave room to compose a photo, including at 200% system text.
            val cap = (MeasureSpec.getSize(h) * .60).roundToInt()
            strip.measure(w, MeasureSpec.makeMeasureSpec(cap, MeasureSpec.AT_MOST))
            strip.layoutParams.height = strip.measuredHeight
            super.onMeasure(w, h)
        }
    }
}

internal fun Activity.openPhoto(uri: android.net.Uri) {
    try {
        startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW)
            .setDataAndType(uri, "image/jpeg").addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION))
    } catch (_: android.content.ActivityNotFoundException) {
        android.app.AlertDialog.Builder(this).setMessage("No gallery app is available. Find the photo in Pictures/Shutterweave.")
            .setPositiveButton("Close", null).show()
    }
}
