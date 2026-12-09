package com.ztools.app.core

import android.content.Context
import android.content.SharedPreferences

object Prefs {
    private lateinit var sp: SharedPreferences

    fun init(ctx: Context) {
        sp = ctx.getSharedPreferences("ztools", Context.MODE_PRIVATE)
        // 清除旧版与已移除平台/引擎有关的设置。
        sp.edit()
            .remove("douyinCookie")
            .remove("proxy")
            .remove("relayUrl")
            .remove("relayKey")
            .remove("biliCookie")
            .remove("ghMirrors")
            .remove("lastEngineUpdate")
            .apply()
    }

    private fun str(key: String, def: String = ""): String = sp.getString(key, def) ?: def
    private fun put(key: String, v: String) { sp.edit().putString(key, v).apply() }

    var autoPaste: Boolean
        get() = sp.getBoolean("autoPaste", true)
        set(v) { sp.edit().putBoolean("autoPaste", v).apply() }

    /** 已完成的下载记录（JSON 数组） */
    var doneTasks: String
        get() = str("doneTasks", "[]")
        set(v) = put("doneTasks", v)
}
