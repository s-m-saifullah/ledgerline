package app.ledgerline.android.overlay

import app.ledgerline.android.outbox.OutboxRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** How changes not yet sent are laid over the mirror (pure, no database). */
class OverlayTest {
    private var seq = 0L

    private fun change(type: String, entityId: String, body: String, editedAt: String = "2026-10-22T10:00:00Z"): OutboxRow {
        val (kind, action) = type.split(".")
        return OutboxRow("m${++seq}", "l", seq, kind, action, entityId, null, editedAt, body, false, OutboxRow.Pending, null, null, null)
    }

    private fun mirrored(
        id: String,
        account: String = "checking",
        amount: Long = -1_000,
        status: String = "cleared",
        transferId: String? = null,
        kind: String = "expense",
        tags: List<String> = emptyList(),
    ) = ShownEntry(
        id, account, if (kind == "transfer") null else "food", kind, false, "2026-10-20", null, amount, "USD", "Shop", null,
        status, tags, "2026-10-20T09:00:00.000Z", transferId, unsent = false,
    )

    @Test
    fun aNewEntryAppearsWithItsFieldsAndIsMarkedUnsent() {
        val shown = Overlay.apply(
            emptyList(),
            listOf(
                change(
                    "transaction.create", "e1",
                    """{"accountId":"cash","categoryId":"food","kind":"expense","date":"2026-10-22","amount":{"amount":-450,"currency":"USD"},"payee":"Cafe","tagIds":["t1"]}""",
                ),
            ),
        )
        val entry = shown.getValue("e1")!!
        assertEquals("cash", entry.accountId)
        assertEquals(-450L, entry.amount)
        assertEquals("cleared", entry.status)
        assertEquals(listOf("t1"), entry.tagIds)
        assertTrue(entry.unsent)
    }

    @Test
    fun anEditChangesOnlyWhatItSendsAndANullClearsAField() {
        val shown = Overlay.apply(
            listOf(mirrored("e1", tags = listOf("t1"))),
            listOf(change("transaction.update", "e1", """{"payee":null,"amount":{"amount":-2000,"currency":"USD"},"status":"pending"}""")),
        )
        val entry = shown.getValue("e1")!!
        assertNull(entry.payee)
        assertEquals(-2_000L, entry.amount)
        assertEquals("pending", entry.status)
        assertEquals("food", entry.categoryId)
        assertEquals(listOf("t1"), entry.tagIds)
        assertTrue(entry.unsent)
    }

    @Test
    fun aDeleteHidesTheEntryAndAChangeToAnEntryThePhoneLacksIsIgnored() {
        val shown = Overlay.apply(
            listOf(mirrored("e1")),
            listOf(change("transaction.delete", "e1", "{}"), change("transaction.update", "unknown", """{"payee":"x"}""")),
        )
        assertTrue("e1" in shown)
        assertNull(shown["e1"])
        assertTrue("unknown" !in shown)
    }

    private val splitBody = """"splits":[{"categoryId":"food","amount":{"amount":-700,"currency":"USD"},"note":"lunch"},{"categoryId":"fun","amount":{"amount":-300,"currency":"USD"},"note":null}]"""

    private fun splitMirrored() = mirrored("e1").copy(
        categoryId = null, isSplit = true,
        splits = listOf(ShownSplit("s1", "food", -700, "lunch"), ShownSplit("s2", "fun", -300, null)),
    )

    @Test
    fun aNewSplitEntryShowsItsLinesAndNoCategory() {
        val entry = Overlay.apply(
            emptyList(),
            listOf(change("transaction.create", "e1", """{"accountId":"cash","categoryId":null,"kind":"expense","date":"2026-10-22","amount":{"amount":-1000,"currency":"USD"},$splitBody}""")),
        ).getValue("e1")!!
        assertTrue(entry.isSplit)
        assertNull(entry.categoryId)
        assertEquals(listOf(ShownSplit(null, "food", -700, "lunch"), ShownSplit(null, "fun", -300, null)), entry.splits)
    }

    @Test
    fun anEntryWithoutSplitsHasNone() {
        val entry = Overlay.apply(
            emptyList(),
            listOf(change("transaction.create", "e1", """{"accountId":"cash","categoryId":"food","kind":"expense","date":"2026-10-22","amount":{"amount":-1000,"currency":"USD"}}""")),
        ).getValue("e1")!!
        assertTrue(!entry.isSplit)
        assertEquals(emptyList<ShownSplit>(), entry.splits)
    }

