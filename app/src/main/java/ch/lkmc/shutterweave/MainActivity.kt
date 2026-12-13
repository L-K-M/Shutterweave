package ch.lkmc.shutterweave

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.PointF
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.CountDownTimer
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.*
import ch.lkmc.shutterweave.camera.Finder
import ch.lkmc.shutterweave.camera.PreviewController
import ch.lkmc.shutterweave.core.CaptureMode
import ch.lkmc.shutterweave.profile.ReleaseProfileStore

class MainActivity : Activity(), PreviewController.Listener {
    private val preferences by lazy { getSharedPreferences("camera", MODE_PRIVATE) }
    private lateinit var finder: Finder
    private lateinit var preview: PreviewController
    private lateinit var shutter: Shutter
    private lateinit var gallery: ImageButton
    private lateinit var timer: ImageButton
    private lateinit var gridButton: ImageButton
    private var modePicker: Button? = null
    private lateinit var status: TextView
    private lateinit var retry: Button
    private lateinit var tryDemo: Button
    private lateinit var sample: ImageView
    private lateinit var duration: TextView
    private lateinit var slider: SeekBar
    private lateinit var hint: TextView
    private val tabs = mutableMapOf<CaptureMode, TextView>()
    private var mode = CaptureMode.LONG_EXPOSURE
    private var point: PointF? = null
    private var delay = 0
    private var counting: CountDownTimer? = null
    private var cameraReady = false
    private var recent: Uri? = null
    private var thumbnailGeneration = 0
    private val permission get() = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        mode = CaptureMode.entries.firstOrNull { it.name == preferences.getString("mode", null) } ?: mode
        delay = preferences.getInt("timer", 0)
        finder = Finder(this)
        finder.grid = preferences.getBoolean("grid", false)
        preview = PreviewController(this, finder, this)
        finder.texture.setOnClickListener {
            if (cameraReady && counting == null) {
                point = finder.focusPoint().also { preview.focusAndMeter(it.x, it.y) }
            }
        }

