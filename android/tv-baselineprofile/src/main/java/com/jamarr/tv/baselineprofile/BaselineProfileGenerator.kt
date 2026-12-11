package com.jamarr.tv.baselineprofile

import android.view.KeyEvent
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The TV app's Baseline Profile: start → Home rows (also the startup profile), then the D-pad journeys that must
 * be smooth: along and down Home's rows, the Artists grid, an artist's page, an album's tracks (and playing one, so
 * Now Playing and the player are in it), History. Runs against "Jamarr Dev" signed in to a server (real rows). The
 * screens expose their test tags as resource ids (TvApp), so the waits look for "home", "artists-grid", …
 *
 * `tv/baseline-profile.sh`. Never on a real TV: it plays music.
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {
    @get:Rule
    val rule = BaselineProfileRule()

    private val pkg: String = InstrumentationRegistry.getArguments().getString("targetAppId")
        ?.takeIf { it.isNotBlank() } ?: error("targetAppId instrumentation argument missing")

    @Test
    fun startup() = rule.collect(pkg, includeInStartupProfile = true, maxIterations = 6, stableIterations = 2) {
        pressHome()
        startActivityAndWait()
        waitForTag("home")
        waitForTag("card-row")
        device.waitForIdle()
    }

    @Test
    fun journeys() = rule.collect(pkg, maxIterations = 4, stableIterations = 2) {
        pressHome()
        startActivityAndWait()
        waitForTag("home")
        waitForTag("card-row")
        device.waitForIdle()

        // Home: along the first row, down the rows, back up, then to the strip.
        keys(KeyEvent.KEYCODE_DPAD_RIGHT, 12, 250)
        keys(KeyEvent.KEYCODE_DPAD_DOWN, 4, 400)
        keys(KeyEvent.KEYCODE_DPAD_RIGHT, 6, 250)
        keys(KeyEvent.KEYCODE_DPAD_UP, 4, 400)
        keys(KeyEvent.KEYCODE_DPAD_LEFT, 20, 120)

        // Artists: down the grid, open one, down its page, back.
        keys(KeyEvent.KEYCODE_DPAD_DOWN, 1, 300)
        keys(KeyEvent.KEYCODE_DPAD_CENTER, 1, 300)
        waitForTag("artists-grid")
        Thread.sleep(1500)
        keys(KeyEvent.KEYCODE_DPAD_DOWN, 6, 350)
        keys(KeyEvent.KEYCODE_DPAD_CENTER, 1, 300)
        waitForTag("artist")
        Thread.sleep(1500)
        keys(KeyEvent.KEYCODE_DPAD_DOWN, 8, 350)
        keys(KeyEvent.KEYCODE_BACK, 1, 800)
        keys(KeyEvent.KEYCODE_DPAD_LEFT, 8, 120)

        // Home → the first album: down its tracks, play one (Now Playing), back, back.
        keys(KeyEvent.KEYCODE_DPAD_UP, 1, 300)
        keys(KeyEvent.KEYCODE_DPAD_CENTER, 1, 300)
        waitForTag("home")
        Thread.sleep(1200)
        keys(KeyEvent.KEYCODE_DPAD_RIGHT, 1, 300)
        keys(KeyEvent.KEYCODE_DPAD_CENTER, 1, 300)
        waitForTag("album-tracks")
        Thread.sleep(1500)
        keys(KeyEvent.KEYCODE_DPAD_RIGHT, 5, 200)
        keys(KeyEvent.KEYCODE_DPAD_DOWN, 12, 300)
        keys(KeyEvent.KEYCODE_DPAD_CENTER, 1, 300)
        waitForTag("now-playing")
        Thread.sleep(3000)
        keys(KeyEvent.KEYCODE_DPAD_RIGHT, 3, 300)
        keys(KeyEvent.KEYCODE_DPAD_CENTER, 1, 600) // Stop
        keys(KeyEvent.KEYCODE_BACK, 1, 800)

        // History: the strip → History, down the plays.
        keys(KeyEvent.KEYCODE_DPAD_LEFT, 12, 120)
        keys(KeyEvent.KEYCODE_DPAD_DOWN, 4, 300)
        keys(KeyEvent.KEYCODE_DPAD_CENTER, 1, 300)
        waitForTag("history")
        Thread.sleep(2000)
        keys(KeyEvent.KEYCODE_DPAD_DOWN, 12, 350)
    }

    private fun MacrobenchmarkScope.waitForTag(tag: String) {
        check(device.wait(Until.hasObject(By.res(tag)), 20_000)) { "\"$tag\" never showed" }
    }

    private fun MacrobenchmarkScope.keys(code: Int, times: Int, gapMs: Long) {
        repeat(times) {
            device.pressKeyCode(code)
            Thread.sleep(gapMs)
        }
    }
}
