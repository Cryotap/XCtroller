package com.xctroller.app

import android.content.Context

class Prefs(ctx: Context) {
    private val sp = ctx.applicationContext.getSharedPreferences("xctroller", Context.MODE_PRIVATE)

    /** 0 = Xbox One, 1 = Xbox Series X. */
    var model: Int
        get() = sp.getInt("model", 1)
        set(v) { sp.edit().putInt("model", v).apply() }

    /** 0 = Bluetooth, 1 = Wi-Fi bridge to a PC, 2 = directly to the console. */
    var mode: Int
        get() = sp.getInt("mode", 2)
        set(v) { sp.edit().putInt("mode", v).apply() }

    var host: String
        get() = sp.getString("host", "") ?: ""
        set(v) { sp.edit().putString("host", v).apply() }

    /** The console's IP address for Console mode. */
    var consoleHost: String
        get() = sp.getString("consoleHost", "") ?: ""
        set(v) { sp.edit().putString("consoleHost", v).apply() }

    var haptics: Boolean
        get() = sp.getBoolean("haptics", true)
        set(v) { sp.edit().putBoolean("haptics", v).apply() }
}
