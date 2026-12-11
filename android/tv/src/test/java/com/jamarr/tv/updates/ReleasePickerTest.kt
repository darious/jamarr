package com.jamarr.tv.updates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReleasePickerTest {
    private val sha = "a".repeat(64)

    private fun release(tag: String, vararg assets: GitHubAsset, draft: Boolean = false, pre: Boolean = false) =
        GitHubRelease(tag, draft = draft, prerelease = pre, assets = assets.toList(), body = "* fix: one\n* feat: two\n\n**Full Changelog**: x")

    private fun apk(digest: String? = "sha256:$sha") = GitHubAsset(ReleasePicker.APK, "https://example.test/jamarr-tv.apk", 123, digest)
    private fun dm() = GitHubAsset(ReleasePicker.DM, "https://example.test/jamarr-tv.dm", 9, "sha256:${"b".repeat(64)}")

    @Test
    fun versionCodeFollowsTheReleaseWorkflowFormula() {
        assertEquals(11302, ReleasePicker.versionCode("android-v1.13.2"))
        assertEquals(20000, ReleasePicker.versionCode("android-v2.0.0"))
        assertNull(ReleasePicker.versionCode("v2.1.0"))
        assertNull(ReleasePicker.versionCode("android-v2.1"))
        assertNull(ReleasePicker.versionCode("android-v2.x.0"))
    }

    @Test
    fun picksTheNewestAndroidReleaseThatCarriesATvApk() {
        val releases = listOf(
            release("v2.1.0", apk()), // a server release: not ours
            release("android-v1.15.0", GitHubAsset("jamarr.apk", "u", 1, "sha256:$sha")), // phone only
            release("android-v1.14.0", apk(), dm()),
            release("android-v1.13.0", apk()),
        )
        val update = ReleasePicker.pick(releases, currentCode = 11300)!!
        assertEquals("1.14.0", update.versionName)
        assertEquals(11400, update.versionCode)
        assertEquals(sha, update.apkSha256)
        assertEquals("https://example.test/jamarr-tv.dm", update.dmUrl)
        assertEquals(listOf("fix: one", "feat: two"), update.notes)
    }

    @Test
    fun nothingWhenTheNewestIsNotNewer() {
        assertNull(ReleasePicker.pick(listOf(release("android-v1.14.0", apk())), currentCode = 11400))
    }

    @Test
    fun skipsDraftsPrereleasesAndApksWithoutAChecksum() {
        val releases = listOf(
            release("android-v1.16.0", apk(), draft = true),
            release("android-v1.15.0", apk(), pre = true),
            release("android-v1.14.1", apk(digest = null)),
            release("android-v1.14.0", apk()),
        )
        assertEquals("1.14.0", ReleasePicker.pick(releases, currentCode = 1)!!.versionName)
    }
}
