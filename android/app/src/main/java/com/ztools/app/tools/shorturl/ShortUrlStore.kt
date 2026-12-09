package com.ztools.app.tools.shorturl

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class HistoryItem(
    val longUrl: String,
    val shortUrl: String,
    /** 服务名称（显示用），例如 "is.gd" */
    val service: String,
    val time: Long,
)

/** 短网址工具的本地存储：历史记录 + 个人偏好，都放在 SharedPreferences。 */
class ShortUrlStore(context: Context) {

    private val prefs =
        context.applicationContext.getSharedPreferences("ztools_shorturl", Context.MODE_PRIVATE)

    fun loadHistory(): List<HistoryItem> {
        val raw = prefs.getString("history", null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val l = o.optString("l")
                val s = o.optString("s")
                if (l.isBlank() || s.isBlank()) null
                else HistoryItem(l, s, o.optString("v"), o.optLong("t"))
            }
        }.getOrDefault(emptyList())
    }

    fun saveHistory(items: List<HistoryItem>) {
        val arr = JSONArray()
        items.forEach {
            arr.put(
                JSONObject()
                    .put("l", it.longUrl)
                    .put("s", it.shortUrl)
                    .put("v", it.service)
                    .put("t", it.time)
            )
        }
        prefs.edit().putString("history", arr.toString()).apply()
    }

    /** 没存过、或存的是已删除的选择（旧的「自动」、is.gd、TinyURL、da.gd 等）时，迁移保存为 v.gd。 */
    fun loadService(): ServiceId {
        val name = prefs.getString("service", null)
        val found = ServiceId.entries.firstOrNull { it.name == name }
        if (found != null) return found
        prefs.edit().putString("service", ServiceId.VGd.name).apply()
        return ServiceId.VGd
    }

    fun saveService(service: ServiceId) {
        prefs.edit().putString("service", service.name).apply()
    }

    fun loadCustomTemplate(): String = prefs.getString("custom_template", "") ?: ""

    fun saveCustomTemplate(template: String) {
        prefs.edit().putString("custom_template", template).apply()
    }

    fun loadAutoCopy(): Boolean = prefs.getBoolean("auto_copy", true)

    fun saveAutoCopy(enabled: Boolean) {
        prefs.edit().putBoolean("auto_copy", enabled).apply()
    }
}
