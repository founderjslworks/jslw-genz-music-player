package com.jslw.genz.data

import android.content.Context
import android.content.SharedPreferences

/** All user settings in one place. */
object Prefs {
    private lateinit var sp: SharedPreferences

    fun init(ctx: Context) {
        sp = ctx.getSharedPreferences("genz", Context.MODE_PRIVATE)
    }

    private fun b(k: String, d: Boolean) = sp.getBoolean(k, d)
    private fun i(k: String, d: Int) = sp.getInt(k, d)
    private fun f(k: String, d: Float) = sp.getFloat(k, d)
    private fun l(k: String, d: Long) = sp.getLong(k, d)
    private fun s(k: String, d: String) = sp.getString(k, d) ?: d
    private fun put(block: SharedPreferences.Editor.() -> Unit) = sp.edit().apply(block).apply()

    // ---- look & feel ----
    var skinId: String
        get() = s("skin", "vivid_genz")
        set(v) = put { putString("skin", v) }

    // ---- playback ----
    var shuffle: Boolean
        get() = b("shuffle", false)
        set(v) = put { putBoolean("shuffle", v) }

    /** 0 = off, 1 = all, 2 = one */
    var repeat: Int
        get() = i("repeat", 0)
        set(v) = put { putInt("repeat", v) }

    var gapless: Boolean
        get() = b("gapless", true)
        set(v) = put { putBoolean("gapless", v) }

    /** Crossfade length in seconds; 0 disables crossfade (gapless is used instead). */
    var crossfadeSec: Int
        get() = i("crossfade", 0)
        set(v) = put { putInt("crossfade", v) }

    var fadeIn: Boolean
        get() = b("fade_in", true)
        set(v) = put { putBoolean("fade_in", v) }

    var fadeOutOnPause: Boolean
        get() = b("fade_out", true)
        set(v) = put { putBoolean("fade_out", v) }

    var speed: Float
        get() = f("speed", 1f)
        set(v) = put { putFloat("speed", v) }

    var pitch: Float
        get() = f("pitch", 1f)
        set(v) = put { putFloat("pitch", v) }

    var bitPerfect: Boolean
        get() = b("bit_perfect", false)
        set(v) = put { putBoolean("bit_perfect", v) }

    /** Volume normalisation: 0 off, 1 track gain, 2 album gain. */
    var replayGain: Int
        get() = i("replay_gain", 1)
        set(v) = put { putInt("replay_gain", v) }

    var resumeOnHeadset: Boolean
        get() = b("resume_headset", false)
        set(v) = put { putBoolean("resume_headset", v) }

    // ---- library ----
    var minDurationSec: Int
        get() = i("min_duration", 20)
        set(v) = put { putInt("min_duration", v) }

    /** 0 title, 1 artist, 2 album, 3 date added, 4 duration */
    var songSort: Int
        get() = i("song_sort", 0)
        set(v) = put { putInt("song_sort", v) }

    /** Folders added via "Add music folder" (SAF tree URIs, or file paths on KitKat). */
    var extraFolders: Set<String>
        get() = sp.getStringSet("extra_folders", emptySet())?.toSet() ?: emptySet()
        set(v) = put { putStringSet("extra_folders", v) }

    // ---- utilities ----
    var shakeToSkip: Boolean
        get() = b("shake", false)
        set(v) = put { putBoolean("shake", v) }

    /** 1 (gentle) .. 5 (hard shake needed) */
    var shakeStrength: Int
        get() = i("shake_strength", 3)
        set(v) = put { putInt("shake_strength", v) }

    var floatingLyrics: Boolean
        get() = b("floating_lyrics", false)
        set(v) = put { putBoolean("floating_lyrics", v) }

    var npDynamicColors: Boolean
        get() = b("np_dynamic", true)
        set(v) = put { putBoolean("np_dynamic", v) }

    /** Power saving: stop the service after being paused this many minutes (0 = never). */
    var autoStopMinutes: Int
        get() = i("auto_stop", 15)
        set(v) = put { putInt("auto_stop", v) }

