package com.example.taskertorch

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * The news channels saved in the app: a name and a YouTube link for each.
 * Text just the name (for example  tv9 marathi  or  tv tv9 marathi ) to play it on the TV.
 */
object ChannelStore {

    class Channel(val name: String, val url: String)

    fun load(context: Context): List<Channel> {
        val raw = prefs(context).getString(Prefs.CHANNELS, "[]") ?: "[]"
        return try {
            val array = JSONArray(raw)
            (0 until array.length()).map {
                val item = array.getJSONObject(it)
                Channel(item.getString("name"), item.getString("url"))
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** Adds the channel, or replaces the one that has the same name. */
    fun upsert(context: Context, channel: Channel) {
        val updated = load(context).filter { normalize(it.name) != normalize(channel.name) } + channel
        save(context, updated)
    }

    fun remove(context: Context, name: String) {
        save(context, load(context).filter { normalize(it.name) != normalize(name) })
    }

    /**
     * Finds the channel an SMS asks for. The whole SMS must be the channel name,
     * optionally with "tv" in front. Capital letters and extra spaces do not matter.
     */
    fun match(context: Context, smsBody: String): Channel? {
        val text = normalize(smsBody)
        val candidates = mutableListOf(text)
        if (text.startsWith("tv ")) candidates.add(text.removePrefix("tv ").trim())
        return load(context).firstOrNull { normalize(it.name) in candidates }
    }

    private fun save(context: Context, channels: List<Channel>) {
        val array = JSONArray()
        channels.forEach {
            array.put(JSONObject().put("name", it.name).put("url", it.url))
        }
        prefs(context).edit().putString(Prefs.CHANNELS, array.toString()).apply()
    }

    private fun normalize(text: String): String = text.trim().lowercase().replace(Regex("\\s+"), " ")

    private fun prefs(context: Context) = context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
}
