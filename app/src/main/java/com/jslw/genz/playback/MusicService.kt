package com.jslw.genz.playback

import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.audiofx.AudioEffect
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.os.Bundle
import android.support.v4.media.MediaBrowserCompat
import android.support.v4.media.MediaDescriptionCompat
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import android.view.animation.LinearInterpolator
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.PendingIntentCompat
import androidx.core.app.ServiceCompat
import androidx.media.AudioAttributesCompat
import androidx.media.AudioFocusRequestCompat
import androidx.media.AudioManagerCompat
import androidx.media.MediaBrowserServiceCompat
import androidx.media.session.MediaButtonReceiver
import com.jslw.genz.R
import com.jslw.genz.audio.AudioFx
import com.jslw.genz.audio.BitPerfect
import com.jslw.genz.audio.Engine
import com.jslw.genz.audio.FormatInfo
import com.jslw.genz.audio.Formats
import com.jslw.genz.audio.MediaPlayerEngine
import com.jslw.genz.audio.PcmEngine
import com.jslw.genz.audio.AudioPlus
import com.jslw.genz.audio.AudioPlusEngine
import com.jslw.genz.data.Library
import com.jslw.genz.data.LibraryDb
import com.jslw.genz.data.Prefs
import com.jslw.genz.model.Song
import com.jslw.genz.ui.NowPlayingActivity
import com.jslw.genz.util.ArtLoader
import com.jslw.genz.widget.Widgets
import java.util.concurrent.Executors

/**
 * Background playback: queue, gapless / crossfade, fades, audio focus, media session (lock screen,
 * headset & Bluetooth buttons, Android Auto-style controls), notification, sleep timer, shake-to-skip,
 * floating lyrics, effects and widget updates.
 */
class MusicService : MediaBrowserServiceCompat() {

    inner class LocalBinder : Binder() {
        val service: MusicService get() = this@MusicService
    }

    private val binder = LocalBinder()
    private val handler = Handler(Looper.getMainLooper())
    private val exec = Executors.newSingleThreadExecutor()
    /**
     * Opening, probing and releasing audio files. Never on the main thread: a slow card, a damaged file or a
     * decoder that hangs (seen with some Opus files on Android 9) used to freeze the whole app. A pool, so one
     * stuck file can't hold up the next.
     */
    private val engineExec = Executors.newCachedThreadPool { r -> Thread(r, "genz-engine").apply { isDaemon = true } }
    private var loadGen = 0
    private var loading = false
    private var loadingSince = 0L
    private var retriedSongId: Long? = null
    private var loadPlay = false
    private var loadWatchdog: Runnable? = null

    // ---------------------------------------------------------------- queue state
    private val _queue = ArrayList<Song>()
    private val original = ArrayList<Song>()
    val queue: List<Song> get() = _queue
    var index = -1; private set
    val current: Song? get() = _queue.getOrNull(index)
    var shuffle = Prefs.shuffle; private set
    var repeatMode = Prefs.repeat; private set
    var contextLabel = Prefs.queueLabel; private set

    // ---------------------------------------------------------------- engines
    private var cur: Engine? = null
    private var next: Engine? = null
    private var nextIndex = -1
    private var xfade: Engine? = null
    private var xfadeIndex = -1
    private var xfadeAnim: ValueAnimator? = null
    private var sessionHolder: MediaPlayer? = null
    var audioSessionId = 0; private set
    lateinit var fx: AudioFx; private set

    var isPlaying = false; private set
    var formatInfo: FormatInfo? = null; private set
    var lyrics: Lyrics? = null; private set
    var bitPerfectStatus = ""; private set
    private var art: Bitmap? = null
    private var errorsInRow = 0
    private var started = false
    private var stopAfterCurrent = false

    // volume
    private var fadeLevel = 1f
    private var duckLevel = 1f
    /** ReplayGain × EQ headroom – never above 1.0, so nothing is ever pushed into clipping. */
    private var trackGain = 1f
    private fun baseGain() = (trackGain * fx.headroom()).coerceIn(0.05f, 1f) * duckLevel
    private var fadeAnim: ValueAnimator? = null

    // focus / receivers / helpers
    private lateinit var am: AudioManager
    private var focusRequest: AudioFocusRequestCompat? = null
    private var resumeOnFocusGain = false
    /** Car Mode 2: after a call, come back with a short 300 ms fade. */
    private var carCallFade = false
    private var duckAnim: ValueAnimator? = null
    private var pausedByNoisy = false
    private var noisyRegistered = false
    private lateinit var session: MediaSessionCompat
    private lateinit var shake: ShakeDetector
    private lateinit var floating: FloatingLyrics

    // sleep timer
    private var sleepAt = 0L
    var sleepFinishSong = false; private set

    // the app binds with its own binder; Android Auto, Automotive and the system bind as media browsers
    override fun onBind(intent: Intent?): IBinder? =
        if (intent?.action == SERVICE_INTERFACE) super.onBind(intent) else binder

    // ================================================================ lifecycle
    override fun onCreate() {
        super.onCreate()
        am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        audioSessionId = if (Build.VERSION.SDK_INT >= 21) am.generateAudioSessionId() else {
            // KitKat: reserve a session by keeping one idle MediaPlayer around.
            MediaPlayer().also { sessionHolder = it }.audioSessionId
        }
        fx = AudioFx(audioSessionId)
        AudioPlus.updateEq(fx)
        AudioPlus.changed(this)
        // re-tune the JSLW Sound Engine when headphones / Bluetooth / speaker change
        if (Build.VERSION.SDK_INT >= 23) try { am.registerAudioDeviceCallback(routeCallback as android.media.AudioDeviceCallback, handler) } catch (_: Throwable) {}
        // car profiles: Android Auto (car mode) and the car's Bluetooth connecting / disconnecting
        try {
            val f = android.content.IntentFilter().apply {
                addAction(android.app.UiModeManager.ACTION_ENTER_CAR_MODE); addAction(android.app.UiModeManager.ACTION_EXIT_CAR_MODE)
                addAction(android.bluetooth.BluetoothDevice.ACTION_ACL_CONNECTED); addAction(android.bluetooth.BluetoothDevice.ACTION_ACL_DISCONNECTED)
                addAction(com.jslw.genz.audio.CarMode.ACTION_CAR_CONNECTION_UPDATED)
            }
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(carReceiver, f, RECEIVER_EXPORTED) else registerReceiver(carReceiver, f)
        } catch (_: Exception) {}
        com.jslw.genz.audio.CarMode.init(this)
        handler.postDelayed(carCheck, 2500)
        sendBroadcast(Intent(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION).apply {
            putExtra(AudioEffect.EXTRA_AUDIO_SESSION, audioSessionId)
            putExtra(AudioEffect.EXTRA_PACKAGE_NAME, packageName)
            putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC)
        })

        createChannel()
        session = MediaSessionCompat(this, "GEN-Z", ComponentName(this, MediaButtonReceiver::class.java), null).apply {
            @Suppress("DEPRECATION")
            setFlags(MediaSessionCompat.FLAG_HANDLES_MEDIA_BUTTONS or MediaSessionCompat.FLAG_HANDLES_TRANSPORT_CONTROLS)
            setCallback(sessionCallback)
            setSessionActivity(openAppIntent())
        }
        sessionToken = session.sessionToken
        shake = ShakeDetector(this) { handler.post { next(); toastShort("Shake → next") } }
        floating = FloatingLyrics(this)
        registerReceiver(headsetReceiver, IntentFilter(Intent.ACTION_HEADSET_PLUG))

