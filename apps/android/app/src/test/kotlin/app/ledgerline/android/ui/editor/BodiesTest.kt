package app.ledgerline.android.ui.editor

import app.ledgerline.android.overlay.ShownEntry
import app.ledgerline.android.overlay.ShownSplit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BodiesTest {
    private val values = EntryValues("expense", "a1", "c1", "2026-10-22", -1_250, "USD", "Cafe", null, listOf("t1", "t2"), time = "09:00")
    private val before = ShownEntry(
        "e1", "a1", "c1", "expense", false, "2026-10-22", "09:00", -1_250, "USD", "Cafe", null, "cleared",
        listOf("t2", "t1"), "2026-10-22T09:00:00Z", null, unsent = false,
    )

    @Test
    fun aNewEntrySendsEveryFieldWithASignedAmount() {
        assertEquals(
            """{"accountId":"a1","categoryId":"c1","kind":"expense","date":"2026-10-22","time":null,"amount":{"amount":-1250,"currency":"USD"},"status":"cleared","payee":"Cafe","note":null,"tagIds":["t1","t2"]}""",
            entryCreateBody(values.copy(time = null)).toString(),
        )
    }

    @Test
    fun anEditSendsOnlyWhatChangedAndTagOrderDoesNotCount() {
        assertTrue(entryChanges(before, values).isEmpty())
        assertEquals("""{"payee":null}""", entryChanges(before, values.copy(payee = null)).toString())
        assertEquals(
            """{"kind":"income","amount":{"amount":1250,"currency":"USD"}}""",
            entryChanges(before, values.copy(kind = "income", amount = 1_250)).toString(),
        )
        assertEquals("""{"tagIds":["t1"]}""", entryChanges(before, values.copy(tagIds = listOf("t1"))).toString())
    }

    @Test
    fun aNewEntryIsClearedUnlessTheOwnerMarkedItPending() {
        assertTrue(entryCreateBody(values).toString().contains(""""status":"cleared""""))
        assertTrue(entryCreateBody(values.copy(status = "pending")).toString().contains(""""status":"pending""""))
    }

    @Test
    fun anEditSendsTheStatusOnlyWhenItChanged() {
        assertTrue(entryChanges(before, values.copy(status = "cleared")).isEmpty())
        assertEquals("""{"status":"pending"}""", entryChanges(before, values.copy(status = "pending")).toString())
        assertEquals("""{"status":"cleared"}""", entryChanges(before.copy(status = "pending"), values.copy(status = "cleared")).toString())
    }

    @Test
    fun aTimeIsSentWhenTheOwnerGaveOneAndOnlyWhenItChanged() {
        assertTrue(entryCreateBody(values.copy(time = "07:45")).toString().contains(""""date":"2026-10-22","time":"07:45","""))
        assertEquals("""{"time":"10:15"}""", entryChanges(before, values.copy(time = "10:15")).toString())
        assertEquals("""{"time":null}""", entryChanges(before, values.copy(time = null)).toString())
    }

    @Test
    fun aTransferSendsEveryField() {
        assertEquals(
            """{"fromAccountId":"a1","toAccountId":"a2","amount":{"amount":5000,"currency":"USD"},"date":"2026-10-22","time":null,"note":"rent"}""",
            transferBody(TransferValues("a1", "a2", 5_000, "USD", "2026-10-22", null, "rent")).toString(),
        )
    }

    @Test
    fun aTransferSendsItsTagsOnlyWhenItHasSome() {
        val values = TransferValues("a1", "a2", 5_000, "USD", "2026-10-22", null, "rent")
        assertEquals(
            """{"fromAccountId":"a1","toAccountId":"a2","amount":{"amount":5000,"currency":"USD"},"date":"2026-10-22","time":null,"note":"rent","tagIds":["t1","t2"]}""",
            transferBody(values.copy(tagIds = listOf("t1", "t2"))).toString(),
        )
        assertTrue(!transferBody(values).toString().contains("tagIds"))
    }

    @Test
    fun aTransferBetweenTwoCurrenciesSendsWhatArrivesRightAfterTheAmount() {
        val values = TransferValues("a1", "a2", 10_000, "EUR", "2026-10-22", null, null, receivedAmount = 8_915, receivedCurrency = "GBP")
        assertEquals(
            """{"fromAccountId":"a1","toAccountId":"a2","amount":{"amount":10000,"currency":"EUR"},"receivedAmount":{"amount":8915,"currency":"GBP"},"date":"2026-10-22","time":null,"note":null}""",
            transferBody(values).toString(),
        )
    }

    @Test
    fun aRateTypedByHandIsSentAfterWhatArrivesAndNeverOtherwise() {
        val values = TransferValues("a1", "a2", 10_000, "EUR", "2026-10-22", null, null, receivedAmount = 8_915, receivedCurrency = "GBP", fxRate = "1.1111111111")
        assertEquals(
            """{"fromAccountId":"a1","toAccountId":"a2","amount":{"amount":10000,"currency":"EUR"},"receivedAmount":{"amount":8915,"currency":"GBP"},"fxRate":"1.1111111111","date":"2026-10-22","time":null,"note":null}""",
            transferBody(values).toString(),
        )
        assertTrue(!transferBody(values.copy(fxRate = null)).toString().contains("fxRate"))
    }

    @Test
    fun aTransferInOneCurrencyHasNoReceivedAmountOrRate() {
        val body = transferBody(TransferValues("a1", "a2", 5_000, "USD", "2026-10-22", null, null)).toString()
        assertTrue(!body.contains("receivedAmount"))
        assertTrue(!body.contains("fxRate"))
    }

    @Test
    fun anUpdateOfATransferBetweenTwoCurrenciesCarriesTheSameFields() {
        val values = TransferValues("a1", "a2", 10_000, "EUR", "2026-10-22", null, null, tagIds = listOf("t1"), receivedAmount = 8_915, receivedCurrency = "GBP")
        assertTrue(transferBody(values, includeTags = true).toString().contains(""""receivedAmount":{"amount":8915,"currency":"GBP"}"""))
    }

    @Test
    fun anUpdateLeavesTheTagsOutToKeepThemOrSendsAnEmptyListToClearThem() {
        val values = TransferValues("a1", "a2", 5_000, "USD", "2026-10-22", null, null, tagIds = listOf("t1"))
        assertTrue(!transferBody(values, includeTags = false).toString().contains("tagIds"))
        assertTrue(transferBody(values.copy(tagIds = emptyList()), includeTags = true).toString().endsWith(""","tagIds":[]}"""))
    }

    private val lines = listOf(SplitValues(null, "c1", -750, "lunch"), SplitValues(null, "c2", -500, null))
    private val splitValues = values.copy(categoryId = null, amount = -1_250, splits = lines)
    private val splitBefore = before.copy(
        categoryId = null, isSplit = true,
        splits = listOf(ShownSplit("s1", "c1", -750, "lunch"), ShownSplit("s2", "c2", -500, null)),
    )
    private val savedLines = listOf(SplitValues("s1", "c1", -750, "lunch"), SplitValues("s2", "c2", -500, null))

    @Test
    fun aNewSplitEntrySendsNoCategoryAndItsLines() {
        assertEquals(
            """{"accountId":"a1","categoryId":null,"kind":"expense","date":"2026-10-22","time":"09:00","amount":{"amount":-1250,"currency":"USD"},"status":"cleared","payee":"Cafe","note":null,"tagIds":["t1","t2"],"splits":[{"categoryId":"c1","amount":{"amount":-750,"currency":"USD"},"note":"lunch"},{"categoryId":"c2","amount":{"amount":-500,"currency":"USD"},"note":null}]}""",
            entryCreateBody(splitValues.copy(categoryId = "ignored")).toString(),
        )
    }

    @Test
    fun aNewEntryNeverSendsALineId() {
        assertTrue(!entryCreateBody(splitValues.copy(splits = savedLines)).toString().contains("\"id\""))
    }

    @Test
    fun anEntryWithOneCategoryHasNoSplitsKey() {
        assertTrue(!entryCreateBody(values).toString().contains("splits"))
    }

    @Test
    fun splittingAnEntryDropsItsCategoryAndSendsTheLines() {
        assertEquals(
            """{"categoryId":null,"splits":[{"categoryId":"c1","amount":{"amount":-750,"currency":"USD"},"note":"lunch"},{"categoryId":"c2","amount":{"amount":-500,"currency":"USD"},"note":null}]}""",
            entryChanges(before, splitValues).toString(),
        )
    }

    @Test
    fun linesThatDidNotChangeSendNothing() {
        assertTrue(entryChanges(splitBefore, splitValues.copy(splits = savedLines)).isEmpty())
    }

    @Test
    fun anEditedLineSendsAllLinesWithTheIdsOfTheOnesKept() {
        val edited = listOf(SplitValues("s1", "c1", -700, "lunch"), SplitValues("s2", "c2", -550, null))
        assertEquals(
            """{"splits":[{"id":"s1","categoryId":"c1","amount":{"amount":-700,"currency":"USD"},"note":"lunch"},{"id":"s2","categoryId":"c2","amount":{"amount":-550,"currency":"USD"},"note":null}]}""",
            entryChanges(splitBefore, splitValues.copy(splits = edited)).toString(),
        )
    }

    @Test
    fun aNewLineHasNoIdAndARemovedLineIsLeftOut() {
        val changed = listOf(SplitValues("s1", "c1", -750, "lunch"), SplitValues(null, "c3", -500, null))
        assertEquals(
            """{"splits":[{"id":"s1","categoryId":"c1","amount":{"amount":-750,"currency":"USD"},"note":"lunch"},{"categoryId":"c3","amount":{"amount":-500,"currency":"USD"},"note":null}]}""",
            entryChanges(splitBefore, splitValues.copy(splits = changed)).toString(),
        )
    }

    @Test
    fun aChangeOfOtherFieldsOnASplitEntryLeavesTheLinesAlone() {
        assertEquals("""{"payee":"Bakery"}""", entryChanges(splitBefore, splitValues.copy(splits = savedLines, payee = "Bakery")).toString())
    }

    @Test
    fun aChangeOfKindSendsTheLinesAgainWithTheirNewSign() {
        val income = listOf(SplitValues("s1", "c9", 750, "lunch"), SplitValues("s2", "c8", 500, null))
        val changes = entryChanges(splitBefore, splitValues.copy(kind = "income", amount = 1_250, splits = income)).toString()
        assertTrue(changes.contains(""""kind":"income""""))
        assertTrue(changes.contains(""""splits":[{"id":"s1","categoryId":"c9","amount":{"amount":750"""))
    }

    @Test
    fun unsplittingSendsTheCategoryAndANullForTheLines() {
        assertEquals(
            """{"categoryId":"c1","splits":null}""",
            entryChanges(splitBefore, values.copy(splits = null)).toString(),
        )
    }

    @Test
    fun aLineNoteCountsAsAChange() {
        val noted = savedLines.map { it.copy(note = "x") }
        assertTrue(entryChanges(splitBefore, splitValues.copy(splits = noted)).toString().contains("\"note\":\"x\""))
    }

    private fun leg(id: String, account: String, amount: Long, currency: String, tags: List<String> = emptyList()) = ShownEntry(
        id, account, null, "transfer", false, "2026-10-22", "08:30", amount, currency, null, "rent", "cleared", tags, "2026-10-22T09:00:00Z", "t9", unsent = false,
    )

    @Test
    fun aTagsOnlyChangeSendsTheWholeTransferAsItIsWithTheNewTags() {
        assertEquals(
            """{"fromAccountId":"a1","toAccountId":"a2","amount":{"amount":700,"currency":"USD"},"date":"2026-10-22","time":"08:30","note":"rent","tagIds":["t1"]}""",
            transferTagsBody(leg("f", "a1", -700, "USD"), leg("t", "a2", 700, "USD"), listOf("t1")).toString(),
        )
    }

    @Test
    fun aTagsOnlyChangeOfAnotherCurrencyTransferSendsTheReceivedAmountAndNoRate() {
        val body = transferTagsBody(leg("f", "a1", -1_000, "USD"), leg("t", "a3", 150_000, "JPY"), emptyList()).toString()
        assertEquals(
            """{"fromAccountId":"a1","toAccountId":"a3","amount":{"amount":1000,"currency":"USD"},"receivedAmount":{"amount":150000,"currency":"JPY"},"date":"2026-10-22","time":"08:30","note":"rent","tagIds":[]}""",
            body,
        )
        assertTrue(!body.contains("fxRate") && !body.contains("fee") && !body.contains("bonus"))
    }
}
