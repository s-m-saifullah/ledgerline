package app.ledgerline.android.ui.editor

import android.app.Application
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import app.ledgerline.android.mirror.AccountRow
import app.ledgerline.android.ui.design.Choice
import app.ledgerline.android.ui.format.DayClock
import app.ledgerline.android.ui.format.LocalDayClock
import app.ledgerline.android.ui.privacy.LocalPrivacy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

private fun row(id: String, name: String, currency: String = "USD", bonusBps: Long? = null) = AccountRow(
    "l", id, 1, "", "", null, name, "bank", currency, 0, currency, bonusBps, null, null, null, null, null, null, null,
)

private val checking = row("a1", "Checking")
private val cash = row("a2", "Cash")
private val euros = row("a3", "Euros", "EUR", bonusBps = 250)

private val extrasFeeCategories = listOf(Choice("x1", "Bank fees"), Choice("x2", "Other costs"))
private val extrasBonusCategories = listOf(Choice("i1", "Bonus income"))

private fun extrasTransfer(to: AccountRow? = cash) = EditorForm(
    EntryMode.Transfer, "100", "a1", to?.id, null, "2026-10-23", "", "", emptyList(), feeFor = "a1", bonusFor = to?.id,
)

private fun extrasState(form: EditorForm, to: AccountRow? = cash, errors: Set<FormError> = emptySet(), extras: TransferExtras? = TransferExtras(form, checking, to)) = EditorState(
    true, form, EntryMode.entries, listOf(Choice("a1", "Checking", "USD")), listOf(Choice("a2", "Cash", "USD"), Choice("a3", "Euros", "EUR")), emptyList(), emptyList(),
    errors = errors, extras = extras, feeCategories = extrasFeeCategories, bonusCategories = extrasBonusCategories,
)

private class ExtrasTaps(start: EditorForm) {
    val forms = mutableListOf<EditorForm>()
    var shown by mutableStateOf(start)

    fun actions() = EditorActions(
        update = { change -> shown = change(shown); forms += shown },
        save = {}, delete = {}, close = {}, toggleNewCategory = {}, setNewCategoryName = {}, createCategory = {}, createTag = {},
    )
}

