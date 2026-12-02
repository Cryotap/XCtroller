package com.xctroller.app

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.Executors

/** Bluetooth gamepad (HID device) so this phone shows up as an Xbox-style controller. */
@SuppressLint("MissingPermission")
class BtHid(private val ctx: Context, private val changed: () -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private val adapter: BluetoothAdapter? = ctx.getSystemService(BluetoothManager::class.java)?.adapter
    private val exec = Executors.newSingleThreadExecutor()
    private var hid: BluetoothHidDevice? = null

    var registered = false
        private set
    var host: BluetoothDevice? = null
        private set
    var note = ""
        private set

    val available: Boolean get() = adapter != null
    val enabled: Boolean get() = adapter?.isEnabled == true

    private val callback = object : BluetoothHidDevice.Callback() {
        override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
            this@BtHid.registered = registered
            if (registered) note = "" else if (hid != null) note = "Bluetooth gamepad is off"
            main.post { changed() }
        }

        override fun onConnectionStateChanged(device: BluetoothDevice?, state: Int) {
            if (device == null) return
            if (state == BluetoothProfile.STATE_CONNECTED) {
                host = device
                // Tell the new host the pad is at rest before any touch happens.
                send()
            } else if (state == BluetoothProfile.STATE_DISCONNECTED && device == host) {
                host = null
            }
            main.post { changed() }
        }

        override fun onGetReport(device: BluetoothDevice?, type: Byte, id: Byte, bufferSize: Int) {
            if (device != null) hid?.replyReport(device, type, id, Native.hidReport())
        }

        override fun onSetReport(device: BluetoothDevice?, type: Byte, id: Byte, data: ByteArray?) {
            if (device != null) hid?.reportError(device, BluetoothHidDevice.ERROR_RSP_SUCCESS)
        }
    }

    /** Needs the Bluetooth permission on Android 12+ (the screen asks before calling this). */
    fun start() {
        val a = adapter
        if (a == null) {
            note = "This phone has no Bluetooth"
            changed()
            return
        }
        if (hid != null) {
            register()
            return
        }
        note = "Starting Bluetooth gamepad..."
        changed()
        a.getProfileProxy(ctx, object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                if (profile == BluetoothProfile.HID_DEVICE) {
                    hid = proxy as BluetoothHidDevice
                    register()
                }
            }

            override fun onServiceDisconnected(profile: Int) {
                if (profile == BluetoothProfile.HID_DEVICE) {
                    hid = null
                    registered = false
                    host = null
                    main.post { changed() }
                }
            }
        }, BluetoothProfile.HID_DEVICE)
        main.postDelayed({
            if (hid == null) {
                note = "This phone does not offer Bluetooth gamepad mode"
                changed()
            }
        }, 4000)
    }

    private fun register() {
        val h = hid ?: return
        val sub = (BluetoothHidDevice.SUBCLASS1_NONE.toInt() or BluetoothHidDevice.SUBCLASS2_GAMEPAD.toInt()).toByte()
        val sdp = BluetoothHidDeviceAppSdpSettings("XCtroller", "Xbox-style gamepad", "XCtroller", sub, Native.hidDescriptor())
        val ok = h.registerApp(sdp, null, null, exec, callback)
        if (!ok) {
            note = "Android refused to start the gamepad (another app may be using Bluetooth gamepad mode)"
            main.post { changed() }
        }
    }

    fun paired(): List<BluetoothDevice> = try {
        adapter?.bondedDevices?.toList() ?: emptyList()
    } catch (e: SecurityException) {
        emptyList()
    }

    fun connect(d: BluetoothDevice) {
        try { hid?.connect(d) } catch (e: SecurityException) { }
    }

    fun disconnect() {
        val d = host ?: return
        try { hid?.disconnect(d) } catch (e: SecurityException) { }
    }

    fun send() {
        val h = hid ?: return
        val d = host ?: return
        try {
            h.sendReport(d, Native.hidReportId(), Native.hidReport())
        } catch (e: SecurityException) { }
    }

    fun deviceName(d: BluetoothDevice): String = try { d.name ?: d.address } catch (e: SecurityException) { d.address }
}

