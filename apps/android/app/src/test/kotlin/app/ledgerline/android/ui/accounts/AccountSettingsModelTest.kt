package app.ledgerline.android.ui.accounts

import app.ledgerline.android.mirror.id
import app.ledgerline.api.Change
import app.ledgerline.api.CreateAccount
import app.ledgerline.api.DefaultFee
import app.ledgerline.api.Money
import app.ledgerline.api.UpdateAccount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The transfer settings of the account form (the bonus and the usual fee): what is typed, what is wrong and what is sent. */
class AccountSettingsModelTest {
    // ---- the bonus rate

    @Test
    fun aRateIsReadInWholeBasisPointsFromAHundredthToAHundred() {
        assertEquals(250L, parsePercentBps("2.5"))
        assertEquals(1L, parsePercentBps("0.01"))
        assertEquals(10_000L, parsePercentBps("100"))
        assertEquals(10_000L, parsePercentBps("100.00"))
        assertEquals(300L, parsePercentBps(" 3 "))
    }

    @Test
    fun aRateTypedWithoutALeadingZeroOrWithATrailingPointOrACommaIsRead() {
        assertEquals(80L, parsePercentBps(".8"))
        assertEquals(800L, parsePercentBps("8."))
        assertEquals(250L, parsePercentBps("2,5"))
    }

    @Test
    fun aRateOutsideTheRangeOrWithMoreThanTwoDecimalsOrNotANumberIsNothing() {
        for (text in listOf("", "0", "0.00", "0.001", "100.01", "101", "1.234", "abc", "-1", "1.2.3", "1e2", "2%")) {
            assertNull("'$text'", parsePercentBps(text))
        }
    }

    @Test
    fun aStoredRateIsTypedBackWithoutTrailingZeros() {
        assertEquals("2.5", percentText(250))
        assertEquals("1", percentText(100))
        assertEquals("0.01", percentText(1))
        assertEquals("100", percentText(10_000))
        assertEquals("", percentText(null))
    }

    // ---- the usual fee

    @Test
    fun noTextIsNoFee() {
        assertEquals(FeeInput.None, parseFee("", "USD"))
        assertEquals(FeeInput.None, parseFee("   ", "USD"))
    }

    @Test
    fun aPlainNumberIsAFixedFeeInTheAccountsCurrency() {
        assertEquals(FeeInput.Fixed(200), parseFee("2", "USD"))
        assertEquals(FeeInput.Fixed(150), parseFee("1.50", "USD"))
        assertEquals(FeeInput.Fixed(50), parseFee(".5", "USD"))
        assertEquals(FeeInput.Fixed(200), parseFee("200", "JPY"))
    }

    @Test
    fun aNumberWithAPercentSignIsAPercentageOfWhatIsSent() {
        assertEquals(FeeInput.Percent(200), parseFee("2%", "USD"))
        assertEquals(FeeInput.Percent(150), parseFee("1.5%", "USD"))
        assertEquals(FeeInput.Percent(50), parseFee(".5%", "USD"))
        assertEquals(FeeInput.Percent(10_000), parseFee("100%", "JPY"))
        assertEquals(FeeInput.Percent(250), parseFee(" 2.5 % ", "USD"))
    }

    @Test
    fun aPercentageOutsideTheRangeIsAPercentProblem() {
        for (text in listOf("0%", "0.00%", "100.01%", "1.234%", "%", "abc%", "-1%")) {
            assertEquals(text, FeeInput.Invalid(FeeIssue.Percent), parseFee(text, "USD"))
        }
    }

    @Test
    fun anAmountThatTheCurrencyCannotHoldIsAnAmountProblem() {
        for (text in listOf("abc", "0", "0.00", "1.005", "-2", "1.2.3")) {
            assertEquals(text, FeeInput.Invalid(FeeIssue.Amount), parseFee(text, "USD"))
        }
        assertEquals(FeeInput.Invalid(FeeIssue.Amount), parseFee("2.5", "JPY"))
    }

    @Test
    fun anAmountBeyondWhatTheServerStoresIsTooLarge() {
        assertEquals(FeeInput.Invalid(FeeIssue.TooLarge), parseFee("99999999999999999", "USD"))
    }