    /** Use the panel's highest refresh rate (90/120/144 Hz) for fluid animation. */
    var highRefresh: Boolean
        get() = b("high_refresh", true)
        set(v) = put { putBoolean("high_refresh", v) }
    /** Refresh rate cap in Hz (0 = Auto: the screen's fastest – 240 / 165 / 144 / 120 / 90). */
    var refreshCap: Int
        get() = i("refresh_cap", 0)
        set(v) = put { putInt("refresh_cap", v) }

    /** Full-screen player over the lock screen while music plays. */
    var lockScreenPlayer: Boolean
        get() = b("lock_player", true)
        set(v) = put { putBoolean("lock_player", v) }

    /** Always-on player on the lock screen: 0 off, 1 while charging, 2 whenever music plays. */
    var aodMode: Int
        get() = sp.getInt("aod_mode", 2)
        set(v) = put { putInt("aod_mode", v) }

    /** Cover touch effect id, or "theme" to use the active theme's own effect. */
    var coverEffect: String
        get() = s("cover_fx", "theme")
        set(v) = put { putString("cover_fx", v) }

    // ---- JSLW Sound Engine (Advanced audio) – values 0..100
    var seOn: Boolean
        get() = b("se_on", false)
        set(v) = put { putBoolean("se_on", v) }
    var seProfile: String
        get() = s("se_profile", "music")
        set(v) = put { putString("se_profile", v) }
    /** auto, headphones, speaker */
    var seOutput: String
        get() = s("se_out", "auto")
        set(v) = put { putString("se_out", v) }
    var seSurround: Int
        get() = i("se_surround", 35)
        set(v) = put { putInt("se_surround", v) }
    var seDialogue: Int
        get() = i("se_dialogue", 0)
        set(v) = put { putInt("se_dialogue", v) }
    var seBass: Int
        get() = i("se_bass", 35)
        set(v) = put { putInt("se_bass", v) }
    var seTreble: Int
        get() = i("se_treble", 30)
        set(v) = put { putInt("se_treble", v) }
    var seLeveller: Int
        get() = i("se_level", 0)
        set(v) = put { putInt("se_level", v) }
    var seRoom: Int
        get() = i("se_room", 10)
        set(v) = put { putInt("se_room", v) }

    /** Room preset (see audio.SoundEngine.ROOMS); "auto" = chosen by the sound profile. */
    var seRoomType: String
        get() = s("se_room_type", "auto")
        set(v) = put { putString("se_room_type", v) }

    // ---- JSLW Audio+ (JSLW Audio Engine) ----
    var apOn: Boolean
        get() = b("ap_on", false)
        set(v) = put { putBoolean("ap_on", v) }
    /** Mood id from the engine's SoundPresets (happy, party, chill, melody, …). */
    var apMood: String
        get() = s("ap_mood", "happy")
        set(v) = put { putString("ap_mood", v) }
    /** "mood" = the mood's own room, "off", or a room id (small_room, party_hall, …). */
    var apRoom: String
        get() = s("ap_room", "mood")
        set(v) = put { putString("ap_room", v) }
    /** Preset remembered per output device (JSON: device name → mood, room, intensity). */
    var apDevices: String
        get() = s("ap_devices", "{}")
        set(v) = put { putString("ap_devices", v) }
    /** Sound Stage / Sound Separation / Instrument Separation, 0–100 each. */
    var apStage: Int
        get() = i("ap_stage", 0)
        set(v) = put { putInt("ap_stage", v) }
    var apSep: Int
        get() = i("ap_sep", 0)
        set(v) = put { putInt("ap_sep", v) }
    var apInst: Int
        get() = i("ap_inst", 0)
        set(v) = put { putInt("ap_inst", v) }
    /** Auto mood tags per song (JSON: song id → mood, tone, tilt, BPM). */
    var apTags: String
        get() = s("ap_tags", "{}")
        set(v) = put { putString("ap_tags", v) }
    /** Quality · Detail restore (rebuild the top octave lossy encoders removed). */
    var hqDetail: Boolean
        get() = b("hq_detail", true)
        set(v) = put { putBoolean("hq_detail", v) }
    /** Quality · Dynamics restore (punch back for over-compressed masters). */
    var hqDynamics: Boolean
        get() = b("hq_dynamics", true)
        set(v) = put { putBoolean("hq_dynamics", v) }
    /** JSLW car tuning: the car model per Bluetooth head unit ("" = recognise from its name). */
    fun carModel(device: String): String = s("car_model_$device", "")
    fun setCarModel(device: String, m: String) = put { putString("car_model_$device", m) }