    @Test
    fun splittingAnEntryTurnsItsCategoryIntoLines() {
        val entry = Overlay.apply(listOf(mirrored("e1")), listOf(change("transaction.update", "e1", """{"categoryId":null,$splitBody}""")))
            .getValue("e1")!!
        assertTrue(entry.isSplit)
        assertNull(entry.categoryId)
        assertEquals(listOf("food", "fun"), entry.splits.map { it.categoryId })
    }

    @Test
    fun anEditThatSendsLinesReplacesThemWithTheirIds() {
        val entry = Overlay.apply(
            listOf(splitMirrored()),
            listOf(change("transaction.update", "e1", """{"splits":[{"id":"s1","categoryId":"food","amount":{"amount":-900,"currency":"USD"},"note":null}]}""")),
        ).getValue("e1")!!
        assertEquals(listOf(ShownSplit("s1", "food", -900, null)), entry.splits)
        assertTrue(entry.isSplit)
    }

    @Test
    fun anEditThatLeavesTheLinesOutKeepsThem() {
        val entry = Overlay.apply(listOf(splitMirrored()), listOf(change("transaction.update", "e1", """{"payee":"Bakery"}"""))).getValue("e1")!!
        assertEquals(splitMirrored().splits, entry.splits)
        assertTrue(entry.isSplit)
        assertNull(entry.categoryId)
        assertEquals("Bakery", entry.payee)
    }

    @Test
    fun unsplittingGivesTheCategoryBackAndNoLines() {
        val entry = Overlay.apply(listOf(splitMirrored()), listOf(change("transaction.update", "e1", """{"categoryId":"food","splits":null}""")))
            .getValue("e1")!!
        assertTrue(!entry.isSplit)
        assertEquals("food", entry.categoryId)
        assertEquals(emptyList<ShownSplit>(), entry.splits)
    }

    @Test
    fun aSecondEditOfAnUnsentSplitSeesTheFirstOnesLines() {
        val shown = Overlay.apply(
            listOf(mirrored("e1")),
            listOf(
                change("transaction.update", "e1", """{"categoryId":null,$splitBody}"""),
                change("transaction.update", "e1", """{"note":"later"}"""),
            ),
        ).getValue("e1")!!
        assertEquals(2, shown.splits.size)
        assertEquals("later", shown.note)
    }

    @Test
    fun aNewTransferShowsBothLegs() {
        val shown = Overlay.apply(
            emptyList(),
            listOf(change("transfer.create", "t9", """{"fromAccountId":"checking","toAccountId":"cash","amount":{"amount":5000,"currency":"USD"},"date":"2026-10-22"}""")),
        )
        assertEquals(-5_000L, shown.getValue(unsentLegId("t9", "from"))!!.amount)
        assertEquals("checking", shown.getValue(unsentLegId("t9", "from"))!!.accountId)
        assertEquals(5_000L, shown.getValue(unsentLegId("t9", "to"))!!.amount)
        assertEquals("cash", shown.getValue(unsentLegId("t9", "to"))!!.accountId)
    }

    @Test
    fun aNewTransferBetweenTwoCurrenciesShowsWhatArrivesOnTheReceivingLeg() {
        val shown = Overlay.apply(
            emptyList(),
            listOf(change("transfer.create", "t9", """{"fromAccountId":"euros","toAccountId":"pounds","amount":{"amount":10000,"currency":"EUR"},"receivedAmount":{"amount":8915,"currency":"GBP"},"date":"2026-10-22"}""")),
        )
        val from = shown.getValue(unsentLegId("t9", "from"))!!
        val to = shown.getValue(unsentLegId("t9", "to"))!!
        assertEquals(Triple("euros", -10_000L, "EUR"), Triple(from.accountId, from.amount, from.currency))
        assertEquals(Triple("pounds", 8_915L, "GBP"), Triple(to.accountId, to.amount, to.currency))
    }

    @Test
    fun aNewTransferCarriesATypedRateOnTheSendingLegOnly() {
        val shown = Overlay.apply(
            emptyList(),
            listOf(change("transfer.create", "t9", """{"fromAccountId":"euros","toAccountId":"pounds","amount":{"amount":10000,"currency":"EUR"},"receivedAmount":{"amount":8600,"currency":"GBP"},"fxRate":"1.1111111111","date":"2026-10-22"}""")),
        )
        assertEquals("1.1111111111", shown.getValue(unsentLegId("t9", "from"))!!.fxRate)
        assertEquals(null, shown.getValue(unsentLegId("t9", "to"))!!.fxRate)
        val without = Overlay.apply(
            emptyList(),
            listOf(change("transfer.create", "t9", """{"fromAccountId":"euros","toAccountId":"pounds","amount":{"amount":10000,"currency":"EUR"},"date":"2026-10-22"}""")),
        )
        assertEquals(null, without.getValue(unsentLegId("t9", "from"))!!.fxRate)
    }

