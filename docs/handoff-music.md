# Handoff: the first Music

Branch `duet/music`, 2026-12-28. Escale's side is on `duet/music` of `escale`, with `docs/handoff-music.md` there. Rules, traps and look are
Escale's `docs/handoff.md` and `docs/look.md`.

## Where it stands

A whole player, never yet run on a phone. The unit tests pass, every screen is drawn in `app/src/test/screenshots` (light and dark,
roundness 0 and 24), and the minified release builds. Version 0.1.0, unpublished.

| Part | Files |
|---|---|
| Plain Kotlin, no Android: songs, sorting, search, playlists, shuffle, lyrics, the two kinds of servers | `core/` |
| The phone's files, all state, passwords, covers | `Phone`, `Library`, `Secrets`, `Covers`, `Http` |
| The player and what other apps see of it | `PlaybackService`, `Items`, `Sound`, `Playing` |
| Screens | `MainActivity`, `MainScreen`, `Pages`, `PlayerScreen`, `SettingsScreen`, `Lists`, `Look`, `OpenActivity` |
| For Escale | `ShareWithEscale` |

## Choices

- **Own code, Twelve's features.** Twelve 1.0 is built on views, Room and a login per provider. Its features were taken over, its way through
  Media3 learned from, and both are credited.
- **No database.** Android's own list of audio files is read whole into memory. Playlists, favorites, play counts, servers and settings
  are in `library.json`, the queue in `queue.json`. A playlist keeps each song's path beside Android's number, so it survives
  when Android numbers the files anew.
- **Servers:** Subsonic and Jellyfin. Ampache works through its Subsonic side; its own protocol was left out.
- **`music://` addresses.** A server's real address holds the login, so the player and other apps only ever see
  `music://song/…` and `music://cover/…`; `PlaybackService.address` and `Covers` turn them into real ones.
- **Plain http and the user's own certificates are allowed** (`xml/network.xml`), for servers at home.
- **A tap on a list plays the whole list** from there, unmixed. "Counts as played" follows Last.fm: half of it, or four minutes.
- **The sound chip** plays by itself (offload) while nothing needs the sound: speed, pitch, silence skipping, bars and 32-bit switch it off. The
  bars are off at first for that reason.
- **Escale's search never reaches a server**, so what is typed into the launcher stays on the phone.
- **No widget of its own**: Escale's music widget controls it. Other launchers have Android's media controls.
- **The library is open to every media controller**, as cars, watches and assistants need. Another app on the phone could therefore
  list the titles without the permission for audio files. Twelve does the same; `PlaybackService.Callback.onConnect` is the place to be stricter.

Left out of Twelve: Ampache's protocol, MIDI (its decoder is only on JitPack), RTSP and SmoothStreaming, the widget, and the experimental
switch for split local devices. `.lrc` files beside the songs cannot be read with the permission for audio alone.

## Look hardest at

1. `PlaybackService`: the shuffle order, bringing the queue back, going on after an error, and starting from headphones while the app is closed.
2. `Library`: one object holds all state and writes `library.json`. A file that cannot be read is renamed to `library.json.damaged`, never overwritten.
3. `Subsonic` and `Jellyfin`: written from their documentation and Twelve, tested against made-up answers only.
4. `Secrets` and `network.xml`.
5. `Phone.read`: track and disc numbers, album artists and unknown names as Android gives them on LineageOS.

## Test build 1, 2026-12-31

He asked for APKs to try: `music-test-1.apk`, the debug build `local.music.android.debug` with Android's debug mode off, as that makes an app slow, signed with a key made for the test (`adb run-as` needs a normal debug build,
and one signed with another key goes on only after this one is removed). It follows **the Escale he has
at home**, 0.27.0: `EscaleTheme.kt` is the copy of Camera and Files, in which a debug app asks the Escale that is the home screen. A release asks as before; take it into Escale's reference copy, or drop it here.
That Escale knows nothing of this app yet, so its widgets and search wait for `duet/companions`. Besides, a row without an action no longer swallows taps (`Line` in `Look.kt`), which Files had on a phone. All tests of the app passed again.

Started for the first time, on an emulator (Android 16, x86-64, very slow). It starts, finds songs that are copied onto the phone while it is open, and plays them: session, notification and sound are there. Everything else below still holds.

## Never tried

Any of it on a phone. A real server, Android Auto, Bluetooth, the equalizer, offload, 32-bit output, files from another app, an update that keeps the data, and
Escale really asking. TalkBack was not tried either. The pt-BR texts need his eye.

## Before the first release

1. The branch is the whole history: make `main` from it.
2. The key, which Escale has to know:

   ```sh
   keytool -genkeypair -keystore ~/.secrets/music-android.jks -alias music -keyalg RSA -keysize 4096 -validity 36500 -dname CN=Music -storepass:file ~/.secrets/music-android.pass
   keytool -list -v -keystore ~/.secrets/music-android.jks -storepass:file ~/.secrets/music-android.pass | grep SHA256
   ```

3. Its SHA-256, lower case and without colons, goes into Escale's `CompanionApp.Music`.
4. `tools/release.fish` is Echoppe's, with the names changed, and was never run. It needs the repositories on Disroot and Codeberg.

## To test on the phone

The library
1. First start: allow the audio files. Songs, albums, artists and genres appear, with covers, accents and the right track order on an album with two discs.
2. Copy an album onto the phone while Music is open: it appears by itself. Delete a song: it goes, also from the queue's list after a restart.
3. Sort songs by date added and by plays; close and open the app: the order stays.
4. With a few thousand songs: scrolling, the letters at the edge, and the time until the first list.

Playing
5. Tap a song: the notification and the lock screen show the cover, the heart, shuffle and repeat, and they work.
6. Shuffle an album to its end: every song once. "Play next" while shuffled really is next.
7. Close the app by swiping it away while it plays, and while it is paused. Then press play on the headphones: the last queue goes on.
8. Unplug headphones: it pauses. A call: it pauses and goes on. Another player: it stops.
9. An album without gaps between its songs plays without gaps.
10. Speed, pitch, silence skipping, the equalizer and the bars. With all of them off, **Info** in the player's menu says whether the sound chip plays;
    an hour with the screen off should cost little battery.
11. Lyrics of a file that has them inside; those with times follow the song, and a tap on a line jumps there.
12. Restart the phone: queue, place, shuffle and repeat are back.

Servers
13. Add a Navidrome (or another Subsonic server) and a Jellyfin: lists, covers, search, a playlist made and changed, a heart, playing with the screen off,
    and what happens when the network goes away in the middle of a song.
14. A wrong password and a wrong address say what is wrong.

With other apps
15. Open an audio file from Escale's file search, a file manager and a chat: the sheet plays it, and "Open in Music" takes it over when it is on the phone.
16. The Escale list in `escale/docs/handoff-music.md`.
17. The release build once, not only the debug one: settings and playlists must still be there after an update.
