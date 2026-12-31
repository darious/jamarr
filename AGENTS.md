# AGENTS.md

Orientation for AI agents working in this repo. Read this instead of re-scanning the tree.

## What Jamarr is

Self-hosted, web-based music controller. Scans a local music library (NFS), enriches metadata (MusicBrainz/ListenBrainz/Spotify/Qobuz/Tidal/Fanart.tv), scrobbles to ListenBrainz, browse + play via web UI. Local playback + UPnP renderers (gapless via `SetNextAVTransportURI`) + Chromecast.

## Stack

- **Backend**: Python 3.14, FastAPI, asyncpg (PostgreSQL), uvicorn. Managed by `uv`.
- **Frontend**: SvelteKit + Vite (`web/`).
- **TUI**: Python Textual app (`tui/`, uv workspace member).
- **Android**: Kotlin/Compose client (`android/`).
- **Infra**: Docker Compose. Container runs `network_mode: host` for UPnP discovery.

## Layout

```
app/                 backend (Python)
  main.py            FastAPI entrypoint / app factory
  api/               route modules: auth, library, search, player, stream,
                     history, favorites, charts, recommendation, scan,
                     scheduler, listenbrainz, media_quality, deps (DI)
  models/            data models
  scanner/           library scan + metadata pipeline (run via /api/library/scan
                     + scheduler; no CLI)
    pipeline/ services/
  services/          domain services
    player/ renderer/ upnp/
  matching/          fuzzy match (rapidfuzz): charts, scrobble/listen → track
  media/             artwork / media handling
  auth.py auth_tokens.py security.py    JWT auth (pyjwt, argon2, slowapi)
  db.py config.py logging_conf.py scheduler.py charts.py playlist.py upnp.py
  listenbrainz.py (client) listenbrainz_submissions.py (queue) listenbrainz_sync.py
  listenbrainz_import.py (Last.fm reload CLI) lastfm_archive.py (archive matching CLI)
web/src/             SvelteKit: routes/ (activate,album,artist,charts,discovery,
                     history,login,playlists,queue,renderers,settings) + lib/
tui/jamarr_tui/      api, art, playback, screens, widgets
android/core/api/    :core:api (plain JVM): JamarrApiClient, DTOs, cookie jar, TokenHolder
                     (packages com.jamarr.android.data/auth, shared by phone + TV)
android/core/playback/ :core:playback: StreamUrlResolver, error/quality policies,
                     PlayThresholdTracker (com.jamarr.android.playback/history)
android/app/src/main/java/com/jamarr/android/
                     ui/ data/ auth/ cast/ upnp/ renderer/
  playback/          ExoPlayer + MediaLibraryService (Android Auto), stream URL
                     resolver, disk caches, read-ahead prefetch
  download/          offline downloads: Media3 DownloadManager + Room (db/),
                     group/top-tracks sync, offline art (Coil interceptor)
                     roadmap: android/OFFLINE_PLAYBACK.md
  data/ConnectivityMonitor.kt  offline state (network + /api/health probe +
                     manual switch); offline UI = Downloads screens
  history/           plays made offline (own Room db) -> POST /api/history/offline
android/tv/          :tv, Jamarr for Google TV (com.jamarr.tv): Compose for TV, own
                     MediaSessionService player, device-code sign-in, GitHub-release
                     updater (updates/), deploy-tv.sh; docs/clients/tv.md
migrations/          NNN_*.sql  (raw SQL; auto-applied on app startup)
tests/               pytest: api/ auth/ integration/ scanner/ unit/ + top-level
docs/                outline.md, DATABASE_SCHEMA.md, api.md, auth.md, scanner.md,
                     DEV_MODE.md, tui.md, android.md
```

## Commands

Everything runs through `uv` (backend/tui) or Docker Compose. Do not `pip install`.

