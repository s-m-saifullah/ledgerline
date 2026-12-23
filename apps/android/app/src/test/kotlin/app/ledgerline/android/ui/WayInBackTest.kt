package app.ledgerline.android.ui

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import app.ledgerline.android.ui.address.AddressActions
import app.ledgerline.android.ui.address.AddressContent
import app.ledgerline.android.ui.address.AddressUiState
import app.ledgerline.android.ui.signin.SignInActions
import app.ledgerline.android.ui.signin.SignInContent
import app.ledgerline.android.ui.signin.SignInStep
import app.ledgerline.android.ui.signin.SignInUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Android's Back (the swipe) on the way in goes one step back where there is one, and otherwise leaves the app as before. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class WayInBackTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val log = mutableListOf<String>()
    private val signIn = SignInActions({}, {}, {}, {}, {}, { log += "password" }, {}, {})
    private val address = AddressActions({}, {}, { log += "cancel" })

    private fun back() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun code(submitting: Boolean = false) = compose.setContent {
        SignInContent(SignInUiState(step = SignInStep.Code, submitting = submitting), null, "https://ledgerline.example.com", signIn)
    }

    @Test
    fun backOnTheCodeStepReturnsToThePassword() {
        code()
        back()
        assertEquals(listOf("password"), log)
        assertFalse(compose.activity.isFinishing)
    }

    @Test
    fun backWhileTheCodeIsBeingCheckedDoesNothing() {
        code(submitting = true)
        back()
        assertEquals(emptyList<String>(), log)
        assertFalse(compose.activity.isFinishing)
    }

    @Test
    fun backOnThePasswordStepLeavesTheApp() {
        compose.setContent { SignInContent(SignInUiState(), null, "https://ledgerline.example.com", signIn) }
        back()
        assertEquals(emptyList<String>(), log)
        assertTrue(compose.activity.isFinishing)
    }

    @Test
    fun backOnTheAddressScreenReturnsWhenThereIsAServerToReturnTo() {
        compose.setContent { AddressContent(AddressUiState(), true, address) }
        back()
        assertEquals(listOf("cancel"), log)
        assertFalse(compose.activity.isFinishing)
    }

    @Test
    fun backOnTheFirstAddressScreenLeavesTheApp() {
        compose.setContent { AddressContent(AddressUiState(), false, address) }
        back()
        assertEquals(emptyList<String>(), log)
        assertTrue(compose.activity.isFinishing)
    }
}
