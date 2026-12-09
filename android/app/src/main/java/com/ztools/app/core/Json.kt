package com.ztools.app.core

import org.json.JSONArray
import org.json.JSONObject

/** 按 "a.b.0.c" 路径取值；缺失或为 JSON null 时返回 null */
fun jget(root: Any?, path: String): Any? {
    var cur: Any? = root
    for (part in path.split('.')) {
        val c = cur
        cur = when (c) {
            is JSONObject -> if (c.has(part)) c.get(part) else return null
            is JSONArray -> {
                val i = part.toIntOrNull() ?: return null
                if (i < 0 || i >= c.length()) return null
                c.get(i)
            }
            else -> return null
        }
        if (cur === JSONObject.NULL) return null
    }
    return cur
}

fun jstr(root: Any?, path: String): String = when (val v = jget(root, path)) {
    null -> ""
    is String -> v
    else -> v.toString()
}

fun jlong(root: Any?, path: String, def: Long = 0L): Long = when (val v = jget(root, path)) {
    is Number -> v.toLong()
    is String -> v.toLongOrNull() ?: def
    else -> def
}

fun jint(root: Any?, path: String, def: Int = 0): Int = when (val v = jget(root, path)) {
    is Number -> v.toInt()
    is String -> v.toIntOrNull() ?: def
    else -> def
}

fun jdouble(root: Any?, path: String, def: Double = 0.0): Double = when (val v = jget(root, path)) {
    is Number -> v.toDouble()
    is String -> v.toDoubleOrNull() ?: def
    else -> def
}

fun jarr(root: Any?, path: String): JSONArray? = jget(root, path) as? JSONArray

fun jobj(root: Any?, path: String): JSONObject? = jget(root, path) as? JSONObject

/** 在任意层级里找第一个名为 key 的字段 */
fun findKey(node: Any?, key: String, depth: Int = 0): Any? {
    if (depth > 14) return null
    when (node) {
        is JSONObject -> {
            if (node.has(key) && node.get(key) !== JSONObject.NULL) return node.get(key)
            val iter = node.keys()
            while (iter.hasNext()) {
                val r = findKey(node.opt(iter.next()), key, depth + 1)
                if (r != null) return r
            }
        }
        is JSONArray -> {
            for (i in 0 until node.length()) {
                val r = findKey(node.opt(i), key, depth + 1)
                if (r != null) return r
            }
        }
        else -> {}
    }
    return null
}

fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }

fun JSONArray.strings(): List<String> = (0 until length()).mapNotNull { i ->
    val v = opt(i)
    if (v is String) v else null
}