    @Test
    fun aStoredFeeIsTypedBackAsItWasEntered() {
        assertEquals("", feeText(accountRow(1)))
        assertEquals("2.00", feeText(accountRow(1, feeAmount = 200)))
        assertEquals("200", feeText(accountRow(1, currency = "JPY", feeAmount = 200)))
        assertEquals("1.5%", feeText(accountRow(1, feeBps = 150)))
        assertEquals("2%", feeText(accountRow(1, feeBps = 200)))
    }

    // ---- the form

    private val withAll = accountRow(
        1, "Wallet", "wallet", bonusBps = 250, bonusCategoryId = id(31), feeCategoryId = id(32), feeAmount = 200,
    )

    @Test
    fun anAccountWithSettingsOpensWithThemTypedInAndTheFoldOpen() {
        val form = accountFormFor(withAll, "USD")
        assertEquals("2.5", form.bonusRate)
        assertEquals(id(31), form.bonusCategoryId)
        assertEquals("2.00", form.fee)
        assertEquals(id(32), form.feeCategoryId)
        assertTrue(form.settingsOpen)
    }

    @Test
    fun aBonusCategoryAloneOpensTheFold() {
        assertTrue(accountFormFor(accountRow(1, bonusCategoryId = id(31)), "USD").settingsOpen)
    }

    @Test
    fun anAccountWithAPercentageFeeOpensWithTheSign() {
        assertEquals("1.5%", accountFormFor(accountRow(1, feeBps = 150), "USD").fee)
    }

    @Test
    fun anyOneSettingOpensTheFold() {
        assertTrue(accountFormFor(accountRow(1, bonusBps = 100), "USD").settingsOpen)
        assertTrue(accountFormFor(accountRow(1, feeBps = 100), "USD").settingsOpen)
        assertTrue(accountFormFor(accountRow(1, feeCategoryId = id(32)), "USD").settingsOpen)
    }

    @Test
    fun anAccountWithoutSettingsAndANewOneOpenWithAShutFold() {
        val plain = accountFormFor(accountRow(1), "USD")
        assertFalse(plain.settingsOpen)
        assertEquals("", plain.bonusRate)
        assertEquals("", plain.fee)
        assertNull(plain.bonusCategoryId)
        assertNull(plain.feeCategoryId)
        val fresh = accountFormFor(null, "USD")
        assertFalse(fresh.settingsOpen)
        assertEquals("", fresh.fee)
    }

    // ---- what the check says

    private fun checked(rate: String = "", fee: String = "", currency: String = "USD") =
        checkAccountForm(AccountForm(currency, null, "Wallet", "wallet", "", bonusRate = rate, fee = fee))

    @Test
    fun noSettingsIsFine() {
        val check = checked()
        assertTrue(check.ok)
        assertNull(check.bonusBps)
        assertEquals(FeeInput.None, check.fee)
        assertFalse(check.settingsProblem)
    }

    @Test
    fun aReadableRateAndFeeAreCarriedInTheCheck() {
        val check = checked(rate = "2.5", fee = "1.5%")
        assertEquals(250L, check.bonusBps)
        assertEquals(FeeInput.Percent(150), check.fee)
        assertTrue(check.ok)
    }

    @Test
    fun aRateThatCannotBeReadIsAProblemInTheFold() {
        val check = checked(rate = "abc")
        assertTrue(check.bonusRateIssue)
        assertNull(check.bonusBps)
        assertTrue(check.settingsProblem)
        assertFalse(check.ok)
    }

    @Test
    fun aFeeThatCannotBeReadIsAProblemInTheFold() {
        val check = checked(fee = "2.5", currency = "JPY")
        assertEquals(FeeIssue.Amount, check.feeIssue)
        assertTrue(check.settingsProblem)
        assertFalse(check.ok)
    }

    @Test
    fun theFeeIsReadInTheCurrencyOfTheForm() {
        assertEquals(FeeInput.Fixed(200), checked(fee = "200", currency = "JPY").fee)
        assertEquals(FeeInput.Fixed(20_000), checked(fee = "200", currency = "USD").fee)
    }

    @Test
    fun aProblemInTheNameAndOneInTheFoldAreBothSaid() {
        val check = checkAccountForm(AccountForm("USD", null, "", "bank", "", bonusRate = "abc"))
        assertEquals(NameIssue.Missing, check.nameIssue)
        assertTrue(check.bonusRateIssue)
    }

    // ---- an add

