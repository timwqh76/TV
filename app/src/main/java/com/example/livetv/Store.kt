package com.example.livetv

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class Store(ctx: Context) {
    private val sp = ctx.getSharedPreferences("live", Context.MODE_PRIVATE)

    fun loadImported(): List<Raw> {
        val out = ArrayList<Raw>()
        try {
            val a = JSONArray(sp.getString("imported", "[]") ?: "[]")
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                out.add(Raw(o.getString("n"), o.getString("g"), o.optString("l", ""), o.getString("u")))
            }
        } catch (e: Exception) {
            // 数据损坏时当作没有
        }
        return out
    }

    fun saveImported(list: List<Raw>) {
        val a = JSONArray()
        for (r in list) {
            a.put(JSONObject().put("n", r.name).put("g", r.group).put("l", r.logo).put("u", r.url))
        }
        sp.edit().putString("imported", a.toString()).apply()
    }

    fun loadStrings(key: String): MutableList<String> {
        val out = ArrayList<String>()
        try {
            val a = JSONArray(sp.getString(key, "[]") ?: "[]")
            for (i in 0 until a.length()) out.add(a.getString(i))
        } catch (e: Exception) {
        }
        return out
    }

    fun saveStrings(key: String, list: Collection<String>) {
        val a = JSONArray()
        for (s in list) a.put(s)
        sp.edit().putString(key, a.toString()).apply()
    }

    fun loadStatus(): Map<String, Int> {
        val out = HashMap<String, Int>()
        try {
            val o = JSONObject(sp.getString("status", "{}") ?: "{}")
            val it = o.keys()
            while (it.hasNext()) {
                val k = it.next()
                out[k] = o.getInt(k)
            }
        } catch (e: Exception) {
        }
        return out
    }

    fun loadInt(key: String, def: Int): Int = sp.getInt(key, def)

    fun saveInt(key: String, v: Int) {
        sp.edit().putInt(key, v).apply()
    }

    fun saveStatus(m: Map<String, Int>) {
        val o = JSONObject()
        for ((k, v) in m) o.put(k, v)
        sp.edit().putString("status", o.toString()).apply()
    }
}
