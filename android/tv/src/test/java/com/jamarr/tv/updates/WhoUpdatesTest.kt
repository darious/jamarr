package com.jamarr.tv.updates

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Which installers Jamarr leaves its updates to, and what the updater then does. */
class WhoUpdatesTest {
    @get:Rule val tmp = TemporaryFolder()
    private val server = MockWebServer()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var installer: InstallerInfo? = null
    private val own = "com.jamarr.tv"

    private val store = InstallerInfo(
        "org.example.store", "Example Store", enabled = true, canBeOpened = true, canUpdateApps = true, openedAsFile = false,
    )

    private val apkInstaller = object : ApkInstaller {
        var installs = 0
        override fun canInstall() = true
        override suspend fun install(apk: File, dm: File?) { installs++ }
        override val results = MutableSharedFlow<InstallResult>()
    }

    @Before
    fun start() {
        server.start()
        val sha = "a".repeat(64)
        val releases = """[{"tag_name":"android-v1.14.0","assets":[{"name":"jamarr-tv.apk","digest":"sha256:$sha",
            "browser_download_url":"${server.url("/jamarr-tv.apk")}"}]}]"""
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse.Builder().body(releases).build()
        }
    }

    @After
    fun stop() {
        scope.cancel()
        server.close()
    }

    private fun updater(repo: String = "someone/jamarr") = GitHubUpdater(
        currentName = "1.13.0", currentCode = 11300, repo = repo, client = OkHttpClient(), cacheDir = tmp.root,
        installer = apkInstaller, installSource = { installer }, ownPackage = own, scope = scope, deviceSdk = 36,
        apiBase = server.url("/").toString().removeSuffix("/"), clock = { 1_000_000L },
    )

    @Test
    fun onlyAnAppThatKeepsOthersUpToDateCounts() {
        assertTrue(store.updatesThisApp(own))
        assertFalse("Jamarr itself", store.copy(packageName = own).updatesThisApp(own))
        assertFalse("switched off", store.copy(enabled = false).updatesThisApp(own))
        assertFalse("a file manager or browser", store.copy(canUpdateApps = false).updatesThisApp(own))
        assertFalse("the package installer, the shell", store.copy(canBeOpened = false).updatesThisApp(own))
        assertFalse("an APK file opened in a system file manager", store.copy(openedAsFile = true).updatesThisApp(own))
    }

    @Test
    fun aStoresCopyIsLeftToTheStore() = runBlocking {
        installer = store
        val u = updater()
        u.check()
        u.check(force = true)
        u.install()
        assertEquals(UpdateState.LeftToStore("Example Store"), u.state.value)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun aStoreWithoutANameStillCounts() = runBlocking {
        installer = store.copy(label = null)
        val u = updater()
        u.check()
        assertEquals(UpdateState.LeftToStore(null), u.state.value)
    }

    @Test
    fun withoutAnInstallerJamarrUpdatesItself() = runBlocking {
        val u = updater()
        u.check()
        assertTrue(u.state.value is UpdateState.Available)
    }

    @Test
    fun itIsDecidedAtEachCheck() = runBlocking {
        val u = updater()
        u.check()
        assertTrue(u.state.value is UpdateState.Available)
        // A store takes over: what was found here is dropped, however recent the check.
        installer = store
        u.check()
        assertEquals(UpdateState.LeftToStore("Example Store"), u.state.value)
        // The store is removed: Jamarr looks again at once, though its last check was a moment ago.
        installer = null
        u.check()
        assertTrue(u.state.value is UpdateState.Available)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun anUpdateFoundBeforeTheStoreTookOverIsNotDownloaded() = runBlocking {
        val u = updater()
        u.check()
        installer = store
        u.install()
        assertEquals(UpdateState.LeftToStore("Example Store"), u.state.value)
        assertEquals(1, server.requestCount)
        assertEquals(0, apkInstaller.installs)
    }

    @Test
    fun developmentBuildsStaySilent() = runBlocking {
        installer = store
        val u = updater(repo = "")
        u.check(force = true)
        assertEquals(UpdateState.Idle, u.state.value)
    }
}