    private val withExtras = """{"fromAccountId":"checking","toAccountId":"cash","amount":{"amount":10000,"currency":"USD"},"date":"2026-10-22","time":"09:30",%s}"""

    @Test
    fun aNewTransfersFixedFeeShowsAsAnExpenseInTheSendingAccountThatIsMarkedUnsentAndLinked() {
        val shown = Overlay.apply(
            emptyList(),
            listOf(change("transfer.create", "t9", withExtras.format(""""fee":{"amount":{"amount":150,"currency":"USD"},"categoryId":"fees"}"""))),
        )
        val fee = shown.getValue(unsentLegId("t9", "fee"))!!
        assertEquals("expense", fee.kind)
        assertEquals("checking", fee.accountId)
        assertEquals("fees", fee.categoryId)
        assertEquals(-150L, fee.amount)
        assertEquals("USD", fee.currency)
        assertEquals("2026-10-22", fee.date)
        assertEquals("09:30", fee.time)
        assertEquals("cleared", fee.status)
        assertNull(fee.transferId)
        assertTrue(fee.unsent)
        assertTrue(fee.linked)
        assertEquals(3, shown.size)
    }

    @Test
    fun aPercentageFeeIsWorkedOutFromTheAmountSentLikeTheServerDoes() {
        val shown = Overlay.apply(
            emptyList(),
            listOf(change("transfer.create", "t9", withExtras.format(""""fee":{"basisPoints":125,"categoryId":"fees"}"""))),
        )
        assertEquals(-125L, shown.getValue(unsentLegId("t9", "fee"))!!.amount)
    }

    @Test
    fun aPercentageFeeIsNotTheBasisPointsThemselvesAndTheExtrasCarryNoTags() {
        val body = """{"fromAccountId":"checking","toAccountId":"cash","amount":{"amount":20000,"currency":"USD"},"date":"2026-10-22","tagIds":["x"],"fee":{"basisPoints":125,"categoryId":"fees"},"bonus":{"amount":{"amount":250,"currency":"USD"},"categoryId":"bonus"}}"""
        val shown = Overlay.apply(emptyList(), listOf(change("transfer.create", "t9", body)))
        val fee = shown.getValue(unsentLegId("t9", "fee"))!!
        assertEquals(-250L, fee.amount)
        assertEquals(emptyList<String>(), fee.tagIds)
        assertEquals(emptyList<String>(), shown.getValue(unsentLegId("t9", "bonus"))!!.tagIds)
        assertEquals(listOf("x"), shown.getValue(unsentLegId("t9", "from"))!!.tagIds)
    }

    @Test
    fun aNewTransfersBonusShowsAsIncomeInTheReceivingAccountInItsOwnCurrency() {
        val body = """{"fromAccountId":"euros","toAccountId":"pounds","amount":{"amount":10000,"currency":"EUR"},"receivedAmount":{"amount":8915,"currency":"GBP"},"date":"2026-10-22","bonus":{"amount":{"amount":250,"currency":"GBP"},"categoryId":"bonus"}}"""
        val shown = Overlay.apply(emptyList(), listOf(change("transfer.create", "t9", body)))
        val bonus = shown.getValue(unsentLegId("t9", "bonus"))!!
        assertEquals("income", bonus.kind)
        assertEquals("pounds", bonus.accountId)
        assertEquals("bonus", bonus.categoryId)
        assertEquals(250L, bonus.amount)
        assertEquals("GBP", bonus.currency)
        assertNull(bonus.transferId)
        assertTrue(bonus.linked)
        assertTrue(bonus.unsent)
    }

    @Test
    fun aTransferWithNeitherShowsOnlyItsTwoLegs() {
        val shown = Overlay.apply(emptyList(), listOf(change("transfer.create", "t9", withExtras.format(""""note":null"""))))
        assertEquals(setOf(unsentLegId("t9", "from"), unsentLegId("t9", "to")), shown.keys)
    }

