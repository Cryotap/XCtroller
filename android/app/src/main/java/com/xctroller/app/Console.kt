package com.xctroller.app

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.math.BigInteger
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Connection stages of [ConsoleLink]. */
object Cs {
    const val IDLE = 0
    const val DISCOVERING = 1
    const val CONNECTING = 2
    const val JOINING = 3
    const val OPENING = 4
    const val READY = 5
    const val FAILED = 6
}

/** The encryption the console's remote-control protocol uses: ECDH P-256, SHA-512 key split, AES-128-CBC, HMAC-SHA256. */
class SgCrypto(consoleKey: ByteArray) {
    val publicXY: ByteArray
    private val aesKey: ByteArray
    private val ivKey: ByteArray
    private val macKey: ByteArray

    init {
        val gen = KeyPairGenerator.getInstance("EC")
        gen.initialize(ECGenParameterSpec("secp256r1"))
        val mine = gen.generateKeyPair()
        val pub = mine.public as ECPublicKey
        publicXY = fixed32(pub.w.affineX) + fixed32(pub.w.affineY)

        val params = AlgorithmParameters.getInstance("EC")
        params.init(ECGenParameterSpec("secp256r1"))
        val spec = params.getParameterSpec(ECParameterSpec::class.java)
        val point = ECPoint(BigInteger(1, consoleKey.copyOfRange(0, 32)), BigInteger(1, consoleKey.copyOfRange(32, 64)))
        val theirs = KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(point, spec))

        val agree = KeyAgreement.getInstance("ECDH")
        agree.init(mine.private)
        agree.doPhase(theirs, true)
        val secret = agree.generateSecret()

        val sha = MessageDigest.getInstance("SHA-512")
        sha.update(PRE_SALT)
        sha.update(secret)
        sha.update(POST_SALT)
        val d = sha.digest()
        aesKey = d.copyOfRange(0, 16)
        ivKey = d.copyOfRange(16, 32)
        macKey = d.copyOfRange(32, 64)
    }

    private fun fixed32(v: BigInteger): ByteArray {
        val b = v.toByteArray()
        val out = ByteArray(32)
        if (b.size >= 32) System.arraycopy(b, b.size - 32, out, 0, 32) else System.arraycopy(b, 0, out, 32 - b.size, b.size)
        return out
    }

    private fun aes(mode: Int, key: ByteArray, iv: ByteArray, data: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/CBC/NoPadding")
        c.init(mode, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        return c.doFinal(data)
    }

    /** Data must already be a multiple of 16 bytes (Native.sgPad16). */
    fun encrypt(data: ByteArray, iv: ByteArray): ByteArray = aes(Cipher.ENCRYPT_MODE, aesKey, iv, data)
    fun decrypt(data: ByteArray, iv: ByteArray): ByteArray = aes(Cipher.DECRYPT_MODE, aesKey, iv, data)

    /** Message packets derive their IV from the first 16 bytes of their own header. */
    fun ivFor(header16: ByteArray): ByteArray = aes(Cipher.ENCRYPT_MODE, ivKey, ByteArray(16), header16)

    fun mac(data: ByteArray): ByteArray {
        val m = Mac.getInstance("HmacSHA256")
        m.init(SecretKeySpec(macKey, "HmacSHA256"))
        return m.doFinal(data)
    }

    companion object {
        private val PRE_SALT = byteArrayOf(0xD6.toByte(), 0x37, 0xF1.toByte(), 0xAA.toByte(), 0xE2.toByte(), 0xF0.toByte(), 0x41, 0x8C.toByte())
        private val POST_SALT = byteArrayOf(0xA8.toByte(), 0xF8.toByte(), 0x1A, 0x57, 0x4E, 0x22, 0x8A.toByte(), 0xB7.toByte())
    }
}

/** A console that answered the scan. */
class FoundConsole(val ip: String, val name: String)

/**
 * Talks to an Xbox One / Series X|S on the local network using the console's built-in remote
 * control (the protocol the old Xbox app used), anonymously and with no Microsoft sign-in.
 * Needs "Allow connections from any device" turned on at the console.
 *
 * Steps: discovery -> connect (ECDH) -> local join -> open the input channel -> gamepad frames.
 */
