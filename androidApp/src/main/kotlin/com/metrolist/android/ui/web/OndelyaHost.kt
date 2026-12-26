/*
 * Ondelya (version modifiée de Metrolist, 2026)
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.android.ui.web

import android.app.SearchManager
import android.content.Intent
import android.os.Build
import android.provider.MediaStore
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleStartEffect
import com.metrolist.android.App
import com.metrolist.android.BuildConfig
import com.metrolist.android.deviceconnect.AndroidDeviceConnect
import com.metrolist.android.extensions.findActivity
import com.metrolist.android.locale.AppLocale
import com.metrolist.android.playback.PlayerConnection
import com.metrolist.android.playback.resolveIncomingPlaybackSong
import com.metrolist.android.playback.voiceSearchRequest
import com.metrolist.android.ui.IncomingDestination
import com.metrolist.android.ui.player.PictureInPictureHelper
import com.metrolist.android.ui.theme.MetrolistTheme
import com.metrolist.android.ui.toIncomingDestination
import com.metrolist.android.update.AppUpdateManager
import com.metrolist.android.viewmodels.LibraryViewModel
import com.metrolist.shared.auth.AuthManager
import com.metrolist.shared.auth.YouTubeSessionState
import com.metrolist.shared.deviceconnect.DeviceConnectPairingHost
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.action_login
import com.metrolist.shared.generated.resources.action_not_now
import com.metrolist.shared.generated.resources.continue_playback_message
import com.metrolist.shared.generated.resources.continue_playback_title
import com.metrolist.shared.generated.resources.play
import com.metrolist.shared.generated.resources.youtube_music
import com.metrolist.shared.generated.resources.youtube_session_expired_message
import com.metrolist.shared.generated.resources.youtube_session_expired_title
import com.metrolist.shared.model.SearchFilter
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.GlobalYouTube
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.state.applyContentRegion
import com.metrolist.shared.ui.components.AlertDialog
import com.metrolist.shared.ui.components.PopupVisibility
import com.metrolist.shared.ui.player.shouldShowMusicVideoSurface
import com.metrolist.shared.utils.BlockScreenshots
import kotlinx.coroutines.Deferred
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel

/**
 * Le service de l'appli autour de la page web : session, région, bibliothèque, mises à jour, liens reçus.
 *
 * Il remplace MetrolistApp, dont l'accueil, le lecteur et les menus étaient construits et animés en
 * entier derrière la page, sans jamais se voir. Seules les boîtes de dialogue passaient devant elle.
 */
@Composable
internal fun OndelyaHost(
    player: PlayerConnection,
    incomingIntent: Intent?,
    incomingPlaybackSong: Deferred<SongItem>?,
    onLogin: (String) -> Unit,
    onIncomingIntentConsumed: (Intent) -> Unit,
) {
    val context = LocalContext.current
    LifecycleStartEffect(Unit) {
        App.instance.playbackNetworkMonitor.refresh()
        onStopOrDispose { }
    }
    Settings.shared.systemInDarkTheme = isSystemInDarkTheme()
    GlobalYouTube.applyContentRegion(
        contentCountry = Settings.shared.contentCountry,
        contentLanguage = Settings.shared.contentLanguage,
        systemLocale = AppLocale.systemLocale(context),
    )
    LaunchedEffect(Unit) {
        val auth = AuthManager()
        auth.restorePersistedSession()
        auth.restoreSession()
    }
    LaunchedEffect(Unit) {
        // Chaque lancement cherche une nouvelle version, sans réglage pour s'en passer.
        if (!App.claimStartupUpdateCheck()) return@LaunchedEffect
        AppUpdateManager.check(context)
        Settings.shared.lastRunAppVersion = BuildConfig.VERSION_NAME
    }
    // Les playlists du compte sont recopiées dans la base, que lisent les widgets et Android Auto.
    val library: LibraryViewModel = koinViewModel()
    LaunchedEffect(Settings.shared.dataSyncId, Settings.shared.accountEmail, Settings.shared.innerTubeAuthUser) {
        library.refresh(force = false)
    }
    if (Settings.shared.blockScreenshots) BlockScreenshots()
    PictureInPictureState(player)
    IncomingRequests(player, incomingIntent, incomingPlaybackSong, onLogin, onIncomingIntentConsumed)

    val darkTheme = Settings.shared.getCurrentThemeIsDark()
    MetrolistTheme(darkTheme = darkTheme, dynamicColor = false, pureBlack = Settings.shared.isPureBlackTheme(darkTheme)) {
        val deviceConnect by AndroidDeviceConnect.manager.state.collectAsState()
        DeviceConnectPairingHost(
            state = deviceConnect,
            onApprovePairing = AndroidDeviceConnect.manager::approvePairing,
            onRejectPairing = AndroidDeviceConnect.manager::rejectPairing,
        )
        ExpiredSessionNotice(onLogin)
        ContinuePlaybackPrompt(player)
    }
}

