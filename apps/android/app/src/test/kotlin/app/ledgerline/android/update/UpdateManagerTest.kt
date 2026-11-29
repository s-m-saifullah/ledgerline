package app.ledgerline.android.update

import app.ledgerline.android.testing.FakePhoneSettings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest

private const val Pin = "e1962ec389f268fbefff81423e12a554a5b358b11bf7cec3a2192d54e1f2651d"
private const val Day = 24L * 60 * 60 * 1000
private const val FourHours = 4L * 60 * 60 * 1000

private fun github(tag: String) = GithubRelease(
    tag, false, false, "Notes of $tag\n---\nhashes",
    listOf("ledgerline-android-${tag.removePrefix("android-v")}.apk", "ledgerline-android-${tag.removePrefix("android-v")}.apk.sha256").map { GithubAsset(it, 11) },
)

@OptIn(ExperimentalCoroutinesApi::class)
class UpdateManagerTest {
    @get:Rule
    val folder = TemporaryFolder()

    private class Source(var list: List<GithubRelease> = emptyList(), var failure: Exception? = null) : UpdateSource {
        var calls = 0

        /** What each request asked with, and what the next answers carry. */
        val sent = mutableListOf<String?>()
        var etag: String? = null
        var notModified = false

        override suspend fun releases(etag: String?): ReleaseAnswer {
            calls++
            sent += etag
            failure?.let { throw it }
            return if (notModified) ReleaseAnswer.NotModified else ReleaseAnswer.Changed(list, this.etag)
        }
    }

    private inner class Files : UpdateFiles {
        val apk: File get() = File(folder.root, "update.apk")
        var failure: Exception? = null
        var content = "pretend apk".toByteArray()
        var hashOverride: String? = null
        var gate: CompletableDeferred<Unit>? = null
        var deletes = 0

        override suspend fun hashText(release: Release): String =
            hashOverride ?: (MessageDigest.getInstance("SHA-256").digest(content).joinToString("") { "%02x".format(it) } + "  f\n")

        override suspend fun apk(release: Release, onProgress: (Long) -> Unit): File {
            failure?.let { throw it }
            gate?.await()
            apk.writeBytes(content)
            onProgress(content.size.toLong())
            return apk
        }

        override fun apkFile() = apk

        override fun deleteApk() {
            deletes++
            apk.delete()
        }
    }

    private class Reader(var info: ApkInfo?) : ApkReader {
        var failure: Exception? = null

        override fun read(file: File): ApkInfo? {
            failure?.let { throw it }
            return info
        }

        override fun ownSignerSha256() = Pin
    }

    private class Installer(var allowed: Boolean = true) : UpdateInstaller {
        var settingsOpened = 0
        val installed = mutableListOf<File>()
        var failure: Exception? = null

        override fun canInstall() = allowed

        override fun openPermissionSettings() { settingsOpened++ }

        override suspend fun install(file: File) {
            failure?.let { throw it }
            installed += file
        }
    }

    private class Store : UpdateStore {
        override var lastCheckMillis = 0L
        override var found: Release? = null
        override var recent: List<Release>? = null
        override var etag: String? = null
        override var dismissedCode = 0

        override fun recordCheck(at: Long, found: Release?, recent: List<Release>, etag: String?) {
            lastCheckMillis = at
            this.found = found
            this.recent = recent
            this.etag = etag
        }
    }

    private var now = 1_000_000_000_000L
    private val source = Source(listOf(github("android-v0.1.3")))
    private val files = Files()
    private val reader = Reader(ApkInfo("app.ledgerline.android", 103, listOf(Pin)))
    private val installer = Installer()
    private val store = Store()
    private val settings = FakePhoneSettings()
    private lateinit var scope: TestScope
    private lateinit var manager: UpdateManager

    private fun build(
        config: UpdateConfig = UpdateConfig("o/r", "https://api.github.com", "https://github.com", Pin, false),
        installedCode: Int = 102,
        testScope: TestScope = TestScope(UnconfinedTestDispatcher()),
    ): UpdateManager {
        scope = testScope
        return UpdateManager(config, source, files, reader, installer, store, settings, { now }, InstalledApp(installedCode, "0.1.2", "app.ledgerline.android")).also {
            it.start(scope)
        }
    }

    @Before
    fun setUp() {
        manager = build()
    }

