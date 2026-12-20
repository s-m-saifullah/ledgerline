package app.ledgerline.android.ui.clients

import app.ledgerline.android.ui.design.Choice
import app.ledgerline.api.Money
import app.ledgerline.api.PaymentTip
import app.ledgerline.api.ServicePayment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a copy of a service, a payment and a receipt keeps, and when a payment row offers one (ADR 0058, part 4). */
class ClientDuplicateTest {
    private val client = ServiceClient("northwind-design", "Northwind Design")
    private val logo = service("Logo refresh", 45_000, due = "2026-10-10", time = "09:30", id = "logo")
    private val accounts = listOf(Choice("a1", "Checking", "USD"), Choice("a2", "Euro account", "EUR"))
    private val categories = listOf(Choice("c-income", "Freelance"), Choice("c-tip", "Tips"))

    private fun paymentOf(
        service: app.ledgerline.api.Service = logo,
        account: String = "a1",
        category: String? = "c-income",
        receipt: String? = null,
        tip: PaymentTip? = null,
    ): ServicePayment {
        val base = payment(service, 20_000, time = "11:00", note = "first part")
        // A payment is in its service's currency (the shared fixture always writes dollars).
        return base.copy(receiptId = receipt, tip = tip, amount = Money(20_000, service.amount.currency), transaction = base.transaction.copy(accountId = account, categoryId = category))
    }

    private val target = PaymentTarget("logo", 1, "Logo refresh", "Northwind Design", "USD", 45_000)
    private val receiptTarget = ReceiptTarget("northwind-design", "Northwind Design", listOf(Money(45_000, "USD"), Money(8_000, "EUR")))

    // The service

    @Test
    fun aServiceCopyKeepsTheDescriptionAndTheCurrencyForTheSameClient() {
        val euro = service("Print layout", 12_000, currency = "EUR", due = "2026-10-10", time = "09:30")
        val form = duplicateServiceForm(client, euro, "2026-11-11")
        assertEquals(client, form.client)
        assertEquals("Print layout", form.description)
        assertEquals("EUR", form.currency)
        assertTrue(form.duplicating)
    }

    @Test
    fun aServiceCopyStartsWithNoAmountTodaysDateNoTimeNoDueDateAndIsNotAnEdit() {
        val form = duplicateServiceForm(client, logo, "2026-11-11")
        assertEquals("", form.amount)
        assertEquals("2026-11-11", form.serviceDate)
        assertNull(form.serviceTime)
        assertNull(form.dueDate)
        assertNull(form.editing)
        assertEquals("", form.hours)
        assertEquals("", form.hourlyRate)
    }

    @Test
    fun aServiceCopyNeedsAnAmountBeforeItCanBeSaved() {
        val form = duplicateServiceForm(client, logo, "2026-11-11")
        assertEquals(listOf(ServiceProblem.AmountMissing), form.problems())
        assertNull(form.request())
        val ready = form.copy(amount = "450.00").request()!!
        assertEquals("northwind-design", ready.contactId)
        assertEquals("Logo refresh", ready.description)
    }

    @Test
    fun aWrittenOffServiceCanBeCopiedToo() {
        val off = service("Old job", 9_000, writtenOff = 9_000)
        assertEquals("Old job", duplicateServiceForm(client, off, "2026-11-11").description)
    }

    @Test
    fun anOrdinaryServiceFormIsNotACopy() {
        assertFalse(ServiceForm.forClient(client, "2026-11-11").duplicating)
        assertFalse(ServiceForm.forEditing(client, logo).duplicating)
        assertFalse(PaymentForm.forService(target, "2026-11-11").duplicating)
        assertFalse(ReceiptForm.forClient(receiptTarget, "2026-11-11").duplicating)
    }

    // The payment

    @Test
    fun aPaymentCopyKeepsTheAccountTheCategoryAndTheTipCategoryButNoAmount() {
        val tip = PaymentTip("tx-tip", Money(500, "USD"), "c-tip", null)
        val form = duplicatePaymentForm(target, paymentOf(tip = tip), "2026-11-11", accounts, categories)
        assertEquals("a1", form.accountId)
        assertEquals("USD", form.accountCurrency)
        assertEquals("c-income", form.categoryId)
        assertEquals("c-tip", form.tipCategoryId)
        assertTrue(form.duplicating)
        assertEquals("", form.amount)
        assertEquals("", form.tipAmount)
        assertEquals("", form.received)
        assertEquals("", form.rateTyped)
    }

    @Test
    fun aPaymentCopyStartsTodayWithNoTimeAndNoNoteForTheSameService() {
        val form = duplicatePaymentForm(target, paymentOf(), "2026-11-11", accounts, categories)
        assertEquals("2026-11-11", form.date)
        assertNull(form.time)
        assertEquals("", form.note)
        assertEquals(target, form.target)
    }

    @Test
    fun aPaymentCopyDoesNotStartWithWhatIsOutstanding() {
        assertEquals("", duplicatePaymentForm(target, paymentOf(), "2026-11-11", accounts, categories).amount)
        assertEquals("450.00", PaymentForm.forService(target, "2026-11-11").amount)
    }

    @Test
    fun aPaymentCopyTakesTheCurrencyOfItsAccount() {
        val form = duplicatePaymentForm(target, paymentOf(account = "a2"), "2026-11-11", accounts, categories)
        assertEquals("a2", form.accountId)
        assertEquals("EUR", form.accountCurrency)
    }