    @Test
    fun theFeeAndTheBonusMoveTheirAccountsBalancesUntilTheTransferIsSent() {
        val body = """{"fromAccountId":"checking","toAccountId":"cash","amount":{"amount":10000,"currency":"USD"},"date":"2026-10-22","fee":{"amount":{"amount":150,"currency":"USD"},"categoryId":"fees"},"bonus":{"amount":{"amount":250,"currency":"USD"},"categoryId":"bonus"}}"""
        val shown = Overlay.apply(emptyList(), listOf(change("transfer.create", "t9", body)))
        assertEquals(mapOf("checking" to -10_150L, "cash" to 10_250L), balanceChanges(emptyList(), shown))
    }

    private fun savedLegs(rate: String? = "1.08") = listOf(
        mirrored("a", account = "euros", amount = -10_000, transferId = "t9", kind = "transfer").copy(currency = "EUR", fxRate = rate),
        mirrored("b", account = "pounds", amount = 8_600, transferId = "t9", kind = "transfer").copy(currency = "GBP"),
    )

    private val editBody = """"fromAccountId":"euros","toAccountId":"pounds","amount":{"amount":12000,"currency":"EUR"},"receivedAmount":{"amount":10300,"currency":"GBP"},"date":"2026-10-21","time":null,"note":null"""

    @Test
    fun aTransferEditThatSendsARateReplacesTheSavedOneAndOneThatDoesNotKeepsIt() {
        val typed = Overlay.apply(savedLegs(), listOf(change("transfer.update", "t9", "{$editBody,\"fxRate\":\"1.1\"}")))
        assertEquals("1.1", typed.getValue("a")!!.fxRate)
        assertEquals(null, typed.getValue("b")!!.fxRate)
        val kept = Overlay.apply(savedLegs(), listOf(change("transfer.update", "t9", "{$editBody}")))
        assertEquals("1.08", kept.getValue("a")!!.fxRate)
        assertEquals(null, kept.getValue("b")!!.fxRate)
    }

    @Test
    fun aTransferEditInAnotherSentCurrencyDropsTheSavedRate() {
        val body = """{"fromAccountId":"yen","toAccountId":"pounds","amount":{"amount":1500000,"currency":"JPY"},"receivedAmount":{"amount":8600,"currency":"GBP"},"date":"2026-10-21","time":null,"note":null}"""
        val shown = Overlay.apply(savedLegs(), listOf(change("transfer.update", "t9", body)))
        assertEquals(null, shown.getValue("a")!!.fxRate)
    }

    @Test
    fun aTransferEditMovesBothLegsAndADeleteHidesThem() {
        val legs = listOf(
            mirrored("a", account = "checking", amount = -100, transferId = "t9", kind = "transfer"),
            mirrored("b", account = "cash", amount = 100, transferId = "t9", kind = "transfer"),
        )
        val edited = Overlay.apply(
            legs,
            listOf(change("transfer.update", "t9", """{"fromAccountId":"savings","toAccountId":"cash","amount":{"amount":700,"currency":"USD"},"date":"2026-10-21","time":null,"note":"rent"}""")),
        )
        assertEquals("savings" to -700L, edited.getValue("a")!!.let { it.accountId to it.amount })
        assertEquals("cash" to 700L, edited.getValue("b")!!.let { it.accountId to it.amount })
        assertEquals("rent", edited.getValue("b")!!.note)
        val deleted = Overlay.apply(legs, listOf(change("transfer.delete", "t9", "{}")))
        assertNull(deleted["a"])
        assertNull(deleted["b"])
    }

    @Test
    fun aNewTransferShowsItsTagsOnBothLegs() {
        val shown = Overlay.apply(
            emptyList(),
            listOf(change("transfer.create", "t9", """{"fromAccountId":"checking","toAccountId":"cash","amount":{"amount":5000,"currency":"USD"},"date":"2026-10-22","tagIds":["x","y"]}""")),
        )
        assertEquals(listOf("x", "y"), shown.getValue(unsentLegId("t9", "from"))!!.tagIds)
        assertEquals(listOf("x", "y"), shown.getValue(unsentLegId("t9", "to"))!!.tagIds)
    }