    @Test
    fun nothingIsRequestedUntilTheOwnerPressesOrTheAppOpens() {
        assertEquals(0, source.calls)
        assertEquals(UpdateState.Idle, manager.state.value)
        // Starting clears any file an earlier run left, once.
        assertEquals(1, files.deletes)
    }

    @Test
    fun theButtonFindsANewerReleaseAndKeepsItForTheNotices() {
        manager.checkNow()
        val state = manager.state.value as UpdateState.Available
        assertEquals("0.1.3", state.release.name)
        assertEquals("Notes of android-v0.1.3", state.release.notes)
        assertEquals(state.release, store.found)
        assertEquals(now, store.lastCheckMillis)
        assertEquals(state.release, manager.found.value)
    }

    @Test
    fun theSameOrAnOlderReleaseIsUpToDateAndClearsAStaleNotice() {
        store.found = recentReleases(listOf(github("android-v0.1.3"))).first()
        manager = build(installedCode = 103)
        assertNull(manager.found.value)
        manager.checkNow()
        assertEquals(UpdateState.UpToDate, manager.state.value)
        assertNull(store.found)
        source.list = emptyList()
        manager.checkNow()
        assertEquals(UpdateState.UpToDate, manager.state.value)
    }

    @Test
    fun aFailedButtonCheckSaysWhyAndKeepsTheDay() {
        source.failure = UpdateIoException(offline = true, "x")
        manager.checkNow()
        assertEquals(UpdateState.Failed(UpdateProblem.Offline, null), manager.state.value)
        assertEquals(0L, store.lastCheckMillis)
        source.failure = UpdateIoException(offline = false, "x")
        manager.checkNow()
        assertEquals(UpdateState.Failed(UpdateProblem.ServerError, null), manager.state.value)
    }

    @Test
    fun aBuildWithoutAPinNeverAsksAnyone() = runTest {
        manager = build(UpdateConfig("o/r", "https://api.github.com", "https://github.com", "", false))
        assertFalse(manager.enabled)
        manager.checkNow()
        manager.checkOnLaunch()
        assertEquals(0, source.calls)
        assertEquals(UpdateState.Idle, manager.state.value)
    }

    @Test
    fun theLaunchCheckRunsEveryFourHoursAtMost() = runTest {
        manager.checkOnLaunch()
        assertEquals(1, source.calls)
        now += FourHours - 1
        manager.checkOnLaunch()
        assertEquals(1, source.calls)
        now += 1
        manager.checkOnLaunch()
        assertEquals(2, source.calls)
    }

    @Test
    fun aCheckWithNothingSavedToShowYetIsDueEvenInsideTheLimit() = runTest {
        // A phone updated from a version that kept no changelog: its last check was a moment ago, but there is nothing to show.
        store.lastCheckMillis = now - 1000
        manager.checkOnLaunch()
        assertEquals(1, source.calls)
        assertEquals(1, store.recent?.size)
    }

    @Test
    fun aSavedAnswerWithNoReleasesStillCountsAsChecked() = runTest {
        // No release at all must not make every opening ask again.
        source.list = emptyList()
        manager.checkOnLaunch()
        manager.checkOnLaunch()
        assertEquals(1, source.calls)
        assertEquals(emptyList<Release>(), store.recent)
    }

    @Test
    fun theSwitchTurnsTheLaunchCheckOffButNotTheButton() = runTest {
        settings.setAutoUpdateCheck(false)
        manager.checkOnLaunch()
        assertEquals(0, source.calls)
        manager.checkNow()
        assertEquals(1, source.calls)
        settings.setAutoUpdateCheck(true)
        now += FourHours
        manager.checkOnLaunch()
        assertEquals(2, source.calls)
    }

    @Test
    fun aClockSetBackNeverLocksTheLaunchCheckOut() = runTest {
        manager.checkOnLaunch()
        store.lastCheckMillis = now + 5 * Day
        manager.checkOnLaunch()
        assertEquals(2, source.calls)
    }

    @Test
    fun aFailedLaunchCheckSaysNothingAndDoesNotUseUpTheDay() = runTest {
        source.failure = UpdateIoException(offline = true, "x")
        manager.checkOnLaunch()
        assertEquals(UpdateState.Idle, manager.state.value)
        assertEquals(0L, store.lastCheckMillis)
        source.failure = null
        manager.checkOnLaunch()
        assertEquals(2, source.calls)
        assertTrue(manager.state.value is UpdateState.Available)
    }