/** The fee and the bonus of a new transfer as the screen shows them (the web's `renderFeeAndBonus`). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class TransferExtrasContentTest {
    @get:Rule
    val compose = createComposeRule()

    private fun show(form: EditorForm, to: AccountRow? = cash, errors: Set<FormError> = emptySet(), extras: Boolean = true, private: Boolean = false, centsFirst: Boolean = false): ExtrasTaps {
        val taps = ExtrasTaps(form)
        compose.setContent {
            CompositionLocalProvider(LocalDayClock provides DayClock(LocalDate.of(2026, 10, 23), false), LocalPrivacy provides private, LocalCentsFirst provides centsFirst) {
                val now = taps.shown
                EditorContent(
                    extrasState(now, to, errors, extras = TransferExtras(now, checking, to).takeIf { extras }),
                    null, app.ledgerline.android.R.string.editor_title_new, taps.actions(), Modifier.requiredHeight(3000.dp),
                )
            }
        }
        return taps
    }

    @Test
    fun aNewTransferHasAFeeBoxWithItsHintAndAPlaceholder() {
        show(extrasTransfer())
        compose.onNodeWithText("Fee (optional)").assertExists()
        compose.onNodeWithText("2 or 2%").assertExists()
        compose.onNodeWithText("A fixed amount, or a % of what you send.").assertExists()
    }

    @Test
    fun typingAFeeReportsIt() {
        val taps = show(extrasTransfer())
        compose.onNode(hasSetTextAction() and hasText("2 or 2%")).performTextReplacement("1.50")
        assertEquals("1.50", taps.forms.last().feeText)
    }

    @Test
    fun aFeeShowsWhatItComesToAndWhatLeavesTheAccountInsteadOfTheHelp() {
        show(extrasTransfer().copy(feeText = "1.50"))
        compose.onNodeWithText("Fee \$1.50 · \$101.50 leaves Checking").assertExists()
        compose.onNodeWithText("A fixed amount, or a % of what you send.").assertDoesNotExist()
    }

    @Test
    fun aPercentageFeeIsWorkedOutFromTheAmountAndAsksForItWhenThereIsNone() {
        show(extrasTransfer().copy(feeText = "2%"))
        compose.onNodeWithText("Fee \$2.00 · \$102.00 leaves Checking").assertExists()
    }

    @Test
    fun aPercentageFeeBeforeTheAmountIsTypedSaysToEnterIt() {
        show(extrasTransfer().copy(feeText = "2%", amount = ""))
        compose.onNodeWithText("Enter the amount to see the fee.").assertExists()
    }

    @Test
    fun aFeeThatCannotBeReadKeepsTheHelpUntilASaveSaysWhatIsWrong() {
        show(extrasTransfer().copy(feeText = "abc"))
        compose.onNodeWithText("A fixed amount, or a % of what you send.").assertExists()
        compose.onNodeWithText("Enter a fee as an amount like 2 or 1.50, or a percentage like 2%.").assertDoesNotExist()
    }

    @Test
    fun aSaveThatFoundABadFeeSaysWhatIsWrongWithItInTheWebsWords() {
        show(extrasTransfer().copy(feeText = "abc"), errors = setOf(FormError.FeeInvalid))
        compose.onNodeWithText("Enter a fee as an amount like 2 or 1.50, or a percentage like 2%.").assertExists()
    }

    @Test
    fun aPercentageThatComesToNothingIsSaidAfterASave() {
        show(extrasTransfer().copy(feeText = "1%", amount = "0.10", feeCategoryId = "x1"), errors = setOf(FormError.FeeTooSmall))
        compose.onNodeWithText("That fee comes to less than the smallest unit.").assertExists()
    }

    @Test
    fun aPercentageThatComesToNothingShowsNoPreviewOfZero() {
        show(extrasTransfer().copy(feeText = "1%", amount = "0.10", feeCategoryId = "x1"))
        compose.onNodeWithText("Fee \$0.00", substring = true).assertDoesNotExist()
        compose.onNodeWithText("A fixed amount, or a % of what you send.").assertExists()
    }

    @Test
    fun theAmountsInTheFeeLineAreHiddenInPrivacyMode() {
        show(extrasTransfer().copy(feeText = "1.50"), private = true)
        compose.onNodeWithText("Fee \$1.50 · \$101.50 leaves Checking").assertDoesNotExist()
        compose.onNodeWithText("\$1.50", substring = true).assertDoesNotExist()
        compose.onNodeWithText("leaves Checking", substring = true).assertExists()
    }

    // The bonus.
    @Test
    fun theBonusSwitchIsOffAndHasNoAmountWithoutARate() {
        show(extrasTransfer())
        compose.onNodeWithText("Add a bonus").assertExists()
        compose.onNodeWithText("Bonus (USD)").assertDoesNotExist()
    }

    @Test
    fun anAccountWithARateSaysSoInTheSwitchsHint() {
        show(extrasTransfer(euros).copy(bonusOn = true), to = euros)
        compose.onNodeWithText("2.5% of what arrives").assertExists()
        compose.onNodeWithText("Add a bonus").assertIsOn()
    }

    @Test
    fun turningTheBonusOnReportsItAndShowsItsAmountInTheReceivingCurrency() {
        val taps = show(extrasTransfer(euros), to = euros)
        compose.onNodeWithText("Bonus (EUR)").assertDoesNotExist()
        compose.onNodeWithText("Add a bonus").assertIsOff()
        compose.onNodeWithText("Add a bonus").performClick()
        assertEquals(true, taps.forms.last().bonusOn)
        compose.onNodeWithText("Bonus (EUR)").assertExists()
    }

    @Test
    fun typingTheBonusMarksItTypedSoItStopsFollowingTheAmount() {
        val taps = show(extrasTransfer(euros).copy(bonusOn = true), to = euros)
        compose.onNode(hasSetTextAction() and hasText("Bonus (EUR)")).performTextReplacement("9")
        assertEquals(true, taps.forms.last().bonusEdited)
    }

    @Test
    fun theBonusSwitchTurnsTheBonusOffAgain() {
        val taps = show(extrasTransfer(euros).copy(bonusOn = true), to = euros)
        compose.onNodeWithText("Add a bonus").performClick()
        assertEquals(false, taps.forms.last().bonusOn)
        compose.onNodeWithText("Bonus (EUR)").assertDoesNotExist()
    }

    @Test
    fun aBonusProblemIsNotSaidUntilASaveHasFoundIt() {
        show(extrasTransfer(euros).copy(bonusOn = true, extrasOpen = true), to = euros)
        compose.onNodeWithText("Enter the bonus in EUR, or switch it off.").assertDoesNotExist()
        compose.onNodeWithText("Choose a category for the bonus.").assertDoesNotExist()
        compose.onNodeWithText("Choose a category for the fee.").assertDoesNotExist()
    }

    @Test
    fun aFeeCategoryProblemIsNotSaidUntilASaveHasFoundIt() {
        show(extrasTransfer().copy(feeText = "2", extrasOpen = true))
        compose.onNodeWithText("Choose a category for the fee.").assertDoesNotExist()
    }

    @Test
    fun aBadPercentageIsToldInThePercentageSentence() {
        show(extrasTransfer().copy(feeText = "0%"), errors = setOf(FormError.FeeInvalid))
        compose.onNodeWithText("Enter a percentage from 0.01% to 100%, with up to two decimals.").assertExists()
    }

    @Test
    fun aFeeInAWholeNumberCurrencyIsToldInTheWholeAmountSentence() {
        val yen = row("a1", "Checking", "JPY")
        val taps = ExtrasTaps(extrasTransfer())
        compose.setContent {
            CompositionLocalProvider(LocalDayClock provides DayClock(LocalDate.of(2026, 10, 23), false)) {
                val now = taps.shown.copy(feeText = "1.5")
                EditorContent(
                    extrasState(now, cash, setOf(FormError.FeeInvalid), TransferExtras(now, yen, cash)),
                    null, app.ledgerline.android.R.string.editor_title_new, taps.actions(), Modifier.requiredHeight(3000.dp),
                )
            }
        }
        compose.onNodeWithText("Enter a fee as a whole amount like 2, or a percentage like 2%.").assertExists()
    }

    @Test
    fun theBonusIsTypedInTheReceivingCurrencysDecimals() {
        val yen = row("a3", "Yen", "JPY", bonusBps = 250)
        val taps = show(extrasTransfer(yen).copy(bonusOn = true), to = yen, centsFirst = true)
        val box = compose.onNode(hasSetTextAction() and hasText("Bonus (JPY)"))
        "150".forEach { box.performTextInput(it.toString()) }
        assertEquals("150", taps.forms.last().bonusAmount)
    }

    @Test
    fun aSaveThatFoundABadBonusSaysSo() {
        show(extrasTransfer(euros).copy(bonusOn = true), to = euros, errors = setOf(FormError.BonusInvalid))
        compose.onNodeWithText("Enter the bonus in EUR, or switch it off.").assertExists()
    }

    @Test
    fun withNoReceivingAccountThereIsNoBonusSwitch() {
        show(extrasTransfer(null), to = null)
        compose.onNodeWithText("Add a bonus").assertDoesNotExist()
    }

    // The categories fold.
    @Test
    fun theCategoriesAreInAFoldThatIsShutByDefaultAndNamesTheBonusOnlyWhenThereIsOne() {
        show(extrasTransfer())
        compose.onNodeWithText("More fee categories").assertExists()
        compose.onNodeWithText("Fee category").assertDoesNotExist()
    }

    @Test
    fun theFoldNamesTheBonusWhenTheAccountHasARateOrTheBonusIsOn() {
        show(extrasTransfer(euros), to = euros)
        compose.onNodeWithText("More fee and bonus categories").assertExists()
    }

    @Test
    fun openingTheFoldShowsTheFeeCategoryAndTheBonusCategoryOnlyWhileTheBonusIsOn() {
        val taps = show(extrasTransfer())
        compose.onNodeWithText("More fee categories").performClick()
        assertEquals(true, taps.forms.last().extrasOpen)
        compose.onNodeWithText("Fee category").assertExists()
        compose.onNodeWithText("Bonus category").assertDoesNotExist()
    }

    @Test
    fun tappingAnOpenFoldShutsIt() {
        val taps = show(extrasTransfer().copy(extrasOpen = true))
        compose.onNodeWithText("Fee category").assertExists()
        compose.onNodeWithText("More fee categories").performClick()
        assertEquals(false, taps.forms.last().extrasOpen)
        compose.onNodeWithText("Fee category").assertDoesNotExist()
    }

    @Test
    fun anOpenFoldWithTheBonusOnShowsBothCategoriesAndTheChoicesAreTheRightKinds() {
        val taps = show(extrasTransfer(euros).copy(bonusOn = true, extrasOpen = true, bonusAmount = "2"), to = euros)
        compose.onNodeWithText("Fee category").performClick()
        compose.onNodeWithText("Bank fees").assertExists()
        compose.onNodeWithText("Bonus income").assertDoesNotExist()
        compose.onNodeWithText("Other costs").performClick()
        assertEquals("x2", taps.forms.last().feeCategoryId)
        compose.onNodeWithText("Bonus category").performClick()
        compose.onNodeWithText("Bonus income").performClick()
        assertEquals("i1", taps.forms.last().bonusCategoryId)
    }

    @Test
    fun aSaveThatFoundAMissingCategorySaysWhichInsideTheOpenFold() {
        show(
            extrasTransfer(euros).copy(bonusOn = true, extrasOpen = true, feeText = "2"), to = euros,
            errors = setOf(FormError.FeeCategoryMissing, FormError.BonusCategoryMissing),
        )
        compose.onNodeWithText("Choose a category for the fee.").assertExists()
        compose.onNodeWithText("Choose a category for the bonus.").assertExists()
    }

    // Where it is not shown.
    @Test
    fun aSavedTransferOrAnotherKindOfEntryHasNoFeeOrBonus() {
        val taps = show(extrasTransfer(), extras = false)
        compose.onNodeWithText("Fee (optional)").assertDoesNotExist()
        compose.onNodeWithText("Add a bonus").assertDoesNotExist()
        compose.onNodeWithText("More fee categories").assertDoesNotExist()
        assertNull(taps.forms.lastOrNull())
    }
}