class ConsoleLink(private val changed: () -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private val exec = Executors.newSingleThreadExecutor()
    private val rnd = SecureRandom()

    @Volatile var state = Cs.IDLE
        private set
    @Volatile var note = ""
        private set
    @Volatile var target = ""
        private set

    private var socket: DatagramSocket? = null
    private var addr: InetAddress? = null
    private var crypto: SgCrypto? = null
    private var consoleKey = ByteArray(0)
    private val uuid = ByteArray(16)
    private var gen = 0
    private var attempt = 0
    private var seq = 1
    private var participant = 0
    private var channel = 0L
    private var lastIn = 0
    private var lastRx = 0L

    val connected: Boolean get() = state == Cs.READY

    /** Consoles found by [scan], newest scan only. */
    val found = CopyOnWriteArrayList<FoundConsole>()
    @Volatile var scanning = false
        private set

    /** Asks the whole network "who is an Xbox?" for a few seconds and collects the answers. */
    fun scan() {
        if (scanning) return
        scanning = true
        found.clear()
        notifyUi()
        val t = Thread {
            var s: DatagramSocket? = null
            try {
                s = DatagramSocket()
                s.broadcast = true
                s.soTimeout = 400
                val ask = Native.sgDiscovery()
                val targets = broadcastAddresses()
                val end = SystemClock.elapsedRealtime() + 4500
                var lastAsk = 0L
                val buf = ByteArray(2048)
                while (SystemClock.elapsedRealtime() < end) {
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastAsk > 1000) {
                        lastAsk = now
                        for (a in targets) {
                            try { s.send(DatagramPacket(ask, ask.size, a, SG_PORT)) } catch (e: Exception) { }
                        }
                    }
                    try {
                        val p = DatagramPacket(buf, buf.size)
                        s.receive(p)
                        val d = p.data.copyOf(p.length)
                        val ip = p.address.hostAddress ?: continue
                        if (d.size > 6 && u16(d, 0) == 0xDD01 && found.none { it.ip == ip }) {
                            found.add(FoundConsole(ip, consoleName(d)))
                            notifyUi()
                        }
                    } catch (e: SocketTimeoutException) {
                        // keep listening
                    }
                }
            } catch (e: Exception) {
                // no network; the list stays empty
            } finally {
                try { s?.close() } catch (e: Exception) { }
                scanning = false
                notifyUi()
            }
        }
        t.isDaemon = true
        t.start()
    }

    private fun broadcastAddresses(): Set<InetAddress> {
        val out = LinkedHashSet<InetAddress>()
        try { out.add(InetAddress.getByName("255.255.255.255")) } catch (e: Exception) { }
        try {
            val all = NetworkInterface.getNetworkInterfaces()
            while (all != null && all.hasMoreElements()) {
                val ni = all.nextElement()
                if (!ni.isUp || ni.isLoopback) continue
                for (ia in ni.interfaceAddresses) ia.broadcast?.let { out.add(it) }
            }
        } catch (e: Exception) { }
        return out
    }

    /** The console name sits after the flags and type; the exact offset differs between notes, so try both. */
    private fun consoleName(d: ByteArray): String {
        for (off in intArrayOf(12, 14)) {
            if (off + 2 >= d.size) continue
            val len = u16(d, off)
            if (len in 1..40 && off + 2 + len < d.size && d[off + 2 + len].toInt() == 0) {
                val name = String(d, off + 2, len, Charsets.UTF_8)
                if (name.all { it.code >= 32 }) return name
            }
        }
        return "Xbox"
    }

    private fun notifyUi() { main.post { changed() } }

    private fun fail(msg: String) {
        state = Cs.FAILED
        note = msg
        notifyUi()
    }

    private fun later(g: Int, ms: Long, block: () -> Unit) {
        main.postDelayed({ exec.execute { if (g == gen) block() } }, ms)
    }

    /** Accepts an address like 192.168.1.30 (the console's IP, from its network settings). */
    fun connect(text: String) {
        close()
        val t = text.trim()
        if (t.isEmpty()) {
            note = "Type the console's IP address first"
            notifyUi()
            return
        }
        gen++
        val g = gen
        target = t
        state = Cs.DISCOVERING
        note = "Looking for the console..."
        notifyUi()
        exec.execute {
            try {
                addr = InetAddress.getByName(t)
                val s = DatagramSocket()
                s.soTimeout = 1000
                socket = s
                startReceiver(s, g)
                discover(g, 0)
            } catch (e: Exception) {
                if (g == gen) fail("Could not reach that address")
            }
        }
    }

    fun close() {
        gen++
        state = Cs.IDLE
        note = ""
        val s = socket
        socket = null
        crypto = null
        seq = 1
        lastIn = 0
        participant = 0
        channel = 0L
        try { s?.close() } catch (e: Exception) { }
    }

    private fun startReceiver(s: DatagramSocket, g: Int) {
        val t = Thread {
            val buf = ByteArray(2048)
            while (g == gen && !s.isClosed) {
                try {
                    val p = DatagramPacket(buf, buf.size)
                    s.receive(p)
                    val d = p.data.copyOf(p.length)
                    exec.execute { handle(d, g) }
                } catch (e: SocketTimeoutException) {
                    // keep waiting
                } catch (e: Exception) {
                    return@Thread
                }
            }
        }
        t.isDaemon = true
        t.start()
    }

    private fun send(data: ByteArray) {
        val s = socket ?: return
        val a = addr ?: return
        try { s.send(DatagramPacket(data, data.size, a, SG_PORT)) } catch (e: Exception) { }
    }

    // ---- stage 1: discovery ------------------------------------------------------------------

    private fun discover(g: Int, n: Int) {
        if (g != gen || state != Cs.DISCOVERING) return
        if (n >= 6) {
            fail("The console did not answer. Check its IP address, that it is on, and that this phone is on the same Wi-Fi.")
            return
        }
        send(Native.sgDiscovery())
        later(g, 1500) { discover(g, n + 1) }
    }

    // ---- incoming packets --------------------------------------------------------------------

    private fun handle(d: ByteArray, g: Int) {
        if (g != gen || d.size < 6) return
        lastRx = SystemClock.elapsedRealtime()
        try {
            when (u16(d, 0)) {
                0xDD01 -> onDiscovery(d, g)
                0xCC01 -> onConnectResponse(d, g)
                0xD00D -> onMessage(d)
            }
        } catch (e: Exception) {
            // a packet we could not read; ignore it
        }
    }

    private fun onDiscovery(d: ByteArray, g: Int) {
        if (state != Cs.DISCOVERING) return
        val key = Native.sgPublicKey(d)
        if (key.size != 64) {
            fail("Could not read the console's security certificate")
            return
        }
        consoleKey = key
        try {
            crypto = SgCrypto(key)
        } catch (e: Exception) {
            fail("Encryption could not be set up on this phone")
            return
        }
        rnd.nextBytes(uuid)
        state = Cs.CONNECTING
        note = "Connecting..."
        attempt = 0
        notifyUi()
        sendConnect(g)
    }

    // ---- stage 2: connect --------------------------------------------------------------------

    /** The public key can be sent as 64 bytes or 04+64; try both until the console answers. */
    private fun sendConnect(g: Int) {
        if (g != gen || state != Cs.CONNECTING) return
        val c = crypto ?: return
        if (attempt >= 4) {
            fail("The console did not accept the connection. On the Xbox, turn on Remote features and choose \"Allow connections from any device\".")
            return
        }
        val mode = attempt % 2
        attempt++
        val plain = Native.sgConnectPlain()
        val iv = ByteArray(16)
        rnd.nextBytes(iv)
        val enc = c.encrypt(Native.sgPad16(plain), iv)
        val frame = Native.sgConnectFrame(uuid, c.publicXY, mode, iv, plain.size, enc)
        if (frame.isEmpty()) {
            fail("Internal error building the connect request")
            return
        }
        send(frame + c.mac(frame))
        later(g, 2500) { sendConnect(g) }
    }

    private fun onConnectResponse(d: ByteArray, g: Int) {
        if (state != Cs.CONNECTING) return
        val c = crypto ?: return
        val unprot = u16(d, 2)
        val protLen = u16(d, 4)
        if (unprot < 16 || d.size < 8 + unprot) return
        val iv = d.copyOfRange(8, 24)
        val encStart = 8 + unprot
        val encLen = ((protLen + 15) / 16) * 16
        if (encLen < 8 || d.size < encStart + encLen) return
        val dec = c.decrypt(d.copyOfRange(encStart, encStart + encLen), iv)
        val result = u16(dec, 0)
        if (result != 0) {
            fail(connectError(result))
            return
        }
        participant = ByteBuffer.wrap(dec).getInt(4)
        state = Cs.JOINING
        note = "Joining..."
        notifyUi()
        message(M_LOCAL_JOIN, true, 0L, Native.sgLocalJoin())
        later(g, 400) { openChannel(g, 0) }
        later(g, 3000) { keepAlive(g) }
    }

    private fun connectError(code: Int): String = when (code) {
        3 -> "The console refuses anonymous connections. On the Xbox choose Settings > Devices & connections > Remote features > Xbox app preferences > \"Allow connections from any device\"."
        4 -> "The console has too many connected devices. Disconnect one and try again."
        5 -> "Remote features are switched off on the console. Turn them on in Settings > Devices & connections > Remote features."
        6, 7, 8, 9 -> "The console wants a signed-in Xbox app connection. Choose \"Allow connections from any device\" in Xbox app preferences."
        else -> "The console refused the connection (code $code)."
    }

    // ---- stage 3: input channel --------------------------------------------------------------

    private fun openChannel(g: Int, n: Int) {
        if (g != gen || (state != Cs.JOINING && state != Cs.OPENING)) return
        if (n >= 4) {
            fail("The console did not open the controller input. Try connecting again.")
            return
        }
        state = Cs.OPENING
        message(M_CHANNEL_START, true, 0L, Native.sgChannelStart(1))
        later(g, 2500) { openChannel(g, n + 1) }
    }

    private fun onMessage(d: ByteArray) {
        val c = crypto ?: return
        if (d.size < HEADER_LEN + 16 + MAC_LEN) return
        val protLen = u16(d, 2)
        val seqIn = ByteBuffer.wrap(d).getInt(4)
        val flags = u16(d, 16)
        val type = flags and 0x0FFF
        val needAck = flags and 0x2000 != 0
        val encLen = d.size - HEADER_LEN - MAC_LEN
        if (encLen % 16 != 0) return
        val iv = c.ivFor(d.copyOfRange(0, 16))
        val dec = c.decrypt(d.copyOfRange(HEADER_LEN, HEADER_LEN + encLen), iv)
        val p = if (protLen <= dec.size) dec.copyOfRange(0, protLen) else dec
        lastIn = seqIn

        when (type) {
            M_CHANNEL_START_RESPONSE -> {
                val b = ByteBuffer.wrap(p)
                if (p.size >= 16) {
                    val result = b.getInt(12)
                    if (result == 0) {
                        channel = b.getLong(4)
                        state = Cs.READY
                        note = ""
                        notifyUi()
                        sendPad()
                    } else {
                        fail("The console refused the controller input (code $result)")
                    }
                }
            }
            M_DISCONNECT -> {
                fail("The console ended the connection")
                return
            }
        }
        if (needAck) message(M_ACK, false, ACK_CHANNEL, Native.sgAck(seqIn, seqIn))
    }

    // ---- outgoing messages -------------------------------------------------------------------

    private fun message(type: Int, needAck: Boolean, ch: Long, payload: ByteArray) {
        val c = crypto ?: return
        val header = Native.sgMsgHeader(seq++, participant, type, needAck, ch, payload.size)
        val enc = c.encrypt(Native.sgPad16(payload), c.ivFor(header.copyOfRange(0, 16)))
        val packet = header + enc
        send(packet + c.mac(packet))
    }

    private fun keepAlive(g: Int) {
        if (g != gen || state == Cs.IDLE || state == Cs.FAILED) return
        if (SystemClock.elapsedRealtime() - lastRx > 12000) {
            fail("Lost the connection to the console")
            return
        }
        message(M_ACK, true, ACK_CHANNEL, Native.sgAck(lastIn, lastIn))
        later(g, 3000) { keepAlive(g) }
    }

    /** Sends the current pad (called from the UI whenever it changes, and every half second). */
    fun sendPad() {
        if (state != Cs.READY) return
        val g = gen
        exec.execute {
            if (g == gen && state == Cs.READY) {
                message(M_GAMEPAD, false, channel, Native.sgGamepad(SystemClock.elapsedRealtime() * 1000L, true))
            }
        }
    }

    private fun u16(d: ByteArray, o: Int): Int = ((d[o].toInt() and 0xFF) shl 8) or (d[o + 1].toInt() and 0xFF)

    companion object {
        const val SG_PORT = 5050
        private const val HEADER_LEN = 26
        private const val MAC_LEN = 32
        private const val ACK_CHANNEL = 0x1000000000000000L
        private const val M_ACK = 0x001
        private const val M_LOCAL_JOIN = 0x003
        private const val M_CHANNEL_START = 0x026
        private const val M_CHANNEL_START_RESPONSE = 0x027
        private const val M_DISCONNECT = 0x02A
        private const val M_GAMEPAD = 0xF0A
    }
}
