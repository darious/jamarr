package com.jamarr.tv.player

import android.view.KeyEvent
import androidx.media3.common.Player

/**
 * What other apps may do with the TV's media session, and what the remote's media keys do.
 *
 * Media3 gives a controller from another app all commands only if it is "trusted" (system, media-control
 * permission, or an enabled notification listener it can see); every other app gets read-only commands, so its
 * pause or next is dropped without a word while the platform session still advertises them. On Android 11+ the
 * trust check also needs the caller's package to be visible to Jamarr, which a phone remote's or a launcher's
 * usually isn't. So every controller from another app gets [TRANSPORT] (Orbit protocol §3: play, pause, seek,
 * next, previous), and the platform session advertises exactly that set, never more than works.
 */
object RemoteControl {
    /** Reading what plays: the current item, the queue, metadata, audio attributes, volume, tracks. */
    val READ: Set<Int> = setOf(
        Player.COMMAND_GET_CURRENT_MEDIA_ITEM,
        Player.COMMAND_GET_TIMELINE,
        Player.COMMAND_GET_METADATA,
        Player.COMMAND_GET_AUDIO_ATTRIBUTES,
        Player.COMMAND_GET_VOLUME,
        Player.COMMAND_GET_DEVICE_VOLUME,
        Player.COMMAND_GET_TEXT,
        Player.COMMAND_GET_TRACKS,
    )

    /** Play, pause, seek in the track (also fast forward and rewind), next and previous. No queue changes, no stop. */
    val TRANSPORT: Set<Int> = setOf(
        Player.COMMAND_PLAY_PAUSE,
        Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
        Player.COMMAND_SEEK_BACK,
        Player.COMMAND_SEEK_FORWARD,
        Player.COMMAND_SEEK_TO_NEXT,
        Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
        Player.COMMAND_SEEK_TO_PREVIOUS,
        Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
    )

    /** Who is connecting to the session. */
    enum class Caller {
        /** Jamarr's own UI ([TvPlayer]): everything. */
        APP,

        /**
         * Media3's media notification controller: its commands are what the platform session advertises to other
         * apps (and what media keys sent to the session may do), so it gets what other apps get.
         */
        NOTIFICATION,

        /** A trusted app (system UI, the Assistant): everything it had before, so nothing that worked stops. */
        TRUSTED_APP,

        /** Any other app (Orbit's remote, a launcher). */
        OTHER_APP,
    }

    /** The player commands [caller] gets; null means all of them. */
    fun playerCommandsFor(caller: Caller): Set<Int>? = when (caller) {
        Caller.APP, Caller.TRUSTED_APP -> null
        Caller.NOTIFICATION, Caller.OTHER_APP -> READ + TRANSPORT
    }

    /** What a media key does in the app. */
    enum class KeyAction { PLAY, PAUSE, PLAY_PAUSE, NEXT, PREVIOUS, FAST_FORWARD, REWIND }

    /** Seek step of the Fast forward and Rewind keys, the same as Left/Right on Now Playing's progress bar. */
    const val SEEK_STEP_MS = 10_000L

    /** The action of a media key, or null for any other key (including Stop, which the app leaves alone). */
    fun keyAction(keyCode: Int): KeyAction? = when (keyCode) {
        KeyEvent.KEYCODE_MEDIA_PLAY -> KeyAction.PLAY
        KeyEvent.KEYCODE_MEDIA_PAUSE -> KeyAction.PAUSE
        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK -> KeyAction.PLAY_PAUSE
        KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_SKIP_FORWARD -> KeyAction.NEXT
        KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_SKIP_BACKWARD -> KeyAction.PREVIOUS
        KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> KeyAction.FAST_FORWARD
        KeyEvent.KEYCODE_MEDIA_REWIND -> KeyAction.REWIND
        else -> null
    }

    /** Holding Fast forward or Rewind keeps seeking; the other keys act once per press. */
    fun repeats(action: KeyAction): Boolean = action == KeyAction.FAST_FORWARD || action == KeyAction.REWIND

    /** Metadata extra every house app publishes (Orbit protocol §3): what kind of thing plays. */
    const val EXTRA_KIND = "orbit.kind"
    const val KIND_MUSIC = "music"
}