    @Test
    fun aTransferEditThatLeavesTheTagsOutKeepsThemAndOneThatSendsThemReplacesThemOnBothLegs() {
        val legs = listOf(
            mirrored("a", account = "checking", amount = -100, transferId = "t9", kind = "transfer", tags = listOf("old")),
            mirrored("b", account = "cash", amount = 100, transferId = "t9", kind = "transfer", tags = listOf("old")),
        )
        val body = """"fromAccountId":"checking","toAccountId":"cash","amount":{"amount":100,"currency":"USD"},"date":"2026-10-21","time":null,"note":null"""
        val kept = Overlay.apply(legs, listOf(change("transfer.update", "t9", "{$body}")))
        assertEquals(listOf("old"), kept.getValue("a")!!.tagIds)
        assertEquals(listOf("old"), kept.getValue("b")!!.tagIds)
        val replaced = Overlay.apply(legs, listOf(change("transfer.update", "t9", """{$body,"tagIds":["n1","n2"]}""")))
        assertEquals(listOf("n1", "n2"), replaced.getValue("a")!!.tagIds)
        assertEquals(listOf("n1", "n2"), replaced.getValue("b")!!.tagIds)
        val cleared = Overlay.apply(legs, listOf(change("transfer.update", "t9", """{$body,"tagIds":[]}""")))
        assertEquals(emptyList<String>(), cleared.getValue("a")!!.tagIds)
    }

    @Test
    fun aTransferEditOfAnotherCurrencyGivesTheReceivingLegItsOwnAmountAndCurrency() {
        val legs = listOf(
            mirrored("a", account = "checking", amount = -1_000, transferId = "t9", kind = "transfer"),
            mirrored("b", account = "yen", amount = 150_000, transferId = "t9", kind = "transfer").copy(currency = "JPY"),
        )
        val edited = Overlay.apply(
            legs,
            listOf(
                change(
                    "transfer.update", "t9",
                    """{"fromAccountId":"checking","toAccountId":"yen","amount":{"amount":1000,"currency":"USD"},"receivedAmount":{"amount":150000,"currency":"JPY"},"date":"2026-10-20","time":null,"note":null,"tagIds":["x"]}""",
                ),
            ),
        )
        assertEquals(Triple(-1_000L, "USD", listOf("x")), edited.getValue("a")!!.let { Triple(it.amount, it.currency, it.tagIds) })
        assertEquals(Triple(150_000L, "JPY", listOf("x")), edited.getValue("b")!!.let { Triple(it.amount, it.currency, it.tagIds) })
        assertEquals(emptyMap<String, Long>(), balanceChanges(legs, edited))
    }

    @Test
    fun balancesChangeByClearedAmountsOnlyAndFollowAMovedEntry() {
        val mirror = listOf(mirrored("e1", account = "checking", amount = -1_000), mirrored("e2", amount = -300, status = "pending"))
        val shown = Overlay.apply(
            mirror,
            listOf(
                change("transaction.update", "e1", """{"accountId":"cash","amount":{"amount":-1200,"currency":"USD"}}"""),
                change("transaction.update", "e2", """{"amount":{"amount":-400,"currency":"USD"}}"""),
                change(
                    "transaction.create", "e3",
                    """{"accountId":"checking","categoryId":null,"kind":"income","date":"2026-10-22","amount":{"amount":250,"currency":"USD"}}""",
                ),
                change(
                    "transaction.create", "e4",
                    """{"accountId":"checking","categoryId":null,"kind":"expense","date":"2026-10-22","amount":{"amount":-90,"currency":"USD"},"status":"pending"}""",
                ),
            ),
        )
        assertEquals(mapOf("checking" to 1_000L + 250, "cash" to -1_200L), balanceChanges(mirror, shown))
    }

    @Test
    fun deletingAnEntryGivesItsAmountBack() {
        val mirror = listOf(mirrored("e1", account = "checking", amount = -1_000))
        val shown = Overlay.apply(mirror, listOf(change("transaction.delete", "e1", "{}")))
        assertEquals(mapOf("checking" to 1_000L), balanceChanges(mirror, shown))
    }

    @Test
    fun theListOrderIsNewestDateThenTimeWithNoTimeLastThenCreation() {
        val base = mirrored("x")
        val ordered = listOf(
            base.copy(id = "4", date = "2026-10-19"),
            base.copy(id = "2", date = "2026-10-20", time = null, createdAt = "2026-10-21T00:00:00Z"),
            base.copy(id = "1", date = "2026-10-20", time = "18:00"),
            base.copy(id = "3", date = "2026-10-20", time = null, createdAt = "2026-10-20T00:00:00Z"),
            base.copy(id = "0", date = "2026-10-21"),
        ).sortedWith(NewestFirst)
        assertEquals(listOf("0", "1", "2", "3", "4"), ordered.map { it.id })
    }
}