@Composable
private fun PictureInPictureState(player: PlayerConnection) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
    val activity = LocalContext.current.findActivity() ?: return
    val connected by player.isConnected.collectAsState()
    val playing by player.isPlaying.collectAsState()
    val resource by player.currentPlaybackResource.collectAsState()
    val videoActive by player.isVideoModeActive.collectAsState()
    val videoVisible by player.isVideoViewerVisible.collectAsState()
    val videoSize = if (connected) player.videoPlayer?.videoSize else null
    val hasVideo = shouldShowMusicVideoSurface(videoActive, videoVisible, resource?.hasVideo == true)
    LaunchedEffect(playing, videoSize, hasVideo) {
        PictureInPictureHelper.updatePictureInPictureParams(activity, playing, videoSize, hasVideo)
    }
}

/** Les demandes venues d'ailleurs : un lien YouTube ouvert ou partagé, l'assistant vocal, un widget. */
@Composable
private fun IncomingRequests(
    player: PlayerConnection,
    incomingIntent: Intent?,
    incomingPlaybackSong: Deferred<SongItem>?,
    onLogin: (String) -> Unit,
    onConsumed: (Intent) -> Unit,
) {
    val fallbackArtist = stringResource(Res.string.youtube_music)
    LaunchedEffect(incomingIntent) {
        val intent = incomingIntent ?: return@LaunchedEffect
        val repository = GlobalYouTubeRepository.instance
        if (intent.action == MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH) {
            player.playFromSearch(voiceSearchRequest(intent.getStringExtra(SearchManager.QUERY).orEmpty(), intent.extras))
            onConsumed(intent)
            return@LaunchedEffect
        }
        when (val destination = intent.toIncomingDestination()) {
            is IncomingDestination.PlayVideo -> {
                val song =
                    incomingPlaybackSong?.await() ?: resolveIncomingPlaybackSong(
                        videoId = destination.videoId,
                        fallbackArtist = fallbackArtist,
                        loadMetadata = repository::getSongMetadata,
                        loadPlayerInformation = repository::getSongPlayerInformation,
                    )
                player.playSong(song, "", startPositionMs = destination.startPositionMs)
            }

            is IncomingDestination.PlaySearch -> {
                val songs =
                    runCatching {
                        repository.searchFiltered(destination.query, SearchFilter.SONG).items.filterIsInstance<SongItem>()
                    }.getOrDefault(emptyList())
                if (songs.isNotEmpty()) player.playQueue(songs, finite = true)
            }

            IncomingDestination.Login -> onLogin("ytm")

            // Les autres menaient à un écran d'origine que la page recouvre.
            else -> Unit
        }
        onConsumed(intent)
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ExpiredSessionNotice(onLogin: (String) -> Unit) {
    PopupVisibility(visible = YouTubeSessionState.showExpiredSessionNotice) {
        AlertDialog(
            onDismissRequest = YouTubeSessionState::dismissExpiredSessionNotice,
            title = { Text(stringResource(Res.string.youtube_session_expired_title)) },
            text = { Text(stringResource(Res.string.youtube_session_expired_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        YouTubeSessionState.dismissExpiredSessionNotice()
                        onLogin("ytm")
                    },
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Text(stringResource(Res.string.action_login))
                }
            },
            dismissButton = {
                TextButton(onClick = YouTubeSessionState::dismissExpiredSessionNotice, shapes = ButtonDefaults.shapes()) {
                    Text(stringResource(Res.string.action_not_now))
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ContinuePlaybackPrompt(player: PlayerConnection) {
    val song by player.currentSong.collectAsState()
    val playing by player.isPlaying.collectAsState()
    var offered by rememberSaveable { mutableStateOf(false) }
    var visible by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(song, playing) {
        val wanted = Settings.shared.promptContinuePlayback && Settings.shared.pendingContinuePlayback
        if (wanted && !offered && song != null && !playing) {
            offered = true
            visible = true
        }
    }
    val close =
        remember {
            {
                Settings.shared.pendingContinuePlayback = false
                visible = false
            }
        }
    PopupVisibility(visible = visible) {
        AlertDialog(
            onDismissRequest = close,
            title = { Text(stringResource(Res.string.continue_playback_title)) },
            text = { Text(stringResource(Res.string.continue_playback_message, song?.title.orEmpty())) },
            confirmButton = {
                TextButton(
                    onClick = {
                        close()
                        if (!player.isPlaying.value) player.togglePlayPause()
                    },
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Text(stringResource(Res.string.play))
                }
            },
            dismissButton = {
                TextButton(onClick = close, shapes = ButtonDefaults.shapes()) {
                    Text(stringResource(Res.string.action_not_now))
                }
            },
        )
    }
}
