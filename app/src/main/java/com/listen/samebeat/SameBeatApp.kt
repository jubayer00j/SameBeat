package com.listen.samebeat

import android.app.Application
import android.content.Context
import android.os.Build
import coil3.ImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.gif.AnimatedImageDecoder
import coil3.gif.GifDecoder
import coil3.memory.MemoryCache
import coil3.request.crossfade
import com.listen.samebeat.data.local.PreferencesRepository
import com.listen.samebeat.data.local.SameBeatDatabase
import com.listen.samebeat.data.local.SecureCookieStore
import com.listen.samebeat.data.lyrics.LyricsRepository
import com.listen.samebeat.data.remote.AuthRepository
import com.listen.samebeat.data.remote.FirebaseManager
import com.listen.samebeat.data.remote.InnerTubeClient
import com.listen.samebeat.data.remote.RoomSyncRepository
import com.listen.samebeat.data.remote.UsernameRepository
import com.listen.samebeat.data.stream.StreamExtractor
import com.listen.samebeat.data.stream.YouTubeStreamExtractor
import com.listen.samebeat.data.update.AppUpdateManager
import com.listen.samebeat.playback.PlaybackController

/**
 * Lightweight dependency container optimized for low memory footprint on Android 8.1+ (3 GB RAM).
 */
class SameBeatContainer(context: Context) {
    val appContext: Context = context.applicationContext

    val database: SameBeatDatabase = SameBeatDatabase.getInstance(appContext)
    val preferencesRepository: PreferencesRepository = PreferencesRepository(appContext)
    val secureCookieStore: SecureCookieStore = SecureCookieStore(appContext)
    val roomMediaCacheManager: com.listen.samebeat.data.local.RoomMediaCacheManager =
        com.listen.samebeat.data.local.RoomMediaCacheManager(appContext)
    val localChatCipher: com.listen.samebeat.data.local.LocalFieldCipher =
        com.listen.samebeat.data.local.AndroidKeystoreChatCipher(appContext)

    val imageLoader: ImageLoader = ImageLoader.Builder(appContext)
        .crossfade(true)
        .components {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                add(AnimatedImageDecoder.Factory())
            } else {
                add(GifDecoder.Factory())
            }
        }
        .memoryCache {
            MemoryCache.Builder()
                .maxSizePercent(appContext, 0.18)
                .build()
        }
        .diskCache {
            DiskCache.Builder()
                .directory(appContext.cacheDir.resolve("coil_image_cache"))
                .maxSizeBytes(48L * 1024L * 1024L)
                .build()
        }
        .build()

    val firebaseManager: FirebaseManager = FirebaseManager(appContext)
    val appUpdateManager: AppUpdateManager = AppUpdateManager(
        context = appContext,
        firebaseManager = firebaseManager
    )
    val authRepository: AuthRepository = AuthRepository(
        context = appContext,
        firebaseManager = firebaseManager,
        preferencesRepository = preferencesRepository
    )
    val usernameRepository: UsernameRepository = UsernameRepository(firebaseManager)
    val roomSyncRepository: RoomSyncRepository = RoomSyncRepository(
        firebaseManager = firebaseManager,
        recentRoomDao = database.recentRoomDao(),
        roomChatMessageDao = database.roomChatMessageDao(),
        roomMediaCacheManager = roomMediaCacheManager,
        localChatCipher = localChatCipher
    )
    val innerTubeClient: InnerTubeClient = InnerTubeClient(
        cookieStore = secureCookieStore,
        likedSongDao = database.likedSongDao(),
        listenAgainDao = database.listenAgainDao()
    )

    val likedSongsRepository: com.listen.samebeat.data.remote.LikedSongsRepository =
        com.listen.samebeat.data.remote.LikedSongsRepository(
            likedSongDao = database.likedSongDao(),
            secureCookieStore = secureCookieStore,
            innerTubeClient = innerTubeClient
        )

    val hiddenWebViewResolver: com.listen.samebeat.data.stream.HiddenWebViewStreamResolver =
        com.listen.samebeat.data.stream.HiddenWebViewStreamResolver(appContext)
    val streamExtractor: StreamExtractor = YouTubeStreamExtractor(
        cookieStore = secureCookieStore,
        webViewResolver = hiddenWebViewResolver
    )
    val lyricsRepository: LyricsRepository = LyricsRepository(database.lyricsDao())
    val chatGifRepository: com.listen.samebeat.data.remote.ChatGifRepository =
        com.listen.samebeat.data.remote.ChatGifRepository()

    val sleepTimerManager: com.listen.samebeat.playback.SleepTimerManager =
        com.listen.samebeat.playback.SleepTimerManager(appContext)

    val audioEqualizerManager: com.listen.samebeat.playback.AudioEqualizerManager =
        com.listen.samebeat.playback.AudioEqualizerManager(preferencesRepository)

    val offlineDownloadManager: com.listen.samebeat.data.download.OfflineDownloadManager =
        com.listen.samebeat.data.download.OfflineDownloadManager(
            context = appContext,
            downloadedTrackDao = database.downloadedTrackDao(),
            preferencesRepository = preferencesRepository,
            streamExtractor = streamExtractor
        )

    val playbackController: PlaybackController = PlaybackController(
        context = appContext,
        roomSyncRepository = roomSyncRepository,
        preferencesRepository = preferencesRepository,
        streamExtractor = streamExtractor,
        listenAgainDao = database.listenAgainDao(),
        currentUserUidProvider = { authRepository.currentUser.value.uid },
        sleepTimerManager = sleepTimerManager,
        offlineDownloadManager = offlineDownloadManager,
        recentlyPlayedDao = database.recentlyPlayedDao(),
        innerTubeClient = innerTubeClient,
        likedSongsRepository = likedSongsRepository
    )

    private val networkFingerprintTracker =
        com.listen.samebeat.data.stream.NetworkChangeFingerprintTracker()

    init {
        registerNetworkChangeCallback()
    }

    private fun registerNetworkChangeCallback() {
        runCatching {
            val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE)
                as? android.net.ConnectivityManager ?: return
            cm.registerDefaultNetworkCallback(object : android.net.ConnectivityManager.NetworkCallback() {
                private fun handleCapabilities(
                    network: android.net.Network,
                    caps: android.net.NetworkCapabilities?
                ) {
                    val hasVpn = caps?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN) == true
                    var mask = 0
                    if (caps?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) == true) mask = mask or 1
                    if (caps?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) == true) mask = mask or 2
                    if (caps?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET) == true) mask = mask or 4
                    if (hasVpn) mask = mask or 8
                    if (networkFingerprintTracker.onNetworkUpdate(network.networkHandle, hasVpn, mask)) {
                        val reason = if (hasVpn) "VPN/network interface changed" else "network interface changed"
                        streamExtractor.clearSessionCooldowns(reason)
                    }
                }

                override fun onAvailable(network: android.net.Network) {
                    handleCapabilities(network, runCatching { cm.getNetworkCapabilities(network) }.getOrNull())
                }

                override fun onCapabilitiesChanged(
                    network: android.net.Network,
                    networkCapabilities: android.net.NetworkCapabilities
                ) {
                    handleCapabilities(network, networkCapabilities)
                }

                override fun onLost(network: android.net.Network) {
                    networkFingerprintTracker.onNetworkLost()
                }
            })
        }
    }
}

class SameBeatApp : Application() {
    lateinit var container: SameBeatContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = SameBeatContainer(this)
    }

    companion object {
        @Volatile
        var isAppInForeground: Boolean = false
    }
}
