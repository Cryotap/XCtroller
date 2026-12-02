package com.xctroller.app

import android.Manifest
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/** Pick the console, pick how to connect, open the controller. */
class MainActivity : Activity() {
    private lateinit var prefs: Prefs
    private lateinit var col: LinearLayout

    private val consoleCards = ArrayList<LinearLayout>()
    private lateinit var segConsole: TextView
    private lateinit var segBt: TextView
    private lateinit var segWifi: TextView
    private lateinit var consolePanel: LinearLayout
    private lateinit var consoleField: EditText
    private lateinit var scanBtn: TextView
    private lateinit var scanBox: LinearLayout
    private lateinit var consoleStatus: TextView
    private var scanned = false
    private lateinit var btPanel: LinearLayout
    private lateinit var wifiPanel: LinearLayout
    private lateinit var btStatus: TextView
    private lateinit var devBox: LinearLayout
    private lateinit var hostField: EditText
    private lateinit var wifiStatus: TextView
    private lateinit var openBtn: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        Link.init(applicationContext, prefs)

        val root = FrameLayout(this)
        root.setBackgroundColor(Ui.BG)
        val scroll = ScrollView(this)
        scroll.isVerticalScrollBarEnabled = false
        col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        scroll.addView(col, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        root.addView(scroll, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        root.watchInsets { l, t, r, b -> col.setPadding(dp(18) + l, dp(20) + t, dp(18) + r, dp(28) + b) }
        setContentView(root)
        build()
    }

    private fun lp(top: Int = 0, w: Int = LinearLayout.LayoutParams.MATCH_PARENT): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(w, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(top) }

    private fun section(s: String): TextView = label(this, s, 12f, Ui.SUB, true).apply { letterSpacing = 0.12f }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = roundRect(this@MainActivity, Ui.CARD, 22, Ui.HAIR)
        setPadding(dp(16), dp(16), dp(16), dp(16))
    }

    private fun build() {
        var n = 0
        col.addView(label(this, "XCtroller", 30f, Ui.TEXT, true).also { it.enter(n++) })
        col.addView(label(this, "Your phone as an Xbox controller", 14f, Ui.SUB).also { it.enter(n++) }, lp(2))

        // --- console -----------------------------------------------------------------------
        col.addView(section("CONSOLE").also { it.enter(n++) }, lp(26))
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        val names = arrayOf("Xbox One", "Xbox Series X")
        val subs = arrayOf("Classic black pad", "Black, with Share")
        for (i in 0..1) {
            val cardView = card()
            cardView.setPadding(dp(10), dp(10), dp(10), dp(12))
            val preview = ControllerView(this, false)
            preview.load(i, Native.describe(i))
            cardView.addView(preview, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(96)))
            cardView.addView(label(this, names[i], 16f, Ui.TEXT, true), lp(6))
            cardView.addView(label(this, subs[i], 12f, Ui.SUB), lp(1))
            cardView.isClickable = true
            cardView.pressFx()
            cardView.setOnClickListener {
                prefs.model = i
                refreshCards()
            }
            val l = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            if (i == 0) l.rightMargin = dp(5) else l.leftMargin = dp(5)
            row.addView(cardView, l)
            consoleCards.add(cardView)
        }
        col.addView(row.also { it.enter(n++) }, lp(8))