| Task | Command |
|---|---|
| Backend tests (dockerized DB) | `./test.sh` |
| TUI tests | `./test.sh tui`  (or `uv run --all-packages pytest tui/tests`) |
| Frontend tests/check/lint/build | `./test-web.sh [all\|unit\|check\|lint\|build]` |
| Lint (all) | `./lint.sh` (ruff + ty for Python, svelte-check + css for web) |
| Type check (Python) | `./lint.sh ty` (= `uv run --all-packages ty check`; tui/ needs its deps) |
| Dev (hot reload, all services) | `./dev.sh` |
| Install/upgrade a server (image-only, no checkout) | `docker compose pull && docker compose up -d` in a dir holding `docker-compose.yml`, `.env`, `config.yaml`; `./deploy.sh` = same with a DB dump first |
| Scan library / enrich metadata | Web UI Settings → Library (`POST /api/library/scan`); no CLI |
| Matcher before/after (snapshot → scratch DB → re-match → diff) | `uv run python scripts/match_eval/match_eval.py snapshot\|up\|load\|run\|subset\|rescore\|diff\|down` — see `scripts/match_eval/README.md` |
| Rematch the Last.fm archive | `... app.lastfm_archive --user NAME [--all]` |
| Reload Last.fm history into ListenBrainz | `... app.listenbrainz_import --user NAME --cutover ISO [--dry-run --report DIR] [--after UTS]` — runbook in `docs/guides/listenbrainz.md` |
| Android lint+tests+APK | `android/test.sh` (add `RUN_ANDROID_INSTRUMENTATION=1` to require device tests) |
| Google TV app on a device | `TV_ADB=<serial> android/tv/deploy-tv.sh [--release] [--no-start]` (never guesses a device) |
| Google TV speed (frame times, cold start) | `TV_ADB=<serial> android/tv/perf.sh --compile dm` (benchmarkRelease build; only browses) |
| Google TV Baseline Profile | `PROFILE_ADB=emulator-5554 android/tv/baseline-profile.sh` (emulator only: it plays music); commit the result |

Backend tests need the test DB stack (`docker-compose.test.yml`); `test.sh` brings it up/down. Run a single test: `./test.sh tests/test_charts.py` (args forwarded to pytest).

## Conventions

- Python: ruff (config in `pyproject.toml` / `lint.sh`). Async-first (asyncpg, httpx, aiofiles).
- Types: ty, baseline in `pyproject.toml` `[tool.ty.rules]` (backlog rules `ignore`d, with counts;
  looser override for tests/scripts). Shrink it, never grow it; `# ty: ignore[rule]` only with a reason.
- DB changes = new `migrations/NNN_*.sql` (existing installs) **and** the matching
  DDL in `app/db.py` `init_db` (fresh installs + tests). Never edit old migrations.
  Migrations auto-apply on startup (lifespan → `apply_migrations`; `AUTO_MIGRATE=false`
  to disable). Fresh init_db schemas are *baselined* (recorded, not replayed), so a
  new migration must be compatible with the current schema, not just the old one.
  **init_db runs BEFORE migrations**, and `CREATE TABLE IF NOT EXISTS` is a no-op on
  an existing table — so when init_db indexes a column added by a later migration,
  it must first `ALTER TABLE … ADD COLUMN IF NOT EXISTS` (else startup crashes on the
  index for existing installs, before auto-migrate can add the column).
  Schema docs are generated (`docs/reference/schema/`) — don't hand-edit.
- Config: secrets in `.env` (see `.env.example`); non-secret app config in `config.yaml`.
- Commits: Conventional Commits (`feat(scope):`, `fix(charts):`, `chore(ci):`). **No AI co-author/attribution trailers.**
- Versions live in the git tag, never in a file. Two independent streams, and
  the codename's letter says which: server `vX.Y.Z` takes a **Z** artist
  (Docker image incl. the web UI, `latest` moves, `JAMARR_VERSION` baked in);
  app `android-vX.Y.Z` takes an **A** artist (signed APK, `versionName` from
  the tag, `versionCode` = `major*10000 + minor*100 + patch`). The numbers drift on purpose — align
  them only when a change to one *requires* the other. Nothing else is
  versioned: the web UI ships inside the image, the TUI runs from a checkout,
  and the `0.1.0`s in `pyproject.toml`/`web/package.json` are inert. Cut with
  `release.sh <tag> "<Name>"` — see `docs/reference/release-names.md`.
