package ch.lkmc.shutterweave

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import kotlin.math.min

/** Internal viewer for the last MediaStore item. Sharing always uses the original JPEG. */
class PhotoActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val uri = intent.data ?: return finish()
        val root = column()
        val top = row()
        val details = label("Opening photo…", 16)
        val gallery = icon(R.drawable.ic_gallery, "Open in Gallery") { openPhoto(uri) }
        val share = icon(R.drawable.ic_share, "Share photo") { shareOriginal(uri) }
        top.add(icon(R.drawable.ic_back, "Back") { finish() }, dp(48), dp(48))
        top.add(details, 0, WRAP, 1f)
        top.add(gallery, dp(48), dp(48))
        top.add(share, dp(48), dp(48))
        gallery.isEnabled = false
        share.isEnabled = false
        root.add(top)
        val photo = ZoomPhoto()
        root.add(FrameLayout(this).apply {
            setBackgroundColor(0xff000000.toInt())
            addView(photo, FrameLayout.LayoutParams(FILL, FILL, Gravity.CENTER))
        }, FILL, 0, 1f)
        SystemInsets.pad(root)
        setContentView(root)
        Thread({
            val bitmap = runCatching {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { _, info, _ ->
                    require(info.size.width.toLong() * info.size.height <= 2_000_000)
                }
            }.getOrNull()
            runOnUiThread {
                if (isDestroyed || isFinishing) return@runOnUiThread
                if (bitmap == null) {
                    details.text = "Photo unavailable"
                    return@runOnUiThread
                }
                photo.setImageBitmap(bitmap)
                details.text = "${bitmap.width} × ${bitmap.height}"
                share.isEnabled = true
                gallery.isEnabled = true
            }
        }, "open-photo").start()
    }

    private fun shareOriginal(uri: Uri) {
        val send = Intent(Intent.ACTION_SEND).setType("image/jpeg")
            .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newUri(contentResolver, "Photo", uri)
        startActivity(Intent.createChooser(send, "Share photo"))
    }

    private inner class ZoomPhoto : ImageView(this@PhotoActivity) {
        private var x = 0f
        private var y = 0f
        private var moved = false
        private val detector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                moved = true
                zoom(scaleX * detector.scaleFactor)
                return true
            }
        })

        init {
            scaleType = ScaleType.FIT_CENTER
            contentDescription = "Zoom photo"
            setOnClickListener { zoom(if (scaleX == 1f) 2f else 1f) }
        }

        private fun zoom(target: Float) {
            scaleX = target.coerceIn(1f, 5f)
            scaleY = scaleX
            pan(0f, 0f)
            contentDescription = if (scaleX > 1f) "Fit photo" else "Zoom photo"
        }

        private fun pan(dx: Float, dy: Float) {
            val image = drawable ?: return
            val fit = min(width.toFloat() / image.intrinsicWidth, height.toFloat() / image.intrinsicHeight)
            val maxX = maxOf(0f, (image.intrinsicWidth * fit * scaleX - width) / 2)
            val maxY = maxOf(0f, (image.intrinsicHeight * fit * scaleY - height) / 2)
            translationX = (translationX + dx).coerceIn(-maxX, maxX)
            translationY = (translationY + dy).coerceIn(-maxY, maxY)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            detector.onTouchEvent(event)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> moved = false
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - x
                    val dy = event.rawY - y
                    if (kotlin.math.abs(dx) + kotlin.math.abs(dy) > dp(2)) moved = true
                    if (moved && !detector.isInProgress) pan(dx, dy)
                }
                MotionEvent.ACTION_UP -> if (!moved) performClick()
            }
            x = event.rawX
            y = event.rawY
            return true
        }
    }
}

internal fun Activity.inspectPhoto(uri: Uri) {
    startActivity(Intent(this, PhotoActivity::class.java).setData(uri))
}
