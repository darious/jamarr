package com.jamarr.tv.presentation

import com.jamarr.android.data.AlbumDetail
import org.junit.Assert.assertEquals
import org.junit.Test

class ReleaseGroupingTest {
    private fun album(title: String, type: String? = "main", releaseType: String? = "album", year: String? = "2000") =
        AlbumDetail(album = title, albumMbid = title, type = type, releaseType = releaseType, year = year)

    @Test
    fun groupsLikeTheWebArtistPage() {
        val groups = ArtistViewModel.groupReleases(
            listOf(
                album("Old", year = "1999"), album("New", year = "2024"),
                album("Ep", releaseType = "EP"), album("Single", releaseType = "single"),
                album("Live", releaseType = "Live"), album("Comp", releaseType = "compilation"),
                album("Remix", releaseType = "remix"), // unknown types count as albums
                album("Guest", type = "appears_on", releaseType = "album"), // appears-on wins over type
            ),
        )
        assertEquals(
            listOf(ReleaseTab.Albums, ReleaseTab.EPs, ReleaseTab.Singles, ReleaseTab.Compilations, ReleaseTab.Live, ReleaseTab.AppearsOn),
            groups.keys.toList(),
        )
        // Newest first within a tab.
        assertEquals(listOf("New", "Remix", "Old"), groups.getValue(ReleaseTab.Albums).map { it.title })
        assertEquals(listOf("Guest"), groups.getValue(ReleaseTab.AppearsOn).map { it.title })
    }

    @Test
    fun homeCardsOpenTheReleaseNotTheReleaseGroup() {
        val home = com.jamarr.android.data.HomeAlbum(
            album = "No Bad Memories", artistName = "The Avalanches", mbReleaseId = "release", albumMbid = "group", mbid = "release",
        )
        assertEquals("release", home.toCard().albumMbid)
    }
}