    @Test
    fun aReleaseFoundEarlierIsAvailableAfterARestart() {
        manager.checkNow()
        val again = build()
        assertTrue(again.state.value is UpdateState.Available)
        assertEquals("0.1.3", again.found.value?.name)
    }

    @Test
    fun downloadingChecksTheFileAndLeavesItReadyToInstall() {
        manager.checkNow()
        manager.download()
        assertTrue(manager.state.value is UpdateState.Ready)
        assertTrue(files.apk.exists())
    }

    @Test
    fun aFileThatFailsACheckIsDeletedAndNeverOffered() {
        manager.checkNow()
        files.hashOverride = "0".repeat(64)
        manager.download()
        assertEquals(UpdateProblem.Refused(Refusal.HashMismatch), (manager.state.value as UpdateState.Failed).problem)
        assertFalse(files.apk.exists())
        files.hashOverride = null
        reader.info = ApkInfo("app.ledgerline.android", 103, listOf("1".repeat(64)))
        manager.download()
        assertEquals(UpdateProblem.Refused(Refusal.WrongCertificate), (manager.state.value as UpdateState.Failed).problem)
        assertFalse(files.apk.exists())
        manager.install()
        assertTrue(installer.installed.isEmpty())
    }

    @Test
    fun theDebugBuildHoldsAnUpdateToItsOwnKey() {
        manager = build(UpdateConfig("o/r", "http://localhost:3103", "http://localhost:3103", "own", true))
        manager.checkNow()
        manager.download()
        assertTrue(manager.state.value is UpdateState.Ready)
        manager = build(UpdateConfig("o/r", "http://localhost:3103", "http://localhost:3103", "own", true))
        reader.info = ApkInfo("app.ledgerline.android", 103, listOf("1".repeat(64)))
        manager.checkNow()
        manager.download()
        assertEquals(UpdateProblem.Refused(Refusal.WrongCertificate), (manager.state.value as UpdateState.Failed).problem)
    }

    @Test
    fun aFailedDownloadCanBeTriedAgain() {
        manager.checkNow()
        files.failure = UpdateIoException(offline = true, "x")
        manager.download()
        val failed = manager.state.value as UpdateState.Failed
        assertEquals(UpdateProblem.Offline, failed.problem)
        assertFalse(files.apk.exists())
        files.failure = null
        manager.download()
        assertTrue(manager.state.value is UpdateState.Ready)
    }

    @Test
    fun aDownloadThatFailsInAnyOtherWayIsAFailureNotACrash() {
        manager.checkNow()
        val release = (manager.state.value as UpdateState.Available).release
        listOf(IllegalStateException("closed"), java.io.UncheckedIOException(java.io.IOException("disk")), ArithmeticException("x")).forEach { problem ->
            files.failure = problem
            manager.download()
            assertEquals(UpdateState.Failed(UpdateProblem.ServerError, release), manager.state.value)
            assertFalse(files.apk.exists())
        }
        files.failure = null
        manager.download()
        assertTrue("and the owner can try again", manager.state.value is UpdateState.Ready)
    }

    @Test
    fun aFileTheReaderCannotOpenIsAFailureAndIsDeleted() {
        manager.checkNow()
        reader.failure = IllegalArgumentException("not a zip")
        manager.download()
        assertTrue(manager.state.value is UpdateState.Failed)
        assertFalse(files.apk.exists())
    }

    @Test
    fun anUnexpectedErrorInTheButtonCheckSaysWhy() {
        source.failure = IllegalStateException("odd")
        manager.checkNow()
        assertEquals(UpdateState.Failed(UpdateProblem.ServerError, null), manager.state.value)
        assertEquals(0L, store.lastCheckMillis)
    }

    @Test
    fun anUnexpectedErrorInTheLaunchCheckSaysNothingAndKeepsTheDay() = runTest {
        source.failure = IllegalStateException("odd")
        manager.checkOnLaunch()
        assertEquals(UpdateState.Idle, manager.state.value)
        assertEquals(0L, store.lastCheckMillis)
    }

