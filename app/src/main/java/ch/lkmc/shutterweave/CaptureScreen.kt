package ch.lkmc.shutterweave

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import ch.lkmc.shutterweave.core.CaptureMode
import java.util.Locale
import java.util.function.Consumer

/** Only the main thread touches the viewfinder and the review controls. */
class CaptureScreen(
    private val activity: Activity,
    mode: CaptureMode,
    private val duration: Int,
    stopCapture: Runnable,
    private val save: Consumer<Boolean>,
    private val share: Consumer<Uri>
) {
    val image = ImageView(activity).apply {
        contentDescription = "Photo in progress"
        scaleType = ImageView.ScaleType.FIT_CENTER
        setBackgroundColor(0xff000000.toInt())
    }
    private val stage = FrameLayout(activity).apply { addView(image) }
    private val headline = activity.label("Metering…", 26)
    private val detail = activity.label("Keep the phone still", 15, MUTED)
    private val footer = activity.column().apply {
        gravity = Gravity.CENTER
        setPadding(activity.dp(14), activity.dp(10), activity.dp(14), activity.dp(18))
    }
    private val actions = activity.column()
    private val stop = Shutter(activity, true)
    private var capturing = true
    private var startNs = 0L
    private var summary = ""
    private var ultraAllowed = false
    private var last: Uri? = null
    private var lastIsUltra = false
    private val tick = object : Runnable {
        override fun run() {
            if (!capturing || !headline.isAttachedToWindow) return
            val elapsed = ((SystemClock.elapsedRealtimeNanos() - startNs) / 1e9).coerceIn(0.0, duration.toDouble())
            stop.progress = elapsed.toFloat() / duration
            headline.text = String.format(Locale.getDefault(), "%.1f / %d s", elapsed, duration)
            if (elapsed < duration) headline.postDelayed(this, 100)
        }
    }

    init {
        with(activity) {
            val root = column()
            val top = FrameLayout(this)
            top.addView(label(mode.title, 19), FrameLayout.LayoutParams(FILL, WRAP, Gravity.CENTER).apply {
                setMargins(dp(50), dp(10), dp(50), dp(10))
            })
            top.addView(icon(R.drawable.ic_back, "Back to camera") { finish() },
                FrameLayout.LayoutParams(dp(48), dp(48), Gravity.START or Gravity.CENTER_VERTICAL))
            root.add(top)
            footer.add(headline)
            footer.add(detail)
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
        image.setImageDrawable(null)
        headline.text = "No photo saved"
        detail.text = reason
        actions.removeAllViews()
        actions.add(activity.action("Back to camera", true) { activity.finish() })
    }

    fun result(bitmap: Bitmap, description: String, canExportUltra: Boolean, autoSave: Boolean) {
        processing()
        summary = description
        ultraAllowed = canExportUltra
        image.setImageBitmap(bitmap)
        image.contentDescription = "Finished photo"
        if (autoSave) save.accept(false) else review("Unsaved photo")
    }

    fun saving() {
        headline.text = "Saving…"
        detail.text = summary
        actions.removeAllViews()
    }

    fun saved(uri: Uri, ultra: Boolean) {
        last = uri
        lastIsUltra = ultra
        image.contentDescription = "Inspect saved photo"
        image.setOnClickListener { activity.inspectPhoto(uri) }
        activity.getSharedPreferences("camera", Context.MODE_PRIVATE).edit().putString("recent", uri.toString()).apply()
        review(if (ultra) "Ultra HDR copy saved" else "Photo saved")
    }

    fun saveFailed(ultra: Boolean, problem: String) {
        review(if (ultra) "HDR copy failed" else "Save failed")
        detail.text = if (last == null) problem else "The original JPEG is still saved. $problem"
    }

    private fun review(title: String) = with(activity) {
        headline.text = title
        detail.text = summary
        actions.removeAllViews()
        val uri = last
        if (uri != null) {
            val buttons = row().apply { setPadding(0, dp(8), 0, dp(8)) }
            buttons.add(action("Gallery") { openPhoto(uri) }, 0, WRAP, 1f)
            buttons.add(View(this), dp(8), 1)
            buttons.add(action("Share") { share.accept(uri) }, 0, WRAP, 1f)
            actions.add(buttons)
            if (ultraAllowed && !lastIsUltra) {
                actions.add(action("Save Ultra HDR test copy") { save.accept(true) })
                actions.add(View(this), FILL, dp(8))
            }
            actions.add(action("Take another", true) { finish() })
        } else {
            actions.add(action("Save photo", true) { save.accept(false) })
            actions.add(View(this), FILL, dp(8))
            actions.add(action("Discard and return") { finish() })
        }
    }
}
