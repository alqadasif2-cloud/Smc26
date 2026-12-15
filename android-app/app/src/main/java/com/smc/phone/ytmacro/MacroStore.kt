package com.smc.phone.ytmacro

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** تخزين عدة تسجيلات بأسماء مختلفة. */
object MacroStore {
    private const val PREFS = "macros"
    private const val KEY = "all"

    private fun read(ctx: Context): JSONObject = try {
        JSONObject(ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "{}") ?: "{}")
    } catch (e: Exception) { JSONObject() }

    private fun write(ctx: Context, o: JSONObject) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, o.toString()).apply()
    }

    fun names(ctx: Context): List<String> = read(ctx).keys().asSequence().toList().sorted()

    fun count(ctx: Context, name: String): Int = read(ctx).optJSONArray(name)?.length() ?: 0

    fun save(ctx: Context, name: String, list: List<Stroke>) {
        val arr = JSONArray()
        for (s in list) {
            arr.put(JSONObject().apply {
                put("x1", s.x1.toDouble()); put("y1", s.y1.toDouble())
                put("x2", s.x2.toDouble()); put("y2", s.y2.toDouble())
                put("dur", s.dur); put("gap", s.gap)
                put("type", s.type); put("url", s.url)
            })
        }
        val all = read(ctx)
        all.put(name, arr)
        write(ctx, all)
    }

    fun load(ctx: Context, name: String): List<Stroke> {
        val out = mutableListOf<Stroke>()
        try {
            val arr = read(ctx).optJSONArray(name) ?: return out
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(
                    Stroke(
                        o.getDouble("x1").toFloat(), o.getDouble("y1").toFloat(),
                        o.getDouble("x2").toFloat(), o.getDouble("y2").toFloat(),
                        o.getLong("dur"), o.getLong("gap"),
                        o.optString("type", "gesture"),
                        o.optString("url", "")
                    )
                )
            }
        } catch (e: Exception) { }
        return out
    }

    fun delete(ctx: Context, name: String) {
        val all = read(ctx)
        all.remove(name)
        write(ctx, all)
    }
}