    // ---- Car Mode 2
    /** Car Mode 2: one processing stage, car headroom and the path rules whenever a car is detected. */
    var carMode2: Boolean
        get() = b("car_mode2", true)
        set(v) = put { putBoolean("car_mode2", v) }
    /** "Adjust to road noise" (GPS speed, offline). */
    var carRoad: Boolean
        get() = b("car_road", false)
        set(v) = put { putBoolean("car_road", v) }
    /** Driver focus: 0 off, 1 delay the right channel, 2 right −1.5 dB. */
    var carDriverMode: Int
        get() = i("car_driver_mode", 0)
        set(v) = put { putInt("car_driver_mode", v) }
    var carDriverMs: Float
        get() = f("car_driver_ms", 1.2f)
        set(v) = put { putFloat("car_driver_ms", v) }
    /** Car Mode 2: keep Stage / Separation / Instruments in the car (off = one processing stage). */
    var carKeepStage: Boolean
        get() = b("car_keep_stage", false)
        set(v) = put { putBoolean("car_keep_stage", v) }
    var carListenReminder: Boolean
        get() = b("car_listen_reminder", false)
        set(v) = put { putBoolean("car_listen_reminder", v) }
    /** Route check log (what Android reports while in the car), newest last. */
    var carRouteLog: String
        get() = s("car_route_log", "")
        set(v) = put { putString("car_route_log", v) }
    /** Edited car EQ bands per model (JSON), empty = JSLW values. */
    fun carBands(model: String): String = s("car_bands_$model", "")
    fun setCarBands(model: String, json: String) = put { putString("car_bands_$model", json) }
    var carLastAa: String
        get() = s("car_last_aa", "")
        set(v) = put { putString("car_last_aa", v) }
    var car2Migrated: Boolean
        get() = b("car2_migrated", false)
        set(v) = put { putBoolean("car2_migrated", v) }

