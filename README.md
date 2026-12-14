# GEN-Z Music

[![DOI](https://zenodo.org/badge/DOI/10.5281/zenodo.23637904.svg)](https://doi.org/10.5281/zenodo.23637904)

**Official Zenodo DOI:** [10.5281/zenodo.23637904](https://doi.org/10.5281/zenodo.23637904)  
**Developer:** Partho Ghosh  
**Organization:** JSL WORKS PVT LTD  
**ORCID:** [0009-0000-0061-2451](https://orcid.org/0009-0000-0061-2451)

**Project JSLW "GEN-Z" Music Player** · by Partho Ghosh · © 2026 JSL WORKS PVT LTD

A fully offline music player for Android, built for music lovers who want a player that looks and
feels like their music. It runs on **Android 4.4 KitKat through Android 16**, on phones and tablets,
with no internet permission at all.

> Package `com.jslw.genz` · Version 1.9.34 · 🇮🇳 Made in India with ♥

**⬇️ [Download the latest APK and user guide](https://github.com/founderjslworks/jslw-genz-music-player/releases/latest)** · 🌐 [www.jslworks.in](https://www.jslworks.in/android-devlopment)

🖥️ **On a PC?** GEN-Z Music for Windows (Windows 7 to 11) has its own home: [founderjslworks/jslw-genz-music-windows](https://github.com/founderjslworks/jslw-genz-music-windows).

![GEN-Z Music on Android](docs/screenshots/hero.jpg)

![What's new in GEN-Z Music – Android Auto, car tuning, SoundFit and more](docs/screenshots/whats_new.jpg)


Full history: [CHANGELOG.md](CHANGELOG.md)

## What's new in 1.9.34

- **Plays songs downloaded by AIr grab:** they appear in the library with title, artist, album and cover, stream straight from AIr grab (seek works), and show with covers in Android Auto. They stay inside the JSLW apps: they can't be shared, protected again or cut into ringtones from GEN-Z.

## What's new in 1.9.33

- **MG Comet: real bass in Car Mode.** The Comet profile was too careful with the door speakers: it cut everything under 75 Hz and thinned the 200 Hz body, so it only sounded right in Soundbar mode with Bass on. It now keeps the bass – only deep rumble under 50 Hz is rolled off gently, there is a +3 dB lift around 90 Hz, and your Bass setting can add up to +3 dB more in the Comet. The bass limiter still keeps loud songs clean. Comet profiles left on the old defaults switch over automatically; edited ones stay as you set them.

## What's new in 1.9.32

- **Protected songs now play in GEN-Z on another phone (JSLW ecosystem):** *Send with AIR share* → **Protected** sends the song sealed for the trip; on the other phone AIR share (1.12.1+) shows "GEN-Z songs received · Tap to add to GEN-Z", and GEN-Z re-locks them to that phone, adds them to its library and plays them. *Playable copy* still sends a normal song file for any player.
- **Lock screen matches JSLW Launcher:** when JSLW Launcher (0.24.1+) is installed, the lock-screen player takes the launcher's theme colours – switch it in Settings › Lock screen & widgets › *Match JSLW Launcher*.
- **GEN-Z and JSLW Launcher work side by side:** the launcher's theme is read only through its JSL WORKS-signed permission (a differently signed or older launcher is simply ignored – no crash, no install conflict); the lock player takes a new launcher theme live; the launcher's Now Bar, Bike mode and app lock keep controlling GEN-Z's music as before.

## What's new in 1.9.31

- **Fix – sharing a song crashed GEN-Z.** A song opened from Downloads or a file manager (it then shows in Recent) only lends GEN-Z read access for a while; sharing it later crashed. Every share (Share file, Send with AIR share, swipe and multi-select) now copies the song into GEN-Z's own share folder first, and tells you politely if the file can no longer be read.
- **Fix – shared protected songs wouldn't open on another phone.** JSLW secure songs are sealed with your phone's key, so they only play in your own GEN-Z. Sharing one now asks: **Playable copy** (the song inside, e.g. MP3 / Opus – plays anywhere) or **Protected .jslw**.
- Share file now also works for songs from extra folders and for secure songs.
- **Share several songs at once:** albums, artists, genres and folders have *Share N songs* (long-press), and every song's menu has *Share several songs…* – tick the songs, then *Share* or *AIR share*.
- **Songs sent with AIR share now show up in GEN-Z on the other phone:** they arrive as normal playable files (protected .jslw files can't be seen or played on another phone – choose *Playable copy*).
- **Portrait and landscape:** on landscape phones and tablets, lists and pages (Settings, Sound, editors, libraries) sit in a centred column instead of stretching edge to edge; Now Playing and the lock screen keep their own landscape layouts.

## What's new in 1.9.30
- **Fix – "suppressed" sound on loud songs.** Measured (synthetic loud master −8.7 LUFS, PLR 8.5, "Happy" on headphones): the final limiter worked **30 %** of the time and voices dropped **0.76 dB** in 1.9.29; now **under 10 %** and **−0.45 dB**, with the song's dynamics kept (PLR within 1 dB). Dynamic songs keep their lift (bass **+1.8 dB**). How:
  - **Headroom-aware enhancement:** how much room a song leaves (peak-to-loudness ratio, last 3 s) sets how much Audio+ adds – 35 % on squashed masters, 100 % on dynamic ones; a limiter guard trims it further when needed.
  - **Voices stay level:** loudness is matched on the vocal band (500 Hz–3 kHz), so added bass no longer turns the singer down; extra loudness only on dynamic songs.
  - **Bass-band limiter:** bass below 140 Hz is held under −2.5 dBFS with a look-ahead dynamic shelf that leaves the music untouched otherwise (a split-and-sum design raised peaks of squashed songs by 2–4 dB in our tests).
  - **Room effect keeps the bass:** the small room no longer thins the low end.
- **Automatic headphone support:** GEN-Z recognises the headphone (Bluetooth class, then model, then keywords – *Beats Studio Buds* stay in-ear) and corrects it: **realme TechLife Studio H1** / over-ears get *Warm-U* (less 150 Hz bloat, clearer voices), **OnePlus Bullets Wireless Z2 ANC** / in-ears and neckbands get *V-shape*; wired stays neutral. A new **Headphones card** (Sound screen) shows the detected model and correction curve, with *Headphone correction*, *ANC on* (separate bass / treble trims for ANC on and off), *Headset 360° on* (our 3D, crossfeed, stage and room step aside; also when Android's spatial audio is on) and a manual type picker.
- **Headphone Fit (SoundFit):** a new test mode that corrects the headphone on your ears (stronger than the *Hearing* correction; over-ears get an extra 125 Hz tone). A saved Headphone Fit replaces the automatic correction for that headphone.
- **Car Mode 2:** *Driver focus* now works only above 110 Hz (both door woofers stay equal), plus a new *Driver + passenger* setting.

## What's new in 1.9.29
- **Fix – library empty on start ("No albums yet" / "Loading…"):** every start decrypted each protected song three times. Their details are now kept between launches and a new song is opened once, so the library appears at once.
- **Fix – protected songs sounded low and flat:** since 1.9.28 GEN-Z can read the ReplayGain tags inside protected songs, so *Volume normalisation* started turning them down (often 6–9 dB). Normalisation now targets −14 LUFS like the streaming apps (4 dB less reduction) and never turns a song up. Off in Settings › Volume normalisation plays them at full level, as in 1.9.27.
- **Fix – soundbar sounded suppressed:** the Android Auto app on the phone also browses music apps outside the car, and GEN-Z took that as "in the car" – so car rules (−3 dB pre-amp, no width or room) could stay on for a soundbar. Android Auto now counts only with a real projection session or car mode, and the Bluetooth car path only when the music actually plays on the car.
- **Refresh rate for high-end screens:** Settings › Refresh rate – *Auto* (the screen's fastest: 240 / 165 / 144 / 120 / 90 Hz) or a cap from the rates your screen really has (60 Hz saves battery). GEN-Z gives the phone both the display mode and the rate hint (some OPPO / realme phones only follow the hint), asks again when you come back to a screen, and keeps Android 15's touch boost. Tip shown for OPPO / realme / OnePlus: set the phone's own refresh rate to High.
- **Smoother UI:** Album Flow keeps more covers ready and does less work per frame on fast screens; every animation is time-based, so it runs at the right speed at 60, 120 or 240 Hz.
- **Car Mode 2** – a refined car sound for Android Auto and Bluetooth cars (replaces the 1.9.23 car tuning where they disagree; your car profiles stay):
  - **Finds the car and the path:** Android Auto (rendered at 48 kHz by GEN-Z itself, deep buffer) or a Bluetooth car (SBC: treble filtered at 16.8 kHz, a little less side treble). Why: the car's own processing and codec decide what helps.
  - **One processing stage:** 3D, crossfeed, Sound Stage, Separation, Instruments, room and our loudness contour are off in the car – the car adds its own (Arkamys in the Magnite). Tip in the app: car sound Natural / Off, Bass Boost Off.
  - **Headroom:** pre-amp −3 dB or more, level matching never adds gain, ceiling −1.0 dBTP (Android Auto) / −1.5 dBTP (Bluetooth), no boost below 50 Hz. Why: car amplifiers clip early and their limiters pump.
  - **Car profiles (editable):** Nissan Magnite (−3 dB at 150 Hz, −2 dB at 4 kHz, up to +3 dB at 60–80 Hz only at low volume), MG Comet EV (high-pass 75 Hz + virtual bass, −2 dB at 200 Hz, +1 dB at 2.5 kHz), Other car (cuts only). Remembered by the car's name.
  - **Navigation and calls:** music ducks only −6 dB (the car ducks too) and comes back after a call with a short fade.
  - **Adjust to road noise** (opt-in): GPS speed lifts bass and presence smoothly from 30 km/h, capped at +6 dB. Offline.
  - **Driver focus** (opt-in): delays the right channel 1.2 ms (0.8–1.6) or turns it down 1.5 dB for the driver in a right-hand-drive car.
  - **Listening-time reminder** (opt-in) and a **Route check** log for the sound engine team.
  - **Keep Stage / Separation in the car** (off by default): to compare by ear; 3D, crossfeed and room stay off.
  - **A clean Car card** on the Sound screen, shown only when the output is *Car* or a car / Android Auto is connected: a live graphic (phone → car, the path, the ceiling and your car's EQ curve), icons on every option, the rarer options folded under *More car settings*, and the car profiles in the same card.
- **Album Flow stays put:** it no longer jumps back and forth to the playing album while covers download or the library refreshes – new covers just appear in place.
- **Slide to album label:** the label now sits on the roomier side of the knob and shrinks to fit, instead of being cut off ("de to albu").

## What's new in 1.9.28
- **Write into JSLW secure songs:** Edit tags & cover can now save the details and cover into the protected song itself – it stays protected and is checked after saving.
- **Find cover & details online works for secure songs:** GEN-Z now reads the tags inside a secure song, so the YouTube link, downloader details and embedded cover are found again.
- **Covers for secure songs:** a cover stored inside the protected song is shown when there's no separate one.
- **Protect all finishes the whole library:** if the phone stops the work (battery saver on OPPO / realme and others), GEN-Z carries on where it left off. Songs that fail get a second try, and Settings › JSLW secure songs lists any that still couldn't be protected, with the reason. GEN-Z asks once to be allowed to run in the background.
- **No more skipped songs:** a song whose protected copy was deleted is protected again instead of being counted as done.

## What's new in 1.9.27

- **Car profiles** – complete JSLW Audio+ setups that switch on by themselves when your car connects (its Bluetooth or Android Auto) and give your own settings back when it disconnects. Rename them, link them to a car, save the current settings into them, or create one from the current settings. Includes **Nissan Magnite** (Happy · Modes Auto · Preset's room 100 % · Detail and Dynamics restore · Hi-Fi with loudness compensation and true-peak protection · Magnite cabin tuning).
- **Check protected songs** (Settings › JSLW secure songs) – compares every original with its protected copy byte for byte and tells you how many are identical, how many differ and how many songs are left to protect – with one tap to protect the rest.
- **Delete original files** (only those whose copy passed the check) or **Delete protected copies** (the originals come back), each with a clear warning.
- **Move originals to backup** (Settings › Library) – once songs are protected, their original files move to Music/GEN-Z Originals: out of your library and other players, but not deleted – delete that folder yourself when you're sure. Each original is copied and checked before it is moved; Android asks once for files other apps saved.
- **Fixed:** JSLW secure songs stopped after a few seconds and skipped to the next song.
- **Fixed:** "Find cover & details online" and "Edit tags & cover" are back for JSLW secure songs – the high-quality cover and details are kept in GEN-Z; the sealed file isn't changed.

## What's new in 1.9.26

- **Protect all songs** (Settings › Library, or long-press an album / folder) – your phone protects the songs one after another in the background, with a progress notification and a Stop button; you can keep listening. Songs already protected are skipped, and originals are always kept.
- **Each song once** – after a song is protected, the library shows its protected copy instead of listing it twice ("Show originals of protected songs" brings them back).
- All your other formats (MP3, Opus, FLAC, M4A, WAV, DSD …) keep playing exactly as before.

## What's new in 1.9.25

- **JSLW secure songs** – songs from JSLW apps (such as AIr grab) play in GEN-Z: in your library, with "Open with GEN-Z" and in Android Auto (Android 6+).
- **Protect as .jslw** – keep a song, album or folder as a JSLW secure song; the originals stay unless you choose to remove them.
- "Sound & equalizer" on the home screen now reads **JSLW Audio Engine**.

## What's new in 1.9.24

- **All your songs** – songs that Android doesn't flag as "music" (saved by downloaders in Download, Documents or app folders) now show up; only ringtones, alarms, notification sounds and voice recordings are left out.
- **Library check** (Settings → Library) – how many audio files were found, and how many are hidden as short clips or in hidden folders.
- **Phone battery always visible** – the "Playing on" figures wrap onto a second line instead of being cut off.
- **Landscape** – the home menu, albums, artists and song lists show two columns.
- **JSLW Audio Engine tuning** – clearer vocals (gentle presence lift, more on voice-led songs), tighter bass (less boom at 180–350 Hz, softer bass lift), +1.5 dB louder with the true-peak limiter keeping it clean, and a wider, more open stage on headphones and in the car.

## What's new in 1.9.23

- **Tags go into the song** – covers and details found online are now written into the music file itself, on by default, for MP3, FLAC and Opus/Ogg (all other tags, lyrics and loudness are kept).
- **A beautiful "Saved" card** – cover, title and an animated tick replace the plain toast.
- **Glowing tools** – lyrics, sleep timer and Audio+/EQ glow in your theme colour while they're on.
- **Live battery & link details** – real battery gauges for your Bluetooth device and phone (charging bolt, time to full); tap the strip for codec, sample rate, bit depth, bitrate, LDAC quality, charge current, temperature and voltage.
- **JSLW car tuning** – cabin profiles for the **Nissan Magnite Turbo** and **MG Comet EV** in Audio+ → Car (recognised from the car's Bluetooth name).
- **Android Auto** – four tabs (Album Flow · For you · Albums · Library), an Album Flow cover wall that starts at the album playing, and a new **Drive mix**.

## What's new in 1.9.22

- **Clearer, fuller Auto sound**: Audio+ now matches its level to the original the way the ear hears it (ITU-R BS.1770 K-weighting) – added bass no longer turns voices and detail down, and it's never noticeably quieter; Auto EQ never dulls voices or treble; Auto room a touch drier; SoundFit cuts in the voice range limited to −4 dB (JSLW Audio Engine 0.4.2)
- **Quality** (Sound screen, JSLW Audio Engine 0.5.0):
  - **Detail restore** – finds where a lossy encoder (Opus, MP3, AAC) cut the treble off – from the music itself – and rebuilds the missing top octave (sparkle, air) the way codec band replication does; full-range songs are left bit-identical. Shows "Restoring above 16.8 kHz" live
  - **Dynamics restore** – measures how squashed a master is (crest factor) and, only for over-compressed "loudness war" songs, brings drum hits and attacks back (≤ +4 dB); natural recordings untouched
- **Opus / Ogg files – much more from the file itself**:
  - embedded **cover art** (METADATA_BLOCK_PICTURE / COVERART), **lyrics**, and **loudness** (R128 gain → used by ReplayGain levelling)
  - **YouTube Music downloads**: the saved description gives title · artists, album, year and label – offered as **"This file"** at the top of *Find cover & details online* (works offline) and used for Opus files GEN-Z indexes itself; the video link (PURL) feeds the YouTube cover lookup
  - song **Info**: encoder, original sample rate, output gain, loudness tag, cover/lyrics in file, album and label, YouTube source

## What's new in 1.9.21

- **SoundFit: no more extra bass.** Everyone naturally hears low and very high pitches less well than the middle; SoundFit used to "correct" that and lifted the bass for everyone. It now compares your ears with normal hearing (ISO 389-7) and corrects only where your ears and earphones really differ – bass boosts at most +3 dB. Saved profiles are fixed automatically, no retest needed
- With SoundFit on, Auto EQ no longer adds bass on top
- JSLW Audio Engine 0.4.1

## What's new in 1.9.20

- **SoundFit test, refined**
  - an animated head: sound waves pulse from the ear being tested, in time with the beeps
  - **Play again** repeats the beeps (doesn't count as an answer); **Pause / Resume**
  - fixed test volume: the test sets media volume to 50 % itself, puts it back if it's changed, and restores yours afterwards – so results are measured the same way every time (the level is saved with the profile)
  - a smooth, gliding progress bar; the ear name slides in at each change
  - **Both ears – centre check**: beeps in both ears, slide until they sit exactly in the middle of your head – sets the left/right balance precisely so the stereo image (virtual sound field) is centred
  - silent check beeps now and then: if they're "heard", the result suggests retesting somewhere quieter

## What's new in 1.9.19

- **JSLW SoundFit – "Tune to my ears"** (Sound screen › SoundFit): a short listening test through your own earphones – soft beeps, one ear at a time, tap "I hear it" or "I don't"
  - **Quick** (≈ 2 min, 6 pitches per ear) or **Full** (≈ 5 min, 10 pitches)
  - measures the whole chain at your ear – the earphones' tuning, codec, fit, noise cancelling and your hearing
  - becomes a gentle per-ear correction (half-gain rule, mostly cuts, boosts ≤ +6 dB, left/right balance ≤ ±3 dB), the **first stage** of JSLW Audio+ before your preset and equalizer
  - saved **per device** and switched automatically (your neckband and other earphones keep their own); on/off switch, "Test again", a curve for each ear; shown in the live "Auto now" line
  - a listening-comfort correction, not a medical hearing test
- Name: **JSLW Audio Engine** / **JSLW Audio+** throughout
- JSLW Audio Engine 0.4.0 (SoundFit, C# ⇄ Kotlin parity-checked)

## What's new in 1.9.18

- **"Auto now" – live**: what JSLW Audio+ Auto has chosen for the song playing, updated every second – e.g. *✦ Auto · Happy · 107 BPM · Medium Hall · Stage Light · Voice Medium · EQ bass −1.5, treble +2.0*
  - on the player under the artist, in portrait and landscape
  - at the top of the Sound / Equalizer page
  - shown only while Audio+ is on and something is set to Auto (preset, room, modes or equalizer)
- **Hi-Fi – JSLW Audio Engine C++20 core** inside JSLW Audio+ (Android 5.0+):
  - **True-peak protection** (on by default): a 4× oversampled limiter holds the peaks *between* samples at −1 dBTP as the final stage, so loud songs never distort on Bluetooth or DACs – and leaves the music bit-identical whenever it stays below. Adds 1.8 ms of look-ahead; the timeline and seeking account for it
  - **Hi-Fi switch** on the Sound screen with **Loudness compensation** (ISO 226 equal-loudness, set from your volume and the song's loudness – restores bass and treble at low volume) and **Crossfeed** (headphones only – a natural, less tiring stereo). Both glide in and out without a click; Compare still plays the original

## What's new in 1.9.17

- **Auto for Room, Modes and Equalizer** – each follows the song *while it plays*: Audio+ now listens in short sections (every ~6 s) all the way through, not only the first 15 seconds
  - **Room · Auto**: starts on the preset's room, goes one size bigger for quiet, open passages and smaller and drier for busy, loud or fast ones; changes only when two sections agree, so it never flickers. The tile shows the room in use ("Now: Medium Hall")
  - **Modes · Auto**: Sound Stage for narrow mixes, Sound Separation when there's a voice to lift, Instrument Separation for dense, compressed mixes – eased in and out smoothly; each mode shows its live level
  - **Equalizer · Auto** (with Audio+): a gentle correction (±4.5 dB) toward the average tonal balance of *your* music, learned as you listen – dull songs get air, boomy songs get tamed. The sliders and curve move live; dragging a slider takes over manually
- **A picture for every room**: Small / Medium / Large Room, halls with columns, Party Hall with a disco ball, Concert Hall with stage and seats, Plate, Temple (shikhara), Cathedral (gothic arch) – with a line showing how long each one echoes
- Auto choices are remembered per device, like the rest of Audio+
- **Soundbar** joins Headphones, Speaker and Car: moderate bass, a wider stage that opens the music beyond the bar, and clearer voices. TVs / HDMI / ARC outputs and devices named like a soundbar are set to Soundbar automatically
- **Icons** for every output type, and the current output (phone speaker, headphones, speaker, soundbar or car) is shown with its icon

## What's new in 1.9.16

- **Fixed: the equalizer now works with JSLW Audio+** – every band change and EQ preset is applied inside Audio+ (before, changes only reached the phone's own equalizer). EQ presets are back on the Sound screen with Audio+ on
- **No more pumping on bass-heavy songs through speakers**: gentler limiter (3 ms look-ahead, 150 ms release), volume matching that backs off while the limiter works, and a **Headphones / Speaker / Car** choice per device – speakers and cars get gentler bass
- **Auto** preset: Audio+ listens to the first 15 seconds of each song – tempo (BPM), tonal balance and loudness – picks the mood, corrects the tone (bass-heavy songs get less bass) and remembers it, so next time the song starts tagged
- **Modes** – one tap each (Off → Medium → Strong): **Sound Stage** (music around and in front of you), **Sound Separation** (voice lifted out of the band), **Instrument Separation** (bass centred, instruments spread out)
- A **graphic on every option**: each preset shows its real sound curve, each room shows how long its echo lasts, each mode shows what it does
- JSLW Audio Engine 0.3.0

## What's new in 1.9.15

- **JSLW Audio+ is now presets-first**: tap a sound preset and enjoy. Room and intensity moved under *Customize*; the 10-band equalizer stays as the fine-tune
- No more doubled options: with Audio+ on, the effects it replaces (EQ presets, bass boost, 3D surround, loudness, reverb) are hidden – Audio+ rooms replace the old reverb
- **Clearer, fuller sound on Bluetooth earphones and neckbands**: Audio+ songs now play on their own audio session, so the phone-side effects no longer process the music a second time (that stacking pulled the volume down and left only bass or only voice). Your EQ curve is applied inside Audio+ instead
- **Volume matched to the original**: Audio+ is never quieter than the song without it
- **Remembers a preset for each device**: your earphones, the phone speaker and the car each keep their own sound
- Tips when the phone has its own effects (Dolby Atmos, Dirac …) and for earphones with their own EQ app
- **Search** in Themes
- **Smoother on 90 / 120 / 144 / 240 Hz screens**: lists build rows ahead of time and keep more ready on high-refresh panels; on Android 15+ the screen jumps to its top refresh rate the moment your finger lands, then relaxes to save battery
- **Feather touch**: light haptic ticks and a soft spring on presets, rooms, the intensity slider and Compare; Customize and the Audio+ switch open and close with a smooth animation

## What's new in 1.9.14

- **JSLW Audio+** (Sound screen, beta, Android 5.0+): GEN-Z's new advanced audio, powered by the JSLW Audio Engine. GEN-Z decodes the song itself and processes it before it leaves the phone, so the difference is clearly audible on headphones, Bluetooth, speakers and soundbars
- 10 **moods**: Balanced, Happy, Energetic, Party, Chill, Romantic, Focus, Devotional, Soothing and **Melody** (brings the singer and lead instrument forward)
- 10 physical **rooms**: Small Room, Medium Room, Large Room, Medium Hall, Large Hall, Party Hall, Concert Hall, Plate, Temple and Cathedral, each modelled from its size and walls (Sabine reverberation time)
- Intensity slider (0–150 %) and **Hold to hear the original** to compare instantly
- Phone speaker protection: deep bass is turned into harmonics the speaker can play, width is reduced
- Turning Audio+ on or off never stops the music: the song moves to a fresh track at the same position, and mood / room / intensity changes crossfade live
- The 1.8 equalizer, presets, bass boost, 3D surround, loudness and reverb are unchanged and still work on top
- **Backup & restore** (Settings): one `.genzbackup` file with every setting, sound and Audio+ choice, themes and skin packs, custom covers, playlists, favourites, play counts and tag edits. Restore after reinstalling or on a new phone; playlists and favourites are matched to your songs

## What's new in 1.9.13

- Album Flow: a black stage with just a soft light in the album's colour behind the centre cover
- Album Flow: the open album's track card takes the cover's colour, with light text
- Album Flow in landscape: a "now playing" pill (cover, song, play/pause; tap for the player) since the mini player steps aside
- Always-on player (AOD): when the lock-screen player sits untouched it dims to a black clock-and-song screen instead of switching off; tap to wake. Settings › Always-on player: Off / While charging / While music plays
- Progress bars glide smoothly and the time stays in sync (Now Playing, mini player, lock screen); the lock screen now shows elapsed / remaining time
- Car & Bluetooth: playback recovers by itself after a route switch instead of stopping, a stuck song load is restarted, starting from the car with the phone locked works, the car gets fresh song info when it reconnects, and phone-maker car / Bluetooth apps (OPPO, Realme …) can browse the library
- Search and other text fields stay above the keyboard, in landscape too

## What's new in 1.9.12

- Paste a song's YouTube link in "Find online" (it's filled in for you if you just copied it): the video's HD thumbnail becomes the cover, cropped square for the player, with its title and channel
- Album Flow in landscape goes full screen (like a classic iPod turned sideways): header, mini player and status bar step aside, so covers and effects are about three times bigger; the album's track panel opens wide
- Titles in two scripts keep both, e.g. "64 योगिनी स्तोत्रम् (Chaunsath Yogini Stotram)"

## What's new in 1.9.11

- Album Flow in landscape: much bigger covers, a slimmer caption and a centred, narrower "slide to album" bar
- Lock-screen player in landscape: cover on the left, clock and controls on the right (swipe up still closes it)
- Menus and the queue open fully in landscape and keep a comfortable width instead of stretching edge to edge
- Sound screen: the graphic EQ fits a landscape screen
- Ringtone cutter keeps your chosen clip when you rotate the phone
- Fixed: a cover found online sometimes didn't show after saving (an older picture could slip back in)
- Fixed: songs sharing one "album" (e.g. Unknown) no longer swap covers – each keeps its own
- YouTube downloads: "Find cover & details online" finds the video the song came from and offers its real title, channel and thumbnail, and tidies names like "Song (Official Video) | Label" before searching
- Settings › Find missing covers (YouTube downloads): one tap gives every song without a picture a cover
- "Find cover & details online" from the song menu saves as soon as you pick a match

## What's new in 1.9.10

- Landscape: the "Playing on" box is a single slim line again (it had grown into a big empty box)
- Covers and details found online show up instantly after saving, and songs without a real album each keep their own cover
- Settings › Lock-screen player check: shows what the phone is blocking and opens the right permission screen

## What's new in 1.9.9

- **Find cover & details online** now searches Apple Music, Deezer (strong on Bollywood and devotional music) and MusicBrainz / Cover Art Archive together; each match shows where it's from
- **Lock-screen player** opens reliably on phones that block apps from starting in the background (ColorOS, MIUI)
- **Landscape**: tighter controls, slim "Playing on" line and smaller title, so the whole player fits

## What's new in 1.9.8

- **Recently added** on Home: newly scanned songs always come first (GEN-Z remembers when it first found each song), with a count of this week's new songs; after Refresh, GEN-Z says how many are new
- **Find cover & details online** (song menu, or Edit tags › Find online): pick the right match and GEN-Z fills in title, artist, album, genre, year, track and a 1200 px cover – saved in GEN-Z, and into the file itself for MP3s
- **Five more charging animations** on the lock-screen player – Glow ring, Power pulse, Battery bars, Orbiting sparks, Energy wave (Settings, or tap the battery to switch)

## What's new in 1.9.7

- **Landscape Now Playing fixed**: cover on the left, title, "Playing on", seek bar and controls on the right – the right side scrolls on short screens so nothing is cut off

## What's new in 1.9.6

- Two racing themes, made to match the JSLW watch faces: **Race One Carbon** (carbon black, racing red, silver chronograph speedometer controls) and **Race Telemetry** (black dashboard, turquoise and orange, tuner controls and a telemetry LCD)

## What's new in 1.9.5

- **Album art online** (Settings, off by default): when you're connected, GEN-Z fetches high-quality 1200 × 1200 covers for songs without art – or for every album – and keeps them on the phone. Wi-Fi only unless you allow mobile data
- Sharper sheets: Up next and the song menu are solid on every theme (no washed-out grey), song lengths no longer cut off at the edge

## What's new in 1.9.4

- **Sound is exactly as in 1.8**: the 1.8 equalizer, presets, Bass boost, 3D surround, Loudness and Reverb, with the 1.8 Sound screen. The JSLW Sound Engine has been removed.

## What's new in 1.9.2

- **Playing on your soundbar**: Now Playing and Sound show the connected soundbar / Bluetooth device by name, its battery (when it reports one), the Bluetooth codec, and your phone's battery
- **Album Flow styles**: 3D carousel ring, card stack, wave, fan of cards, record crate and depth tunnel, plus classic. Each theme suggests one, and you can pick your own
- **Room presets**: Bedroom, Living room, Studio, Home theatre, Club, Concert hall, Stadium
- **Cleaner Sound screen**: sections for profile, output, room and equalizer, 29 presets sorted into Popular, Indian, Chill, Tone and Situations, new icons, and one compact fine-tuning card
- **Hidden folders**: call recordings and WhatsApp Audio are kept out of the library (Settings › Hidden folders), and any folder can be hidden with a long press
- Themes preview the current screens and style the new parts; the play / pause button is now centred and sized properly

## What's new in 1.9

- **JSLW Sound Engine (Advanced audio)**: Music, Movie, Game, Voice and Night profiles with surround, dialogue clarity, bass, treble, room and a volume leveller – tuned for wired headphones, **Bluetooth headphones** and speakers
- When GEN-Z's own sound effects are off, it adds nothing to the audio, so the phone's built-in sound enhancement works as usual
- **Opus** files now appear and play on Android 9 and older
- No more freezes: songs open in the background, and a file that won't open is skipped
- **Album Flow**: covers rise in, the centre cover floats, the backdrop takes the album's colours – and Album Flow on **Android Auto**
- **Send with AIR share** from any song, album or artist, and **share themes**
- **Delete from device** for songs and recordings, with Android's confirmation
- New animated song menu (also on Now Playing ⋮), **Refresh library** to find newly added songs, and a **Performance** setting (Light mode for older phones)

## What's new in 1.8

- **Android Auto**: GEN-Z appears on your car's screen with its own icon. Browse Recently played, Favourites, Playlists, Albums (as cover grid), Artists, Genres and All songs, tap to play, see Up next, use the heart and shuffle buttons, and ask the Assistant: *"Play Arijit Singh on GEN-Z Music"*.
- Every new APK now installs over the previous one – no uninstall needed (from 1.8 on).

> **Android Auto with the APK from GitHub:** Android Auto only lists Play Store apps until you allow others once.
> On the phone open **Android Auto settings**, tap **Version** 10 times to unlock developer mode, then **⋮ › Developer settings › Unknown sources** ✓, and reconnect to the car.

## What's new in 1.7
- **Turntable widgets**: pearl turntable design with your cover as the record label, a tonearm, round 3D buttons and a live duration (4×1, 4×2 and 2×2)
- **Spinning vinyl** cover mode with a tonearm that lifts on pause
- **Hardware-style controls**: click wheel, recorder keypad, radio seek knob, tuning dial and analog needle gauge
- **8 new themes**: Wheel Noir, Cream Wheel, Pocket Recorder, Turntable Rose, Retro Deck, Radio Deck, Tuner Orange, Analog Dial
- Animated play / pause / next, equalizer iconography, new app icon, website links and Share in About
- 🇮🇳 *Made in India with ♥* – with a beating heart – on every screen

---

## Highlights

**Sound**
- Gapless playback, crossfade, fade in and out, speed and pitch control
- 10-band graphic equalizer (Android 9+) with presets, bass boost, 3D surround, loudness and reverb
- Clean output: automatic headroom so EQ boosts never clip, a safety limiter, ReplayGain, TPDF dither
- Hi-res: native-rate 32-bit float output, format badge (e.g. *FLAC · 24-bit · 96 kHz · HI-RES*),
  bit-perfect USB DAC mode on Android 14+
- Plays MP3, AAC/M4A, FLAC, WAV, OGG, Opus, MIDI and ALAC, plus **AIFF and DSD (DSF/DFF)** through
  GEN-Z's own decoder

**Look and feel**
- **44 built-in themes**: Race One Carbon and Race Telemetry (racing), turntable, click wheel, radio deck, tuner, analog dial, devotional, Bollywood, lo-fi, EDM neon, synthwave, hip-hop, rock, jazz,
  classical, K-pop, glass, dot-matrix, soft UI, neo-brutalist and more
- Every theme has its own Google Fonts, its own animated progress bar (sparkle, neon, wave, spectrum,
  8-bit, fire, bubbles, petals, hearts, notes, snow, tape, classic, dot matrix) and its own cover effect
- **Skin packs**: import, update and export `.zip` packs with your own colours, fonts, icons and
  background, or design one on the phone in the Theme Editor (see [THEMES.md](THEMES.md))
- **Cover touch effects**: 33 effects play when you touch the album art, from water ripple and lens
  flare to blinds, dewdrop, pixelate and the four seasons
- Album Flow: a 3D album carousel with reflections and a slide-to-unlock style scrubber
- Progress bars take their colours from each song's cover
- Bouncy menus, list scroll animations and screen transitions; smooth on 60–144 Hz screens
- A joyful heart-and-confetti celebration when you favourite a song

**Library and tools**
- Browse by artist, album, genre, folder and playlist; queue with drag to reorder; instant search
- Synced and embedded lyrics, plus floating lyrics over other apps
- Tag and cover editor, ringtone maker, sleep timer, shake to skip
- Lock-screen controls, an optional full-screen lock-screen player with a charging doodle
- Home-screen widgets in three sizes, coloured by the active theme

**Privacy**
- No internet permission, no ads, no analytics, no accounts. Nothing leaves the phone.
  See [docs/privacy-policy.html](docs/privacy-policy.html).

---

## Car Mode 2

GEN-Z recognises **Android Auto** and **Bluetooth car** connections and switches to a car-safe sound by itself
(Sound screen › Car Mode 2):

| | Android Auto | Bluetooth car |
|---|---|---|
| Audio to the car | uncompressed PCM, rendered at 48 kHz by GEN-Z | SBC |
| Peak ceiling | −1.0 dBTP | −1.5 dBTP |
| Treble | full range | low-pass 16.8 kHz, side −2.5 dB above 8 kHz |
| Volume tip | use the car's knob | phone at max, adjust on the car |

- **One processing stage** – no 3D, crossfeed, stage, separation or room in the car; set the car's own spatial
  effect (e.g. Arkamys) to Natural / Off and its Bass Boost Off.
- **Headroom** – pre-amp of at least −3 dB, no net gain from level matching, no boost below 50 Hz.
- **Profiles** – Nissan Magnite, MG Comet EV and *Other car*, editable and remembered by the car's name.
- **Navigation ducking** −6 dB; calls pause and resume with a short fade.
- **Adjust to road noise** (off by default) – GPS speed, offline; turn off the car's speed-dependent volume when on.
- **Driver focus** (off by default) – centres the sound for the driver; worse for the passenger.

## Screenshots

| Home | Now Playing | Albums | Equalizer |
|:-:|:-:|:-:|:-:|
| <img src="docs/screenshots/01_home.jpg" width="200"> | <img src="docs/screenshots/03_now_playing.jpg" width="200"> | <img src="docs/screenshots/11_albums.jpg" width="200"> | <img src="docs/screenshots/06_equalizer.jpg" width="200"> |
| **Themes** | **Theme editor** | **Love it!** | **Lock screen** |
| <img src="docs/screenshots/07_themes.jpg" width="200"> | <img src="docs/screenshots/08_theme_editor.jpg" width="200"> | <img src="docs/screenshots/15_favourite_celebration.jpg" width="200"> | <img src="docs/screenshots/14_lock_screen.jpg" width="200"> |
| **Bollywood Nights** | **Synthwave '84** | **Retro Clickwheel** | **Cassette '84** |
| <img src="docs/screenshots/theme_bollywood_nights_np.jpg" width="200"> | <img src="docs/screenshots/theme_synthwave_84_np.jpg" width="200"> | <img src="docs/screenshots/theme_retro_clickwheel_np.jpg" width="200"> | <img src="docs/screenshots/theme_cassette_84_np.jpg" width="200"> |
| **SoundFit – tune to my ears** | **Lyrics (tool glows when on)** | | |
| <img src="docs/screenshots/16_soundfit.jpg" width="200"> | <img src="docs/screenshots/04_lyrics.jpg" width="200"> | | |

![GEN-Z Music in landscape](docs/screenshots/landscape.jpg)

<sub>Screenshots use original demo songs and covers made for the user guide.</sub>

## Download

Every push to `main` is built automatically. The latest debug APK and the release bundle are on the
[`ci-output`](../../tree/ci-output) branch.

## Build it yourself

1. Install **Android Studio** (Ladybug or newer) with Android SDK 36.
2. Open this folder and let Gradle sync.
3. Press **Run**, or use *Build → Build APK(s)*.

Release bundle for Google Play: `./gradlew bundleRelease`, signed with your upload key through the
`GENZ_KEYSTORE`, `GENZ_KEYSTORE_PASSWORD`, `GENZ_KEY_ALIAS` and `GENZ_KEY_PASSWORD` environment
variables (or the matching GitHub secrets).

> Don't accept Android Studio's offers to upgrade the AndroidX / Material libraries in
> `app/build.gradle.kts`. They are pinned to the last versions that still support Android 4.4.

## Project layout

```
app/src/main/java/com/jslw/genz/
  audio/     playback engines (system decoder + own PCM/DSD decoder), effects, formats, tags
  data/      music scanner, library, playlists and statistics, settings
  playback/  background playback service, lyrics, shake to skip, floating lyrics
  skin/      themes and skin packs, fonts, icon packs
  ui/        all screens; ui/views holds the custom views (progress bars, cover effects, sliders …)
  widget/    home-screen widgets
app/src/main/assets/skins/   built-in themes (JSON)
app/src/main/res/font/       bundled Google Fonts
```

## Licence

**All rights reserved.** This code is public so it can be viewed. It is not open source. See
[LICENSE](LICENSE). Third-party components keep their own licences (Apache 2.0, SIL OFL 1.1); see
`app/src/main/assets/licenses/`.

[![DOI](https://zenodo.org/badge/DOI/10.5281/zenodo.23637904.svg)](https://doi.org/10.5281/zenodo.23637904)
  