    @Test
    fun cancellingACheckIsStillACancellation() = runTest {
        source.failure = kotlinx.coroutines.CancellationException("stop")
        val failure = runCatching { manager.checkOnLaunch() }.exceptionOrNull()
        assertTrue(failure is kotlinx.coroutines.CancellationException)
    }

    @Test
    fun cancellingADownloadGoesBackToAvailableAndDeletesTheFile() {
        manager.checkNow()
        files.gate = CompletableDeferred()
        manager.download()
        assertTrue(manager.state.value is UpdateState.Downloading)
        manager.cancelDownload()
        assertTrue(manager.state.value is UpdateState.Available)
        assertFalse(files.apk.exists())
    }

    @Test
    fun nothingHappensOutOfOrder() {
        manager.install()
        manager.download()
        assertEquals(UpdateState.Idle, manager.state.value)
        manager.checkNow()
        manager.install()
        assertTrue(manager.state.value is UpdateState.Available)
        assertTrue(installer.installed.isEmpty())
    }

    @Test
    fun installAsksAndroidToAllowInstallsFirstAndThenHandsOverTheFile() {
        manager.checkNow()
        manager.download()
        installer.allowed = false
        manager.install()
        assertEquals(UpdateState.Ready((manager.found.value!!), needsPermission = true), manager.state.value)
        assertEquals(1, installer.settingsOpened)
        assertTrue(installer.installed.isEmpty())
        installer.allowed = true
        manager.install()
        assertEquals(listOf(files.apk), installer.installed)
        assertTrue(manager.state.value is UpdateState.Installing)
    }

    @Test
    fun theInstallersAnswersMoveTheState() {
        manager.checkNow()
        manager.download()
        manager.install()
        manager.onInstallStatus(InstallStatus.Aborted)
        assertTrue(manager.state.value is UpdateState.Ready)
        manager.install()
        manager.onInstallStatus(InstallStatus.Failed)
        assertEquals(UpdateProblem.InstallFailed, (manager.state.value as UpdateState.Failed).problem)
        assertFalse(files.apk.exists())
    }

    @Test
    fun anInstallThatCannotStartIsAFailureAndDeletesTheFile() {
        manager.checkNow()
        manager.download()
        installer.failure = IllegalStateException("x")
        manager.install()
        assertEquals(UpdateProblem.InstallFailed, (manager.state.value as UpdateState.Failed).problem)
        assertFalse(files.apk.exists())
    }

    @Test
    fun anAnswerWhenNothingIsInstallingIsIgnored() {
        manager.onInstallStatus(InstallStatus.Failed)
        assertEquals(UpdateState.Idle, manager.state.value)
    }

    @Test
    fun dismissingHidesTheNoticesForThatVersionOnlyAndKeepsTheUpdate() {
        manager.checkNow()
        val first = manager.found.value!!
        assertEquals(first, noticeOf(manager.found.value, manager.dismissed.value))
        manager.dismissNotice()
        assertNull(noticeOf(manager.found.value, manager.dismissed.value))
        assertEquals(first.code, store.dismissedCode)
        assertEquals(first, manager.found.value)
        assertTrue(manager.state.value is UpdateState.Available)
        // A restart keeps it dismissed; a newer release brings the notices back.
        val again = build()
        assertNull(noticeOf(again.found.value, again.dismissed.value))
        source.list = listOf(github("android-v0.1.4"))
        again.checkNow()
        assertEquals("0.1.4", noticeOf(again.found.value, again.dismissed.value)?.name)
    }

    @Test
    fun aFileLeftFromAnEarlierRunIsDeletedAtStart() {
        files.apk.writeBytes(byteArrayOf(1))
        build()
        assertFalse(files.apk.exists())
    }

    @Test
    fun startingDoesNotTouchTheFileOnTheThreadThatStartsIt() {
        // The app starts the manager while it is opening, on the main thread: the file is cleared by the scope it is given.
        val before = files.deletes
        build(testScope = TestScope(StandardTestDispatcher()))
        assertEquals("nothing is deleted while starting", before, files.deletes)
        scope.testScheduler.runCurrent()
        assertEquals("the file left by an earlier run is cleared, once, in the scope", before + 1, files.deletes)
    }

