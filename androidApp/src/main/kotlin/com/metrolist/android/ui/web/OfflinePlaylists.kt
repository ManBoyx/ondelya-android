package com.metrolist.android.ui.web

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Les playlists téléchargées, gardées hors de la page web pour rester lisibles sans connexion. */
internal object OfflinePlaylists {
    private fun prefs(context: Context) = context.getSharedPreferences("ondelya_offline", Context.MODE_PRIVATE)

    @Synchronized
    fun save(
        context: Context,
        id: String,
        title: String,
        songs: JSONArray,
    ) {
        val entry = JSONObject().put("id", id).put("title", title).put("items", songs)
        prefs(context).edit().putString(id, entry.toString()).apply()
    }

    @Synchronized
    fun remove(
        context: Context,
        id: String,
    ) {
        prefs(context).edit().remove(id).apply()
    }

    @Synchronized
    fun all(context: Context): JSONArray =
        JSONArray(
            prefs(context)
                .all.values
                .mapNotNull { (it as? String)?.let(::JSONObject) }
                .sortedBy { it.optString("title").lowercase() },
        )
}