/** Sends the pad over UDP to the XCtroller bridge on a PC. */
class WifiLink(private val changed: () -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private val exec = Executors.newSingleThreadExecutor()
    private var socket: DatagramSocket? = null
    private var addr: InetAddress? = null
    private var port = Link.PORT
    private var seq = 0

    @Volatile var lastReply = 0L
    @Volatile var target = ""
    @Volatile var note = ""
    @Volatile private var active = false
    private var gen = 0

    /** True while the PC has answered within the last few seconds. */
    val connected: Boolean get() = socket != null && SystemClock.elapsedRealtime() - lastReply < 3500

    /** Accepts "192.168.1.20" or "192.168.1.20:40000". */
    fun connect(text: String) {
        close()
        val t = text.trim()
        if (t.isEmpty()) {
            note = "Type the PC's address first"
            changed()
            return
        }
        active = true
        gen++
        target = t
        note = "Looking for the PC..."
        changed()
        exec.execute {
            try {
                val parts = t.split(":")
                port = if (parts.size == 2) parts[1].toIntOrNull() ?: Link.PORT else Link.PORT
                addr = InetAddress.getByName(parts[0])
                val s = DatagramSocket()
                s.soTimeout = 1000
                socket = s
                note = "Waiting for the PC to answer..."
                main.post { changed() }
                listen(s)
            } catch (e: Exception) {
                note = "Could not reach that address"
                socket = null
                main.post { changed() }
            }
        }
        // Say hello once a second so the PC can answer; real input also counts.
        ping(gen)
    }

    private fun ping(g: Int) {
        main.postDelayed({
            if (active && g == gen) {
                send()
                changed()
                ping(g)
            }
        }, 1000)
    }

    private fun listen(s: DatagramSocket) {
        val buf = ByteArray(32)
        while (socket === s) {
            try {
                val p = DatagramPacket(buf, buf.size)
                s.receive(p)
                if (p.length >= 6 && String(p.data, 0, 4) == "XCT1" && String(p.data, 4, 2) == "OK") {
                    val wasUp = connected
                    lastReply = SystemClock.elapsedRealtime()
                    note = ""
                    if (!wasUp) main.post { changed() }
                }
            } catch (e: java.net.SocketTimeoutException) {
                // keep waiting
            } catch (e: Exception) {
                return
            }
        }
    }

    fun send() {
        val s = socket ?: return
        val a = addr ?: return
        val data = Native.packet(seq++)
        exec.execute {
            try {
                s.send(DatagramPacket(data, data.size, a, port))
            } catch (e: Exception) {
                note = "Network send failed"
            }
        }
    }

    fun close() {
        active = false
        val s = socket
        socket = null
        addr = null
        try { s?.close() } catch (e: Exception) { }
        lastReply = 0L
    }
}

/** The one place the screens talk to: which way the pad is going out, and whether it is connected. */
object Link {
    const val PORT = 38517

    private var bt: BtHid? = null
    private var wifi: WifiLink? = null
    private var console: ConsoleLink? = null
    private lateinit var prefs: Prefs
    private var ready = false

    /** Set by whichever screen is visible; always called on the main thread. */
    var onChange: (() -> Unit)? = null

    fun init(ctx: Context, p: Prefs) {
        if (ready) return
        ready = true
        prefs = p
        val app = ctx.applicationContext
        bt = BtHid(app) { onChange?.invoke() }
        wifi = WifiLink { onChange?.invoke() }
        console = ConsoleLink { onChange?.invoke() }
    }

    val btHid: BtHid get() = bt!!
    val wifiLink: WifiLink get() = wifi!!
    val consoleLink: ConsoleLink get() = console!!

    fun send() {
        if (!ready) return
        when (prefs.mode) {
            0 -> bt?.send()
            1 -> wifi?.send()
            else -> console?.sendPad()
        }
    }

    fun connected(): Boolean = when {
        !ready -> false
        prefs.mode == 0 -> bt?.host != null
        prefs.mode == 1 -> wifi?.connected == true
        else -> console?.connected == true
    }

    fun connectedName(): String {
        if (!ready) return ""
        return when (prefs.mode) {
            0 -> bt?.host?.let { bt!!.deviceName(it) } ?: ""
            1 -> wifi?.target ?: ""
            else -> console?.target ?: ""
        }
    }
}
