package app.ledgerline.android.ui.loans

import app.ledgerline.api.LoanMove
import app.ledgerline.api.LoanOpening
import app.ledgerline.api.Money
import app.ledgerline.api.WaiveLoan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The rules of Add loan, Waive and the balance from before Ledgerline, as the web's `LoanDialog` has them. */
class LoanParityFormTest {
    private val accounts = listOf(LoanAccount("usd", "Checking", "USD"), LoanAccount("eur", "Euro", "EUR"))
    private val usd = HeldLoan("USD", 10_000, 2_500, 3)
    private val eur = HeldLoan("EUR", -4_000, 0, 1)
    private val sam = LoanPersonChoice("sam", "Sam Rivera", archived = false, loans = listOf(usd, eur))
    private val ada = LoanPersonChoice("ada", "Ada", archived = true, loans = emptyList())

    private fun adding(people: List<LoanPersonChoice> = listOf(sam, ada)) =
        LoanForm.forPeople(people, accounts, listOf("USD", "EUR"), "2026-11-11")

    private fun waive(open: List<OpenLoan> = listOf(OpenLoan("USD", 10_000), OpenLoan("EUR", -4_000))) =
        LoanForm(LoanWho("sam", "Sam Rivera"), LoanKind.Waive, open, accounts, "2026-11-11")

    @Test
    fun withPeopleToChooseFromNobodyIsChosenAndTheFormStartsOnLent() {
        val form = adding()
        assertEquals("", form.add!!.chosen)
        assertEquals(LoanKind.Lend, form.kind)
        assertEquals(listOf(LoanProblem.PersonMissing, LoanProblem.AmountMissing), form.problems())
    }

    @Test
    fun withNobodyYetANewPersonIsChosenAndNeedsAName() {
        val form = adding(emptyList())
        assertEquals(NewLoanPerson, form.add!!.chosen)
        assertEquals(listOf(LoanProblem.NameMissing, LoanProblem.AmountMissing), form.problems())
        assertEquals(listOf(LoanProblem.NameMissing, LoanProblem.AmountMissing), form.typeName("   ").problems())
        val named = form.typeName("  Noor  ")
        assertEquals("Noor", named.who.name)
        assertEquals("", named.who.id)
        assertEquals(listOf(LoanProblem.AmountMissing), named.problems())
    }

    @Test
    fun choosingAPersonTakesTheirNameAndLoans() {
        val form = adding().choosePerson("sam")
        assertEquals(LoanWho("sam", "Sam Rivera"), form.who)
        assertEquals(listOf(usd, eur), form.held)
        assertEquals(listOf(OpenLoan("USD", 10_000), OpenLoan("EUR", -4_000)), form.open)
        val again = form.choosePerson(NewLoanPerson)
        assertEquals(LoanWho("", ""), again.who)
        assertEquals(emptyList<HeldLoan>(), again.held)
    }

    @Test
    fun aSettledLoanIsNotOpenAfterChoosingAndTheCurrencyStartsOverWithTheNextPerson() {
        val settled = LoanPersonChoice("jo", "Jo", archived = false, loans = listOf(HeldLoan("GBP", 0, 0, 1)))
        val adding = adding(listOf(sam, settled))
        assertEquals(emptyList<OpenLoan>(), adding.choosePerson("jo").open)
        val euro = adding.choosePerson("sam").withKind(LoanKind.Opening).withCurrency("EUR")
        assertEquals("EUR", euro.currency)
        assertEquals("USD", euro.choosePerson("jo").currency)
    }

    @Test
    fun aLoanAlreadyHadNeedsNoAccountAndSendsNoMoneyMove() {
        val form = adding().choosePerson("sam").withKind(LoanKind.Opening).copy(amount = "12.50", chosenCurrency = "EUR")
        assertEquals(emptyList<LoanProblem>(), form.problems())
        assertNull(form.request())
        assertEquals(LoanOpening(Money(1_250, "EUR"), expectedVersion = 1), form.openingRequest())
    }

    @Test
    fun owingThemSendsANegativeAmount() {
        val form = adding(emptyList()).typeName("Noor").withKind(LoanKind.Opening).copy(amount = "5", iOwe = true)
        assertEquals(LoanOpening(Money(-500, "USD")), form.openingRequest())
    }

    @Test
    fun theStartingBalanceReplacedIsTheOneInTheCurrencyChosen() {
        val form = adding().choosePerson("sam").withKind(LoanKind.Opening)
        assertEquals("USD", form.currency)
        assertEquals(usd, form.existing)
        assertEquals(listOf("USD", "EUR"), form.currencyChoices)
        assertNull(adding().choosePerson("ada").withKind(LoanKind.Opening).existing)
    }

    @Test
    fun zeroClearsAnExistingStartingBalanceButCannotMakeANewOne() {
        val existing = adding().choosePerson("sam").withKind(LoanKind.Opening).copy(amount = "0")
        assertEquals(LoanOpening(Money(0, "USD"), expectedVersion = 3), existing.openingRequest())
        val new = adding().choosePerson("ada").withKind(LoanKind.Opening).copy(amount = "0")
        assertEquals(listOf(LoanProblem.AmountZero), new.problems())
        assertNull(new.openingRequest())
    }

    @Test
    fun changingAStartingBalanceStartsFromItAndKeepsItsCurrency() {
        val form = LoanForm.change(LoanWho("sam", "Sam Rivera"), HeldLoan("EUR", -100, -2_550, 7), "2026-11-11")
        assertEquals("25.50", form.amount)
        assertEquals(true, form.iOwe)
        assertEquals("EUR", form.currency)
        assertEquals(emptyList<String>(), form.currencyChoices)
        assertEquals(LoanOpening(Money(-2_550, "EUR"), expectedVersion = 7), form.openingRequest())
    }

    @Test
    fun aLentLoanForAChosenPersonIsAnOrdinaryMove() {
        val form = adding().choosePerson("sam").copy(amount = "50", accountId = "usd")
        assertEquals(LoanMove("usd", Money(5_000, "USD"), "2026-11-11"), form.request())
        assertNull(form.openingRequest())
        assertNull(form.waiveRequest())
    }

    @Test
    fun aWaiverNeedsACategoryAndNoAmountOrAccount() {
        val form = waive().copy(note = " Gift ")
        assertEquals(listOf(LoanProblem.CategoryMissing), form.problems())
        assertNull(form.waiveRequest())
        assertEquals(WaiveLoan("USD", "c1", "2026-11-11", "Gift"), form.copy(categoryId = "c1").waiveRequest())
        assertNull(form.copy(categoryId = "c1").request())
    }

    @Test
    fun aWaiverIsInTheCurrencyChosenAndAChangeOfCurrencyDropsTheCategory() {
        val form = waive().copy(categoryId = "c1")
        assertEquals(listOf("USD", "EUR"), form.currencyChoices)
        val other = form.withCurrency("EUR")
        assertEquals("EUR", other.currency)
        assertEquals(false, other.owedToYou)
        assertNull(other.categoryId)
    }
}