        val root = column()
        root.add(toolbar())
        val stage = FrameLayout(this)
        stage.setBackgroundColor(0xff000000.toInt())
        stage.addView(finder)
        sample = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            alpha = .58f
        }
        stage.addView(sample)
        val message = column().apply {
            gravity = Gravity.CENTER
            setPadding(dp(18), dp(8), dp(18), dp(8))
        }
        status = label("", 17).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            background = surface(0xcc0b1117.toInt(), 10)
            setPadding(dp(16), dp(10), dp(16), dp(10))
        }
        message.add(status, WRAP)
        retry = action("Allow camera", true) { requestOrRetry() }
        message.add(retry, WRAP)
        message.add(View(this), FILL, dp(8))
        tryDemo = action("Try Light Trails demo") { demo() }
        message.add(tryDemo, WRAP)
        stage.addView(message, FrameLayout.LayoutParams(FILL, WRAP, Gravity.CENTER))
        root.add(workspace(stage, controls()), FILL, 0, 1f)
        SystemInsets.pad(root)
        setContentView(root)
        select(mode)
    }

    private fun toolbar(): View = row().apply {
        setPadding(dp(10), dp(4), dp(8), dp(4))
        add(ImageView(context).apply { setImageResource(R.drawable.ic_shutterweave) }, dp(34), dp(34))
        add(label("Shutterweave", 19).apply {
            gravity = Gravity.CENTER_VERTICAL
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 1
            if (resources.configuration.run { screenWidthDp < 190 + 100 * fontScale }) visibility = View.INVISIBLE
            else setAutoSizeTextTypeUniformWithConfiguration(12, 19, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
        }, 0, WRAP, 1f)
        gridButton = icon(R.drawable.ic_grid, "Grid") {
            if (counting == null) {
                finder.grid = !finder.grid
                preferences.edit().putBoolean("grid", finder.grid).apply()
                updateGrid(gridButton)
            }
        }
        updateGrid(gridButton)
        add(gridButton, dp(48), dp(48))
        timer = icon(R.drawable.ic_timer, "Self-timer") {
            if (counting == null) AlertDialog.Builder(this@MainActivity)
                .setTitle("Self-timer")
                .setSingleChoiceItems(arrayOf("Off", "3 seconds", "10 seconds"), delays.indexOf(delay)) { dialog, index ->
                    delay = delays[index]
                    preferences.edit().putInt("timer", delay).apply()
                    updateTimer()
                    dialog.dismiss()
                }.show()
        }
        updateTimer()
        add(timer, dp(48), dp(48))
        add(icon(R.drawable.ic_menu, "Camera options") { if (counting == null) options() }, dp(48), dp(48))
    }

    private fun updateGrid(button: ImageButton) {
        button.setColorFilter(if (finder.grid) AMBER else WHITE)
        button.isSelected = finder.grid
        button.contentDescription = if (finder.grid) "Hide grid" else "Show grid"
    }

    private fun updateTimer() {
        timer.setColorFilter(if (delay == 0) WHITE else AMBER)
        timer.contentDescription = if (delay == 0) "Self-timer off" else "Self-timer, $delay seconds"
        if (::hint.isInitialized) updateHint()
    }

    private fun controls(): LinearLayout = column().apply {
        gravity = Gravity.CENTER
        setPadding(dp(8), dp(8), dp(8), dp(12))
        val compact = resources.configuration.run { screenWidthDp < 304 * fontScale || fontScale > 1.25f }
        if (compact) {
            val picker = action("") {
                if (counting == null) AlertDialog.Builder(this@MainActivity).setTitle("Shooting mode")
                    .setSingleChoiceItems(CaptureMode.entries.map { it.title }.toTypedArray(), mode.ordinal) { dialog, index ->
                        select(CaptureMode.entries[index])
                        dialog.dismiss()
                    }.show()
            }
            modePicker = picker
            add(picker)
        } else add(modeTabs())
        hint = label("", 13, MUTED)
        if (!compact) add(hint)
        val time = row().apply { setPadding(dp(10), dp(4), dp(10), dp(6)) }
        add(timeControls(time))
        add(shutterRow())
    }

    private fun modeTabs(): View {
        val modes = row()
        for (item in CaptureMode.entries) {
            val symbol = when (item) {
                CaptureMode.NIGHT_HDR -> R.drawable.ic_hdr
                CaptureMode.LONG_EXPOSURE -> R.drawable.ic_average
                CaptureMode.LIGHT_TRAILS -> R.drawable.ic_trails
            }
            val tab = label(item.title, 14).apply {
                setCompoundDrawablesWithIntrinsicBounds(0, symbol, 0, 0)
                compoundDrawablePadding = dp(5)
                minHeight = dp(60)
                setOnClickListener { if (counting == null) select(item) }
            }
            tabs[item] = tab
            modes.add(tab, 0, FILL, 1f)
        }
        return modes
    }

    private fun timeControls(time: LinearLayout): View {
        slider = SeekBar(this).apply {
            min = 1
            max = 60
            contentDescription = "Capture duration in seconds"
            minimumHeight = dp(48)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, value: Int, manual: Boolean) {
                    duration.text = "$value s"
                    duration.contentDescription = "Set duration, $value seconds"
                    if (manual) rememberDuration(value)
                }
                override fun onStartTrackingTouch(bar: SeekBar) {}
                override fun onStopTrackingTouch(bar: SeekBar) {}
            })
        }
        duration = label("", 19, AMBER).apply {
            background = feedback(INK, 12)
            minHeight = dp(48)
            minWidth = dp(68)
            setPadding(dp(10), 0, dp(10), 0)
            setOnClickListener { if (counting == null) pickDuration() }
        }
        time.add(label("Duration", 14, MUTED), WRAP)
        time.add(slider, 0, dp(48), 1f)
        time.add(duration, WRAP)
        return time
    }

    private fun shutterRow(): View = row().apply {
        gallery = icon(R.drawable.ic_gallery, "Last photo") {
            if (counting == null) recent?.let { inspectPhoto(it) }
                ?: alert("No photos yet", "Your last saved photo will appear here.")
        }.apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = feedback(INK, 12)
            clipToOutline = true
        }
        add(FrameLayout(context).apply {
            addView(gallery, FrameLayout.LayoutParams(dp(50), dp(50), Gravity.CENTER))
        }, 0, WRAP, 1f)
        shutter = Shutter(context).apply { setOnClickListener { trigger() } }
        add(shutter, dp(84), dp(84))
        add(FrameLayout(context).apply {
            addView(icon(R.drawable.ic_info, "Mode guide") { if (counting == null) guide() },
                FrameLayout.LayoutParams(dp(50), dp(50), Gravity.CENTER))
        }, 0, WRAP, 1f)
    }

    private fun select(value: CaptureMode) {
        mode = value
        modePicker?.text = "${mode.title}  ▾"
        preferences.edit().putString("mode", mode.name).apply()
        for ((item, tab) in tabs) {
            tab.isSelected = item == mode
            val color = if (tab.isSelected) AMBER else MUTED
            tab.setTextColor(color)
            tab.compoundDrawables[1].mutate().setTint(color)
            tab.background = feedback(if (tab.isSelected) INK else 0)
        }
        val seconds = preferences.getInt(mode.name, if (mode == CaptureMode.NIGHT_HDR) 10 else 5)
        slider.progress = seconds
        duration.text = "$seconds s"
        duration.contentDescription = "Set duration, $seconds seconds"
        updateHint()
    }

    private fun updateHint() {
        val purpose = when (mode) {
            CaptureMode.NIGHT_HDR -> "Balance bright lights and dark areas"
            CaptureMode.LONG_EXPOSURE -> "Smooth moving water and clouds"
            CaptureMode.LIGHT_TRAILS -> "Trace moving lights on a still background"
        }
        hint.text = if (delay == 0) purpose else "$purpose · $delay s delay"
    }

    private fun rememberDuration(value: Int) {
        preferences.edit().putInt(mode.name, value).apply()
    }

    private fun pickDuration() {
        val picker = NumberPicker(this).apply {
            minValue = 1
            maxValue = 60
            value = slider.progress
            wrapSelectorWheel = false
        }
        AlertDialog.Builder(this).setTitle("Capture duration in seconds").setView(picker)
            .setPositiveButton("Set") { _, _ ->
                picker.clearFocus()
                slider.progress = picker.value
                rememberDuration(picker.value)
            }.setNegativeButton("Cancel", null).show()
    }

    private fun trigger() {
        if (counting != null) { cancelCountdown(); return }
        if (!permission || !cameraReady) { requestOrRetry(); return }
        if (delay == 0) { capture(); return }
        slider.isEnabled = false
        shutter.cancelling = true
        shutter.contentDescription = "Cancel timer"
        status.visibility = View.VISIBLE
        counting = object : CountDownTimer(delay * 1000L, 200) {
            override fun onTick(ms: Long) {
                val remaining = ((ms+999)/1000).toString()
                if (remaining != status.text) status.text = remaining
                shutter.progress = 1 - ms / (delay * 1000f)
            }
            override fun onFinish() {
                cancelCountdown()
                if (cameraReady && permission) capture()
            }
        }.start()
    }

    private fun cancelCountdown() {
        counting?.cancel()
        counting = null
        slider.isEnabled = true
        shutter.cancelling = false
        shutter.progress = 0f
        shutter.contentDescription = "Take photo"
        if (cameraReady) status.visibility = View.GONE
    }

    private fun capture(advanced: Boolean = false) {
        cameraReady = false
        preview.pause()
        startActivityForResult(Intent(this, ProbeActivity::class.java).apply {
            putExtra(ProbeActivity.EXTRA_MODE, mode.name)
            putExtra(ProbeActivity.EXTRA_DURATION, slider.progress)
            putExtra(ProbeActivity.EXTRA_QUICK, !advanced)
            point?.let { putExtra("meterX", it.x); putExtra("meterY", it.y) }
        }, SHOT)
    }

    private fun demo() {
        startActivityForResult(Intent(this, TrailsDemoActivity::class.java), SHOT)
    }

    private fun options() {
        val items = column().apply { setPadding(dp(16), dp(8), dp(16), dp(12)) }
        val dialog = AlertDialog.Builder(this).setTitle("Camera options")
            .setView(ScrollView(this).apply { addView(items) }).setNegativeButton("Close", null).create()
        fun option(title: String, subtitle: String, onClick: () -> Unit) {
            val entry = column().apply {
                background = feedback()
                setPadding(dp(4), dp(6), dp(4), dp(6))
                add(label(title, 17).apply { gravity = Gravity.START })
                add(label(subtitle, 14, MUTED).apply { gravity = Gravity.START })
                setOnClickListener { dialog.dismiss(); onClick() }
            }
            items.add(entry)
        }
        option("Try Light Trails demo", "Rewind a simulated night drive. No photos are saved.") { demo() }
        option("Advanced capture", "Set the stream and exposure controls for ${mode.title}.") {
            if (permission) capture(true) else requestOrRetry()
        }
        option("Compare HDR", "Aim at bright lights and deep shadows for 2–3 minutes. Saves photos and measurements in one ZIP.") {
            startActivity(Intent(this, ProbeActivity::class.java).putExtra(ProbeActivity.EXTRA_COMPARE, true))
        }
        option("Run handset test", "Test all modes for about 4 minutes. Saves a ZIP with photos in Downloads.") {
            startActivity(Intent(this, ProbeActivity::class.java).putExtra(ProbeActivity.EXTRA_HANDSET_TEST, true))
        }
        option("Camera diagnostics", "Test streams, delivery and file formats.") {
            if (permission) startActivity(Intent(this, ProbeActivity::class.java)) else requestOrRetry()
        }
        option("Import validation record", "Use measured settings for this camera and firmware.") {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("application/json"), IMPORT)
        }
        dialog.show()
    }

    private fun guide() {
        val profile = ReleaseProfileStore(this).load(mode)
        val qualification = profile?.evaluate()?.reason ?: "Trial on this phone. Color and exposure timing are unverified."
        val detail = when (mode) {
            CaptureMode.NIGHT_HDR -> "Use a still scene with bright lights and dark detail. Allow about 10 seconds for both exposures. If they cannot be combined, you may get only the short exposures."
            CaptureMode.LONG_EXPOSURE -> "Frame moving water, clouds or traffic against a still background. A longer duration smooths more of the motion."
            CaptureMode.LIGHT_TRAILS -> "Aim at a steady background with moving lights. Use a longer duration for longer trails. Gaps can appear between frames."
        }
        alert(mode.title, "$detail\n\nRest the phone on a tripod. Duration is the time spent collecting frames. Completed shots save to Pictures/Shutterweave.\n\n$qualification")
    }

    private fun requestOrRetry() {
        if (permission) {
            preview.pause()
            opening()
            preview.resume()
        } else if (preferences.getBoolean("asked", false) && !shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        } else {
            preferences.edit().putBoolean("asked", true).apply()
            requestPermissions(arrayOf(Manifest.permission.CAMERA), CAMERA)
        }
    }

    override fun onRequestPermissionsResult(request: Int, names: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(request, names, results)
        if (request == CAMERA) {
            if (permission) { opening(); preview.open() } else permissionNeeded()
        }
    }

    private fun permissionNeeded() {
        sample.setImageResource(R.drawable.tokyo)
        tryDemo.visibility = View.VISIBLE
        failed("Allow camera access to frame and take photos.")
        retry.text = if (preferences.getBoolean("asked", false) &&
            !shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)) "Open settings" else "Allow camera"
    }

    private fun opening() {
        sample.setImageDrawable(null)
        tryDemo.visibility = View.GONE
        cameraReady = false
        retry.visibility = View.GONE
        status.visibility = View.VISIBLE
        status.text = "Opening camera…"
    }

    override fun ready() {
        cameraReady = true
        status.visibility = View.GONE
        retry.visibility = View.GONE
    }

    override fun failed(reason: String) {
        cancelCountdown()
        cameraReady = false
        status.visibility = View.VISIBLE
        status.text = reason
        retry.text = "Retry camera"
        retry.visibility = View.VISIBLE
    }

    private fun alert(title: String, message: String) {
        AlertDialog.Builder(this).setTitle(title).setMessage(message).setPositiveButton("Close", null).show()
    }

    override fun onResume() {
        super.onResume()
        point = null
        if (permission) opening() else permissionNeeded()
        preview.resume()
        val current = ++thumbnailGeneration
        val raw = preferences.getString("recent", null) ?: return
        val uri = Uri.parse(raw)
        Thread({
            val image = runCatching { contentResolver.loadThumbnail(uri, android.util.Size(180, 180), null) }.getOrNull()
            runOnUiThread {
                if (isDestroyed || current != thumbnailGeneration) return@runOnUiThread
                if (image != null) {
                    gallery.setImageBitmap(image)
                    recent = uri
                } else {
                    gallery.setImageResource(R.drawable.ic_gallery)
                    recent = null
                }
            }
        }, "photo-thumbnail").start()
    }

    override fun onPause() {
        cancelCountdown()
        preview.pause()
        super.onPause()
    }

    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        super.onActivityResult(request, result, data)
        if (request == SHOT && result == RESULT_OK && data != null) {
            val target = CaptureMode.entries.firstOrNull { it.name == data.getStringExtra(ProbeActivity.EXTRA_MODE) } ?: return
            val seconds = data.getIntExtra(ProbeActivity.EXTRA_DURATION, 0)
            if (seconds in 1..60) {
                if (mode != target) select(target)
                rememberDuration(seconds)
                slider.progress = seconds
            }
            return
        }
        if (request != IMPORT || result != RESULT_OK) return
        val uri = data?.data ?: return
        Thread({
            val feedback = runCatching {
                requireNotNull(contentResolver.openInputStream(uri)).use { ReleaseProfileStore(this).importDocument(it) }
            }.getOrElse { "Could not import this record. ${it.message.orEmpty()}" }
            runOnUiThread { if (!isDestroyed) alert("Mode validation", feedback) }
        }, "profile-import").start()
    }

    private companion object {
        const val IMPORT = 19
        const val CAMERA = 1
        const val SHOT = 20
        val delays = intArrayOf(0, 3, 10)
    }
}
