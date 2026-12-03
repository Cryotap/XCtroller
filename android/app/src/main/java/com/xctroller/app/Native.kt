package com.xctroller.app

/** JNI bridge to the Rust core (libxctroller.so). */
object Native {
    init { System.loadLibrary("xctroller") }

    /** Picks the model the touch engine uses (0 = Xbox One, 1 = Xbox Series X) and returns its drawing description. */
    @JvmStatic external fun selectModel(model: Int): String
    /** Drawing description of a model without selecting it (used for the previews). */
    @JvmStatic external fun describe(model: Int): String

    /** Coordinates are in the 1000 x 600 controller space, not pixels. */
    @JvmStatic external fun touchDown(id: Int, x: Float, y: Float, now: Long)
    @JvmStatic external fun touchMove(id: Int, x: Float, y: Float)
    @JvmStatic external fun touchUp(id: Int, now: Long)
    @JvmStatic external fun cancelAll()
    /** Ends stick clicks; true if the pad changed. */
    @JvmStatic external fun tick(now: Long): Boolean
    /** True once after each change of the pad. */
    @JvmStatic external fun takeDirty(): Boolean

    @JvmStatic external fun bits(): Int
    /** 0..3 = left x, left y, right x, right y (-1..1, y down); 4, 5 = left, right trigger (0..1). */
    @JvmStatic external fun axis(i: Int): Float

    @JvmStatic external fun hidDescriptor(): ByteArray
    @JvmStatic external fun hidReportId(): Int
    @JvmStatic external fun hidReport(): ByteArray
    @JvmStatic external fun packet(seq: Int): ByteArray

    // Console navigation (Xbox SmartGlass). Byte building only; Kotlin does crypto and sockets.
    @JvmStatic external fun sgDiscovery(): ByteArray
    /** The console's 64-byte public key from a discovery response, or an empty array. */
    @JvmStatic external fun sgPublicKey(discoveryResponse: ByteArray): ByteArray
    @JvmStatic external fun sgConnectPlain(): ByteArray
    @JvmStatic external fun sgConnectFrame(uuid: ByteArray, pubkey: ByteArray, keyMode: Int, iv: ByteArray, protLen: Int, enc: ByteArray): ByteArray
    @JvmStatic external fun sgMsgHeader(seq: Int, source: Int, msgType: Int, needAck: Boolean, channel: Long, protLen: Int): ByteArray
    @JvmStatic external fun sgLocalJoin(): ByteArray
    @JvmStatic external fun sgChannelStart(requestId: Int): ByteArray
    @JvmStatic external fun sgAck(low: Int, seq: Int): ByteArray
    @JvmStatic /** [stickAsDpad]: the left stick also presses the D-pad (console menus ignore stick movement). */
    @JvmStatic external fun sgGamepad(timestamp: Long, stickAsDpad: Boolean): ByteArray
    @JvmStatic external fun sgPad16(data: ByteArray): ByteArray
}

/** Same bit values as the Rust core's pad.rs. */
object Btn {
    const val A = 1
    const val B = 2
    const val X = 4
    const val Y = 8
    const val LB = 16
    const val RB = 32
    const val VIEW = 64
    const val MENU = 128
    const val XBOX = 256
    const val L3 = 512
    const val R3 = 1024
    const val SHARE = 2048
    const val UP = 4096
    const val DOWN = 8192
    const val LEFT = 16384
    const val RIGHT = 32768
}
