package app.ledgerline.android.ui.update

import android.app.Application
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.ledgerline.android.testing.FakePhoneSettings
import app.ledgerline.android.update.ApkInfo
import app.ledgerline.android.update.ApkReader
import app.ledgerline.android.update.InstalledApp
import app.ledgerline.android.update.Release
import app.ledgerline.android.update.ReleaseAnswer
import app.ledgerline.android.update.UpdateConfig
import app.ledgerline.android.update.UpdateFiles
import app.ledgerline.android.update.UpdateInstaller
import app.ledgerline.android.update.UpdateManager
import app.ledgerline.android.update.UpdateSource
import app.ledgerline.android.update.UpdateStore
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** The real update screen over the real manager and view model (no Hilt): what the saved changelog and the link do end to end. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class UpdateScreenWiringTest {
    @get:Rule
    val compose = createComposeRule()

    private val pin = "e1962ec389f268fbefff81423e12a554a5b358b11bf7cec3a2192d54e1f2651d"
    private val opened = mutableListOf<String>()

    private fun release(name: String, notes: String) =
        Release("android-v$name", name, 100, notes, "ledgerline-android-$name.apk", 11, "ledgerline-android-$name.apk.sha256")

    private class Store(override val recent: List<Release>?) : UpdateStore {
        override val lastCheckMillis = 1L
        override val found: Release? = null
        override val etag: String? = null
        override var dismissedCode = 0

        override fun recordCheck(at: Long, found: Release?, recent: List<Release>, etag: String?) = Unit
    }

    private fun show(config: UpdateConfig, saved: List<Release>?) {
        val source = object : UpdateSource {
            override suspend fun releases(etag: String?): ReleaseAnswer = ReleaseAnswer.NotModified
        }
        val files = object : UpdateFiles {
            override suspend fun hashText(release: Release) = ""

            override suspend fun apk(release: Release, onProgress: (Long) -> Unit) = File("none")

            override fun apkFile() = File("none")

            override fun deleteApk() = Unit
        }
        val reader = object : ApkReader {
            override fun read(file: File): ApkInfo? = null

            override fun ownSignerSha256(): String? = pin
        }
        val installer = object : UpdateInstaller {
            override fun canInstall() = true

            override fun openPermissionSettings() = Unit

            override suspend fun install(file: File) = Unit
        }
        val manager = UpdateManager(config, source, files, reader, installer, Store(saved), FakePhoneSettings(), { 2L }, InstalledApp(1, "0.0.1", "app.ledgerline.android"))
        val handler = object : UriHandler {
            override fun openUri(uri: String) {
                opened += uri
            }
        }
        val viewModel = UpdateViewModel(manager)
        compose.setContent {
            CompositionLocalProvider(LocalUriHandler provides handler) {
                UpdateScreen(onBack = {}, bottomSpace = 0.dp, modifier = Modifier.requiredHeight(3000.dp), viewModel = viewModel)
            }
        }
    }

    private val github = UpdateConfig("o/r", "https://api.github.com", "https://github.com", pin, allowCleartext = false)

    @Test
    fun theSavedChangelogAndTheLinkShowAndATapOpensTheReleasesPage() {
        show(github, listOf(release("0.4.1", "Newer notes."), release("0.4.0", "Older notes.")))
        compose.onNodeWithText("Newer notes.").assertExists()
        compose.onNodeWithText("Older notes.").assertExists()
        assertEquals(emptyList<String>(), opened)
        compose.onNodeWithText("Earlier versions on GitHub").performClick()
        assertEquals(listOf("https://github.com/o/r/releases"), opened)
    }

    @Test
    fun aBuildWithNoReleasesPageShowsTheChangelogAndNoLink() {
        show(UpdateConfig("o/r", "http://localhost:3103", "http://localhost:3103", "own", allowCleartext = true), listOf(release("0.4.1", "Newer notes.")))
        compose.onNodeWithText("Newer notes.").assertExists()
        compose.onNodeWithText("Earlier versions on GitHub").assertDoesNotExist()
    }
}
