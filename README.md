# Music

A player for the music on the phone and on your own servers. It takes the features of LineageOS's
[Twelve](https://github.com/LineageOS/android_packages_apps_Twelve) into the look of
[Escale](https://github.com/CommanderSouza/escale), the launcher it belongs to. It works without Escale, too.

<img src="docs/screenshot.png" alt="Music: the start page, an album, the player and the queue" width="820">

## Features

- **The music on the phone** by songs, albums, artists, genres and playlists, each sorted as you like, with a start page
  that shows what was played lately and most.
- **Your own servers**: Subsonic and all that speak its language (Navidrome, Gonic, Airsonic, Ampache...), and Jellyfin, with
  their playlists, favorites and lyrics.
- **A queue** that can be moved around, survives a restart, and mixes so that every song comes once.
- **Playlists and favorites** on the phone, which find their songs again when Android numbers the files anew.
- **Sound**: gapless playback, speed and pitch, silence skipping, 32-bit output, playback on the sound chip to save battery, the
  phone's equalizer, and bars that move with the music. They need no permission for the microphone.
- **Lyrics** that follow the song, from the file itself or from the server.
- **Everywhere else**: the lock screen, headphones, Android Auto, voice search, and a sheet that plays an audio file or a
  stream which another app opens.
- **Colours, corners and look** from Escale when it is the launcher, else from the phone. Escale finds the songs, albums,
  artists and playlists of the phone in its search, and its music widget controls this player like any other.

## How it is kept safe

- Music reaches no address but those of your servers and the streams you open with it. There are no trackers.
- Passwords are encrypted with a key of the phone's hardware. The app's data is in no backup.
- The address of a song on a server holds the login, so other apps that look at the player get one that only this app can use.
- Escale is known by its signing certificate, and hears only of the music on the phone: what you type into the launcher goes to
  no server.

Left out of what Twelve has: Ampache's own protocol, MIDI files, streams over RTSP and SmoothStreaming, and a widget of its own.
Lyrics in `.lrc` files beside the songs cannot be read, as Android shows an app only the audio files themselves.

## Build

```sh
mise exec -- gradle testDebugUnitTest assembleDebug
```

`gradle :app:recordRoborazziDebug` draws the screens into `app/src/test/screenshots`. `fish tools/release.fish` publishes the
version in `app/build.gradle.kts`, signed with the key in `~/.secrets/`.

## License

GPL-3.0-or-later. See [LICENSE](LICENSE).

## Credits

Thanks to these open source projects:

- [Twelve](https://github.com/LineageOS/android_packages_apps_Twelve) by The LineageOS Project (Apache-2.0): what a player should
  offer, how the pieces of Media3 go together, and what to ask Subsonic and Jellyfin.
- [Media3](https://github.com/androidx/media) (Apache-2.0): the player and its controls.
- [OkHttp](https://github.com/square/okhttp) (Apache-2.0): the network.
- [Jetpack Compose and Material 3](https://developer.android.com/jetpack/androidx) (Apache-2.0): the interface.
- [Material Symbols](https://github.com/google/material-design-icons) (Apache-2.0): the icons.
- [Kotlin coroutines and serialization](https://github.com/Kotlin) (Apache-2.0): background work and JSON.
