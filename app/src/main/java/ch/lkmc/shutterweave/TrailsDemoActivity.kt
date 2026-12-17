package ch.lkmc.shutterweave

import android.app.Activity
import android.graphics.*
import android.os.Bundle
import android.os.SystemClock
import ch.lkmc.shutterweave.core.CaptureMode

/** A generated night scene for trying the same review controls without a tripod or permission. */
class TrailsDemoActivity : Activity() {
    private lateinit var screen: CaptureScreen
    private lateinit var scene: Bitmap
    private var start = 0L
    private var done = false
    private val frame = object : Runnable {
        override fun run() {
            val ms = SystemClock.elapsedRealtime() - start
            if (ms >= LENGTH) return finishScene()
            screen.preview(render(ms), ms)
            screen.image.postDelayed(this, 250)
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val plate = BitmapFactory.decodeResource(resources, R.drawable.tokyo)
        scene = Bitmap.createScaledBitmap(plate, 340, 510, true)
        screen = CaptureScreen(this, CaptureMode.LIGHT_TRAILS, 4, ::finishScene, {}, {}, true)
        screen.image.post {
            start = SystemClock.elapsedRealtime()
            screen.start(SystemClock.elapsedRealtimeNanos())
            frame.run()
        }
    }

    override fun onPause() {
        screen.pause()
        if (!done && start != 0L) finishScene()
        super.onPause()
    }

    private fun finishScene() {
        done = true
        screen.image.removeCallbacks(frame)
        val ms = (SystemClock.elapsedRealtime() - start).coerceIn(1, LENGTH)
        screen.result(render(ms), "Drag the threads to rewind", false, false, ms)
    }

    private fun render(ms: Long): Bitmap {
        val bitmap = scene.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(bitmap)
        canvas.scale(bitmap.width / 1024f, bitmap.height / 1536f)
        val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            blendMode = BlendMode.PLUS
        }
        fun lane(path: Path, color: Int, offset: Float, rate: Float, outgoing: Boolean) {
            val track = PathMeasure(path, false)
            val distance = (ms.toFloat() / LENGTH * rate + .03f).coerceAtMost(1 - offset)
            val lo = if (outgoing) 1 - offset - distance else offset
            val streak = Path()
            track.getSegment(lo * track.length, (lo + distance) * track.length, streak, true)
            pen.color = color
            for ((width, alpha) in listOf(74f to 12, 37f to 24, 17f to 55, 8f to 138, 4.5f to 250)) {
                pen.strokeWidth = width
                pen.alpha = alpha
                canvas.drawPath(streak, pen)
            }
        }
        for (gap in listOf(-1f, 1f)) {
            lane(Path().apply {
                moveTo(580f, 679f)
                cubicTo(822f, 772f, 487f + gap*24, 718f, 274f + gap*45, 921f)
                quadTo(149f + gap*52, 1035f, -100f + gap*90, 1490f)
            }, 0xfffa2111.toInt(), 0f, 1.12f, true)
            lane(Path().apply {
                moveTo(593f, 679f)
                cubicTo(853f, 791f, 429f + gap*27, 708f, 404f + gap*42, 1030f)
                lineTo(320f + gap*82, 1540f)
            }, 0xfffb410e.toInt(), .08f, .72f, true)
            lane(Path().apply {
                moveTo(597f, 679f)
                cubicTo(840f, 770f, 496f + gap*13, 698f, 592f + gap*32, 954f)
                lineTo(800f + gap*85, 1550f)
            }, 0xff90dfff.toInt(), 0f, 1f, false)
            lane(Path().apply {
                moveTo(718f, 746f)
                cubicTo(595f + gap*10, 817f, 695f + gap*40, 906f, 1095f + gap*60, 1280f)
            }, 0xffffd298.toInt(), .12f, .7f, false)
        }
        return bitmap
    }

    private companion object {
        const val LENGTH = 4000L
    }
}