        if (Library.loaded) restoreQueue() else {
            val once = object : () -> Unit {
                override fun invoke() {
                    Library.removeListener(this)
                    if (_queue.isEmpty()) restoreQueue()
                }
            }
            Library.addListener(once)
            Library.load(this)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        started = true
        val action = intent?.action ?: return START_NOT_STICKY
        if (action == ACTION_CLOSE) {
            // must still satisfy a startForegroundService() contract before closing
            if (Build.VERSION.SDK_INT >= 26) goForeground()
            close()
            return START_NOT_STICKY
        }
        // Widget / headset / Bluetooth buttons may start us with startForegroundService(): Android 8+
        // requires startForeground() within seconds, so go foreground first and step back if paused.
        goForeground()
        when (action) {
            ACTION_TOGGLE -> toggle()
            ACTION_NEXT -> next()
            ACTION_PREV -> prev()
            Intent.ACTION_MEDIA_BUTTON -> MediaButtonReceiver.handleIntent(session, intent)
        }
        if (!isPlaying) handler.postDelayed({ if (!isPlaying) leaveForeground(false) }, 800)
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!isPlaying) { saveState(); stopSelfSafely() }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        saveState()
        handler.removeCallbacksAndMessages(null)
        releaseEngines()
        abandonFocus()
        unregisterNoisy()
        setScreenReceiver(false)
        try { unregisterReceiver(headsetReceiver) } catch (_: Exception) {}
        shake.setActive(false)
        floating.hide()
        if (Build.VERSION.SDK_INT >= 23) try { am.unregisterAudioDeviceCallback(routeCallback as android.media.AudioDeviceCallback) } catch (_: Throwable) {}
        try { unregisterReceiver(carReceiver) } catch (_: Exception) {}
        fx.release()
        sessionHolder?.release()
        sendBroadcast(Intent(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION).apply {
            putExtra(AudioEffect.EXTRA_AUDIO_SESSION, audioSessionId)
            putExtra(AudioEffect.EXTRA_PACKAGE_NAME, packageName)
        })
        session.isActive = false
        session.release()
        exec.shutdown()
        engineExec.shutdown()
        super.onDestroy()
    }

    private fun stopSelfSafely() {
        leaveForeground(true)
        stopSelf()
        started = false
    }

    /** Notification "✕": stop playing and get out of the way. */
    fun close() {
        pause(fade = false)
        leaveForeground(true)
        NotificationManagerCompat.from(this).cancel(NOTIF_ID)
        floating.hide()
        stopSelfSafely()
        Player.dispatch()
    }

    // ================================================================ queue API
    fun playQueue(songs: List<Song>, start: Int, label: String) {
        if (songs.isEmpty()) return
        original.clear(); original.addAll(songs)
        contextLabel = label
        val startSong = songs[start.coerceIn(0, songs.lastIndex)]
        _queue.clear()
        if (shuffle) {
            _queue.add(startSong)
            _queue.addAll(songs.filterIndexed { i, _ -> i != start }.shuffled())
            loadIndex(0, true)
        } else {
            _queue.addAll(songs)
            loadIndex(start.coerceIn(0, songs.lastIndex), true)
        }
        saveQueue()
    }

    fun playShuffled(songs: List<Song>, label: String) {
        if (songs.isEmpty()) return
        shuffle = true; Prefs.shuffle = true
        playQueue(songs, (songs.indices).random(), label)
    }

    fun playAt(i: Int) { if (i in _queue.indices) loadIndex(i, true) }

    fun playNext(songs: List<Song>) {
        if (songs.isEmpty()) return
        if (_queue.isEmpty()) { playQueue(songs, 0, "Queue"); return }
        _queue.addAll(index + 1, songs)
        val oi = original.indexOfFirst { it === current }
        original.addAll(if (oi >= 0) oi + 1 else original.size, songs)
        queueChanged()
    }

    fun addToQueue(songs: List<Song>) {
        if (songs.isEmpty()) return
        if (_queue.isEmpty()) { playQueue(songs, 0, "Queue"); return }
        _queue.addAll(songs)
        original.addAll(songs)
        queueChanged()
    }

    fun removeAt(i: Int) {
        if (i !in _queue.indices) return
        val s = _queue.removeAt(i)
        original.remove(s)
        when {
            _queue.isEmpty() -> { pause(false); releaseEngines(); index = -1; leaveForeground(true) ; Player.dispatch() }
            i < index -> index--
            i == index -> loadIndex(index.coerceAtMost(_queue.lastIndex), isPlaying)
        }
        queueChanged()
    }

    /** A song's file was deleted: take it out of the queue (skipping ahead if it was playing). */
    fun removeSong(s: Song) {
        original.removeAll { it.id == s.id }
        while (true) {
            val i = _queue.indexOfFirst { it.id == s.id }
            if (i < 0) break
            removeAt(i)
        }
    }

    fun move(from: Int, to: Int) {
        if (from !in _queue.indices || to !in _queue.indices || from == to) return
        val s = _queue.removeAt(from)
        _queue.add(to, s)
        index = when (index) {
            from -> to
            in (minOf(from, to)..maxOf(from, to)) -> if (from < to) index - 1 else index + 1
            else -> index
        }
        if (!shuffle) { original.clear(); original.addAll(_queue) }
        queueChanged()
    }

    private fun queueChanged() {
        publishQueue()
        dropPreparedNext()
        prepareNext()
        saveQueue()
        Player.dispatch()
    }

    fun setShuffleMode(on: Boolean) {
        if (on == shuffle) return
        shuffle = on; Prefs.shuffle = on
        val c = current
        if (c != null) {
            if (on) {
                val rest = original.filter { it !== c }.shuffled()
                _queue.clear(); _queue.add(c); _queue.addAll(rest)
                index = 0
            } else {
                _queue.clear(); _queue.addAll(original)
                index = _queue.indexOfFirst { it === c }.coerceAtLeast(0)
            }
        }
        session.setShuffleMode(if (on) PlaybackStateCompat.SHUFFLE_MODE_ALL else PlaybackStateCompat.SHUFFLE_MODE_NONE)
        queueChanged()
        updatePlaybackState()
    }

    fun cycleRepeat() {
        repeatMode = (repeatMode + 1) % 3
        Prefs.repeat = repeatMode
        session.setRepeatMode(
            when (repeatMode) {
                1 -> PlaybackStateCompat.REPEAT_MODE_ALL
                2 -> PlaybackStateCompat.REPEAT_MODE_ONE
                else -> PlaybackStateCompat.REPEAT_MODE_NONE
            }
        )
        dropPreparedNext(); prepareNext()
        Player.dispatch()
    }

    // ================================================================ transport
    fun toggle() = if (isPlaying) pause() else play()

    fun play() {
        if (loading && android.os.SystemClock.elapsedRealtime() - loadingSince > 4000 && index >= 0) {
            // opening the song got stuck (seen after car / Bluetooth switches): start it again
            loadGen++; loading = false
            loadIndex(index, true, Prefs.queuePosition)
            return
        }
        if (loading) { loadPlay = true; Player.dispatch(); return }
        if (cur == null) {
            if (_queue.isEmpty()) {
                // nothing queued: shuffle the whole library
                if (Library.songs.isNotEmpty()) playShuffled(Library.songs, "All songs")
                return
            }
            loadIndex(index.coerceAtLeast(0), true, Prefs.queuePosition)
            return
        }
        startPlayback()
    }

    fun pause(fade: Boolean = Prefs.fadeOutOnPause) {
        if (loading) { loadPlay = false; Player.dispatch() }
        val e = cur ?: return
        if (xfade != null) finishCrossfade()
        if (!isPlaying) return
        isPlaying = false
        pausedByNoisy = false
        fadeAnim?.cancel()
        if (fade) {
            fadeTo(0f, 260) { if (!isPlaying) cur?.pause() }
        } else e.pause()
        afterStateChange()
        saveState()
        scheduleAutoStop()
    }

    fun next() {
        if (_queue.isEmpty()) return
        val ni = if (index + 1 < _queue.size) index + 1 else 0
        loadIndex(ni, isPlaying || (loading && loadPlay) || cur == null)
    }

    fun prev() {
        if (_queue.isEmpty()) return
        if (position() > 3000) { seekTo(0); return }
        val pi = if (index - 1 >= 0) index - 1 else _queue.lastIndex
        loadIndex(pi, isPlaying || (loading && loadPlay) || cur == null)
    }

    fun seekTo(ms: Long) {
        resetClock()
        cur?.seekTo(ms)
        if (xfade != null) finishCrossfade()
        updatePlaybackState()
        Player.dispatch()
    }

    fun position(): Long = cur?.position() ?: if (index >= 0) Prefs.queuePosition else 0

    // Smooth clock for progress bars. Many phones report the playing position in steps of 100–500 ms, which makes
    // bars stutter and the time label drift. Between reports we advance with the real clock (× speed) and only
    // nudge toward each new report, snapping when the gap is big (seek, track change, buffering).
    private var clkPos = -1L
    private var clkAt = 0L
    private var clkRaw = Long.MIN_VALUE
    fun smoothPosition(): Long {
        val raw = position()
        val now = android.os.SystemClock.elapsedRealtime()
        if (!isPlaying || clkPos < 0) { clkPos = raw; clkAt = now; clkRaw = raw; return raw }
        val speed = if (canChangeSpeed) Prefs.speed.takeIf { it > 0f } ?: 1f else 1f
        val predicted = clkPos + ((now - clkAt) * speed).toLong()
        if (raw != clkRaw) {
            clkRaw = raw
            val gap = raw - predicted
            clkPos = if (kotlin.math.abs(gap) > 600) raw else predicted + gap / 4
            clkAt = now
        }
        val d = duration()
        val out = clkPos + ((now - clkAt) * speed).toLong()
        // never run more than one report-interval ahead of what the engine says
        return out.coerceIn(0, if (d > 0) d else Long.MAX_VALUE).coerceAtMost(raw + 700)
    }
    /** Call after seeks / track changes so the clock snaps instead of easing. */
    fun resetClock() { clkPos = -1L }
    fun duration(): Long = cur?.duration()?.takeIf { it > 0 } ?: current?.duration ?: 0

    // ================================================================ engine management
    private fun loadIndex(i: Int, play: Boolean, seekMs: Long = 0) {
        releaseEngines()
        resetClock()
        index = i
        val s = current ?: return
        val gen = ++loadGen
        loading = true
        loadingSince = android.os.SystemClock.elapsedRealtime()
        loadPlay = play
        Player.dispatch()
        val sid = audioSessionId
        loadWatchdog?.let { handler.removeCallbacks(it) }
        // a file that takes more than 12 s to open is skipped instead of leaving the player stuck
        loadWatchdog = Runnable {
            if (loading && gen == loadGen) {
                loadGen++
                loading = false
                engineFailed(i, s, loadPlay)
            }
        }.also { handler.postDelayed(it, 12_000) }
        engineExec.execute {
            val ready = openEngine(s, sid)
            handler.post { onEngineLoaded(gen, i, s, ready, seekMs) }
        }
    }

    /** Opens [s] on a new engine (off the main thread). Falls back to GEN-Z's own decoder for WAVs Android can't play. */
    private fun openEngine(s: Song, sid: Int): Engine? {
        var e: Engine? = null
        var ok = false
        try {
            e = Engine.create(this, s, sid)
            ok = e.prepare(this, s)
            if (!ok && e is AudioPlusEngine) {
                // JSLW Audio+ can't decode this file: play it on the normal player instead
                e.release()
                e = MediaPlayerEngine(this, sid)
                ok = e.prepare(this, s)
            }
            if (!ok && s.ext == "wav" && e is MediaPlayerEngine) {
                // e.g. 32-bit float or 24-bit WAV on an old phone: use our own decoder
                e.release()
                e = PcmEngine(this, sid)
                ok = e.prepare(this, s)
            }
        } catch (_: Throwable) { ok = false }
        if (!ok) { try { e?.release() } catch (_: Throwable) {}; e = null }
        return e
    }

    /**
     * Equalizer / Sound Engine switched on or off: the effect chain was added or removed, so move the current
     * song onto a fresh track at the same position (the old track keeps playing until the new one takes over).
     * Without this, Android 10 phones went silent when the equalizer or Sound Engine was turned on.
     */
    private fun reopenCurrent() {
        if (xfade != null) finishCrossfade()
        val old = cur ?: return
        val s = current ?: return
        if (loading) return                      // a song is already being opened on the new chain
        val gen = loadGen
        val i = index
        dropPreparedNext()
        val sid = audioSessionId
        engineExec.execute {
            val n = openEngine(s, sid)
            handler.post {
                if (n == null || gen != loadGen || index != i || current !== s || cur !== old) {
                    releaseAsync(n)
                    if (cur === old) prepareNext()   // couldn't reopen: keep the current track
                    return@post
                }
                wire(n)
                val pos = old.position()
                if (pos > 0) n.seekTo(pos)
                val wasPlaying = isPlaying
                try { old.setVolume(0f); old.pause() } catch (_: Throwable) {}
                cur = n
                releaseAsync(old)
                if (wasPlaying) {
                    applyVolume()
                    n.start()
                } else afterStateChange()
                prepareNext()
                Player.dispatch()
            }
        }
    }

    private fun onEngineLoaded(gen: Int, i: Int, s: Song, e: Engine?, seekMs: Long) {
        if (gen != loadGen || index != i || current !== s) { releaseAsync(e); return }
        loading = false
        loadWatchdog?.let { handler.removeCallbacks(it) }; loadWatchdog = null
        val play = loadPlay
        if (e == null) { engineFailed(i, s, play); return }
        errorsInRow = 0
        if (retriedSongId != s.id) retriedSongId = null
        cur = e
        wire(e)
        if (seekMs > 0) e.seekTo(seekMs)
        onTrackChanged()
        if (play) startPlayback() else {
            isPlaying = false
            afterStateChange()
        }
        prepareNext()
    }

    private fun engineFailed(i: Int, s: Song, play: Boolean) {
        errorsInRow++
        toastShort(
            if (s.ext == "wma" || s.ext == "ape") "${s.ext.uppercase()} isn't supported by Android – skipping \"${s.title}\""
            else "Can't play \"${s.title}\" – skipping"
        )
        if (errorsInRow < _queue.size && _queue.size > 1) {
            handler.post { loadIndex((i + 1) % _queue.size, play) }
        } else {
            errorsInRow = 0; isPlaying = false; afterStateChange()
        }
    }

    /** MediaPlayer.release() can block for seconds on some phones: never do it on the main thread. */
    private fun releaseAsync(e: Engine?) {
        if (e == null) return
        // silence it now (cheap), free it in the background
        try { e.setVolume(0f); e.pause() } catch (_: Throwable) {}
        engineExec.execute { try { e.release() } catch (_: Throwable) {} }
    }

    private fun wire(e: Engine) {
        e.onCompletion = { onEngineCompleted(e) }
        e.onError = { msg ->
            handler.post {
                if (e !== cur) return@post
                // A Bluetooth / car route change can kill the decoder mid-song. Reopen the same song where it
                // was (once) before treating it as broken and skipping.
                val pos = try { e.position() } catch (_: Throwable) { position() }
                val sid = current?.id
                if (sid != null && sid != retriedSongId && index >= 0) {
                    retriedSongId = sid
                    loadIndex(index, isPlaying || loadPlay, pos.coerceAtLeast(0))
                } else { toastShort(msg); onEngineCompleted(e) }
            }
        }
        e.setSpeedPitch(Prefs.speed, Prefs.pitch)
        if (fx.reverbEffectId != 0 && Prefs.eqEnabled && Prefs.reverb > 0) e.attachAux(fx.reverbEffectId, 1f)
    }

    private fun startPlayback() {
        val e = cur ?: return
        if (!requestFocus()) { toastShort("Another app is using audio"); return }
        if (!started) {
            try {
                // from the car or a locked phone the app is in the background: Android 8+ only allows a
                // foreground start here (afterStateChange() below goes foreground straight away)
                ContextCompat.startForegroundService(this, Intent(this, MusicService::class.java)); started = true
            } catch (_: Exception) {
                try { startService(Intent(this, MusicService::class.java)); started = true } catch (_: Exception) {}
            }
        }
        handler.removeCallbacks(autoStop)
        fadeAnim?.cancel()
        val callFade = carCallFade; carCallFade = false
        if (Prefs.fadeIn || callFade) { fadeLevel = 0f; applyVolume() } else { fadeLevel = 1f; applyVolume() }
        e.start()
        isPlaying = true
        if (callFade) fadeTo(1f, 300, null) else if (Prefs.fadeIn) fadeTo(1f, 450, null)
        session.isActive = true
        registerNoisy()
        afterStateChange()
        handler.removeCallbacks(tick)
        handler.post(tick)
    }

    private fun onEngineCompleted(e: Engine) {
        if (e !== cur) return
        if (xfade != null) { finishCrossfade(); return }
        if (stopAfterCurrent) {
            stopAfterCurrent = false
            cancelSleepTimer()
            isPlaying = false
            cur?.seekTo(0)
            afterStateChange()
            scheduleAutoStop()
            return
        }
        if (repeatMode == REPEAT_ONE) {
            e.seekTo(0); e.start()
            current?.let { s -> exec.execute { LibraryDb.recordPlay(s.id) } }
            return
        }
        val n = next
        if (n != null && nextIndex >= 0) {
            // true gapless hand-off already happened inside MediaPlayer
            cur = n; next = null
            index = nextIndex; nextIndex = -1
            releaseAsync(e)
            onTrackChanged()
            prepareNext()
            return
        }
        val ni = autoNextIndex()
        if (ni < 0) {
            // End of the queue: stop on the first song, like a classic player.
            isPlaying = false
            loadIndex(0, false)
            return
        }
        loadIndex(ni, true)
    }

    private fun autoNextIndex(): Int = when {
        index + 1 < _queue.size -> index + 1
        repeatMode == REPEAT_ALL && _queue.isNotEmpty() -> 0
        else -> -1
    }

    /** Pre-loads the next track so MediaPlayer can start it with zero gap. */
    private fun prepareNext() {
        val c = cur as? MediaPlayerEngine ?: return
        if (!Prefs.gapless || Prefs.crossfadeSec > 0 || repeatMode == REPEAT_ONE || next != null) return
        val ni = autoNextIndex()
        if (ni < 0) return
        val s = _queue[ni]
        if (s.needsPcmEngine) return
        val token = c
        engineExec.execute {
            val n = MediaPlayerEngine(this, audioSessionId)
            val ok = n.prepare(this, s)
            handler.post {
                if (!ok || cur !== token || next != null || autoNextIndex() != ni || _queue.getOrNull(ni) !== s) {
                    releaseAsync(n); return@post
                }
                wire(n)
                if (c.setNext(n)) { next = n; nextIndex = ni } else releaseAsync(n)
            }
        }
    }

    private fun dropPreparedNext() {
        cur?.setNext(null)
        releaseAsync(next)
        next = null; nextIndex = -1
    }

    private fun releaseEngines() {
        xfadeAnim?.cancel(); xfadeAnim = null
        releaseAsync(xfade); xfade = null
        dropPreparedNext()
        releaseAsync(cur); cur = null
    }

    // ---------------------------------------------------------------- crossfade
    private fun maybeCrossfade() {
        val cf = Prefs.crossfadeSec * 1000L
        val c = cur ?: return
        if (cf <= 0 || !isPlaying || xfade != null || repeatMode == REPEAT_ONE || stopAfterCurrent) return
        val dur = c.duration()
        val rem = dur - c.position()
        if (dur < cf * 3 || rem > cf || rem <= 200) return
        val ni = autoNextIndex()
        if (ni < 0 || xfadePreparing) return
        val s = _queue[ni]
        if (s === xfadeFailed) return   // couldn't open it: let the normal track change handle it
        xfadePreparing = true
        val token = c
        val sid = audioSessionId
        engineExec.execute {
            val e = try { Engine.open(this, s, sid) } catch (_: Throwable) { null }
            handler.post {
                xfadePreparing = false
                val left = if (cur === token) token.duration() - token.position() else 0L
                if (e == null) xfadeFailed = s
                if (e == null || cur !== token || !isPlaying || xfade != null || _queue.getOrNull(ni) !== s || left <= 200) {
                    releaseAsync(e); return@post
                }
                beginCrossfade(e, ni, left)
            }
        }
    }

    private var xfadePreparing = false
    private var xfadeFailed: Song? = null

    private fun beginCrossfade(e: Engine, ni: Int, rem: Long) {
        wire(e)
        e.setVolume(0f)
        e.start()
        xfade = e; xfadeIndex = ni
        xfadeAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = rem
            interpolator = LinearInterpolator()
            addUpdateListener {
                val f = it.animatedValue as Float
                e.setVolume(f * baseGain())
                cur?.setVolume((1 - f) * baseGain() * fadeLevel)
            }
            start()
        }
    }

    private fun finishCrossfade() {
        val n = xfade ?: return
        xfadeAnim?.cancel(); xfadeAnim = null
        val old = cur
        dropPreparedNext()
        cur = n; xfade = null
        index = xfadeIndex
        releaseAsync(old)
        fadeLevel = 1f
        applyVolume()
        if (!isPlaying) n.pause()
        onTrackChanged()
        prepareNext()
    }

    // ---------------------------------------------------------------- volume & fades
    private fun applyVolume() { cur?.setVolume(fadeLevel * baseGain()) }

    private fun fadeTo(target: Float, ms: Long, end: (() -> Unit)?) {
        fadeAnim?.cancel()
        fadeAnim = ValueAnimator.ofFloat(fadeLevel, target).apply {
            duration = ms
            addUpdateListener { fadeLevel = it.animatedValue as Float; applyVolume() }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: android.animation.Animator) { cancelled = true }
                override fun onAnimationEnd(animation: android.animation.Animator) { if (!cancelled) end?.invoke() }
            })
            start()
        }
    }

    private fun duckTo(target: Float, ms: Long) {
        duckAnim?.cancel()
        duckAnim = ValueAnimator.ofFloat(duckLevel, target).apply {
            duration = ms
            addUpdateListener { duckLevel = it.animatedValue as Float; applyVolume() }
            start()
        }
    }

    // ---------------------------------------------------------------- audio focus
    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> { resumeOnFocusGain = false; pause() }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> { if (isPlaying) { resumeOnFocusGain = true; pause(false) } }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                // in the car the head unit already ducks for navigation: only −6 dB here, faded in 150 ms
                if (com.jslw.genz.audio.CarMode.inCar) duckTo(0.5f, 150) else { duckAnim?.cancel(); duckLevel = 0.25f; applyVolume() }
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                if (com.jslw.genz.audio.CarMode.inCar) duckTo(1f, 400) else { duckAnim?.cancel(); duckLevel = 1f; applyVolume() }
                if (resumeOnFocusGain) {
                    resumeOnFocusGain = false
                    carCallFade = com.jslw.genz.audio.CarMode.inCar
                    play()
                }
            }
        }
    }

    private fun requestFocus(): Boolean {
        val req = focusRequest ?: AudioFocusRequestCompat.Builder(AudioManagerCompat.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributesCompat.Builder()
                    .setUsage(AudioAttributesCompat.USAGE_MEDIA)
                    .setContentType(AudioAttributesCompat.CONTENT_TYPE_MUSIC).build()
            )
            .setOnAudioFocusChangeListener(focusListener)
            .setWillPauseWhenDucked(false)
            .build().also { focusRequest = it }
        return AudioManagerCompat.requestAudioFocus(am, req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    private fun abandonFocus() {
        focusRequest?.let { AudioManagerCompat.abandonAudioFocusRequest(am, it) }
    }

    // ---------------------------------------------------------------- receivers
    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            if (isPlaying) { pause(false); pausedByNoisy = true }
        }
    }

    private fun registerNoisy() {
        if (noisyRegistered) return
        registerReceiver(noisyReceiver, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
        noisyRegistered = true
    }

    private fun unregisterNoisy() {
        if (!noisyRegistered) return
        try { unregisterReceiver(noisyReceiver) } catch (_: Exception) {}
        noisyRegistered = false
    }

    // ---------------------------------------------------------------- lock-screen player
    private var screenRegistered = false
    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            if (!isPlaying || !Prefs.lockScreenPlayer) return
            val i = Intent(this@MusicService, com.jslw.genz.ui.LockScreenActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
            )
            // Android 10+ only lets apps open a screen from the background with "display over other apps" – and
            // some phones (ColorOS, MIUI) still block it now and then. A silent full-screen notification is the
            // way Android itself offers to show a screen over the lock screen, so it's sent as well.
            if (Build.VERSION.SDK_INT < 29 || android.provider.Settings.canDrawOverlays(this@MusicService)) {
                try { startActivity(i) } catch (_: Exception) {}
            }
            if (Build.VERSION.SDK_INT >= 29) lockFullScreen(i)
        }
    }

    @androidx.annotation.RequiresApi(29)
    private fun lockFullScreen(i: Intent) {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(LOCK_CHANNEL) == null)
                nm.createNotificationChannel(NotificationChannel(LOCK_CHANNEL, "Lock-screen player", NotificationManager.IMPORTANCE_HIGH).apply {
                    setSound(null, null); enableVibration(false); setShowBadge(false)
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                    description = "Opens the GEN-Z player when you lock the phone. Nothing is shown in the notification shade."
                })
            val pi = android.app.PendingIntent.getActivity(this, 77, i, android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE)
            val n = NotificationCompat.Builder(this, LOCK_CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_note)
                .setContentTitle(current?.title ?: "GEN-Z Music")
                .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setSilent(true)
                .setFullScreenIntent(pi, true)
                .setTimeoutAfter(4000)
                .build()
            nm.notify(LOCK_NOTIFICATION, n)
            Handler(Looper.getMainLooper()).postDelayed({ try { nm.cancel(LOCK_NOTIFICATION) } catch (_: Exception) {} }, 4000)
        } catch (_: Exception) {}
    }

    private fun setScreenReceiver(on: Boolean) {
        if (on == screenRegistered) return
        if (on) registerReceiver(screenReceiver, IntentFilter(Intent.ACTION_SCREEN_OFF))
        else try { unregisterReceiver(screenReceiver) } catch (_: Exception) {}
        screenRegistered = on
    }

    private val headsetReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            if (isInitialStickyBroadcast) return
            if (i?.getIntExtra("state", 0) == 1 && Prefs.resumeOnHeadset && !isPlaying && cur != null) play()
        }
    }

    // ---------------------------------------------------------------- periodic tick
    private var lastSave = 0L
    private var lastVol = 0L
    private val tick = object : Runnable {
        override fun run() {
            if (!isPlaying) { floating.hide(); return }
            maybeCrossfade()
            updateFloatingLyrics()
            val now = SystemClock.elapsedRealtime()
            if (now - lastSave > 5000) { lastSave = now; Prefs.queuePosition = position() }
            if (now - lastVol > 1000) {
                lastVol = now; com.jslw.genz.audio.HiFi.updateVolume(this@MusicService)
                com.jslw.genz.audio.CarMode.listenTick(this@MusicService, isPlaying)
            }
            if (sleepAt in 1..now && !sleepFinishSong) sleepFire()
            handler.postDelayed(this, 250)
        }
    }

    // ---------------------------------------------------------------- sleep timer
    fun setSleepTimer(minutes: Int, finishSong: Boolean) {
        sleepAt = SystemClock.elapsedRealtime() + minutes * 60_000L
        sleepFinishSong = finishSong
        handler.removeCallbacks(sleepRunnable)
        handler.postDelayed(sleepRunnable, minutes * 60_000L)
        Player.dispatch()
    }

    fun cancelSleepTimer() {
        sleepAt = 0
        stopAfterCurrent = false
        handler.removeCallbacks(sleepRunnable)
        Player.dispatch()
    }

    fun sleepRemainingMs(): Long = if (sleepAt == 0L) 0 else (sleepAt - SystemClock.elapsedRealtime()).coerceAtLeast(0)

    private val sleepRunnable = Runnable { sleepFire() }

    private fun sleepFire() {
        if (sleepAt == 0L) return
        if (sleepFinishSong) {
            stopAfterCurrent = true
            sleepAt = 0
        } else {
            sleepAt = 0
            // gentle 8 second fade, then pause
            fadeTo(0f, 8000) { pause(false); fadeLevel = 1f }
        }
        Player.dispatch()
    }

    // ---------------------------------------------------------------- speed / pitch / effects / hi-res
    val canChangeSpeed: Boolean get() = Build.VERSION.SDK_INT >= 23

    fun setSpeedPitch(speed: Float, pitch: Float) {
        Prefs.speed = speed; Prefs.pitch = pitch
        cur?.setSpeedPitch(speed, pitch)
        updatePlaybackState()
    }

    /**
     * JSLW Audio+ switched on or off. The song moves to a fresh track of the right kind at the same position
     * (the old track keeps playing until the new one takes over), so the output never goes silent.
     * Effects are never added to or removed from a track that is already playing.
     */
    fun audioPlusToggled() {
        AudioPlus.changed(this)
        val c = cur ?: return
        val want = AudioPlus.active && current?.needsPcmEngine != true
        val has = c is AudioPlusEngine
        if (want != has) reopenCurrent()
    }

    /** Audio+ mood / room / intensity changed: applied live with a short crossfade, no track change. */
    fun audioPlusChanged() = AudioPlus.changed(this)

    /**
     * The C++ core (true-peak limiter) was switched on or off: it changes the processing chain and its delay,
     * so the song moves to a fresh track at the same position (never add/remove processing on a playing track).
     */
    fun hiFiCoreToggled() {
        if (cur is AudioPlusEngine) reopenCurrent()
    }

    fun effectsChanged() {
        AudioPlus.updateEq(fx)
        fx.applyAll()
        applyVolume()
        val id = fx.reverbEffectId
        val on = Prefs.eqEnabled && Prefs.reverb > 0 && id != 0
        cur?.attachAux(if (on) id else 0, if (on) 1f else 0f)
        next?.attachAux(if (on) id else 0, if (on) 1f else 0f)
    }

    private val routeCallback: Any? = if (Build.VERSION.SDK_INT >= 23) object : android.media.AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out android.media.AudioDeviceInfo>?) {
            if (Prefs.seOn) handler.postDelayed({ effectsChanged() }, 300)
            if (Prefs.apOn) handler.postDelayed({ AudioPlus.changed(this@MusicService) }, 300)
            val car = added?.any {
                it.isSink && (it.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || it.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    (Build.VERSION.SDK_INT >= 31 && (it.type == android.media.AudioDeviceInfo.TYPE_BLE_HEADSET || it.type == android.media.AudioDeviceInfo.TYPE_BLE_SPEAKER)) ||
                    it.type == android.media.AudioDeviceInfo.TYPE_USB_DEVICE)
            } == true
            if (car) handler.postDelayed({ refreshForCar() }, 1200)
            handler.postDelayed(carCheck, 1800)
        }
        override fun onAudioDevicesRemoved(removed: Array<out android.media.AudioDeviceInfo>?) {
            if (Prefs.seOn) handler.postDelayed({ effectsChanged() }, 300)
            if (Prefs.apOn) handler.postDelayed({ AudioPlus.changed(this@MusicService) }, 300)
            handler.postDelayed(carCheck, 1800)
        }
    } else null

    private val carReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (i.action == android.app.UiModeManager.ACTION_EXIT_CAR_MODE || i.action == android.bluetooth.BluetoothDevice.ACTION_ACL_DISCONNECTED)
                com.jslw.genz.audio.CarProfiles.autoClient = false
            handler.removeCallbacks(carCheck); handler.postDelayed(carCheck, 1500)
        }
    }
    private val carCheck = Runnable { com.jslw.genz.audio.CarProfiles.evaluate(this); com.jslw.genz.audio.CarMode.evaluate(this) }

    /** A car / Bluetooth unit connected: make sure it finds a live, up-to-date session it can control. */
    private fun refreshForCar() {
        if (current == null) return
        if (loading && android.os.SystemClock.elapsedRealtime() - loadingSince > 4000 && index >= 0) {
            loadGen++; loading = false
            loadIndex(index, loadPlay, Prefs.queuePosition)
        }
        session.isActive = true
        updateMetadata()
        updatePlaybackState()
        if (cur != null || isPlaying) updateNotification()
    }

    fun applyBitPerfect() {
        bitPerfectStatus = BitPerfect.apply(this, Prefs.bitPerfect, formatInfo)
        Player.dispatch()
    }

    fun refreshShake() {
        shake.strength = Prefs.shakeStrength
        shake.setActive(Prefs.shakeToSkip && isPlaying)
    }

    fun reloadLyrics() {
        val s = current ?: return
        exec.execute {
            val l = Lyrics.load(this, s)
            handler.post { if (current === s) { lyrics = l; Player.dispatch() } }
        }
    }

    private fun updateFloatingLyrics() {
        val l = lyrics
        if (!Prefs.floatingLyrics || l == null || !l.synced || !isPlaying) { floating.hide(); return }
        if (!floating.showing) floating.show()
        val i = l.indexAt(position())
        floating.setLines(l.lines.getOrNull(i)?.text ?: "♪", l.lines.getOrNull(i + 1)?.text)
    }

    // ---------------------------------------------------------------- track change side-effects
    private fun onTrackChanged() {
        val s = current ?: return
        formatInfo = null
        lyrics = null
        art = null
        if (isPlaying || cur?.isPlaying == true) exec.execute { LibraryDb.recordPlay(s.id) }
        updateMetadata()
        engineExec.execute {
            val info = try { Formats.probe(this, s) } catch (e: Exception) { null }
            val rg = if (Prefs.replayGain > 0) try {
                com.jslw.genz.audio.TagIO.replayGainDb(this, s, Prefs.replayGain == 2)
            } catch (e: Exception) { null } else null
            val l = Lyrics.load(this, s)
            val bmp = ArtLoader.loadSync(this, s, 512)
            handler.post {
                if (current !== s) return@post
                formatInfo = info; lyrics = l; art = bmp
                com.jslw.genz.skin.Backdrop.set(bmp)
                // normalise to −14 LUFS like the streaming apps (ReplayGain's own −18 LUFS reference + 4 dB);
                // loud songs come down less, quiet ones are never pushed up
                trackGain = rg?.let { Math.pow(10.0, (it + RG_PREAMP_DB) / 20.0).toFloat().coerceAtMost(1f) } ?: 1f
                applyVolume()
                if (Prefs.bitPerfect) applyBitPerfect()
                updateMetadata()
                updateNotification()
                Player.dispatch()
            }
        }
        saveQueue()
        Player.dispatch()
    }

    private fun afterStateChange() {
        updatePlaybackState()
        updateNotification()
        refreshShake()
        setScreenReceiver(isPlaying && Prefs.lockScreenPlayer)
        if (isPlaying) goForeground() else leaveForeground(false)
        if (!isPlaying) { unregisterNoisy(); floating.hide() }
        Player.dispatch()
    }

    private val autoStop = Runnable {
        if (!isPlaying) {
            // Power saving: drop the notification and release the decoder after a long pause.
            saveState()
            releaseEngines()
            abandonFocus()
            leaveForeground(true)
            NotificationManagerCompat.from(this).cancel(NOTIF_ID)
            stopSelfSafely()
            Player.dispatch()
        }
    }

    private fun scheduleAutoStop() {
        handler.removeCallbacks(autoStop)
        val m = Prefs.autoStopMinutes
        if (m > 0) handler.postDelayed(autoStop, m * 60_000L)
    }

    // ================================================================ media session
    // ================================================================ Android Auto / media browser
    override fun onGetRoot(clientPackageName: String, clientUid: Int, rootHints: Bundle?): BrowserRoot {
        if (!AutoBrowse.trusted(this, clientPackageName, clientUid)) return BrowserRoot(AutoBrowse.EMPTY_ROOT, null)
        if (clientPackageName == "com.google.android.projection.gearhead") {
            // Android Auto connected: car profiles may switch on
            com.jslw.genz.audio.CarProfiles.autoClient = true
            handler.postDelayed(carCheck, 500)
        }
        // Android 11+ media resumption asks only for the last song
        if (rootHints?.getBoolean(BrowserRoot.EXTRA_RECENT) == true) return BrowserRoot(AutoBrowse.RECENT_ROOT, Bundle().apply { putBoolean(BrowserRoot.EXTRA_RECENT, true) })
        return BrowserRoot(AutoBrowse.ROOT, AutoBrowse.rootExtras())
    }

    override fun onLoadChildren(parentId: String, result: Result<MutableList<MediaBrowserCompat.MediaItem>>) {
        if (parentId == AutoBrowse.EMPTY_ROOT) { result.sendResult(ArrayList()); return }
        result.detach()
        whenLibraryReady {
            exec.execute {
                val items = try { AutoBrowse.children(this, parentId) } catch (_: Exception) { emptyList() }
                handler.post { result.sendResult(items.toMutableList()) }
            }
        }
    }

    override fun onSearch(query: String, extras: Bundle?, result: Result<MutableList<MediaBrowserCompat.MediaItem>>) {
        result.detach()
        whenLibraryReady {
            exec.execute {
                val items = try { AutoBrowse.search(this, query) } catch (_: Exception) { emptyList() }
                handler.post { result.sendResult(items.toMutableList()) }
            }
        }
    }

    /** Runs [block] on the main thread once the music library has been scanned. */
    private fun whenLibraryReady(block: () -> Unit) {
        if (Library.loaded) { block(); return }
        val once = object : () -> Unit {
            override fun invoke() { Library.removeListener(this); block() }
        }
        Library.addListener(once)
        Library.load(this)
    }

    private fun playFromMediaId(mediaId: String) {
        whenLibraryReady {
            exec.execute {
                if (mediaId == AutoBrowse.SHUFFLE_ALL) {
                    val all = Library.songs
                    handler.post { playShuffled(all, "Shuffle all") }
                    return@execute
                }
                val (container, songId) = AutoBrowse.split(mediaId)
                val list = AutoBrowse.songsOf(container)
                val label = AutoBrowse.label(container)
                val start = songId?.let { id -> list.indexOfFirst { it.id == id } } ?: 0
                handler.post {
                    if (list.isNotEmpty()) playQueue(list, start.coerceAtLeast(0), label)
                    else songId?.let { Library.song(it) }?.let { playQueue(listOf(it), 0, label) }
                }
            }
        }
    }

    private fun playFromSearch(query: String?, extras: Bundle?) {
        whenLibraryReady {
            exec.execute {
                val (songs, label) = AutoBrowse.voice(query, extras)
                handler.post {
                    if (songs.isNotEmpty()) playQueue(songs, 0, label)
                    else if (_queue.isNotEmpty()) play()
                    else toastShort("Nothing found for “${query.orEmpty()}”")
                }
            }
        }
    }

    /** Up next on the car screen and in Android's media controls (a window around the current song). */
    private fun publishQueue() {
        if (_queue.isEmpty()) { session.setQueue(null); return }
        val from = (index - 20).coerceAtLeast(0)
        val to = (index + 80).coerceAtMost(_queue.lastIndex)
        val items = (from..to).map { i ->
            val s = _queue[i]
            MediaSessionCompat.QueueItem(
                MediaDescriptionCompat.Builder().setMediaId("q|${s.id}").setTitle(s.title).setSubtitle(s.artist)
                    .setIconUri(AutoBrowse.artUri(s)).build(),
                i.toLong()
            )
        }
        session.setQueue(items)
        session.setQueueTitle(contextLabel.ifBlank { "Up next" })
    }

    private val sessionCallback = object : MediaSessionCompat.Callback() {
        override fun onPlayFromMediaId(mediaId: String?, extras: Bundle?) { if (mediaId != null) playFromMediaId(mediaId) }
        override fun onPlayFromSearch(query: String?, extras: Bundle?) = playFromSearch(query, extras)
        override fun onPrepare() { if (_queue.isEmpty()) whenLibraryReady { restoreQueue() } }
        override fun onCustomAction(action: String?, extras: Bundle?) {
            val s = current ?: return
            when (action) {
                ACTION_FAV -> exec.execute {
                    val fav = LibraryDb.toggleFavorite(s.id)
                    handler.post { updatePlaybackState(); Player.dispatch(); toastShort(if (fav) "Added to Favourites" else "Removed from Favourites") }
                }
                ACTION_SHUFFLE -> setShuffleMode(!shuffle)
            }
        }
        override fun onPlay() = play()
        override fun onPause() = pause()
        override fun onSkipToNext() = next()
        override fun onSkipToPrevious() = prev()
        override fun onStop() = pause()
        override fun onSeekTo(pos: Long) = seekTo(pos)
        override fun onSetShuffleMode(shuffleMode: Int) = setShuffleMode(shuffleMode != PlaybackStateCompat.SHUFFLE_MODE_NONE)
        override fun onSetRepeatMode(repeatMode: Int) {
            val want = when (repeatMode) {
                PlaybackStateCompat.REPEAT_MODE_ALL, PlaybackStateCompat.REPEAT_MODE_GROUP -> 1
                PlaybackStateCompat.REPEAT_MODE_ONE -> 2
                else -> 0
            }
            while (this@MusicService.repeatMode != want) cycleRepeat()
        }
        override fun onSkipToQueueItem(id: Long) = playAt(id.toInt())
    }

    @Volatile private var curFav = false

    /** The current song's details or cover were edited: refresh the notification, lock screen and car. */
    fun refreshCurrent() {
        art = null
        updateMetadata()
        updateNotification()
    }

    private fun updateMetadata() {
        val s = current ?: return
        val b = MediaMetadataCompat.Builder()
            .putString(MediaMetadataCompat.METADATA_KEY_TITLE, s.title)
            .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, s.artist)
            .putString(MediaMetadataCompat.METADATA_KEY_ALBUM, s.album)
            .putString(MediaMetadataCompat.METADATA_KEY_ALBUM_ARTIST, s.albumArtist.ifBlank { s.artist })
            .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, duration())
            .putLong(MediaMetadataCompat.METADATA_KEY_TRACK_NUMBER, (s.track % 1000).toLong())
            .putString(MediaMetadataCompat.METADATA_KEY_MEDIA_ID, "q|${s.id}")
            .putString(MediaMetadataCompat.METADATA_KEY_ALBUM_ART_URI, AutoBrowse.artUri(s).toString())
            .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_ICON_URI, AutoBrowse.artUri(s).toString())
        art?.let { b.putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, it) }
        session.setMetadata(b.build())
        publishQueue()
        if (AutoBrowse.nowAlbumId != s.albumId) { AutoBrowse.nowAlbumId = s.albumId; try { notifyChildrenChanged("flow") } catch (_: Throwable) {} }
        exec.execute { val f = LibraryDb.isFavorite(s.id); handler.post { if (current === s && f != curFav) { curFav = f; updatePlaybackState() } } }
    }

    private fun updatePlaybackState() {
        val state = when {
            isPlaying -> PlaybackStateCompat.STATE_PLAYING
            cur != null -> PlaybackStateCompat.STATE_PAUSED
            else -> PlaybackStateCompat.STATE_STOPPED
        }
        session.setPlaybackState(
            PlaybackStateCompat.Builder()
                .setActions(
                    PlaybackStateCompat.ACTION_PLAY or PlaybackStateCompat.ACTION_PAUSE or
                        PlaybackStateCompat.ACTION_PLAY_PAUSE or PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
                        PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or PlaybackStateCompat.ACTION_SEEK_TO or
                        PlaybackStateCompat.ACTION_STOP or PlaybackStateCompat.ACTION_SET_SHUFFLE_MODE or
                        PlaybackStateCompat.ACTION_SET_REPEAT_MODE or PlaybackStateCompat.ACTION_SKIP_TO_QUEUE_ITEM or
                        PlaybackStateCompat.ACTION_PLAY_FROM_MEDIA_ID or PlaybackStateCompat.ACTION_PLAY_FROM_SEARCH or
                        PlaybackStateCompat.ACTION_PREPARE
                )
                .setActiveQueueItemId(index.toLong())
                // heart and shuffle buttons on the car screen
                .addCustomAction(PlaybackStateCompat.CustomAction.Builder(
                    ACTION_FAV, if (curFav) "Remove from Favourites" else "Add to Favourites",
                    if (curFav) R.drawable.ic_favorite else R.drawable.ic_favorite_border).build())
                .addCustomAction(PlaybackStateCompat.CustomAction.Builder(
                    ACTION_SHUFFLE, if (shuffle) "Shuffle off" else "Shuffle on", R.drawable.ic_shuffle).build())
                .setState(state, position(), if (isPlaying) Prefs.speed else 0f)
                .build()
        )
    }

    // ================================================================ notification
    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val ch = NotificationChannel(CHANNEL, getString(R.string.channel_playback), NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(ch)
        }
    }

    private fun openAppIntent() = PendingIntentCompat.getActivity(
        this, 10, Intent(this, NowPlayingActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        android.app.PendingIntent.FLAG_UPDATE_CURRENT, false
    )

    private fun serviceIntent(action: String, rc: Int) = PendingIntentCompat.getService(
        this, rc, Intent(this, MusicService::class.java).setAction(action),
        android.app.PendingIntent.FLAG_UPDATE_CURRENT, false
    )

    private fun buildNotification(): Notification {
        val s = current
        val playPause = if (isPlaying)
            NotificationCompat.Action(R.drawable.ic_pause, "Pause", serviceIntent(ACTION_TOGGLE, 2))
        else NotificationCompat.Action(R.drawable.ic_play, "Play", serviceIntent(ACTION_TOGGLE, 2))
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_note)
            .setContentTitle(s?.title ?: getString(R.string.app_name))
            .setContentText(s?.artist ?: "")
            .setSubText(s?.album)
            .setLargeIcon(art)
            .setContentIntent(openAppIntent())
            .setDeleteIntent(serviceIntent(ACTION_CLOSE, 5))
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setOngoing(isPlaying)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .addAction(R.drawable.ic_prev, "Previous", serviceIntent(ACTION_PREV, 1))
            .addAction(playPause)
            .addAction(R.drawable.ic_next, "Next", serviceIntent(ACTION_NEXT, 3))
            .addAction(R.drawable.ic_close, "Close", serviceIntent(ACTION_CLOSE, 4))
            .setStyle(
                androidx.media.app.NotificationCompat.MediaStyle()
                    .setMediaSession(session.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2)
                    .setShowCancelButton(true)
                    .setCancelButtonIntent(serviceIntent(ACTION_CLOSE, 6))
            )
            .build()
    }

    private var foreground = false

    private fun goForeground() {
        val n = buildNotification()
        try {
            val media = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0
            // Car Mode 2 "Adjust to road noise": GPS speed while the screen is off needs the location type too
            val withGps = Build.VERSION.SDK_INT >= 29 && Prefs.carRoad && com.jslw.genz.audio.CarMode.locationGranted(this)
            try {
                ServiceCompat.startForeground(this, NOTIF_ID, n, if (withGps) media or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else media)
            } catch (e: SecurityException) {
                if (!withGps) throw e
                ServiceCompat.startForeground(this, NOTIF_ID, n, media)   // started from the background: music first, no GPS
            }
            foreground = true
        } catch (e: Exception) {
            // Android 12+ may refuse when the app is in the background; keep a normal notification instead.
            postNotification(n)
        }
    }

    private fun leaveForeground(remove: Boolean) {
        if (foreground) {
            ServiceCompat.stopForeground(this, if (remove) ServiceCompat.STOP_FOREGROUND_REMOVE else ServiceCompat.STOP_FOREGROUND_DETACH)
            foreground = false
        }
        if (!remove && current != null) postNotification(buildNotification())
    }

    private fun updateNotification() {
        if (current == null) return
        if (isPlaying || foreground || cur != null) postNotification(buildNotification())
        Widgets.update(this, current, isPlaying, art)
    }

    private fun postNotification(n: Notification) {
        try { NotificationManagerCompat.from(this).notify(NOTIF_ID, n) } catch (_: SecurityException) {}
    }

    // ================================================================ persistence
    private fun saveQueue() {
        Prefs.queueIds = _queue.take(3000).joinToString(",") { it.id.toString() }
        Prefs.originalQueueIds = original.take(3000).joinToString(",") { it.id.toString() }
        Prefs.queueIndex = index
        Prefs.queueLabel = contextLabel
    }

    private fun saveState() {
        saveQueue()
        if (cur != null) Prefs.queuePosition = position()
    }

    private fun restoreQueue() {
        if (_queue.isNotEmpty()) return
        fun ids(s: String) = s.split(',').mapNotNull { it.toLongOrNull() }
        val q = Library.songs(ids(Prefs.queueIds))
        if (q.isEmpty()) return
        val o = Library.songs(ids(Prefs.originalQueueIds))
        _queue.addAll(q)
        original.addAll(if (o.isEmpty()) q else o)
        index = Prefs.queueIndex.coerceIn(0, _queue.lastIndex)
        updateMetadata()
        Player.dispatch()
        // load art for the restored song (mini player / lock screen) without starting playback
        val s = current ?: return
        exec.execute {
            val bmp = ArtLoader.loadSync(this, s, 512)
            handler.post { if (current === s) { art = bmp; com.jslw.genz.skin.Backdrop.set(bmp); updateMetadata(); Player.dispatch() } }
        }
    }

    private fun toastShort(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    companion object {
        /** ReplayGain pre-amp: its −18 LUFS reference + 4 dB = −14 LUFS, the streaming apps' level. */
        const val RG_PREAMP_DB = 4.0f
        const val CHANNEL = "playback"
        const val NOTIF_ID = 42
        const val LOCK_CHANNEL = "lockscreen"
        const val LOCK_NOTIFICATION = 43
        const val REPEAT_OFF = 0
        const val REPEAT_ALL = 1
        const val REPEAT_ONE = 2
        const val ACTION_TOGGLE = "com.jslw.genz.TOGGLE"
        const val ACTION_FAV = "com.jslw.genz.FAV"
        const val ACTION_SHUFFLE = "com.jslw.genz.SHUFFLE"
        const val ACTION_NEXT = "com.jslw.genz.NEXT"
        const val ACTION_PREV = "com.jslw.genz.PREV"
        const val ACTION_CLOSE = "com.jslw.genz.CLOSE"
    }
}
