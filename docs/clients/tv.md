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
  and artists; the focused card fills the top right with its details.
- **Artists** — A–Z grid with a letter rail, or your favourites.
- **Artist** — the web's three track lists (Most Scrobbled, Most Listened,
  Singles), each with Play all / Shuffle / Add all to queue for that list;
  then Albums, EPs, Singles, Compilations, Live, Appears On, Similar artists.
- **Album**, **Playlist** — Play / Shuffle / Add to queue; OK on a track plays
  the list from there.
- **Albums** — the 300 most recently added.
- **History** — plays, a chart, top artists/albums/tracks, the web's filters.
- **Favourites** — artists and releases.
- **Charts** — the UK albums top 100.
- **Search** — as you type; the remote's mic or Search key works too.
- **Now Playing** — full screen; Left/Right on the progress bar seek 10 s;
  Stop; Up next and the whole queue.
- **Settings** — account, streaming quality, About and updates.

The icon strip has Search, Home, Artists, Albums, Playlists, History,
Favourites and Charts; Now Playing (while something is queued) and Settings
sit at the bottom.

On any card or track:

- **OK** opens it (tracks: plays the list from there).
- **Play/Pause on the remote** plays it now.
- **Hold OK, or the Menu key** opens its menu. Tracks: Play from here, Play
  next, Add to queue, Go to album, Go to artist. Albums: Play, Shuffle, Play
  next, Add to queue, Go to artist. Artists: their top tracks (Play, Shuffle,
  Add to queue), Go to artist.

Starting playback opens Now Playing; Back returns to where you were. Play
next and Add to queue leave you where you are. Playlists are edited on the
web and phone, not the TV.

## Playing in the background

Music keeps playing when you press the remote's Home button and use other
apps, and behind the TV's screensaver. Backing out of Jamarr ("Press Back
again to stop the music and exit") or Stop on Now Playing ends it. Paused for
30 minutes, the player shuts down. The end of the queue clears it. While music plays on the Now Playing
screen, the screen stays on (the cover drifts slowly against burn-in);
elsewhere, or paused, the TV's screensaver comes as usual.

## Media keys and other apps

The remote's Play, Pause, Play/Pause, Next, Previous, Fast forward and
Rewind keys act on the player from any screen (Fast forward and Rewind seek
10 s); on a focused card or track, Play and Play/Pause play that item instead.

The player publishes a media session (Media3) while something is queued:
title, artist, album, duration, position, the cover, and the metadata extra
`orbit.kind` = `music` (the Orbit protocol, §3, in Trajectory's
`docs/orbit-protocol.md`). Other apps, such as Orbit's phone remote, may play, pause, seek, skip to
the next or previous track, fast forward and rewind; they cannot change the
queue or stop. That is also exactly what the session advertises. Media3 grants
other apps only read access by default (an app counts as trusted only if Jamarr
can see its package, which Android 11+ hides), so `TvPlaybackService` grants the
transport commands itself (`player/RemoteControl.kt`). With nothing queued
(Stop, Back out of the app, the end of the queue, the 30-minute idle stop) the
session is released, so no empty Jamarr entry stays in the system's list.

## Links from other apps

`jamarr://artists`, `jamarr://playlists`, `jamarr://history` and
`jamarr://search` open those screens, from cold or while Jamarr is running
(Orbit's remote shortcuts; the catalogue entry in darious/scripts
`android/external/jamarr.json` lists the same links). Search opens with the
box focused and the keyboard up, so the phone remote can type into it.
Signed out, the link opens once sign-in finishes. `nav/Shortcuts.kt`.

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

If an app store installed Jamarr, that store updates it and Jamarr doesn't:
it checks, offers and downloads nothing, and Settings › About says who keeps
it up to date. A store here is any installed, enabled app that Android names
as Jamarr's installer, that people can open, and that keeps other apps up to
date (it may install apps as part of the system, or declares that it updates
them without asking). Copies installed over adb, or by opening the APK in a
file manager or browser, go on updating themselves, and so does Jamarr when
the store is removed or disabled. Updating over adb or from a file takes a
copy away from its store.

Release builds talk to the server over HTTPS only (like the phone's). Debug
builds ("Jamarr Dev", `.debug` id) allow plain HTTP for a dev server on the
LAN and never update themselves.

## Development

```bash
android/test.sh                                   # all Android modules, TV included
TV_ADB=emulator-5554 android/tv/deploy-tv.sh      # debug build on the Google TV emulator
```

`deploy-tv.sh` refuses to run without `TV_ADB`: it never picks a device.

## Speed

Measure release code on a real TV, never a debug build (2–3× slower):

```bash
TV_ADB=<tv>:5555 android/tv/perf.sh --compile dm   # build, install with its .dm, measure
PROFILE_ADB=emulator-5554 android/tv/baseline-profile.sh   # regenerate the Baseline Profile
```

- `perf.sh` builds `benchmarkRelease` (R8 release code with the Dev app's id
  and the debug key, so it installs over "Jamarr Dev" and keeps its
  sign-in), installs it, and from a fresh start on Home runs fixed D-pad
  scripts: Home, Artists, an album's tracks, History. It prints frame times
  (`dumpsys gfxinfo`) and cold start (`am start -W` and "Fully drawn", which
  the app reports when Home shows its rows). It only browses: nothing plays.
  `--compile dm` installs as an update does (APK + `.dm`: ART compiles the
  profile at install); `none` is a plain `adb install`. Raw dumps go to
  `~/.cache/jamarr/perf/<label>/`. On a TV with an accessibility service
  enabled, uiautomator can't read the screen and it waits fixed times.
- The Baseline Profile (`tv/src/main/generated/baselineProfiles/`, committed)
  comes from `tv-baselineprofile`, which drives the app through its main
  journeys on an emulator signed in to a server. It plays music, so the
  script refuses anything but an emulator. Regenerate it after big UI changes.
- Release builds write `tv-release.dm` next to the APK (root
  `build.gradle.kts`); `android_release.yml` attaches it as `jamarr-tv.dm`,
  and the updater and `deploy-tv.sh --release` install it with the APK.