    private fun add(rate: String = "", fee: String = "", bonusCategory: String? = null, feeCategory: String? = null, currency: String = "USD"): CreateAccount {
        val form = AccountForm(currency, null, "Wallet", "wallet", "10", bonusRate = rate, bonusCategoryId = bonusCategory, fee = fee, feeCategoryId = feeCategory)
        return createAccountBody(form, checkAccountForm(form))
    }

    @Test
    fun aNewAccountWithoutSettingsSendsNone() {
        assertEquals(CreateAccount("Wallet", "wallet", Money(1_000, "USD")), add())
    }

    @Test
    fun aNewAccountSendsTheBonusItsCategoryAndTheFee() {
        assertEquals(
            CreateAccount("Wallet", "wallet", Money(1_000, "USD"), 250, id(31), id(32), DefaultFee(amount = Money(200, "USD"))),
            add(rate = "2.5", fee = "2", bonusCategory = id(31), feeCategory = id(32)),
        )
        assertEquals(DefaultFee(basisPoints = 150), add(fee = "1.5%").defaultFee)
    }

    @Test
    fun aFixedFeeIsInTheCurrencyOfTheNewAccount() {
        assertEquals(DefaultFee(amount = Money(200, "JPY")), add(fee = "200", currency = "JPY").defaultFee)
    }

    @Test
    fun aBonusCategoryWithoutARateIsNotSent() {
        assertNull(add(bonusCategory = id(31)).bonusCategoryId)
        assertNull(add(rate = "  ", bonusCategory = id(31)).bonusCategoryId)
    }

    @Test
    fun aRateWithoutACategoryIsSentAsItIs() {
        val body = add(rate = "2.5")
        assertEquals(250L, body.inboundBonusBps)
        assertNull(body.bonusCategoryId)
    }

    @Test
    fun aFeeCategoryNeedsNoFee() {
        assertEquals(id(32), add(feeCategory = id(32)).feeCategoryId)
    }

    // ---- an edit

    private fun edit(row: app.ledgerline.android.mirror.AccountRow = withAll, change: (AccountForm) -> AccountForm): Pair<AccountForm, AccountCheck> {
        val form = change(accountFormFor(row, "USD"))
        return form to checkAccountForm(form)
    }

    private fun body(row: app.ledgerline.android.mirror.AccountRow = withAll, change: (AccountForm) -> AccountForm): UpdateAccount? {
        val (form, check) = edit(row, change)
        return updateAccountBody(row, form, check)
    }

    @Test
    fun anUntouchedFormWithSettingsSendsNothing() {
        val (form, check) = edit { it }
        assertFalse(form.changed(check))
        assertNull(updateAccountBody(withAll, form, check))
        assertTrue(settingsEdit(withAll, form, check).isEmpty)
    }

    @Test
    fun aChangeOfTheBasicsLeavesTheSettingsAlone() {
        assertEquals(UpdateAccount(3, name = "Cash"), body { it.copy(name = "Cash") })
        assertEquals(UpdateAccount(3, type = "savings"), body { it.copy(type = "savings") })
    }

    @Test
    fun aNewRateIsTheOnlyThingSent() {
        assertEquals(UpdateAccount(3, inboundBonusBps = Change.Set(300)), body { it.copy(bonusRate = "3") })
    }

    @Test
    fun aRateWrittenAnotherWayButEqualSendsNothing() {
        val (form, check) = edit { it.copy(bonusRate = "2.50") }
        assertFalse(form.changed(check))
        assertNull(updateAccountBody(withAll, form, check))
    }

    @Test
    fun clearingTheRateClearsItsCategoryToo() {
        assertEquals(
            UpdateAccount(3, inboundBonusBps = Change.Clear, bonusCategoryId = Change.Clear),
            body { it.copy(bonusRate = "") },
        )
    }

    @Test
    fun clearingTheRateOfAnAccountWithNoBonusCategoryClearsOnlyTheRate() {
        val row = accountRow(1, bonusBps = 250)
        assertEquals(UpdateAccount(3, inboundBonusBps = Change.Clear), body(row) { it.copy(bonusRate = "") })
    }

    @Test
    fun aNewRateWithACategoryChosenSendsBoth() {
        val row = accountRow(1)
        assertEquals(
            UpdateAccount(3, inboundBonusBps = Change.Set(250), bonusCategoryId = Change.Set(id(31))),
            body(row) { it.copy(bonusRate = "2.5", bonusCategoryId = id(31)) },
        )
    }

