# Scanning a Library

Jamarr ingests music in two phases: a fast tag scan, then external metadata
enrichment. Rationale: [ADR-0005](../architecture/decisions/0005-scanner-two-phase.md).

Scans run inside the server and are started from the web UI (an admin account
is required): **Settings → Library**. Progress and log lines stream into the
same page.

## First scan

On **Settings → Library**, tick **Scan All (Full Refresh)** and press
**Start**. That runs both phases in order:

1. **Filesystem** walks `MUSIC_PATH`, reads tags, and creates
   tracks/artists/albums with MusicBrainz IDs. Fast — your library is
   browsable as soon as this finishes.
2. **Metadata** fills bios, artwork, sort names, and external links from
   MusicBrainz/Spotify/etc. Only blank fields are filled; tag-based names are
   never overwritten. Multi-artist names that were blank after the filesystem
   pass get resolved here.

## Common tasks

All on **Settings → Library**:

| To… | Do |
|:---|:---|
| Scan one folder, re-reading every tag | Set **Library Path**, tick **Force rescan**, tick **Scan & add/update files**, **Start** |
| Re-enrich one artist | Fill **Artist filter** or **MusicBrainz ID**, tick the metadata options you want, **Start** |
| Refresh only some metadata | Tick just the sources you need (bios, artwork, links via artist metadata, top tracks, singles, similar artists, album metadata) |
| Skip data you already have | Tick **Missing only** |
| Remove orphans (files gone from disk, empty artists/albums, unused artwork) | **Prune Library** |

## Scheduling

**Settings → Scheduler** runs jobs on a cron schedule — full library scan,
artist refresh, missing albums, charts, audio analysis, ListenBrainz sync.
Any scheduled task can also be run on demand from there.

## Audio analysis (loudness, ReplayGain, BPM)

Tag scans never open the audio itself. A second, separate pass decodes each file
with ffmpeg and stores the results in `track_audio_analysis` — this is what
feeds playback loudness normalization, so **until a track has been analysed it
plays back un-normalized**.

The pass is **not** automatic — nothing triggers it after a library scan. Add a
schedule under **Settings → Scheduler** using the **Audio Analysis (All
Phases)** job, which runs phases 1–4 over whatever still needs them. A nightly
run after your scan job works well; run it once by hand after the first scan.

| Phase | Produces |
|:---|:---|
| `1` | Loudness (LUFS), loudness range, sample peak, true peak, leading/trailing silence |
| `2` | Track ReplayGain via ffmpeg, plus album ReplayGain once every track on an album has current track ReplayGain |
| `3` | BPM estimate from decoded PCM |
| `4` | Derived playback/quality hints and a local energy score |

The first full-library run is long — it decodes every file. Results are cached
per track against `track_quick_hash` and the analysis version, so re-runs skip
anything already current and only pick up new or changed files. That makes the
job safe to repeat and safe to stop.

Tuning lives in `config.yaml`:

```yaml
audio_analysis:
  batch_size: 25 # DB rows selected per batch
  concurrency: 2 # ffmpeg analyses run at once
  timeout_seconds: 600 # per-track ffmpeg timeout
```

`concurrency` is the one to raise on a machine with spare cores — analysis is
ffmpeg-bound. Progress is logged (throttled to once a minute per phase) to the
app log, and each phase logs its final counts.

## API

The UI drives `POST /api/library/scan` (`type`: `filesystem`, `metadata`,
`full`, `prune`, `missing_albums`) and streams progress over SSE
(`GET /api/library/events`); `POST /api/library/cancel` stops a running scan.
Scheduled tasks run on demand via `POST /api/scheduler/tasks/{task_id}/run`.
See the [API reference](../reference/api.md).