    @Test
    fun theEtagOfAnAnswerIsSentBackAndANotModifiedAnswerKeepsTheNotice() = runTest {
        source.etag = "\"a\""
        manager.checkOnLaunch()
        val first = manager.found.value!!
        source.notModified = true
        now += FourHours
        manager.checkOnLaunch()
        assertEquals(listOf(null, "\"a\""), source.sent)
        assertEquals(first, manager.found.value)
        assertEquals(first, store.found)
        assertTrue(manager.state.value is UpdateState.Available)
        assertEquals(now, store.lastCheckMillis)
        assertEquals("\"a\"", store.etag)
        assertEquals(listOf(first), manager.recent.value)
    }

    @Test
    fun aNotModifiedAnswerAfterInstallingTheFoundVersionShowsNoNotice() = runTest {
        source.etag = "\"a\""
        manager.checkOnLaunch()
        manager = build(installedCode = 103)
        source.notModified = true
        now += FourHours
        manager.checkOnLaunch()
        assertEquals(UpdateState.UpToDate, manager.state.value)
        assertNull(manager.found.value)
        assertNull(store.found)
        assertEquals("the changelog still lists it", listOf("0.1.3"), manager.recent.value.map { it.name })
        assertEquals(now, store.lastCheckMillis)
    }

    @Test
    fun aChangedAnswerReplacesTheEtagAndTheChangelogAndOneWithoutAnEtagClearsIt() = runTest {
        source.etag = "\"a\""
        manager.checkOnLaunch()
        source.list = listOf(github("android-v0.1.4"), github("android-v0.1.3"))
        source.etag = "\"b\""
        now += FourHours
        manager.checkOnLaunch()
        assertEquals("\"b\"", store.etag)
        assertEquals(listOf("0.1.4", "0.1.3"), store.recent?.map { it.name })
        assertEquals("0.1.4", manager.found.value?.name)
        source.etag = null
        now += FourHours
        manager.checkOnLaunch()
        assertNull(store.etag)
        now += FourHours
        manager.checkOnLaunch()
        assertEquals(listOf(null, "\"a\"", "\"b\"", null), source.sent)
    }

    @Test
    fun anEtagWithNoSavedChangelogIsNotSent() = runTest {
        store.etag = "\"stale\""
        manager.checkOnLaunch()
        assertEquals(listOf<String?>(null), source.sent)
    }

    @Test
    fun aFailedCheckKeepsTheSavedAnswerItsEtagAndTheTime() = runTest {
        source.etag = "\"a\""
        manager.checkOnLaunch()
        val saved = store.recent
        val at = store.lastCheckMillis
        source.failure = UpdateIoException(offline = true, "x")
        now += FourHours
        manager.checkOnLaunch()
        source.failure = IllegalStateException("odd")
        manager.checkOnLaunch()
        assertEquals(saved, store.recent)
        assertEquals("\"a\"", store.etag)
        assertEquals(at, store.lastCheckMillis)
        assertEquals(saved, manager.recent.value)
        source.failure = null
        source.notModified = true
        manager.checkOnLaunch()
        assertEquals("the retry still sends the etag", "\"a\"", source.sent.last())
    }

    @Test
    fun theButtonSendsTheEtagToo() {
        source.etag = "\"a\""
        manager.checkNow()
        source.notModified = true
        manager.checkNow()
        assertEquals(listOf(null, "\"a\""), source.sent)
        assertTrue(manager.state.value is UpdateState.Available)
    }

    @Test
    fun aNotModifiedAnswerWhenNothingIsSavedIsAFailedCheck() {
        source.notModified = true
        manager.checkNow()
        assertEquals(UpdateState.Failed(UpdateProblem.ServerError, null), manager.state.value)
        assertEquals(0L, store.lastCheckMillis)
        assertNull(store.recent)
    }

    @Test
    fun anEtagThatIsNotPlainTextIsNotSaved() {
        source.etag = "caf\u00e9"
        manager.checkNow()
        assertNull(store.etag)
        assertEquals(1, store.recent?.size)
    }

    @Test
    fun theChangelogIsKeptThroughARestartAndShownBeforeAnyCheck() {
        source.list = listOf(github("android-v0.1.4"), github("android-v0.1.3"))
        manager.checkNow()
        val again = build()
        assertEquals(listOf("0.1.4", "0.1.3"), again.recent.value.map { it.name })
        assertEquals("the restart asked nobody", 1, source.calls)
    }
}