        // --- connection --------------------------------------------------------------------
        col.addView(section("CONNECT").also { it.enter(n++) }, lp(22))
        val seg = LinearLayout(this)
        seg.orientation = LinearLayout.HORIZONTAL
        seg.background = roundRect(this, Ui.CARD, 16, Ui.HAIR)
        seg.setPadding(dp(4), dp(4), dp(4), dp(4))
        segConsole = segment("Console") { setMode(2) }
        segBt = segment("Bluetooth") { setMode(0) }
        segWifi = segment("PC bridge") { setMode(1) }
        seg.addView(segConsole, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        seg.addView(segBt, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        seg.addView(segWifi, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        col.addView(seg.also { it.enter(n++) }, lp(8))

        consolePanel = card()
        consolePanel.addView(label(this, "Navigate your Xbox from this phone", 14f, Ui.TEXT, true))
        consolePanel.addView(
            label(
                this,
                "Experimental. Uses the console's own remote control over Wi-Fi, so no PC is needed. On the Xbox: Settings > Devices & connections > Remote features > Xbox app preferences, then choose \"Allow connections from any device\". Phone and console must be on the same Wi-Fi (not a guest network).",
                12f, Ui.SUB
            ),
            lp(6)
        )
        scanBtn = pill(this, "Scan for Xbox consoles", true) { scanned = true; Link.consoleLink.scan() }
        consolePanel.addView(scanBtn, lp(12))
        scanBox = LinearLayout(this)
        scanBox.orientation = LinearLayout.VERTICAL
        consolePanel.addView(scanBox, lp(4))
        consolePanel.addView(label(this, "Not listed? Type its IP address instead:", 12f, Ui.SUB), lp(12))
        consoleField = field(this, "Console IP, e.g. 192.168.1.30", false)
        consoleField.setText(prefs.consoleHost)
        consolePanel.addView(consoleField, lp(6))
        consolePanel.addView(pill(this, "Connect to console", true) {
            consoleField.hideKeyboard()
            prefs.consoleHost = consoleField.text.toString().trim()
            Link.consoleLink.connect(prefs.consoleHost)
        }, lp(10))
        consoleStatus = label(this, "", 13f, Ui.SUB)
        consolePanel.addView(consoleStatus, lp(10))
        col.addView(consolePanel.also { it.enter(n++) }, lp(10))

        btPanel = card()
        btStatus = label(this, "", 14f, Ui.TEXT)
        btPanel.addView(btStatus)
        btPanel.addView(
            label(this, "Works with PCs, phones, tablets and Xbox Cloud Gaming. On the other device, open Bluetooth settings and pair with this phone.", 12f, Ui.SUB),
            lp(6)
        )
        btPanel.addView(pill(this, "Start gamepad and make discoverable", true) { startBluetooth() }, lp(12))
        devBox = LinearLayout(this)
        devBox.orientation = LinearLayout.VERTICAL
        btPanel.addView(devBox, lp(8))
        col.addView(btPanel, lp(10))

        wifiPanel = card()
        wifiPanel.addView(label(this, "For playing: reaches a console through a Windows PC", 14f, Ui.TEXT, true))
        wifiPanel.addView(
            label(this, "Run the XCtroller bridge on a PC that is signed in to the Xbox app and streaming your console with Remote Play (details in the README). Type the address the bridge prints.", 12f, Ui.SUB),
            lp(6)
        )
        hostField = field(this, "PC address, e.g. 192.168.1.20", false)
        hostField.setText(prefs.host)
        wifiPanel.addView(hostField, lp(12))
        wifiPanel.addView(pill(this, "Connect", true) {
            hostField.hideKeyboard()
            prefs.host = hostField.text.toString().trim()
            Link.wifiLink.connect(prefs.host)
        }, lp(10))
        wifiStatus = label(this, "", 13f, Ui.SUB)
        wifiPanel.addView(wifiStatus, lp(10))
        col.addView(wifiPanel, lp(10))

        // --- options -----------------------------------------------------------------------
        val opt = card()
        val orow = LinearLayout(this)
        orow.orientation = LinearLayout.HORIZONTAL
        orow.gravity = Gravity.CENTER_VERTICAL
        val otext = LinearLayout(this)
        otext.orientation = LinearLayout.VERTICAL
        otext.addView(label(this, "Vibrate on button press", 15f, Ui.TEXT, true))
        otext.addView(label(this, "A small tap so you can feel the buttons", 12f, Ui.SUB), lp(1))
        orow.addView(otext, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val tog = ToggleView(this)
        tog.set(prefs.haptics, false)
        tog.onToggle = { v ->
            prefs.haptics = v
            tog.set(v)
        }
        orow.addView(tog)
        opt.addView(orow)
        col.addView(opt.also { it.enter(n++) }, lp(14))

        openBtn = pill(this, "Open controller", true) { startActivity(Intent(this, PadActivity::class.java)) }
        openBtn.textSize = 17f
        col.addView(openBtn.also { it.enter(n++) }, lp(18))

        col.addView(
            label(
                this,
                "Good to know: Xbox One and Series X|S consoles have no Bluetooth for third-party controllers. Console mode talks to the console directly over Wi-Fi and is meant for navigating menus (experimental). For playing games use PC bridge; Bluetooth is for PC, Android, iPhone and Xbox Cloud Gaming.",
                12f, Ui.SUB
            ),
            lp(16)
        )

        refreshCards()
        refreshMode()
    }

    private fun segment(text: String, onClick: () -> Unit): TextView = TextView(this).apply {
        this.text = text
        gravity = Gravity.CENTER
        textSize = 13f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setPadding(dp(6), dp(11), dp(6), dp(11))
        isClickable = true
        setOnClickListener { onClick() }
    }

    private fun setMode(m: Int) {
        prefs.mode = m
        refreshMode()
    }

    private fun refreshCards() {
        for (i in consoleCards.indices) {
            val on = prefs.model == i
            consoleCards[i].background = roundRect(this, if (on) Ui.CARD2 else Ui.CARD, 22, if (on) Ui.ACCENT else Ui.HAIR)
        }
    }

    private fun refreshMode() {
        val mode = prefs.mode
        val bt = mode == 0
        fun style(v: TextView, on: Boolean) {
            v.setTextColor(if (on) 0xFF04140B.toInt() else Ui.SUB)
            v.background = if (on) gradientRect(this, Ui.ACCENT, Ui.ACCENT2, 12) else null
        }
        style(segConsole, mode == 2)
        style(segBt, bt)
        style(segWifi, mode == 1)
        consolePanel.visibility = if (mode == 2) View.VISIBLE else View.GONE
        btPanel.visibility = if (bt) View.VISIBLE else View.GONE
        wifiPanel.visibility = if (mode == 1) View.VISIBLE else View.GONE
        refreshStatus()
    }

    private fun refreshStatus() {
        val h = Link.btHid
        btStatus.text = when {
            h.host != null -> "Connected to " + h.deviceName(h.host!!)
            h.note.isNotEmpty() -> h.note
            h.registered -> "Gamepad is on. Waiting for a device to connect."
            else -> "Gamepad is off"
        }
        btStatus.setTextColor(if (h.host != null) Ui.GOOD else Ui.TEXT)

        devBox.removeAllViews()
        if (hasBtPermission() && h.registered) {
            for (d in h.paired()) {
                val r = label(this, "Connect to " + h.deviceName(d), 14f, Ui.ACCENT, true)
                r.setPadding(dp(14), dp(12), dp(14), dp(12))
                r.background = roundRect(this, Ui.CARD2, 14)
                r.isClickable = true
                r.pressFx()
                r.setOnClickListener { h.connect(d) }
                devBox.addView(r, lp(6))
            }
        }

        val cl = Link.consoleLink
        scanBtn.text = if (cl.scanning) "Scanning..." else "Scan for Xbox consoles"
        scanBox.removeAllViews()
        for (f in cl.found) {
            val r = label(this, "Connect to " + f.name + "  (" + f.ip + ")", 14f, Ui.ACCENT, true)
            r.setPadding(dp(14), dp(12), dp(14), dp(12))
            r.background = roundRect(this, Ui.CARD2, 14)
            r.isClickable = true
            r.pressFx()
            r.setOnClickListener {
                consoleField.setText(f.ip)
                prefs.consoleHost = f.ip
                Link.consoleLink.connect(f.ip)
            }
            scanBox.addView(r, lp(6))
        }
        if (!cl.scanning && cl.found.isEmpty() && scanned) {
            scanBox.addView(label(this, "No consoles found. Check Remote features is on, you are on the same Wi-Fi, then scan again or type the IP.", 12f, Ui.SUB), lp(6))
        }
        consoleStatus.text = when {
            cl.connected -> "Connected to the Xbox at " + cl.target + ". Open the controller and use the D-pad and A / B."
            cl.note.isNotEmpty() -> cl.note
            else -> "Not connected"
        }
        consoleStatus.setTextColor(if (cl.connected) Ui.GOOD else Ui.SUB)

        val w = Link.wifiLink
        wifiStatus.text = when {
            w.connected -> "Connected to " + w.target
            w.note.isNotEmpty() -> w.note
            else -> "Not connected"
        }
        wifiStatus.setTextColor(if (w.connected) Ui.GOOD else Ui.SUB)
    }

    // ---- Bluetooth permission and start -------------------------------------------------------

    private fun hasBtPermission(): Boolean {
        if (Build.VERSION.SDK_INT < 31) return true
        return checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED &&
            checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE) == PackageManager.PERMISSION_GRANTED
    }

    private fun startBluetooth() {
        if (!hasBtPermission()) {
            requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE), 7)
            return
        }
        if (!Link.btHid.available) {
            Toast.makeText(this, "This phone has no Bluetooth", Toast.LENGTH_LONG).show()
            return
        }
        Link.btHid.start()
        val i = Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE)
        i.putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 300)
        try { startActivity(i) } catch (e: Exception) { }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 7) {
            if (hasBtPermission()) startBluetooth()
            else Toast.makeText(this, "Bluetooth permission is needed to act as a gamepad", Toast.LENGTH_LONG).show()
        }
    }

    override fun onResume() {
        super.onResume()
        Link.onChange = { refreshStatus() }
        if (!scanned && prefs.mode == 2 && !Link.consoleLink.connected) {
            scanned = true
            Link.consoleLink.scan()
        }
        refreshStatus()
    }

    override fun onPause() {
        Link.onChange = null
        super.onPause()
    }
}
