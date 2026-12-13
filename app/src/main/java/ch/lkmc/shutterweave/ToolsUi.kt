package ch.lkmc.shutterweave

import android.app.Activity
import android.content.res.ColorStateList
import android.view.Gravity
import android.widget.*

/** Keep status visible even when the active diagnostic is near the bottom of the form. */
object ToolsUi {
    @JvmStatic fun show(activity: Activity, title: String, form: LinearLayout, status: TextView) = with(activity) {
        form.removeView(status)
        form.setPadding(dp(12), 0, dp(12), dp(12))
        formatControls(form)
        val top = row()
        top.add(icon(R.drawable.ic_back, "Back to camera") { finish() }, dp(48), dp(48))
        top.add(label(title, 20).apply { gravity = Gravity.START }, 0, WRAP, 1f)
        val root = column()
        root.add(top)
        status.setPadding(dp(16), dp(10), dp(16), dp(10))
        status.setTextColor(WHITE)
        status.setBackgroundColor(INK)
        status.maxHeight = dp(142)
        status.movementMethod = android.text.method.ScrollingMovementMethod.getInstance()
        root.add(status)
        val page = ScrollView(this).apply { addView(form) }
        root.add(page, FILL, 0, 1f)
        SystemInsets.pad(root)
        setContentView(root)
    }

    private fun formatControls(container: LinearLayout) {
        for (i in 0 until container.childCount) {
            when (val child = container.getChildAt(i)) {
                is LinearLayout -> formatControls(child)
                is CheckBox -> child.minHeight = container.context.dp(48)
                is Button -> style(child)
            }
        }
    }

    @JvmStatic fun field(form: LinearLayout, name: String): TextView = with(form.context) {
        val text = label(name, 14, AMBER).apply {
            gravity = Gravity.START
            setPadding(dp(4), dp(12), dp(4), 0)
        }
        form.add(text)
        text
    }

    @JvmStatic fun style(button: Button) = with(button.context) {
        button.minHeight = dp(48)
        button.isAllCaps = false
        button.backgroundTintList = ColorStateList.valueOf(INK)
        button.setTextColor(ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_enabled), intArrayOf()),
            intArrayOf(AMBER, 0xFF9DAAB4.toInt())
        ))
    }
}
