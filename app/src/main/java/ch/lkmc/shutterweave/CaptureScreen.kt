package ch.lkmc.shutterweave

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import ch.lkmc.shutterweave.core.CaptureMode
import ch.lkmc.shutterweave.core.ExposureHistory
import java.util.Locale
import java.util.function.Consumer
import kotlin.math.roundToInt

/** Only the main thread touches the viewfinder and the review controls. */
class CaptureScreen(
    private val activity: Activity,
    private val mode: CaptureMode,
    private val duration: Int,
    stopCapture: Runnable,
    private val save: Consumer<Boolean>,
    private val share: Consumer<Uri>,
    private val demo: Boolean
) {
    val image = ImageView(activity).apply {
        contentDescription = "Photo in progress"
        scaleType = ImageView.ScaleType.FIT_CENTER
        setBackgroundColor(0xff000000.toInt())
    }
    private val previous = ImageView(activity).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
    private val stage = FrameLayout(activity).apply { addView(image); addView(previous) }
    private val headline = activity.label("Metering…", 21)
    private val detail = activity.label("Keep the phone still", 14, MUTED)
    private val previewDetail = activity.label(
        if (demo) "Simulated traffic" else "Saved photo unchanged", 14, MUTED
    ).apply { visibility = View.GONE }
    private val footer = activity.column().apply {
        gravity = Gravity.CENTER
        setPadding(activity.dp(12), activity.dp(6), activity.dp(12), activity.dp(12))
    }
    private val actions = activity.column()
    private val stop = Shutter(activity, true)
    private val loom = LightLoom(activity)
    private val history = ExposureHistory<Bitmap>()
    private val tools = activity.row()
    private val gallery = activity.icon(R.drawable.ic_gallery, "Gallery") { last?.let { activity.openPhoto(it) } }
    private val send = activity.icon(R.drawable.ic_share, "Share") { last?.let { share.accept(it) } }
    private val restore = activity.action(
        if (activity.resources.configuration.fontScale > 1.3f) "Final" else "Final photo"
    ) { restorePhoto() }
    private val play = activity.action("Replay") { togglePlayback() }
    private val next = activity.action("Take another", true) { takeAnother() }
    private val buttons = activity.row().apply {
        gravity = Gravity.CENTER
        minimumHeight = activity.dp(84)
        add(play, 0, WRAP, 1f)
        add(View(activity), activity.dp(10), 1)
        add(next, 0, WRAP, 1f)
    }
    private val ultraCopy = activity.action("Save Ultra HDR test copy") { save.accept(true) }
    private var capturing = true
    private var startNs = 0L
    private var summary = ""
    private var resultTitle = ""
    private var ultraAllowed = false
    private var last: Uri? = null
    private var lastIsUltra = false
    private var finalPhoto: Bitmap? = null
    private var selected = -1
    private var playing = false
    private var playStart = 0L
    private var playFrom = 0
    private var lastTenth = -1

    private val tick = object : Runnable {
        override fun run() {
            if (!capturing || !headline.isAttachedToWindow) return
            val elapsed = ((SystemClock.elapsedRealtimeNanos() - startNs) / 1_000_000L)
                .coerceIn(0L, duration * 1000L).toInt()
            stop.progress = elapsed.toFloat() / loom.max
            loom.showTime(elapsed)
            if (elapsed / 100 != lastTenth) {
                lastTenth = elapsed / 100
                headline.text = String.format(Locale.getDefault(), "%.1f / %d s", lastTenth / 10.0, duration)
            }
            if (elapsed < loom.max) headline.postOnAnimation(this)
        }
    }

    init {
        with(activity) {
            val root = column()
            val top = row().apply { setPadding(dp(4), dp(4), dp(8), dp(4)) }
            top.add(icon(R.drawable.ic_back, "Back") { leave() }, dp(48), dp(48))
            top.add(label(if (demo) "Tokyo · Demo" else mode.title, 18).apply {
                maxLines = 2
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
            }, 0, WRAP, 1f)
            tools.add(gallery, dp(48), dp(48))
            tools.add(send, dp(48), dp(48))
            tools.add(restore, WRAP)
            tools.visibility = View.GONE
            top.add(tools, WRAP)
            root.add(top)
            footer.add(headline)
            // Keep multi-line HDR summaries measured while looking at earlier previews.
            footer.add(FrameLayout(this).apply {
                addView(detail, FrameLayout.LayoutParams(FILL, WRAP, Gravity.CENTER))
                addView(previewDetail, FrameLayout.LayoutParams(FILL, WRAP, Gravity.CENTER))
            })
            loom.range(duration * 1000)
            footer.add(loom, FILL, dp(80))
            footer.add(stop, dp(84), dp(84))
            footer.add(actions)
            root.add(workspace(stage, footer), FILL, 0, 1f)
            SystemInsets.pad(root)
            setContentView(root)
        }
        stop.setOnClickListener {
            processing()
            stopCapture.run()
        }
        loom.onSeek = { ms, dragging ->
            pause()
            val i = history.nearest(ms.toLong())
            if (ms == loom.max || loom.max - ms < ms - history.timeMs(i)) {
                if (selected >= 0) {
                    loom.tick()
                    restorePhoto(moveNeedle = false)
                }
                if (!dragging) loom.showTime(loom.max, settle = true)
            } else {
                if (i != selected) {
                    loom.tick()
                    select(i, animate = false)
                }
                if (!dragging) loom.showTime(history.timeMs(i).toInt(), settle = true)
            }
        }
    }

    fun leave() {
        if (selected >= 0) return restorePhoto()
        if (capturing && startNs != 0L && !demo) {
            stop.performClick()
            return
        }
        if (finalPhoto == null || last != null || demo) return activity.finish()
        AlertDialog.Builder(activity).setTitle("Discard unsaved photo?")
            .setPositiveButton("Discard") { _, _ -> activity.finish() }
            .setNegativeButton("Keep reviewing", null).show()
    }

    fun attachPreview(view: android.view.TextureView) {
        stage.addView(view, 0)
        image.setBackgroundColor(0)
    }

    fun start(firstReceiptNs: Long) {
        if (!capturing || startNs != 0L) return
        startNs = firstReceiptNs
        tick.run()
    }

    fun progress(matched: Int) {
        if (capturing && startNs != 0L) detail.text = "$matched matched frames"
    }

    fun preview(bitmap: Bitmap, ms: Long) {
        if (!capturing) return
        display(bitmap, true)
        if (demo) detail.text = "Simulated traffic"
        if (ms !in 0L until loom.max.toLong() || (history.size > 0 && ms <= history.timeMs(history.size - 1))) return
        history.add(ms, bitmap)
        loom.sample(ms, bitmap)
    }

    private fun display(bitmap: Bitmap, animate: Boolean) {
        previous.animate().cancel()
        previous.alpha = 0f
        if (animate && image.drawable != null && android.animation.ValueAnimator.areAnimatorsEnabled()) {
            previous.setImageDrawable(image.drawable)
            previous.alpha = 1f
            previous.animate().alpha(0f).setDuration(155).withEndAction { previous.setImageDrawable(null) }
        } else previous.setImageDrawable(null)
        image.setImageBitmap(bitmap)
    }

    fun processing() {
        capturing = false
        image.setBackgroundColor(0xff000000.toInt())
        headline.removeCallbacks(tick)
        stop.visibility = View.GONE
        headline.text = "Finishing photo…"
        detail.text = "Keep Shutterweave open"
    }

    fun failed(reason: String) {
        processing()
        loom.visibility = View.GONE
        previous.animate().cancel()
        previous.setImageDrawable(null)
        image.setImageDrawable(null)
        headline.text = "No photo saved"
        detail.text = reason
        actions.removeAllViews()
        actions.add(activity.action("Back to camera", true) { activity.finish() })
    }

    fun result(bitmap: Bitmap, description: String, canExportUltra: Boolean, autoSave: Boolean, elapsedMs: Long) {
        processing()
        finalPhoto = bitmap
        summary = description
        ultraAllowed = canExportUltra
        display(bitmap, true)
        image.contentDescription = "Finished photo"
        if (history.size == 0) loom.visibility = View.GONE
        val end = if (history.size == 0) 1 else history.timeMs(history.size - 1).toInt() + 1
        loom.range(maxOf(elapsedMs.toInt(), end))
        loom.showTime(loom.max)
        loom.sample(loom.max.toLong(), bitmap)
        loom.mark(List(history.size) { history.timeMs(it).toInt() } + loom.max)
        if (demo) review("Light Trails") else if (autoSave) save.accept(false) else review("Unsaved photo")
    }

    fun saving() {
        headline.text = "Saving…"
        detail.text = summary
        loom.interactive(false)
        tools.visibility = View.GONE
        actions.removeAllViews()
    }

    fun saved(uri: Uri, ultra: Boolean) {
        last = uri
        lastIsUltra = ultra
        activity.getSharedPreferences("camera", Context.MODE_PRIVATE).edit().putString("recent", uri.toString()).apply()
        review(if (ultra) "Ultra HDR copy saved" else "Photo saved")
    }

    fun saveFailed(ultra: Boolean, problem: String) {
        review(if (ultra) "HDR copy failed" else "Save failed")
        detail.text = if (last == null) problem else "The original JPEG is still saved. $problem"
    }

    private fun review(title: String) = with(activity) {
        resultTitle = title
        actions.removeAllViews()
        if (last == null && !demo) {
            headline.text = title
            detail.text = summary
            actions.add(action("Save photo", true) { save.accept(false) })
            actions.add(View(this), FILL, dp(8))
            actions.add(action("Discard and return") { leave() })
            return@with
        }
        val canReplay = history.size > 0
        loom.interactive(canReplay)
        play.visibility = if (canReplay) View.VISIBLE else View.GONE
        actions.add(buttons)
        actions.add(ultraCopy)
        restorePhoto()
    }

    private fun restorePhoto(moveNeedle: Boolean = true) {
        pause()
        selected = -1
        if (moveNeedle) loom.showTime(loom.max)
        display(finalPhoto!!, false)
        headline.text = resultTitle
        loom.contentDescription = "Rewind exposure, final photo"
        detail.text = summary
        detail.visibility = View.VISIBLE
        previewDetail.visibility = View.INVISIBLE
        play.text = "Replay"
        next.text = if (demo) "Camera" else "Take another"
        tools.visibility = if (demo) View.GONE else View.VISIBLE
        restore.visibility = View.GONE
        gallery.visibility = View.VISIBLE
        send.visibility = View.VISIBLE
        ultraCopy.visibility = if (ultraAllowed && !lastIsUltra) View.VISIBLE else View.GONE
        image.contentDescription = if (demo) "Simulated light trails" else "Inspect saved photo"
        image.setOnClickListener(if (demo) null else View.OnClickListener { last?.let { activity.inspectPhoto(it) } })
        image.isClickable = !demo
        image.isFocusable = !demo
    }

    private fun seconds() = (history.timeMs(selected) / 1000f).roundToInt().coerceIn(1, 60)

    private fun select(index: Int, animate: Boolean) {
        if (selected != index) display(history.at(index), animate)
        selected = index
        headline.text = String.format(Locale.getDefault(), "Preview · %.1f s", history.timeMs(index) / 1000.0)
        loom.contentDescription = "Rewind exposure, ${headline.text}"
        detail.visibility = View.INVISIBLE
        previewDetail.visibility = View.VISIBLE
        image.contentDescription = "Show final photo"
        image.isFocusable = true
        image.setOnClickListener { restorePhoto() }
        tools.visibility = View.VISIBLE
        restore.visibility = View.VISIBLE
        gallery.visibility = View.GONE
        send.visibility = View.GONE
        if (ultraAllowed && !lastIsUltra) ultraCopy.visibility = View.INVISIBLE
        play.text = if (playing) "Pause" else "Play"
        next.text = if (!playing) "Use ${seconds()} s next" else if (demo) "Camera" else "Take another"
    }

    private fun takeAnother() {
        if (selected >= 0 && !playing) {
            activity.setResult(Activity.RESULT_OK, Intent().putExtra(ProbeActivity.EXTRA_DURATION, seconds())
                .putExtra(ProbeActivity.EXTRA_MODE, mode.name))
        }
        activity.finish()
    }

    private val playback = object : Runnable {
        override fun run() {
            if (!playing) return
            val elapsed = SystemClock.elapsedRealtime() - playStart
            val ms = playFrom + elapsed * loom.max / minOf(loom.max, 5000)
            if (ms >= loom.max) return restorePhoto()
            loom.showTime(ms.toInt())
            var index = selected
            while (index + 1 < history.size && history.timeMs(index + 1) <= ms) index++
            if (index != selected) select(index, animate = true)
            loom.postOnAnimation(this)
        }
    }

    private fun togglePlayback() {
        if (playing) {
            pause()
            loom.showTime(history.timeMs(selected).toInt(), settle = true)
            return
        }
        playStart = SystemClock.elapsedRealtime()
        playFrom = if (selected < 0) 0 else history.timeMs(selected).toInt()
        playing = true
        select(if (selected < 0) 0 else selected, animate = false)
        loom.postOnAnimation(playback)
    }

    fun pause() {
        if (!playing) return
        playing = false
        loom.removeCallbacks(playback)
        select(selected, animate = false)
    }
}
