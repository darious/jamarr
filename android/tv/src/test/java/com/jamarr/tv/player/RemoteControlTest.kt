package com.jamarr.tv.player

import android.view.KeyEvent
import androidx.media3.common.Player
import com.jamarr.tv.player.RemoteControl.Caller
import com.jamarr.tv.player.RemoteControl.KeyAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteControlTest {
    @Test
    fun `other apps can play, pause, seek and skip`() {
        val commands = RemoteControl.playerCommandsFor(Caller.OTHER_APP)!!
        for (command in listOf(
            Player.COMMAND_PLAY_PAUSE,
            Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
            Player.COMMAND_SEEK_FORWARD,
            Player.COMMAND_SEEK_BACK,
            Player.COMMAND_SEEK_TO_NEXT,
            Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
            Player.COMMAND_SEEK_TO_PREVIOUS,
            Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
        )) assertTrue("command $command", command in commands)
        // and see what plays
        assertTrue(Player.COMMAND_GET_METADATA in commands)
        assertTrue(Player.COMMAND_GET_CURRENT_MEDIA_ITEM in commands)
    }

    @Test
    fun `other apps cannot change the queue or stop`() {
        val commands = RemoteControl.playerCommandsFor(Caller.OTHER_APP)!!
        for (command in listOf(
            Player.COMMAND_SET_MEDIA_ITEM,
            Player.COMMAND_CHANGE_MEDIA_ITEMS,
            Player.COMMAND_STOP,
            Player.COMMAND_PREPARE,
            Player.COMMAND_SET_SHUFFLE_MODE,
            Player.COMMAND_SET_REPEAT_MODE,
            Player.COMMAND_SET_VOLUME,
            Player.COMMAND_RELEASE,
        )) assertFalse("command $command", command in commands)
    }

    @Test
    fun `the platform session advertises what other apps may do`() {
        assertEquals(RemoteControl.playerCommandsFor(Caller.OTHER_APP), RemoteControl.playerCommandsFor(Caller.NOTIFICATION))
    }

    @Test
    fun `the app and trusted apps keep every command`() {
        assertNull(RemoteControl.playerCommandsFor(Caller.APP))
        assertNull(RemoteControl.playerCommandsFor(Caller.TRUSTED_APP))
    }

    @Test
    fun `every media key the protocol names has an action`() {
        assertEquals(KeyAction.PLAY, RemoteControl.keyAction(KeyEvent.KEYCODE_MEDIA_PLAY))
        assertEquals(KeyAction.PAUSE, RemoteControl.keyAction(KeyEvent.KEYCODE_MEDIA_PAUSE))
        assertEquals(KeyAction.PLAY_PAUSE, RemoteControl.keyAction(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
        assertEquals(KeyAction.NEXT, RemoteControl.keyAction(KeyEvent.KEYCODE_MEDIA_NEXT))
        assertEquals(KeyAction.PREVIOUS, RemoteControl.keyAction(KeyEvent.KEYCODE_MEDIA_PREVIOUS))
        assertEquals(KeyAction.FAST_FORWARD, RemoteControl.keyAction(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD))
        assertEquals(KeyAction.REWIND, RemoteControl.keyAction(KeyEvent.KEYCODE_MEDIA_REWIND))
    }

    @Test
    fun `other keys are left alone`() {
        for (key in listOf(KeyEvent.KEYCODE_MEDIA_STOP, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_HOME, KeyEvent.KEYCODE_DPAD_CENTER)) {
            assertNull("key $key", RemoteControl.keyAction(key))
        }
    }

    @Test
    fun `only fast forward and rewind repeat while held`() {
        assertEquals(setOf(KeyAction.FAST_FORWARD, KeyAction.REWIND), KeyAction.entries.filter(RemoteControl::repeats).toSet())
    }
}
