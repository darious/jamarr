# Google TV Client

Jamarr for Google TV / Android TV: browse and play your library on the TV
with the remote, in the web UI's default pink theme. Music plays on the TV
itself (out through HDMI to a soundbar or receiver) and keeps playing behind
the screensaver and other apps.

!!! info "Code"
    `android/tv/` (module `:tv`, package `com.jamarr.tv`). It shares the server
    API client (`:core:api`) and stream handling (`:core:playback`) with the
    phone app. Design canvas: the approved boards the screens were built from.

## Screens

- **Sign in** — the server address, then a 6-character code to approve on
  `<server>/activate` from a phone or computer that is signed in (or scan the
  QR code). A username/password form is the fallback.
  See [device-code sign-in](../architecture/auth.md#42a-device-code-flow-tv-app).
- **Home** — rows of album art (Recently added, Jump back in, New releases)
  and artists; the focused card fills the top right with Play / Shuffle.
- **Artists** — A–Z grid with a letter rail, or your favourites.
- **Artist** — the web's three track lists (Most Scrobbled, Most Listened,
  Singles), each with Play all / Shuffle / Add all to queue for that list;
  then Albums, EPs, Singles, Compilations, Live, Appears On, Similar artists.
- **Album**, **Playlist** — Play / Shuffle / Add to queue; OK on a track plays
  the list from there.
- **Albums** — the 300 most recently added.
- **Library** — History (plays, chart, top artists/albums/tracks, the web's
  filters), Favourites (artists and releases), Charts (UK albums top 100).
- **Search** — as you type; the remote's mic or Search key works too.
- **Now Playing** — full screen; Left/Right on the progress bar seek 10 s;
  Up next and the whole queue.
- **Settings** — account, streaming quality, About and updates.

Hold OK (or press the Menu key) on any track for: Play from here, Play next,
Add to queue, Go to album, Go to artist. Playlists are edited on the web and
phone, not the TV.

## Plays and history

The TV reports its queue, index and position to the server
(`/api/player/queue|index|progress`, client id `tv-…`), the same way the
phone app reports local playback, so its plays land in History and are
scrobbled to ListenBrainz.

## Install and updates

Each `android-vX.Y.Z` release carries `jamarr-tv.apk` beside the phone's
`jamarr.apk`. Install it once (sideload, or `TV_ADB=<ip>:5555
android/tv/deploy-tv.sh --release` with `APK=` set to the download); after
that the app checks GitHub releases at start (at most every 6 hours) and in
Settings › About, checks the APK's SHA-256 against GitHub's digest and
installs it. The first update asks Android for "Install unknown apps"; from
Android 12 later updates install without a prompt.

Release builds talk to the server over HTTPS only (like the phone's). Debug
builds ("Jamarr Dev", `.debug` id) allow plain HTTP for a dev server on the
LAN and never update themselves.

## Development

```bash
android/test.sh                                   # all Android modules, TV included
TV_ADB=emulator-5554 android/tv/deploy-tv.sh      # debug build on the Google TV emulator
```

`deploy-tv.sh` refuses to run without `TV_ADB`: it never picks a device.
