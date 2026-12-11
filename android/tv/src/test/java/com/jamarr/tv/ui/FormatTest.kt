package com.jamarr.tv.ui

import com.jamarr.tv.ui.components.formatDuration
import com.jamarr.tv.ui.components.formatLength
import com.jamarr.tv.ui.screens.compactCount
import org.junit.Assert.assertEquals
import org.junit.Test

class FormatTest {
    @Test
    fun durations() {
        assertEquals("4:12", formatDuration(252.4))
        assertEquals("1:02:03", formatDuration(3723.0))
        assertEquals("", formatDuration(null))
        assertEquals("52 min", formatLength(3139.6))
        assertEquals("2 h 51 min", formatLength(10260.0))
    }

    @Test
    fun listenCountsFitTheColumn() {
        assertEquals("22.4M", compactCount(22_422_930))
        assertEquals("14k", compactCount(13_986))
        assertEquals("1.5k", compactCount(1_453))
        assertEquals("999", compactCount(999))
    }
}