- CI builds on PRs and on release tags only; a merge to `main` builds nothing.
  Servers pull `:latest`, which moves on server tags rather than on every
  merge, so deploys land released versions. `workflow_dispatch` on
  `publish_docker.yml` publishes an untagged `main` when you need it.
- Ports (dev): API 8111, Vite 5173, Postgres 8110, CloudBeaver 8978.

## Gotchas

- Python 3.14 required.
- Keyboardless clients (the TV app) sign in by device code: `/api/auth/device/*`
  + the web `/activate` page (`docs/architecture/auth.md` §4.2a); a poll that
  succeeds returns exactly what `/api/auth/login` does.
- Auth is Bearer-header only; no `access_token=` query fallback. SSE endpoints
  (`/api/library/events`, `/api/history/events`) auth via
  the refresh cookie. History writes refresh the matview through
  `app/history_events.refresh_history`, which also notifies `/api/history/events`.
- Scrobbling is ListenBrainz (Last.fm's API went Pro-only 2026-12-01 and was
  removed; `lastfm_scrobble*` stay as a read-only archive, joined to users on
  `lastfm_username` — never clear it). Per-user token, no
  app key. Two clocks per user: `listenbrainz_since` = where the submission
  queue starts (moves on connect/pause), `listenbrainz_cutover` = history
  split, Last.fm rows before / ListenBrainz rows from (set once, survives
  disconnect). The queue is derived from `playback_history` +
  `listenbrainz_submission`, so any play path just calls `kick_submissions()`.
  The sync skips listens with `submission_client == "Jamarr"` and matches only
  on scrobbler-submitted MBIDs: ListenBrainz's `mbid_mapping` release is
  canonical, not the edition played (#366). History view: an external row
  within ±60 s of the same user's local play of the track is that play.
  Popularity (top tracks) needs a token since 2026-11-19: `LISTENBRAINZ_TOKEN`
  or a connected user's. Similar artists come from the unversioned Labs API
  with an lb-radio fallback. Tests use fakes (`set_client`), never the real API.
- `DB_PASS` has no compose default — must be set in `.env`. Production startup
  fails fast if `JWT_SECRET_KEY` is unset or a placeholder.
- DB connections: `Depends(get_db)` in FastAPI handlers, `async with db_conn()`
  everywhere else. **Never** `async for db in get_db():` — a `break` or an
  exception strands the generator and leaks the connection out of the pool for
  good. Two other rules keep the pool (20 conns) alive: never acquire a second
  connection while holding one (declare `Depends(get_db)` on the handler and
  FastAPI shares the auth dependency's), and never let a yield-dependency reach
  a long-lived response — dependency teardown waits for the response to finish,
  so on SSE it waits forever. A handler that awaits work taking its own
  connections (UPnP discovery) goes on a router authed with
  `get_current_user_jwt_released` (see `player.discovery_router`). Health check: `/api/health` (unauthenticated,
  touches the DB); `/` is the static SPA and answers 200 even when the API is
  wedged, so it is useless for uptime monitoring.
- UPnP needs host networking — discovery won't work in bridged containers.
- UPnP renderers fetch streams/art via a header-recasing proxy on port 8112
  (`app/services/renderer/stream_proxy.py`), not uvicorn directly — uvicorn
  lowercases response headers and some renderers parse them case-sensitively.
  It also answers DLNA `getcontentFeatures.dlna.org` (byte-range seekable); DIDL
  carries the same `DLNA.ORG_OP=01`. Sony TVs refuse Seek without it. HEAD
  (and 1xx/204/304) ends after the headers, never waits for upstream EOF; a
  renderer dropping mid-GET releases the upstream at once.
- UPnP discovery (`app/services/upnp/discovery.py`) separates liveness (SSDP
  alive/byebye + HTTP probe) from hydration (description/DMR/DB save, only on new
  LOCATION / BOOTID / CONFIGID / refresh). Gone devices are hidden and get
  `available = FALSE` but keep their metadata. Debug via
  `GET /api/player/upnp/diagnostics`. Bind address: `renderer.upnp_source_ip` /
  `UPNP_SOURCE_IP`. Tests use the in-memory fakes in `tests/helpers/upnp_fakes.py`,
  never real SSDP.
- UPnP next-track staging (`SetNextAVTransportURI`): state/policy in
  `app/services/upnp/staging.py`, driven by the monitor; transitions are matched on
  `TrackURI`, STOPPED-based advance is the fallback. Per-renderer override:
  `renderer.upnp_gapless` in `config.yaml`. Tests: `tests/unit/test_upnp_gapless.py`.
- UPnP format negotiation: full Sink protocolInfo in `renderer.sink_protocol_info`;
  MIME alias families + load-stage retries + fault→reason mapping in
  `app/services/upnp/protocol_info.py` / `transport_errors.py`. A relabelled stream
  URL carries `&mime=`, which `/api/stream` honours only within the alias family
  (DIDL and `Content-Type` must agree). Tests: `tests/unit/test_upnp_protocol_negotiation.py`.
  Renderers in `renderer.upnp_hide_track_number` (Naim fw 3.13 shows FLAC
  TRACKNUMBER as the title) get `&hide_tracknumber=1`; `/api/stream` renames the
  key in place, one byte (`app/media/flac_tags.py`, `PatchedFileResponse` hooks
  Starlette's private `_open_file` — re-check on Starlette upgrades).
  Tests: `tests/unit/test_flac_track_number.py`.
- UPnP events (`app/services/upnp/events.py`): the monitor acquires/releases
  AVTransport + RenderingControl GENA subscriptions; NOTIFY callback server on
  the UPnP source address, port `renderer.upnp_event_port` / `UPNP_EVENT_PORT`
  (8113). Healthy events = watchdog polling only (`_DeviceReader` in
  monitor.py); unhealthy = 1 s polling. `supports_events` is set only by a
  working subscription. Tests: `tests/unit/test_upnp_events.py` (FakeGena,
  FakeNotifyServer). Android mirrors it: jUPnP `SubscriptionCallback`s in
  `UpnpDeviceController`, health/LastChange parsing in `UpnpEventTracker`.
- Audio output planning (`app/services/playback_plan.py`): picks original/remux/
  decode/lossy per track from real audio properties + device constraints
  (Cast defaults, UPnP protocolInfo), overridable per device via
  `renderer.audio_constraints` (any `kind:` prefix / bare id); UPnP never goes
  lossy unless `allow_lossy: true`. The plan's MIME, L16 rate/channels included,
  drives DIDL/Cast LOAD and staged items; `/api/player/state` exposes `output_plan`.
- Renderer capabilities (`contracts.py`) must describe operations that work now:
  optional Protocols (`SupportsNextTrackStaging`, `SupportsPairing`, …) and
  `queue_ownership`/`output` fields — ADR-0006; the web hides controls a renderer
  lacks (`can_pause`/`can_seek`/`can_mute`). Mute: `POST /api/player/mute`
  (UPnP RenderingControl SetMute, Cast). No AirPlay or OpenHome backend:
  both were evaluated and not built (ADR-0007, ADR-0011).
  Control handlers (pause/resume/seek/volume) write status columns only
  (`update_renderer_status_db`), never a read-modify-write of the queue row.
- Server queue: items carry a server-assigned `entry_id` (occurrence, not
  track id; `app/services/player/queue_model.py`) and the row a
  `queue_revision` that moves on content changes only. Queue mutations take
  an optional `expected_revision` and answer 409 `queue_conflict` with the
  live state; `update_renderer_state_db(..., expected_revision)` is the one
  conditional write. Never write the queue column from a status/progress
  path; flag history with `mark_entry_logged`; a logged entry back under the
  play threshold is a replay and is reopened (`clear_logged_if_replayed`).
  Docs: renderers.md "Queue identity and revisions", ADR-0012.
- Android local playback: terminal errors go through `PlaybackErrorPolicy`
  (bounded retry/skip/give-up, diagnostics in `PlaybackTelemetry`, tokens
  redacted); per-network streaming caps in `StreamingQualityPolicy` (new queue
  starts at the cap, lower cap applies now, higher from the next queue);
  `PlayerAudioConfig` owns focus/noisy/wake settings. Downloads: failure
  reasons persisted in Room (`failureReason`, schema v2) and a storage hold
  (`StorageReservePolicy`: keep max(500 MB, 5 %) free; pauses via
  `DownloadService`, never deletes). Direct UPnP queue context is snapshotted
  (`RendererResumeSnapshot`) and offered back after a restart, always via an
  explicit dialog; nothing touches the renderer before the user decides.
- Android Auto: browse artwork is `content://` through
  `ArtworkContentProvider` (hash-only URIs, per-controller prefix grant, not
  verified on a head unit); search, session buttons (`MediaButtonPolicy`) and
  content-style hints live in the provider/service; library changes made on
  the phone go through `LibraryChanges` → `LibraryChangeRouter` (invalidate
  before notify, affected folders only). Home-backed folders page by prefix
  ladder (`PREFIX_BATCHES`), measured by `BrowseLatencyBenchmarkTest` (fake
  server). `SignedInLibraryWalkTest` walks the whole tree over a real
  `MediaBrowser` against whatever server the installed debug app is signed in
  to (skips when signed out, and the shared suite signs the app out, so run it
  alone with the `class=` filter; results in `adb logcat -s LibraryWalk`). Nothing
  has been run inside Android Auto/DHU yet.
- Google TV app (`android/tv`, docs/clients/tv.md): same version stream as the phone
  (`android-vX.Y.Z` → versionName/Code); `android_release.yml` attaches
  `jamarr-tv.apk`, and the app's updater (`updates/ReleasePicker`) looks for exactly
  that asset name and its GitHub SHA-256 digest — rename it and installs stop
  updating. A copy an app store installed is left to that store: the rule is
  `InstallerInfo.updatesThisApp` (`updates/Updates.kt`; general, no list of stores),
  asked at every check and install. Try it with `adb install -i <package>` and a
  build that has an `UPDATE_REPO` (debug builds have none). Media session: other apps get
  read + transport commands (`player/RemoteControl.kt`; Media3's default leaves apps it can't
  see read-only and drops their commands silently) and that is all it advertises; it exists only while something is queued
  (`TvPlayer` connects on demand, the service releases an empty one); media keys go to
  `TvPlayer` from `MainActivity`. `jamarr://artists|playlists|history|search` links (Orbit shortcuts,
  `nav/Shortcuts.kt`, the same uris as scripts' `android/external/jamarr.json`) open screens via
  `MainActivity` (cold and `onNewIntent`); search starts typing. Plays reach History through
  the same queue/index/progress reports as the phone (client id `tv-…`). The TV is a design-canvas build: tokens in
  `ui/theme/Theme.kt` are canvas px ÷ 2. The launcher tile is a flat 16:9 PNG
  (`drawable-xhdpi/banner.png`): a layer-list with dp insets gets squashed. Compose for TV exposes no text to
  `uiautomator dump`: check emulator state with screencaps (`skypipe_gtv` AVD).
- Cast items carry Jamarr identity in media `customData` (`jamarrTrackId`,
  `jamarrSource` server|android, `jamarrContentPath`); server re-adopts its own
  media after restart, Android rebuilds its queue from the receiver
  (`android/.../cast/CastQueueReconciler.kt`, pure + JVM-tested). Server receiver
  queue/preload is opt-in (`renderer.cast_queue`); per-track LOAD is the default;
  a queue edit that leaves no next track QUEUE_REMOVEs the staged item.
- `HOST_IP` auto-derived in `dev.sh` via route lookup; deployments set it in `.env`.
- Servers never build: `docker-compose.yml` is image-only (`build: .` lives in
  `docker-compose.dev.yml`; `dev.sh` passes both files to `build`). Releases
  attach compose/.env.example/config.yaml/deploy.sh. The user's own prod runs
  its own four-line pull-and-recreate script, not `deploy.sh`.
- Image pins: the Postgres tag lives in `docker-compose.yml`,
  `docker-compose.test.yml` and `scripts/match_eval/match_eval.py` — move them
  together. `Dockerfile` copies a pinned `uv` from `ghcr.io/astral-sh/uv:<ver>`
  into `/bin` (so `uv run` works in the container) and its CMD runs `uvicorn`
  straight from the venv.
- Artwork resizes (`app/media/art.py`): one shared task per (sha1, bucket) per
  process, own thread pool (`artwork.resize_workers` / `ART_RESIZE_WORKERS`,
  default 2), staging file + `os.replace` so the cache never holds a partial
  JPEG; JPEG `draft` + resize-before-flatten keeps memory output-sized. Tests:
  `tests/unit/test_art_resize.py`. Android `OfflineArtworkStore.ensure` mirrors
  it (per-hash mutex, unique temp + rename).
- Frontend dev caches (`web/.svelte-kit`, `web/.vite`) are cleared on `dev.sh` start.
- `test-web.sh`/`lint.sh` run in containers as root and leave root-owned artifacts in
  the bind mount (`web/.svelte-kit`, `web/build`, `__pycache__/`). `dev.sh` then dies
  on "Permission denied" clearing those caches. Fix without sudo:
  `docker run --rm -v "$PWD":/repo alpine:3 chown -R 1000:1000 /repo/<paths>`.
  The dev web container also runs `npm install`, which can add optional-peer entries
  to `web/package-lock.json` — revert that noise before committing.
- New top-level route under `web/src/routes/` must also be added to
  `_SPA_ROUTE_PREFIXES` in `app/main.py`, or the backend 404s it.
- SvelteKit 3: config lives in the `sveltekit({...})` call in `web/vite.config.ts`
  (no `svelte.config.js`). `$app/stores` is gone — import `page` from
  `$app/state` (an object, not a store: `page.url`, not `$page.url`).
  `strict: false` in `web/tsconfig.json` is deliberate (TS 6 defaults it on).
- Web components are runes-only: `dynamicCompileOptions` in `web/vite.config.ts`
  forces `runes: true` under `src/` (build fails on `$:`/`export let`), and
  `src/runes-mode.test.ts` fails on any runes-mode compiler warning (`on:`,
  `<slot>`, …) since svelte-check skips that hook. Component tests are
  `*.svelte.test.ts` (vitest compiles Svelte; `$app/navigation` is a stub in
  `src/test-stubs/`). Stores in `$lib/stores` stay Svelte stores.
- `android/test.sh` probes for the SDK (`~/Android/Sdk`, then `/opt/android-sdk`) and
  for a JDK (`~/Android/jdk`, then the usual `/usr/lib/jvm` LTS paths) when
  `ANDROID_HOME`/`JAVA_HOME` are unset, so it runs bare; it caps gradle/kotlin heaps
  when <4 GiB memory available. Instrumentation tests run when a device is attached —
  detected via `$ANDROID_HOME/platform-tools/adb`, since the SDK's `adb` is normally
  not on PATH. The check runs once at script start, so an emulator booted in parallel
  is missed. `RUN_ANDROID_INSTRUMENTATION=1` makes them mandatory: with no device
  attached it boots the headless AVD via `android/scripts/emulator.sh` and stops it
  on exit. **Any** attached device counts — including a TV paired over network adb.
  Run `adb devices` first; never run on a non-emulator device without asking. To
  target the emulator alongside one, boot it manually (`emulator.sh` refuses when a
  device is attached) and run `ANDROID_SERIAL=emulator-5554 android/test.sh`.
- Android toolchain (user-local, no root): JDK 21 (Temurin) at `~/Android/jdk`, SDK at
  `~/Android/Sdk`, installed via `cmdline-tools`. AGP 9 / Gradle 9 need JDK 17+.
  compileSdk is `release(37) { minorApiLevel = 2 }` (Compose 1.13 / Coil 3.7 need
  37.1+), i.e. the `platforms;android-37.2` package. **Neither is in the repo or provisioned by any script** —
  on a fresh box both are absent and `test.sh` exits with "No Android SDK found".
  To reinstall: unpack a Temurin JDK 21 tarball to `~/Android/jdk`, unzip the linux
  `commandlinetools` bundle to `~/Android/Sdk/cmdline-tools/latest`, then
  `yes | sdkmanager --licenses` and `sdkmanager "platform-tools"
  "platforms;android-37.2" "build-tools;37.0.0" "emulator"
  "system-images;android-36;google_apis;x86_64"` (~2 GiB). Last known-good set:
  JDK 21.0.12+8, cmdline-tools 22.0, platform-tools 37.0.1, build-tools 37.0.0,
  emulator 37.1.11. CI (`android_build.yml`, `android_release.yml`) uses the same
  JDK 21 + build-tools 37.0.0; `buildToolsVersion` is pinned in `app/build.gradle.kts`. `sdkmanager` and `avdmanager` live in
  `~/Android/Sdk/cmdline-tools/latest/bin` and are not on PATH; `sdkmanager` warns
  that it is deprecated in favour of the `android` CLI, but still works.
- Headless emulator UI check (dev box has no DISPLAY): AVD `jamarr36`
  (API 36 `google_apis;x86_64`, pixel_6). `android/scripts/emulator.sh
  start|stop|status` does all of the following, creating the AVD if it is missing;
  the manual equivalent is `avdmanager create avd -n jamarr36 -k
  "system-images;android-36;google_apis;x86_64" -d pixel_6` (it prints a harmless
  `Could not load devices from .../devices.xml` error but still applies the
  profile), then fixing the generated `~/.android/avd/jamarr36.avd/config.ini`, which
  ships `avd.id`/`avd.name` as the literal `<build>` and GPU off — set those to
  `jamarr36`, `hw.gpu.enabled=yes`, `hw.gpu.mode=swiftshader_indirect`, and
  `hw.keyboard=yes` (needed for `adb shell input text`). Boot with
  `~/Android/Sdk/emulator/emulator -avd jamarr36 -no-window -no-audio
  -gpu swiftshader_indirect`; ~40s to `sys.boot_completed=1`, because the dev box
  grants `/dev/kvm` through a POSIX ACL rather than `kvm` group membership, so
  acceleration works without sudo — check with `getfacl /dev/kvm`, not `id`. Install:
  `./gradlew :app:installDebug` (`adb uninstall com.jamarr.android` first on
  signature mismatch). Drive via `adb shell input tap/text` +
  `adb exec-out uiautomator dump /dev/tty`; screenshot `adb exec-out screencap -p`.
  Emulator reaches the prod LAN server at `http://192.168.1.107:8111` (not the app's
  `10.0.2.2` default), or a locally-run `dev.sh` at `http://192.168.0.22:8111` — the
  dev box is `192.168.0.22/23`, so both live on one subnet. Prod over the internet is
  `https://jamarr.darious.co.uk`. Only **debug** builds can use those http URLs:
  `res/xml/network_security_config.xml` permits cleartext under `debug-overrides`
  only, and `src/release/AndroidManifest.xml` pins `usesCleartextTraffic=false`.
  Test login lives in `~/prod_login.txt` on the dev box, as `user:` / `pass:`
  lines (pointer only — not in-repo). Force 3-button nav
  to test system-bar insets:
  `adb shell cmd overlay enable com.android.internal.systemui.navbar.threebutton`.

## Deeper docs (read only when relevant)

Docs are an MkDocs site (`mkdocs.yml` defines nav; deployed to GitHub Pages on
merge to main). Source under `docs/`:

- `docs/architecture/` — `overview.md`, `auth.md`, `renderers.md`,
  `scanner-pipeline.md`, `artwork.md`, `decisions/` (ADRs)
- `docs/reference/` — `env-vars.md`; **`api.md` and `schema/`
  are GENERATED** (FastAPI OpenAPI + tbls) — do not hand-edit. To change API
  docs, edit route metadata in `app/`; for schema, edit `app/db.py`/`migrations/`.
- `docs/getting-started/`, `docs/clients/`, `docs/guides/`, `docs/roadmap.md`

Generators: `scripts/docs/gen_openapi.py`, `scripts/docs/gen_schema.sh`. CI:
`.github/workflows/docs.yml`. `CONTRIBUTING.md` = dev setup.