    @Test
    fun aNewBonusCategoryAloneIsSentAlone() {
        assertEquals(UpdateAccount(3, bonusCategoryId = Change.Set(id(33))), body { it.copy(bonusCategoryId = id(33)) })
    }

    @Test
    fun aCategoryChosenAndThenTheRateClearedSendsNothingNew() {
        val row = accountRow(1)
        val (form, check) = edit(row) { it.copy(bonusRate = "", bonusCategoryId = id(31)) }
        assertFalse(form.changed(check))
        assertNull(updateAccountBody(row, form, check))
    }

    @Test
    fun aFixedFeeIsSentInTheAccountsCurrency() {
        assertEquals(UpdateAccount(3, defaultFee = Change.Set(DefaultFee(amount = Money(350, "USD")))), body { it.copy(fee = "3.50") })
    }

    @Test
    fun aPercentageFeeIsSentAsBasisPoints() {
        assertEquals(UpdateAccount(3, defaultFee = Change.Set(DefaultFee(basisPoints = 150))), body { it.copy(fee = "1.5%") })
    }

    @Test
    fun aFeeWrittenAnotherWayButEqualSendsNothing() {
        assertNull(body { it.copy(fee = "2") })
        val percent = accountRow(1, feeBps = 150)
        assertNull(body(percent) { it.copy(fee = "1.50%") })
    }

    @Test
    fun clearingTheFeeIsAnExplicitClear() {
        assertEquals(UpdateAccount(3, defaultFee = Change.Clear), body { it.copy(fee = "  ") })
    }

    @Test
    fun aFixedFeeBecomingAPercentageAndBackAreChanges() {
        assertEquals(UpdateAccount(3, defaultFee = Change.Set(DefaultFee(basisPoints = 200))), body { it.copy(fee = "2%") })
        val percent = accountRow(1, feeBps = 200)
        assertEquals(UpdateAccount(3, defaultFee = Change.Set(DefaultFee(amount = Money(200, "USD")))), body(percent) { it.copy(fee = "2") })
    }

    @Test
    fun aFeeCategoryIsSetChangedAndCleared() {
        val row = accountRow(1)
        assertEquals(UpdateAccount(3, feeCategoryId = Change.Set(id(32))), body(row) { it.copy(feeCategoryId = id(32)) })
        assertEquals(UpdateAccount(3, feeCategoryId = Change.Set(id(34))), body { it.copy(feeCategoryId = id(34)) })
        assertEquals(UpdateAccount(3, feeCategoryId = Change.Clear), body { it.copy(feeCategoryId = null) })
    }

    @Test
    fun severalChangesAreSentTogetherWithTheVersion() {
        val sent = body(accountRow(1, version = 9)) { it.copy(name = "Cash", bonusRate = "1", fee = "5%", feeCategoryId = id(32)) }
        assertEquals(
            UpdateAccount(9, name = "Cash", inboundBonusBps = Change.Set(100), feeCategoryId = Change.Set(id(32)), defaultFee = Change.Set(DefaultFee(basisPoints = 500))),
            sent,
        )
    }

    @Test
    fun aChangedSettingMakesTheFormSaveable() {
        for (change in listOf<(AccountForm) -> AccountForm>(
            { it.copy(bonusRate = "3") }, { it.copy(bonusRate = "") }, { it.copy(bonusCategoryId = id(33)) },
            { it.copy(fee = "3") }, { it.copy(fee = "") }, { it.copy(feeCategoryId = null) },
        )) {
            val (form, check) = edit(change = change)
            assertTrue(form.changed(check))
        }
    }

    @Test
    fun aSettingThatCannotBeReadDoesNotCountAsAChange() {
        // The form is not sent while it has a problem; and it must not be described as changed by a guess.
        val (form, check) = edit { it.copy(bonusRate = "abc") }
        assertFalse(check.ok)
        assertTrue(settingsEdit(withAll, form, check).bonusBps == Change.Unchanged)
    }

    @Test
    fun aFeeThatCannotBeReadChangesNothingWhateverTheAccountHeld() {
        for (row in listOf(withAll, accountRow(1))) {
            val (form, check) = edit(row) { it.copy(fee = "abc") }
            assertFalse(check.ok)
            assertEquals(Change.Unchanged, settingsEdit(row, form, check).fee)
        }
    }
}
