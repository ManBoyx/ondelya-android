/*
 * Ondelya (version modifiée de Metrolist, 2026)
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.android.ui.web

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import java.io.IOException

/** Où l'interface est publiée, et l'adresse sous laquelle l'appli la sert. */
internal const val UI_BASE = "https://gabter38.github.io/ondelya-android/"
private const val READY_TIMEOUT_MS = 12_000L

private val TYPES =
    mapOf("html" to "text/html", "json" to "application/json", "woff2" to "font/woff2", "png" to "image/png")

/** Le fichier embarqué qui remplace cette adresse, ou null si elle ne fait pas partie de l'interface. */
internal fun bundledPath(url: String): String? {
    if (!url.startsWith(UI_BASE)) return null
    val path =
        url
            .removePrefix(UI_BASE)
            .substringBefore('#')
            .substringBefore('?')
            .ifEmpty { "index.html" }
    return path.takeIf { it.substringAfterLast('.') in TYPES && ".." !in it }?.let { "ui/$it" }
}

/**
 * Charge l'interface et garde la WebView dessus.
 *
 * La passerelle donne accès au compte et au lecteur : seule l'interface d'Ondelya a le droit de
 * s'afficher ici, tout autre lien s'ouvre dans le navigateur.
 *
 * La page est lue sur le téléphone (voir InterfaceStore) mais servie sous l'adresse de la page en ligne :
 * le navigateur y voit une seule et même page, donc les titres likés et les playlists restent là.
 */
internal class InterfacePage(
    private val context: Context,
    private val onGone: () -> Unit,
) : WebViewClient() {
    private val store = InterfaceStore(context.applicationContext)

    /** La page téléchargée en cours d'affichage, ou null quand c'est celle de l'APK. */
    @Volatile
    private var downloaded: File? = null
    private var ready = false

    fun open(view: WebView) {
        downloaded = store.downloaded()
        view.loadUrl("${UI_BASE}index.html")
        view.postDelayed({ if (!ready) openBundled(view) }, READY_TIMEOUT_MS)
    }

    /** L'interface a démarré jusqu'au bout. */
    fun started() {
        ready = true
    }

    /** Cherche une interface plus récente pour le prochain lancement. */
    suspend fun refresh() =
        withContext(Dispatchers.IO) {
            try {
                store.refresh()
            } catch (error: IOException) {
                Timber.d(error, "Pas de nouvelle interface")
            }
        }

    private fun openBundled(view: WebView) {
        val broken = downloaded ?: return
        downloaded = null
        store.reject(broken)
        view.loadUrl("${UI_BASE}index.html")
    }

    override fun shouldInterceptRequest(
        view: WebView,
        request: WebResourceRequest,
    ): WebResourceResponse? {
        val path = bundledPath(request.url.toString()) ?: return null
        return try {
            val page = downloaded.takeIf { path == "ui/index.html" }
            WebResourceResponse(TYPES[path.substringAfterLast('.')], "utf-8", page?.inputStream() ?: store.openBundled(path))
        } catch (_: IOException) {
            // Un fichier que seule la page en ligne connaît : il vient alors du réseau.
            null
        }
    }

    override fun shouldOverrideUrlLoading(
        view: WebView,
        request: WebResourceRequest,
    ): Boolean {
        val url = request.url
        if (request.isForMainFrame && url.toString().startsWith(UI_BASE)) return false
        if (request.isForMainFrame && url.scheme == "https") openOutside(url)
        return true
    }

    private fun openOutside(url: Uri) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: ActivityNotFoundException) {
            // Pas de navigateur sur ce téléphone : le lien ne fait rien.
        }
    }

    override fun onReceivedError(
        view: WebView,
        request: WebResourceRequest,
        error: WebResourceError,
    ) {
        if (request.isForMainFrame) openBundled(view)
    }

    override fun onReceivedHttpError(
        view: WebView,
        request: WebResourceRequest,
        errorResponse: WebResourceResponse,
    ) {
        if (request.isForMainFrame) openBundled(view)
    }

    override fun onRenderProcessGone(
        view: WebView,
        detail: RenderProcessGoneDetail,
    ): Boolean {
        // Sans réponse ici, Android ferme toute l'appli et coupe la musique.
        onGone()
        return true
    }
}
