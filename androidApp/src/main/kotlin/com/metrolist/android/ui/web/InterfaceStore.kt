/*
 * Ondelya (version modifiée de Metrolist, 2026)
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.android.ui.web

import android.content.Context
import androidx.core.content.edit
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

private const val MAX_PAGE_BYTES = 2_000_000

/**
 * Les versions de l'interface présentes sur le téléphone : celle de l'APK, et la dernière publiée en ligne.
 *
 * La plus récente s'affiche tout de suite, sans attendre le réseau. Une version plus récente publiée
 * entre-temps est téléchargée pendant ce temps et sert au lancement suivant. Seul un numéro plus grand
 * (ui/VERSION) remplace une page : une page en ligne en retard sur l'APK ne la fait plus reculer.
 */
internal class InterfaceStore(
    private val context: Context,
) {
    private val folder = File(context.filesDir, "interface")
    private val prefs = context.getSharedPreferences("ondelya_ui", Context.MODE_PRIVATE)
    private val bundledVersion by lazy {
        context.assets.open("ui/version.json").bufferedReader().use { parseVersion(it.readText()) } ?: 0
    }

    /** La page téléchargée si elle est plus récente que celle de l'APK, sinon null. */
    fun downloaded(): File? = newestPage(folder.list().orEmpty().toList(), bundledVersion)?.let { File(folder, "$it.html") }

    fun openBundled(path: String): InputStream = context.assets.open(path)

    /** Cette page n'a pas démarré : on ne la reprendra plus. */
    fun reject(page: File) {
        prefs.edit { putInt("rejected", page.nameWithoutExtension.toIntOrNull() ?: 0) }
        page.delete()
    }

    /** Télécharge la page en ligne si elle est plus récente que toutes celles d'ici. */
    fun refresh() {
        val current = downloaded()?.nameWithoutExtension?.toIntOrNull() ?: bundledVersion
        val online = parseVersion(read("version.json")) ?: return
        if (online <= current || online == prefs.getInt("rejected", 0)) return
        val page = read("index.html?v=$online")
        if (!isInterface(page, online)) return
        folder.mkdirs()
        val partial = File(folder, "$online.part")
        partial.writeText(page)
        if (!partial.renameTo(File(folder, "$online.html"))) throw IOException("Interface $online non enregistrée")
        // La page affichée est déjà en mémoire : les anciennes ne servent plus.
        folder.listFiles().orEmpty().filter { it.name != "$online.html" }.forEach { it.delete() }
    }

    private fun read(path: String): String {
        val connection = URL(UI_BASE + path).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 25_000
            connection.useCaches = false
            if (connection.responseCode != HttpURLConnection.HTTP_OK || !connection.url.toString().startsWith(UI_BASE)) {
                throw IOException("Interface en ligne : réponse ${connection.responseCode}")
            }
            val bytes = connection.inputStream.use { it.readUpTo(MAX_PAGE_BYTES) }
            return bytes.toString(Charsets.UTF_8)
        } finally {
            connection.disconnect()
        }
    }
}

private fun InputStream.readUpTo(limit: Int): ByteArray {
    val bytes = ByteArrayOutputStream()
    val buffer = ByteArray(16 * 1024)
    while (true) {
        val count = read(buffer)
        if (count < 0) return bytes.toByteArray()
        bytes.write(buffer, 0, count)
        if (bytes.size() > limit) throw IOException("Interface en ligne trop lourde")
    }
}

internal fun parseVersion(json: String): Int? = runCatching { JSONObject(json).getString("ui").toInt() }.getOrNull()

/** Le numéro de la page téléchargée à afficher, ou null si celle de l'APK est au moins aussi récente. */
internal fun newestPage(
    names: List<String>,
    bundled: Int,
): Int? = names.mapNotNull { it.removeSuffix(".html").toIntOrNull() }.maxOrNull()?.takeIf { it > bundled }

/** Vrai si la page est entière et porte bien ce numéro : le cache de GitHub peut servir la précédente. */
internal fun isInterface(
    page: String,
    version: Int,
): Boolean = "<meta name=\"ondelya-ui\" content=\"$version\">" in page && page.trimEnd().endsWith("</html>")