    @Test
    fun anAccountThatIsNoLongerOfferedIsLeftEmpty() {
        val form = duplicatePaymentForm(target, paymentOf(account = "gone"), "2026-11-11", accounts, categories)
        assertNull(form.accountId)
        assertNull(form.accountCurrency)
    }

    @Test
    fun aCategoryThatIsNoLongerOfferedIsLeftEmptyAndOnlyThatOne() {
        val tip = PaymentTip("tx-tip", Money(500, "USD"), "c-tip", null)
        val noCategory = duplicatePaymentForm(target, paymentOf(category = "gone", tip = tip), "2026-11-11", accounts, categories)
        assertNull(noCategory.categoryId)
        assertEquals("c-tip", noCategory.tipCategoryId)
        val noTip = duplicatePaymentForm(target, paymentOf(tip = tip), "2026-11-11", accounts, categories.filter { it.id != "c-tip" })
        assertEquals("c-income", noTip.categoryId)
        assertNull(noTip.tipCategoryId)
    }

    @Test
    fun aPaymentWithoutACategoryOrATipLeavesThemEmpty() {
        val form = duplicatePaymentForm(target, paymentOf(category = null), "2026-11-11", accounts, categories)
        assertNull(form.categoryId)
        assertNull(form.tipCategoryId)
    }

    @Test
    fun aTipThatWasDeletedIsNotCopied() {
        val gone = PaymentTip("tx-tip", Money(500, "USD"), "c-tip", "2026-10-06T00:00:00.000Z")
        assertNull(duplicatePaymentForm(target, paymentOf(tip = gone), "2026-11-11", accounts, categories).tipCategoryId)
    }

    // The receipt

    @Test
    fun aReceiptCopyKeepsTheAccountTheCategoryAndTheTipCategoryButNoAmount() {
        val tip = PaymentTip("tx-tip", Money(500, "USD"), "c-tip", null)
        val form = duplicateReceiptForm(receiptTarget, paymentOf(receipt = "r1", tip = tip), "2026-11-11", accounts, categories)
        assertEquals("a1", form.accountId)
        assertEquals("USD", form.accountCurrency)
        assertEquals("c-income", form.categoryId)
        assertEquals("c-tip", form.tipCategoryId)
        assertTrue(form.duplicating)
        assertEquals("", form.amount)
        assertEquals("", form.received)
        assertEquals("", form.tipAmount)
        assertEquals("2026-11-11", form.date)
        assertNull(form.time)
        assertEquals("", form.note)
        assertEquals(receiptTarget, form.target)
    }

    @Test
    fun aReceiptCopyKeepsItsCurrencyWhileTheClientStillOwesInIt() {
        val euros = service("Print layout", 12_000, currency = "EUR")
        val form = duplicateReceiptForm(receiptTarget, paymentOf(service = euros, receipt = "r1"), "2026-11-11", accounts, categories)
        assertEquals("EUR", form.currency)
    }

    @Test
    fun aReceiptCopyStartsOnTheCurrencyTheyOweWhenTheOldOneIsSettled() {
        val pounds = service("Old job", 12_000, currency = "GBP")
        val form = duplicateReceiptForm(receiptTarget, paymentOf(service = pounds, receipt = "r1"), "2026-11-11", accounts, categories)
        assertEquals("USD", form.currency)
    }

    @Test
    fun aReceiptCopyLeavesWhatIsNoLongerOfferedEmpty() {
        val form = duplicateReceiptForm(receiptTarget, paymentOf(account = "gone", category = "gone", receipt = "r1"), "2026-11-11", accounts, categories)
        assertNull(form.accountId)
        assertNull(form.accountCurrency)
        assertNull(form.categoryId)
    }

    // When a payment row offers a copy

    @Test
    fun aPaymentOfAServiceWithSomethingOutstandingOffersANewPayment() {
        val partly = service("Logo refresh", 45_000, received = 20_000)
        assertEquals(RowCopy.Payment, rowCopy(partly, paymentOf(partly), clientOwes = true))
    }

    @Test
    fun aPaymentOfAServicePaidInFullOffersNothing() {
        val paid = service("Logo refresh", 45_000, received = 45_000)
        assertEquals(RowCopy.None, rowCopy(paid, paymentOf(paid), clientOwes = true))
    }

    @Test
    fun aPaymentOfAWrittenOffServiceOffersNothing() {
        val off = service("Logo refresh", 45_000, received = 10_000, writtenOff = 35_000)
        assertEquals(RowCopy.None, rowCopy(off, paymentOf(off), clientOwes = true))
    }

    @Test
    fun aPaymentOfAnUnpaidServiceOffersANewPaymentEvenWhenTheClientOwesNothingElse() {
        // The rule for a payment is its own service; what the whole client owes is not asked.
        assertEquals(RowCopy.Payment, rowCopy(logo, paymentOf(), clientOwes = false))
    }

    @Test
    fun aPaymentThatBelongsToAReceiptOffersANewReceiptWhileTheClientOwesSomething() {
        val paid = service("Logo refresh", 45_000, received = 45_000)
        assertEquals(RowCopy.Receipt, rowCopy(paid, paymentOf(paid, receipt = "r1"), clientOwes = true))
        assertEquals(RowCopy.Receipt, rowCopy(logo, paymentOf(receipt = "r1"), clientOwes = true))
    }

    @Test
    fun aReceiptPaymentOffersNothingWhenTheClientOwesNothing() {
        // Its own service having something outstanding does not matter here; a receipt follows the client.
        assertEquals(RowCopy.None, rowCopy(logo, paymentOf(receipt = "r1"), clientOwes = false))
    }
}
