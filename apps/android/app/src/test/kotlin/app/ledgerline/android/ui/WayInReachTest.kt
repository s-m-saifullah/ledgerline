package app.ledgerline.android.ui

import android.app.Application
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.ledgerline.android.server.AddressProblem
import app.ledgerline.android.session.Protection
import app.ledgerline.android.ui.address.AddressActions
import app.ledgerline.android.ui.address.AddressContent
import app.ledgerline.android.ui.address.AddressUiState
import app.ledgerline.android.ui.lock.KeepSignedInContent
import app.ledgerline.android.ui.lock.LockActions
import app.ledgerline.android.ui.lock.LockProblem
import app.ledgerline.android.ui.lock.LockUiState
import app.ledgerline.android.ui.lock.LockedContent
import app.ledgerline.android.ui.signin.SignInActions
import app.ledgerline.android.ui.signin.SignInContent
import app.ledgerline.android.ui.signin.SignInProblem
import app.ledgerline.android.ui.signin.SignInStep
import app.ledgerline.android.ui.signin.SignInUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The way in (sign-in, the code, the server address, the lock and the offer) sits at the bottom of the screen, title and all,
 * within reach of one thumb (ADR 0046, amended): what is tapped stays put when a message appears, and a short screen
 * shows its bottom first and scrolls to the rest.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w390dp-h844dp")
class WayInReachTest {
    @get:Rule
    val compose = createComposeRule()

    private val signIn = SignInActions({}, {}, {}, {}, {}, {}, {}, {})
    private val lock = LockActions({}, {})
    private val address = AddressActions({}, {}, {})

    private fun button(text: String) = compose.onNode(hasText(text) and hasClickAction())

    private fun SemanticsNodeInteraction.bounds() = getUnclippedBoundsInRoot()

    private fun screen() = compose.onRoot().bounds()

    /** How far above the bottom of the screen something ends. */
    private fun SemanticsNodeInteraction.above(): Dp = screen().bottom - bounds().bottom

    private fun assertAtTheBottom(last: SemanticsNodeInteraction, title: String) {
        val gap = last.above()
        assertTrue("the last thing ends $gap above the bottom", gap >= 16.dp && gap <= 32.dp)
        val top = compose.onNodeWithText(title).bounds().top
        assertTrue("the title starts at $top, in the upper part", top > screen().bottom * 0.4f)
    }

    private fun assertCentred(node: SemanticsNodeInteraction) {
        val at = node.bounds()
        val middle = (at.left + at.right) / 2f
        val off = middle - screen().right / 2f
        assertTrue("off centre by $off", off > (-1).dp && off < 1.dp)
    }

    @Test
    fun signInEndsAtTheBottomOfTheScreen() {
        compose.setContent { SignInContent(SignInUiState(), null, "https://ledgerline.example.com", signIn) }
        val gap = button("Server").above()
        assertTrue("the server row ends $gap above the bottom", gap >= 16.dp && gap <= 32.dp)
    }

    @Test
    fun theSignInTitleIsLowAndRightOverTheFields() {
        compose.setContent { SignInContent(SignInUiState(), null, "https://ledgerline.example.com", signIn) }
        val title = compose.onNode(hasText("Sign in") and !hasClickAction()).bounds()
        assertTrue("title at ${title.top}", title.top > screen().bottom * 0.4f)
        val gap = compose.onNodeWithText("Email").bounds().top - title.bottom
        assertTrue("$gap between the title and the first field", gap < 56.dp)
    }

    @Test
    fun aProblemOrTheWorkingNoteDoesNotMoveTheSignInButton() {
        var state by mutableStateOf(SignInUiState())
        compose.setContent { SignInContent(state, null, "https://ledgerline.example.com", signIn) }
        val before = button("Sign in").bounds().top
        state = SignInUiState(problem = SignInProblem.BadCredentials)
        assertEquals(before, button("Sign in").bounds().top)
        assertTrue(compose.onNodeWithText("The email or password is not right.").bounds().bottom <= before)
        state = SignInUiState(submitting = true)
        assertEquals(before, button("Sign in").bounds().top)
        assertTrue(compose.onNodeWithText("Signing in…").bounds().bottom <= before)
    }

    @Test
    fun theCodeStepSitsAtTheBottomAndAWrongCodeDoesNotMoveVerify() {
        var state by mutableStateOf(SignInUiState(step = SignInStep.Code))
        compose.setContent { SignInContent(state, null, "https://ledgerline.example.com", signIn) }
        assertAtTheBottom(button("Use a backup code"), "Enter your code")
        assertCentred(button("Use a backup code"))
        val before = button("Verify").bounds().top
        state = state.copy(problem = SignInProblem.WrongCode)
        assertEquals(before, button("Verify").bounds().top)
    }

    @Test
    fun theAddressScreenSitsAtTheBottomAndAProblemDoesNotMoveContinue() {
        var state by mutableStateOf(AddressUiState())
        compose.setContent { AddressContent(state, false, address) }
        assertAtTheBottom(button("Continue"), "Connect to your ledger")
        val before = button("Continue").bounds().top
        state = AddressUiState(problem = AddressProblem.Invalid)
        assertEquals(before, button("Continue").bounds().top)
    }

    @Test
    fun theLockedScreenSitsAtTheBottomWithItsLinkInTheMiddle() {
        var state by mutableStateOf(LockUiState())
        compose.setContent { LockedContent(state, lock) }
        assertAtTheBottom(button("Sign in again instead"), "Ledgerline is locked")
        assertCentred(button("Sign in again instead"))
        val before = button("Unlock").bounds().top
        state = LockUiState(problem = LockProblem.Failed)
        assertEquals(before, button("Unlock").bounds().top)
    }

    @Test
    fun theOfferSitsAtTheBottomWithNotNowInTheMiddle() {
        compose.setContent { KeepSignedInContent(LockUiState(), Protection.Available, lock) }
        assertAtTheBottom(button("Not now"), "Stay signed in?")
        assertCentred(button("Not now"))
    }

    @Test
    fun theOfferWithoutAScreenLockPutsContinueAtTheBottom() {
        compose.setContent { KeepSignedInContent(LockUiState(), Protection.NoScreenLock, lock) }
        assertAtTheBottom(button("Continue"), "Stay signed in?")
    }

    @Test
    fun aShortScreenShowsTheBottomFirstAndScrollsUpToTheTitle() {
        compose.setContent {
            SignInContent(SignInUiState(), null, "https://ledgerline.example.com", signIn, Modifier.requiredHeight(260.dp))
        }
        button("Server").assertIsDisplayed()
        val title = compose.onNode(hasText("Sign in") and !hasClickAction())
        title.assertIsNotDisplayed()
        title.performScrollTo().assertIsDisplayed()
    }
}