    /** Car profiles (JSON array) and the one switched on now, with the settings to give back afterwards. */
    var carProfiles: String
        get() = s("car_profiles", "")
        set(v) = put { putString("car_profiles", v) }
    var carProfileActive: String
        get() = s("car_profile_active", "")
        set(v) = put { putString("car_profile_active", v) }
    var carProfileRestore: String
        get() = s("car_profile_restore", "")
        set(v) = put { putString("car_profile_restore", v) }
    /** True when the active profile switched on by itself (so it also switches off by itself). */
    var carProfileAuto: Boolean
        get() = b("car_profile_auto", false)
        set(v) = put { putBoolean("car_profile_auto", v) }
    /** "Protect as .jslw": original path → name of its protected copy (so the library shows each song once). */
    var protectedCopies: Map<String, String>
        get() = (sp.getStringSet("jslw_copies", emptySet()) ?: emptySet()).mapNotNull { e ->
            e.split('\u0001').takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()
        set(v) = put { putStringSet("jslw_copies", v.map { it.key + "\u0001" + it.value }.toSet()) }
    /** Songs (paths) still waiting in "Protect all" – kept so the work carries on if the phone stops it. */
    var protectQueue: Set<String>
        get() = sp.getStringSet("jslw_queue", emptySet())?.toSet() ?: emptySet()
        set(v) = put { putStringSet("jslw_queue", v) }
    /** Songs that couldn't be protected in the last run, with the reason ("title\u0001reason"). */
    var protectErrors: Set<String>
        get() = sp.getStringSet("jslw_errors", emptySet())?.toSet() ?: emptySet()
        set(v) = put { putStringSet("jslw_errors", v) }
    /** Originals whose protected copy matched byte for byte at the last check. */
    var jslwVerified: Set<String>
        get() = sp.getStringSet("jslw_verified", emptySet())?.toSet() ?: emptySet()
        set(v) = put { putStringSet("jslw_verified", v) }
    var showProtectedOriginals: Boolean
        get() = b("show_jslw_originals", false)
        set(v) = put { putBoolean("show_jslw_originals", v) }

    /** Tag editor: write found covers and details into the music file itself (MP3, FLAC, Opus/Ogg). */
    var tagWriteFile: Boolean
        get() = b("tag_write_file", true)
        set(v) = put { putBoolean("tag_write_file", v) }
    /** Lock screen: colours from JSLW Launcher's theme when the launcher is installed. */
    var lockMatchLauncher: Boolean
        get() = b("lock_match_launcher", true)
        set(v) = put { putBoolean("lock_match_launcher", v) }
    /** Headphone card choices per output device (JSON): correction, ANC, 360°, trims per ANC state, picked form. */
    var hpSettings: String
        get() = s("hp_settings", "{}")
        set(v) = put { putString("hp_settings", v) }
    /** SoundFit hearing-test profiles per output device (JSON). */
    var sfProfiles: String
        get() = s("sf_profiles", "{}")
        set(v) = put { putString("sf_profiles", v) }
    /** JSLW Audio Engine C++ core: true-peak limiter (−1 dBTP) as the final Audio+ stage (feature flag). */
    var hfTruePeak: Boolean
        get() = b("hf_true_peak", true)
        set(v) = put { putBoolean("hf_true_peak", v) }
    /** Hi-Fi section switch (Sound screen). */
    var hfOn: Boolean
        get() = b("hf_on", false)
        set(v) = put { putBoolean("hf_on", v) }
    /** Hi-Fi · Loudness compensation (ISO 226 equal-loudness). */
    var hfLoudness: Boolean
        get() = b("hf_loudness", true)
        set(v) = put { putBoolean("hf_loudness", v) }
    /** Hi-Fi · Crossfeed (headphones only). */
    var hfCrossfeed: Boolean
        get() = b("hf_crossfeed", false)
        set(v) = put { putBoolean("hf_crossfeed", v) }
    /** Modes follow the music (Auto) instead of fixed levels. */
    var apModesAuto: Boolean
        get() = b("ap_modes_auto", false)
        set(v) = put { putBoolean("ap_modes_auto", v) }
    /** Auto EQ: the average tonal balance of the user's music (5 shares, JSON array), learned while listening. */
    var apRefShares: String
        get() = s("ap_ref_shares", "[]")
        set(v) = put { putString("ap_ref_shares", v) }
    /** Customize section of Audio+ is open. */
    var apCustomOpen: Boolean
        get() = b("ap_custom_open", false)
        set(v) = put { putBoolean("ap_custom_open", v) }
        /** Strength of the mood, 0–150 %. */
    var apIntensity: Int
        get() = i("ap_intensity", 100)
        set(v) = put { putInt("ap_intensity", v) }

    // ---- hidden folders ----
    var hideCallRecordings: Boolean
        get() = b("hide_call_rec", true)
        set(v) = put { putBoolean("hide_call_rec", v) }
    var hideWhatsAppAudio: Boolean
        get() = b("hide_wa_audio", true)
        set(v) = put { putBoolean("hide_wa_audio", v) }
    /** Folders the user hid, one path per line. */
    var hiddenFolders: String
        get() = s("hidden_folders", "")
        set(v) = put { putString("hidden_folders", v) }

    /** Album Flow layout style (see ui.FlowStyles). */
    var flowStyle: String
        get() = s("flow_style", "theme")
        set(v) = put { putString("flow_style", v) }

    /** Lock-screen charging animation (see ui.views.ChargingDoodleView.STYLES); "random" picks one each time. */
    var chargingStyle: String
        get() = s("charging_style", "liquid")
        set(v) = put { putString("charging_style", v) }

    /** High-quality album art from the internet: "off", "missing" (songs without art) or "all". */
    var onlineArt: String
        get() = s("online_art", "off")
        set(v) = put { putString("online_art", v) }
    /** Also download covers over mobile data (otherwise Wi-Fi / unmetered only). */
    var onlineArtMobile: Boolean
        get() = b("online_art_mobile", false)
        set(v) = put { putBoolean("online_art_mobile", v) }

    /** 1.9.3: equalizer back to the 1.8 behaviour, Sound Engine made optional (one-time). */
    var classicSound: Boolean
        get() = b("classic_sound", false)
        set(v) = put { putBoolean("classic_sound", v) }

    /** One-time move to the combined Sound screen (EQ + JSLW Sound Engine, one switch). */
    var soundMerged: Boolean
        get() = b("sound_merged", false)
        set(v) = put { putBoolean("sound_merged", v) }

    /** Home screen entries the user chose (see ui.HomeItems); empty = defaults. */
    var homeItems: String
        get() = s("home_items", "")
        set(v) = put { putString("home_items", v) }

    /** Song-list swipe actions (see ui.SwipeActions). */
    var swipeRight: String
        get() = s("swipe_right", "next")
        set(v) = put { putString("swipe_right", v) }
    var swipeLeft: String
        get() = s("swipe_left", "queue")
        set(v) = put { putString("swipe_left", v) }

    /** 0 = automatic, 1 = best looks, 2 = light (older phones) – see util.Perf. */
    var performance: Int
        get() = i("performance", 0)
        set(v) = put { putInt("performance", v) }

    /** List scroll animation (0 = off) – see ListAnim. */
    var listAnim: Int
        get() = i("list_anim", 13)
        set(v) = put { putInt("list_anim", v) }

    var listInterp: Int
        get() = i("list_interp", 1)
        set(v) = put { putInt("list_interp", v) }

    var listDuration: Int
        get() = i("list_dur", 380)
        set(v) = put { putInt("list_dur", v) }

    /** Screen transition style – see Transitions. */
    var transition: String
        get() = s("transition", "genz")
        set(v) = put { putString("transition", v) }

    /** Progress bars take their colours from each song's cover. */
    var progressFollowsSong: Boolean
        get() = b("progress_song", true)
        set(v) = put { putBoolean("progress_song", v) }

    var keepScreenOn: Boolean
        get() = b("keep_screen_on", false)
        set(v) = put { putBoolean("keep_screen_on", v) }

    // ---- equalizer / effects ----
    var eqEnabled: Boolean
        get() = b("eq_on", false)
        set(v) = put { putBoolean("eq_on", v) }

    /** Band gains in millibels, comma separated. */
    var eqBands: String
        get() = s("eq_bands", "")
        set(v) = put { putString("eq_bands", v) }

    var eqPreset: String
        get() = s("eq_preset", "Flat")
        set(v) = put { putString("eq_preset", v) }

    /** JSON object { "name": [mB, mB, ...] } of the user's own presets. */
    var eqCustomPresets: String
        get() = s("eq_custom", "{}")
        set(v) = put { putString("eq_custom", v) }

    var bassStrength: Int
        get() = i("bass", 0)
        set(v) = put { putInt("bass", v) }

    var virtStrength: Int
        get() = i("virt", 0)
        set(v) = put { putInt("virt", v) }

    /** 0..1000 mapped to 0..1500 mB of loudness gain. */
    var loudness: Int
        get() = i("loud", 0)
        set(v) = put { putInt("loud", v) }

    /** PresetReverb preset, 0 = none. */
    var reverb: Int
        get() = i("reverb", 0)
        set(v) = put { putInt("reverb", v) }

    // ---- saved queue ----
    var queueIds: String
        get() = s("q_ids", "")
        set(v) = put { putString("q_ids", v) }

    var originalQueueIds: String
        get() = s("q_orig", "")
        set(v) = put { putString("q_orig", v) }

    var queueIndex: Int
        get() = i("q_index", 0)
        set(v) = put { putInt("q_index", v) }

    var queuePosition: Long
        get() = l("q_pos", 0L)
        set(v) = put { putLong("q_pos", v) }

    var queueLabel: String
        get() = s("q_label", "")
        set(v) = put { putString("q_label", v) }

    var firstRunDone: Boolean
        get() = b("first_run", false)
        set(v) = put { putBoolean("first_run", v) }
}
