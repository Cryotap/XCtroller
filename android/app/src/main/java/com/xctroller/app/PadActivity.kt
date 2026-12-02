package com.xctroller.app

import android.app.Activity
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView

/** The full-screen controller. */
class PadActivity : Activity() {
    private lateinit var prefs: Prefs
    private lateinit var pad: ControllerView
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        Link.init(applicationContext, prefs)
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= 28) {
            val lp = window.attributes
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            window.attributes = lp
        }

        val desc = Native.selectModel(prefs.model)
        pad = ControllerView(this, true)
        pad.load(prefs.model, desc)
        pad.haptics = prefs.haptics
        pad.onState = { Link.send() }

        status = TextView(this).apply {
            textSize = 12f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Ui.TEXT)
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(6), dp(14), dp(6))
            background = roundRect(this@PadActivity, 0x99000000.toInt(), 20, Ui.HAIR)
            setOnClickListener { finish() }
        }

        val root = FrameLayout(this)
        root.setBackgroundColor(Ui.BG)
        root.addView(pad, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        root.addView(
            status,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL)
                .apply { topMargin = dp(8) }
        )
        setContentView(root)
        hideBars()
    }

    private fun hideBars() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.let {
                it.hide(WindowInsets.Type.systemBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION)
        }
    }

    private fun refresh() {
        val on = Link.connected()
        val where = when (prefs.mode) { 0 -> "Bluetooth"; 1 -> "Wi-Fi"; else -> "Xbox" }
        val name = Link.connectedName()
        status.text = if (on) "●  $where  ·  " + (if (name.isNotEmpty()) name else "connected") else "○  Not connected  ·  tap to set up"
        status.setTextColor(if (on) Ui.ACCENT else Ui.SUB)
    }

    override fun onResume() {
        super.onResume()
        hideBars()
        Link.onChange = { refresh() }
        refresh()
        Link.send()
    }

    override fun onPause() {
        // Let go of everything so no button stays stuck on the console or PC.
        Native.cancelAll()
        Native.takeDirty()
        Link.send()
        Link.onChange = null
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideBars()
    }
}
