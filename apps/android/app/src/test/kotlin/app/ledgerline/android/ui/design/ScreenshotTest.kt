package app.ledgerline.android.ui.design

import app.ledgerline.android.ui.accounts.withType
import android.app.Application
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.runtime.Composable
import app.ledgerline.android.R
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import app.ledgerline.android.mirror.AccountBalance
import app.ledgerline.android.mirror.EntryLine
import app.ledgerline.android.online.Online
import app.ledgerline.android.online.WriteError
import app.ledgerline.android.overlay.ShownLine
import app.ledgerline.android.online.Paged
import app.ledgerline.android.ui.budgets.BudgetsContent
import app.ledgerline.android.ui.clients.ClientActions
import app.ledgerline.android.ui.clients.ClientContent
import app.ledgerline.android.ui.clients.ClientFilter
import app.ledgerline.android.ui.clients.ClientTab
import app.ledgerline.android.ui.clients.ClientsListActions
import app.ledgerline.android.ui.clients.ClientsListContent
import app.ledgerline.android.ui.clients.contact
import app.ledgerline.android.ui.clients.event
import app.ledgerline.android.ui.clients.homeLoans
import app.ledgerline.android.ui.clients.loan
import app.ledgerline.android.ui.clients.movement
import app.ledgerline.android.ui.loans.LoanFilter
import app.ledgerline.api.LoanPerson
import app.ledgerline.android.ui.clients.payment
import app.ledgerline.android.ui.clients.person
import app.ledgerline.android.ui.clients.service
import app.ledgerline.android.ui.loans.LoansListActions
import app.ledgerline.android.ui.loans.LoansListContent
import app.ledgerline.android.ui.loans.PersonActions
import app.ledgerline.android.ui.loans.PersonContent
import app.ledgerline.api.Contact
import app.ledgerline.api.Service
import app.ledgerline.android.ui.budgets.budgetLine
import app.ledgerline.android.ui.budgets.budgetMonth
import app.ledgerline.android.ui.home.HomeActions
import app.ledgerline.android.ui.home.HomeContent
import app.ledgerline.android.ui.insights.CashFlowChart
import app.ledgerline.android.ui.insights.InsightsContent
import app.ledgerline.android.ui.insights.NetWorthChart
import app.ledgerline.android.ui.insights.insights
import app.ledgerline.android.ui.home.ListBottomSpace
import app.ledgerline.android.ui.home.Mirrored
import app.ledgerline.android.ui.home.SignedInFrame
import app.ledgerline.android.ui.home.SyncLine
import app.ledgerline.android.ui.home.SyncStatus
import app.ledgerline.android.ui.home.Tab
import app.ledgerline.android.ui.home.TotalCard
import app.ledgerline.android.ui.home.TransactionsContent
import app.ledgerline.android.ui.home.homeSummary
import app.ledgerline.android.ui.more.MoreActions
import app.ledgerline.android.ui.more.MoreContent
import app.ledgerline.android.settings.FilterKeep
import app.ledgerline.android.settings.KeepMode
import app.ledgerline.android.settings.KeepUnit
import app.ledgerline.android.settings.ThemeChoice
import app.ledgerline.android.ui.design.Choice
import app.ledgerline.android.mirror.CurrencyTotal
import app.ledgerline.android.mirror.EntryFilters
import app.ledgerline.android.ui.home.FilterOptions
import app.ledgerline.android.ui.settings.SettingsActions
import app.ledgerline.android.ui.settings.SettingsContent
import app.ledgerline.android.ui.settings.SettingsState
import app.ledgerline.android.ui.settings.UpdatesInfo
import app.ledgerline.android.mirror.toRow
import app.ledgerline.android.ui.privacy.LocalPrivacy
import app.ledgerline.android.ui.theme.LedgerlineTheme
import app.ledgerline.api.HomeOwed
import app.ledgerline.api.Money
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Screenshots for design review (ADR 0045), not a comparison: every screen in its real frame at 320 and 390 dp,
 * light and dark, and with the largest font scale. Runs only with -Pledgerline.screenshots and writes PNGs to
 * app/build/outputs/roborazzi; the data is made up.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class)
class ScreenshotTest(private val width: Int, private val dark: Boolean, private val fontScale: Float) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}dp dark={1} font={2}")
        fun cases() = listOf(
            arrayOf<Any>(320, false, 1f),
            arrayOf<Any>(390, false, 1f),
            arrayOf<Any>(320, true, 1f),
            arrayOf<Any>(390, true, 1f),
            arrayOf<Any>(390, false, 2f),
        )
    }

    @Before
    fun screen() {
        assumeTrue("screenshots run with -Pledgerline.screenshots", System.getProperty("ledgerline.screenshots") == "true")
        RuntimeEnvironment.setQualifiers("w${width}dp-h1400dp-xxhdpi")
        RuntimeEnvironment.setFontScale(fontScale)
    }

    private fun shot(name: String, tab: Tab, private: Boolean = false, content: @Composable () -> Unit) {
        val theme = if (dark) "dark" else "light"
        captureRoboImage("build/outputs/roborazzi/$name-${width}dp-$theme-font$fontScale.png") {
            LedgerlineTheme(darkTheme = dark) {
                CompositionLocalProvider(LocalPrivacy provides private) {
                    SignedInFrame(tab, onSelect = {}, onAdd = {}) { inside ->
                        androidx.compose.foundation.layout.Box(inside) { content() }
                    }
                }
            }
        }
    }

    private val homeStatus = SyncStatus(SyncLine("2026-10-22T10:42:00Z", running = false, problem = null), unsent = 1, attention = 1)
    private val homeActions = HomeActions({}, {}, {}, {}, {}, {}, {})

    @Test
    fun home() = shot("home", Tab.Home) {
        val month = homeSummary(590005).copy(
            moneyIn = Money(250000, "USD"),
            moneyOut = Money(71295, "USD"),
            owed = HomeOwed(Money(35400, "USD"), 4, emptyList(), emptyList()),
            loans = homeSummary().loans.copy(lent = Money(89189, "USD"), borrowed = Money(125000, "USD")),
        )
        HomeContent(homeStatus, Online.Ready(month), Mirrored.Ready(accounts), null, false, homeActions)
    }

    @Test
    fun homeOffline() = shot("home-offline", Tab.Home) {
        val offline = SyncStatus(SyncLine("2026-10-22T10:42:00Z", running = false, problem = app.ledgerline.android.ui.home.SyncProblem.Offline), unsent = 0, attention = 0)
        HomeContent(offline, Online.Offline, Mirrored.Ready(accounts.take(2)), null, false, homeActions)
    }

    @Test
    fun homeWithNoAccounts() = shot("home-no-accounts", Tab.Home) {
        HomeContent(homeStatus.copy(attention = 0), Online.Ready(homeSummary(0).copy(pendingCount = 0)), Mirrored.Ready(emptyList()), null, false, homeActions)
    }

    @Test
    fun homeHidden() = shot("home-hidden", Tab.Home, private = true) {
        HomeContent(homeStatus, Online.Ready(homeSummary(590005)), Mirrored.Ready(accounts), null, true, homeActions)
    }

    @Test
    fun homeOneCurrency() = shot("home-one-currency", Tab.Home) {
        HomeContent(homeStatus.copy(attention = 0), Online.Ready(homeSummary(590005).copy(pendingCount = 0)), Mirrored.Ready(accounts.filter { it.currency == "USD" }), null, false, homeActions)
    }

    @Test
    fun transactions() = shot("transactions", Tab.Transactions) {
        TransactionsContent(homeStatus, Mirrored.Ready(entries), canShowMore = true, onShowMore = {}, EntryFilters(), filterOptions, false, {}, {}, {}, {}, onOpen = {})
    }

    private val filterOptions = FilterOptions(
        accounts = listOf(Choice("a1", "Everyday checking"), Choice("a2", "Wallet")),
        categories = listOf(Choice("c1", "Eating out"), Choice("c2", "Health")),
        tags = listOf(Choice("t1", "work"), Choice("t2", "trip")),
    )

    /** The filters open with several set, as after Home's pending note or an Insights row. */
    @Test
    fun transactionsFiltered() = shot("transactions-filtered", Tab.Transactions) {
        val filters = EntryFilters(text = "cafe", kind = "expense", accountId = "a1", categoryId = "c1", from = "2026-10-01", to = "2026-10-31", status = "pending")
        TransactionsContent(homeStatus.copy(attention = 0), Mirrored.Ready(entries.take(1)), canShowMore = false, onShowMore = {}, filters, filterOptions, false, {}, {}, {}, {}, onOpen = {})
    }

    private val usdTotal = CurrencyTotal("USD", moneyIn = 250_000, moneyOut = -71_295, net = 178_705, count = 12)
    private val eurTotal = CurrencyTotal("EUR", moneyIn = 0, moneyOut = -4_250, net = -4_250, count = 2)

    /** The Total card under the chips while a filter is applied: shut (how it loads), open, with two currencies, and hidden. */
    @Test
    fun transactionsTotalShut() = shot("transactions-total-shut", Tab.Transactions) {
        TransactionsContent(homeStatus.copy(attention = 0), Mirrored.Ready(entries), canShowMore = false, onShowMore = {}, EntryFilters(kind = "expense"), filterOptions, false, {}, {}, {}, {}, total = TotalCard(true, false, null) {}, onOpen = {})
    }

    @Test
    fun transactionsTotalOpen() = shot("transactions-total-open", Tab.Transactions) {
        TransactionsContent(homeStatus.copy(attention = 0), Mirrored.Ready(entries), canShowMore = false, onShowMore = {}, EntryFilters(kind = "expense"), filterOptions, false, {}, {}, {}, {}, total = TotalCard(true, true, listOf(usdTotal)) {}, onOpen = {})
    }

    @Test
    fun transactionsTotalTwoCurrencies() = shot("transactions-total-two-currencies", Tab.Transactions) {
        TransactionsContent(homeStatus.copy(attention = 0), Mirrored.Ready(entries), canShowMore = false, onShowMore = {}, EntryFilters(status = "cleared"), filterOptions, false, {}, {}, {}, {}, total = TotalCard(true, true, listOf(eurTotal, usdTotal)) {}, onOpen = {})
    }

    @Test
    fun transactionsTotalHidden() = shot("transactions-total-hidden", Tab.Transactions, private = true) {
        TransactionsContent(homeStatus.copy(attention = 0), Mirrored.Ready(entries), canShowMore = false, onShowMore = {}, EntryFilters(kind = "expense"), filterOptions, false, {}, {}, {}, {}, total = TotalCard(true, true, listOf(usdTotal)) {}, onOpen = {})
    }

    /** The Filters sheet's content on its own (a screenshot cannot capture the sheet; the sheet itself is checked on the phone). */
    @Test
    fun filtersSheet() = shot("filters-sheet", Tab.Transactions) {
        // Two days that are no named range, so the box says Custom and the From and To rows show.
        val filters = EntryFilters(text = "cafe", accountId = "a1", categoryId = "c1", from = "2026-09-10", to = "2026-10-20", status = "pending", minAmount = "25.00", maxAmount = "12500.00")
        androidx.compose.material3.Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.surface) {
            app.ledgerline.android.ui.home.EntryFiltersSheetContent(filters, filterOptions, {}, {})
        }
    }

    /** Both ranges ending before they start: what each says. */
    @Test
    fun filtersSheetBadRanges() = shot("filters-sheet-bad-ranges", Tab.Transactions) {
        val filters = EntryFilters(from = "2026-10-20", to = "2026-09-10", minAmount = "900.00", maxAmount = "25.00")
        androidx.compose.material3.Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.surface) {
            app.ledgerline.android.ui.home.EntryFiltersSheetContent(filters, filterOptions, {}, {})
        }
    }

    /** The Date range box with a named range chosen (the dates are the real This month, so the box names it); no date rows. */
    @Test
    fun filtersSheetRange() = shot("filters-sheet-range", Tab.Transactions) {
        val range = app.ledgerline.android.mirror.presetRange(app.ledgerline.android.mirror.DatePreset.ThisMonth, java.time.LocalDate.now(), true)
        val filters = EntryFilters(accountId = "a1", from = range.from, to = range.to)
        androidx.compose.material3.Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.surface) {
            app.ledgerline.android.ui.home.EntryFiltersSheetContent(filters, filterOptions, {}, {})
        }
    }

    @Test
    fun transactionsNoMatch() = shot("transactions-no-match", Tab.Transactions) {
        TransactionsContent(homeStatus.copy(attention = 0), Mirrored.Ready(emptyList()), canShowMore = false, onShowMore = {}, EntryFilters(text = "zzz"), filterOptions, false, {}, {}, {}, {}, onOpen = {})
    }

    @Test
    fun transactionsBadRange() = shot("transactions-bad-range", Tab.Transactions) {
        val filters = EntryFilters(from = "2026-10-31", to = "2026-10-01")
        TransactionsContent(homeStatus.copy(attention = 0), Mirrored.Ready(emptyList()), canShowMore = false, onShowMore = {}, filters, filterOptions, false, {}, {}, {}, {}, onOpen = {})
    }

    @Test
    fun budgets() = shot("budgets", Tab.Budgets) {
        val month = budgetMonth(
            items = listOf(
                budgetLine("Food", 30000, 12883, carriedIn = 30000),
                budgetLine("Fun", 1000, 16252),
                budgetLine("Home and garden with a long category name", 25000, 6299),
                budgetLine("Transport", 15000, 21000, carriedIn = -2500),
                budgetLine("Health", null, 1000),
                budgetLine("Gifts", null, 0),
            ),
        )
        BudgetsContent("2026-10", Online.Ready(month), {}, {}, {}, today = java.time.LocalDate.of(2026, 10, 24))
    }

    @Test
    fun budgetsOver() = shot("budgets-over", Tab.Budgets) {
        BudgetsContent("2026-10", Online.Ready(budgetMonth(items = listOf(budgetLine("Fun", 1000, 123456789)))), {}, {}, {}, today = java.time.LocalDate.of(2026, 10, 24))
    }

    @Test
    fun budgetsNone() = shot("budgets-none", Tab.Budgets) {
        BudgetsContent("2026-11", Online.Ready(budgetMonth("2026-11", listOf(budgetLine("Food", null, 0), budgetLine("Fun", null, 4200)))), {}, {}, {})
    }

    private val emptyMonth get() = Online.Ready(budgetMonth("2026-11", listOf(budgetLine("Food", null, 0), budgetLine("Fun", null, 4200))))

    @Test
    fun budgetsCopyOffered() = shot("budgets-copy", Tab.Budgets) { BudgetsContent("2026-11", emptyMonth, {}, {}, {}, copy = app.ledgerline.android.ui.budgets.CopyUi(), onCopy = {}) }

    @Test
    fun budgetsCopying() = shot("budgets-copying", Tab.Budgets) {
        BudgetsContent("2026-11", emptyMonth, {}, {}, {}, copy = app.ledgerline.android.ui.budgets.CopyUi(copying = true), onCopy = {})
    }

    @Test
    fun budgetsCopyFoundNothing() = shot("budgets-copy-nothing", Tab.Budgets) {
        BudgetsContent("2026-11", emptyMonth, {}, {}, {}, copy = app.ledgerline.android.ui.budgets.CopyUi(nothing = true), onCopy = {})
    }

    @Test
    fun budgetsCopyFailed() = shot("budgets-copy-failed", Tab.Budgets) {
        BudgetsContent("2026-11", emptyMonth, {}, {}, {}, copy = app.ledgerline.android.ui.budgets.CopyUi(error = app.ledgerline.android.online.WriteError.Offline), onCopy = {})
    }

    private fun limitShot(name: String, line: app.ledgerline.api.BudgetLine, text: String? = null, error: app.ledgerline.android.online.WriteError? = null, ask: Boolean = false, carry: Boolean? = null) = shot(name, Tab.Budgets) {
        val form = app.ledgerline.android.ui.budgets.LimitForm.forLine(line, "2026-10")!!
        val typed = if (text == null) form else form.copy(text = text)
        val ui = app.ledgerline.android.ui.budgets.LimitUi(if (carry == null) typed else typed.copy(rollover = carry), error = error, askRemove = ask)
        val none = app.ledgerline.android.ui.budgets.LimitActions({}, {}, {}, {}, {}, {}, {}, {}, {})
        app.ledgerline.android.ui.budgets.LimitSheetContent(ui, none)
    }

    @Test
    fun budgetsLimitNew() = limitShot("budgets-limit-new", budgetLine("Transport", null, 6956), "100")

    @Test
    fun budgetsLimitEdit() = limitShot("budgets-limit-edit", budgetLine("Food", 30000, 12883))

    @Test
    fun budgetsLimitProblem() = limitShot("budgets-limit-problem", budgetLine("Transport", null, 6956), "-5", app.ledgerline.android.online.WriteError.Offline)

    @Test
    fun budgetsLimitCarryOver() = limitShot("budgets-limit-carry", budgetLine("Food", 30000, 12883), carry = true)

    private val paymentTarget = app.ledgerline.android.ui.clients.PaymentTarget("logo-refresh", 1, "Logo refresh for the new storefront", "Northwind Design", "USD", 45_000)

    private fun paymentShot(
        name: String,
        form: app.ledgerline.android.ui.clients.PaymentForm,
        noIncome: Boolean = false,
        errors: Set<app.ledgerline.android.ui.clients.PaymentProblem> = emptySet(),
        error: app.ledgerline.android.online.WriteError? = null,
    ) = shot(name, Tab.More) {
        val accounts = listOf(Choice("a1", "Everyday checking", "USD"), Choice("a2", "Savings", "USD"), Choice("e1", "Euro account", "EUR"), Choice("g1", "Pound account", "GBP"))
        val categories = if (noIncome) emptyList() else listOf(Choice("c1", "Freelance"), Choice("c2", "Freelance › Design work"), Choice("c3", "Tips"))
        val ui = app.ledgerline.android.ui.clients.PaymentUi(form, accounts, categories, noIncome, errors, error = error)
        app.ledgerline.android.ui.clients.PaymentSheetContent(ui, app.ledgerline.android.ui.clients.PaymentActions({}, {}, {}, {}, {}))
    }

    private val paymentStart get() = app.ledgerline.android.ui.clients.PaymentForm.forService(paymentTarget, "2026-11-09")

    @Test
    fun paymentStart() = paymentShot("payment-start", paymentStart)

    @Test
    fun paymentWithATip() = paymentShot("payment-tip", paymentStart.copy(amount = "460.25", accountId = "a1", categoryId = "c2", tipCategoryId = "c3"))

    @Test
    fun paymentProblems() = paymentShot(
        "payment-problems",
        paymentStart.copy(amount = "12abc"),
        errors = setOf(app.ledgerline.android.ui.clients.PaymentProblem.AccountMissing, app.ledgerline.android.ui.clients.PaymentProblem.CategoryMissing),
        error = app.ledgerline.android.online.WriteError.Offline,
    )

    @Test
    fun paymentAcrossCurrencies() = paymentShot(
        "payment-across",
        paymentStart.copy(accountId = "e1", accountCurrency = "EUR", categoryId = "c2", received = "410.00", tipAmount = "5.50", tipCategoryId = "c3"),
    )

    @Test
    fun paymentAcrossCurrenciesProblems() = paymentShot(
        "payment-across-problems",
        paymentStart.copy(accountId = "e1", accountCurrency = "EUR", categoryId = "c2", received = "4x"),
        errors = setOf(app.ledgerline.android.ui.clients.PaymentProblem.CategoryMissing),
    )

    private val poundKey = app.ledgerline.android.ui.clients.RateKey("GBP", "2026-11-09")
    private val euroPaymentTarget = app.ledgerline.android.ui.clients.PaymentTarget("print-layout", 1, "Print layout for the spring catalogue", "Northwind Design", "EUR", 45_000)

    private fun poundPayment(answer: app.ledgerline.android.ui.clients.StoredRate?, typed: String = "", received: String = "390.00") =
        app.ledgerline.android.ui.clients.PaymentForm.forService(euroPaymentTarget, "2026-11-09").copy(
            accountId = "g1", accountCurrency = "GBP", categoryId = "c2", received = received, rateTyped = typed,
            rateAnswer = answer?.let { app.ledgerline.android.ui.clients.RateAnswer(poundKey, it) },
        )

    @Test
    fun paymentNeitherSideDollars() = paymentShot(
        "payment-pounds",
        poundPayment(app.ledgerline.android.ui.clients.StoredRate.Found("1.2658227848", "2026-11-07")),
    )

    @Test
    fun paymentNeitherSideDollarsRateByHand() = paymentShot("payment-pounds-typed", poundPayment(app.ledgerline.android.ui.clients.StoredRate.Found("1.2658227848", "2026-11-09"), typed = "122.5"))

    @Test
    fun paymentNeitherSideDollarsNoRate() = paymentShot("payment-pounds-missing", poundPayment(app.ledgerline.android.ui.clients.StoredRate.Missing))

    @Test
    fun paymentNeitherSideDollarsBadRate() = paymentShot("payment-pounds-bad", poundPayment(app.ledgerline.android.ui.clients.StoredRate.Found("1.2658227848", "2026-11-09"), typed = "12,5"))

    @Test
    fun paymentWithoutIncomeCategories() = paymentShot("payment-no-income", paymentStart.copy(accountId = "a1"), noIncome = true)

    private val serviceClient = app.ledgerline.android.ui.clients.ServiceClient("northwind-design", "Northwind Design")

    private fun serviceShot(
        name: String,
        form: app.ledgerline.android.ui.clients.ServiceForm,
        currencies: List<String> = listOf("USD"),
        errors: Set<app.ledgerline.android.ui.clients.ServiceProblem> = emptySet(),
        error: app.ledgerline.android.online.WriteError? = null,
        open: Boolean = false,
    ) = shot(name, Tab.More) {
        val ui = app.ledgerline.android.ui.clients.LogServiceUi(form, currencies, errors, error = error)
        app.ledgerline.android.ui.clients.LogServiceSheetContent(ui, app.ledgerline.android.ui.clients.LogServiceActions({}, {}, {}), startOpen = open)
    }

    private val serviceStart get() = app.ledgerline.android.ui.clients.ServiceForm.forClient(serviceClient, "2026-11-11")

    @Test
    fun serviceStart() = serviceShot("service-start", serviceStart)

    @Test
    fun serviceFilledWithSeveralCurrencies() = serviceShot(
        "service-filled",
        serviceStart.copy(description = "Catalogue spreads for the spring print run", amount = "80.00", currency = "EUR", serviceTime = "09:30", dueDate = "2026-12-01"),
        currencies = listOf("USD", "EUR", "GBP"),
    )

    @Test
    fun serviceHourlyHelper() = serviceShot(
        "service-hourly",
        serviceStart.copy(description = "", hours = "3.5", hourlyRate = "40"),
        open = true,
    )

    @Test
    fun serviceHourlyProblem() = serviceShot("service-hourly-problem", serviceStart.copy(hours = "3.567", hourlyRate = "40"), open = true)

    private val serviceSaved get() = service("Logo refresh for the new storefront", 45_000, received = 10_000, date = "2026-10-02", time = "14:30", due = "2026-10-20", id = "logo-refresh")

    @Test
    fun serviceEditLockedCurrency() = serviceShot(
        "service-edit",
        app.ledgerline.android.ui.clients.ServiceForm.forEditing(serviceClient, serviceSaved),
        currencies = listOf("USD", "EUR", "GBP"),
    )

    @Test
    fun serviceEditBelowReceived() = serviceShot(
        "service-edit-problem",
        app.ledgerline.android.ui.clients.ServiceForm.forEditing(serviceClient, serviceSaved).copy(amount = "50.00"),
        error = app.ledgerline.android.online.WriteError.Rejected("This service changed. Reload and try again."),
    )

    @Test
    fun serviceProblems() = serviceShot(
        "service-problems",
        serviceStart.copy(amount = "12abc"),
        errors = setOf(app.ledgerline.android.ui.clients.ServiceProblem.DescriptionMissing),
        error = app.ledgerline.android.online.WriteError.Offline,
    )

    private val receiptTarget = app.ledgerline.android.ui.clients.ReceiptTarget("northwind-design", "Northwind Design", listOf(Money(170_000, "USD")))

    private fun receiptAllocation(description: String, applied: Long, left: Long = 0) = app.ledgerline.api.ReceiptAllocation(
        "svc-$description", description, "2026-10-01", 1, Money(applied + left, "USD"), Money(applied, "USD"), Money(left, "USD"),
    )

    private fun receiptPreview(amount: Long, vararg allocations: app.ledgerline.api.ReceiptAllocation) =
        Online.Ready(app.ledgerline.api.ReceiptPreview("northwind-design", Money(amount, "USD"), Money(170_000, "USD"), false, false, allocations.toList()))

    private fun receiptShot(
        name: String,
        form: app.ledgerline.android.ui.clients.ReceiptForm,
        read: Online<app.ledgerline.api.ReceiptPreview>? = null,
        target: app.ledgerline.android.ui.clients.ReceiptTarget = receiptTarget,
        errors: Set<app.ledgerline.android.ui.clients.ReceiptProblem> = emptySet(),
        error: app.ledgerline.android.online.WriteError? = null,
        asking: Boolean = false,
    ) = shot(name, Tab.More) {
        val accounts = listOf(Choice("a1", "Everyday checking", "USD"), Choice("a2", "Savings", "USD"), Choice("e1", "Euro account", "EUR"), Choice("g1", "Pound account", "GBP"))
        val categories = listOf(Choice("c1", "Freelance"), Choice("c2", "Freelance › Design work"), Choice("c3", "Tips"))
        val ui = app.ledgerline.android.ui.clients.ReceiptUi(form.copy(target = target), accounts, categories, false, read, errors, error = error, asking = asking)
        app.ledgerline.android.ui.clients.ReceiptSheetContent(ui, app.ledgerline.android.ui.clients.ReceiptActions({}, {}, {}, {}, {}, {}, {}))
    }

    private val receiptStart get() = app.ledgerline.android.ui.clients.ReceiptForm.forClient(receiptTarget, "2026-11-10")

    @Test
    fun receiptStart() = receiptShot("receipt-start", receiptStart)

    @Test
    fun receiptPartial() = receiptShot(
        "receipt-partial",
        receiptStart.copy(amount = "1,700.00".replace(",", ""), accountId = "a1", categoryId = "c2"),
        read = receiptPreview(
            170_000, receiptAllocation("Brand refresh, phase 2", 160_000), receiptAllocation("Landing page copy", 10_000, left = 20_000),
        ),
    )

    @Test
    fun receiptWithATip() = receiptShot(
        "receipt-tip",
        receiptStart.copy(amount = "1750.00", accountId = "a1", categoryId = "c2", tipCategoryId = "c3"),
        read = receiptPreview(170_000, receiptAllocation("Brand refresh, phase 2", 160_000), receiptAllocation("Landing page copy", 10_000)),
    )

    @Test
    fun receiptAcrossCurrencies() = receiptShot(
        "receipt-across",
        receiptStart.copy(amount = "1700.00", accountId = "e1", accountCurrency = "EUR", categoryId = "c2", received = "1560.00", tipAmount = "5.50", tipCategoryId = "c3"),
        read = receiptPreview(170_000, receiptAllocation("Brand refresh, phase 2", 160_000), receiptAllocation("Landing page copy", 10_000)),
    )

    @Test
    fun receiptNeitherSideDollars() = receiptShot(
        "receipt-pounds",
        app.ledgerline.android.ui.clients.ReceiptForm.forClient(app.ledgerline.android.ui.clients.ReceiptTarget("northwind-design", "Northwind Design", listOf(Money(20_000, "EUR"))), "2026-11-10").copy(
            amount = "200.00", accountId = "g1", accountCurrency = "GBP", categoryId = "c2", received = "170.00",
            rateAnswer = app.ledgerline.android.ui.clients.RateAnswer(app.ledgerline.android.ui.clients.RateKey("GBP", "2026-11-10"), app.ledgerline.android.ui.clients.StoredRate.Found("1.2658227848", "2026-11-10")),
        ),
        read = Online.Ready(
            app.ledgerline.api.ReceiptPreview(
                "northwind-design", Money(20_000, "EUR"), Money(20_000, "EUR"), false, false,
                listOf(app.ledgerline.api.ReceiptAllocation("svc-1", "Brand refresh", "2026-10-01", 1, Money(20_000, "EUR"), Money(20_000, "EUR"), Money(0, "EUR"))),
            ),
        ),
        target = app.ledgerline.android.ui.clients.ReceiptTarget("northwind-design", "Northwind Design", listOf(Money(20_000, "EUR"))),
    )

    @Test
    fun receiptSeveralCurrencies() = receiptShot(
        "receipt-currencies",
        receiptStart.copy(amount = "500.00", accountId = "a1"),
        read = receiptPreview(50_000, receiptAllocation("Brand refresh, phase 2", 50_000, left = 110_000)),
        target = app.ledgerline.android.ui.clients.ReceiptTarget("northwind-design", "Northwind Design", listOf(Money(170_000, "USD"), Money(20_000, "EUR"))),
    )

    @Test
    fun receiptProblems() = receiptShot(
        "receipt-problems",
        receiptStart.copy(amount = "12abc"),
        read = Online.Offline,
        errors = setOf(app.ledgerline.android.ui.clients.ReceiptProblem.AccountMissing, app.ledgerline.android.ui.clients.ReceiptProblem.CategoryMissing),
        error = app.ledgerline.android.online.WriteError.Offline,
    )

    @Test
    fun budgetsOffline() = shot("budgets-offline", Tab.Budgets) { BudgetsContent("2026-10", Online.Offline, {}, {}, {}) }

    @Test
    fun insightsPage() = shot("insights", Tab.Insights) {
        InsightsContent("2026-10", Online.Ready(insights(worthMonths = 8)), open = setOf("c-food"), onToggle = {}, onOpenCategory = {}, onPrevious = {}, onNext = {}, onRetry = {}, snapshot = app.ledgerline.android.ui.insights.WorthSnapshot(Money(155000, "USD"), Money(-142000, "USD"), Money(13000, "USD")))
    }

    /** The charts with their figures open, net worth with a month below zero and one missing a rate. */
    @Test
    fun insightsCharts() = shot("insights-charts", Tab.Insights) {
        val month = insights(spent = 123456789)
        val worth = month.netWorth.copy(
            months = month.netWorth.months.mapIndexed { i, row ->
                row.copy(netWorth = Money(-200000L + i * 90000, "USD"), unconvertedCurrencies = if (i == 9) listOf("EUR") else emptyList())
            },
        )
        androidx.compose.foundation.layout.Column(
            modifier = androidx.compose.ui.Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()),
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
        ) {
            CashFlowChart(month.cashFlow, "2026-10", open = true, onToggle = {})
            NetWorthChart(worth, "2026-10", open = true, onToggle = {})
        }
    }

    /** Net worth alone, so its chart and figures are in view: below zero at first, and one month missing a rate. */
    @Test
    fun insightsWorth() = shot("insights-worth", Tab.Insights) {
        val month = insights(worthMonths = 10)
        val worth = month.netWorth.copy(
            months = month.netWorth.months.mapIndexed { i, row ->
                row.copy(netWorth = Money(-200000L + i * 90000, "USD"), unconvertedCurrencies = if (i == 7) listOf("EUR") else emptyList())
            },
        )
        NetWorthChart(worth, "2026-10", open = true, onToggle = {})
    }

    @Test
    fun insightsHidden() = shot("insights-hidden", Tab.Insights, private = true) {
        androidx.compose.foundation.layout.Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
            CashFlowChart(insights().cashFlow, "2026-10", open = false, onToggle = {})
            NetWorthChart(insights().netWorth, "2026-10", open = false, onToggle = {})
        }
    }

    @Test
    fun insightsOffline() = shot("insights-offline", Tab.Insights) {
        InsightsContent("2026-10", Online.Offline, open = emptySet(), onToggle = {}, onOpenCategory = {}, onPrevious = {}, onNext = {}, onRetry = {})
    }

    private val northwind = contact("Northwind Design", owed = 63000, oldest = "2026-09-21", phone = "555-0101", email = "accounts@northwind.example.com", note = "Invoices go out on the first of the month.")
    private val logo = service("Logo refresh, round two", 45000, date = "2026-10-02", time = "14:30", due = "2026-10-10")
    private val audit = service("Website audit", 30000, received = 12000, date = "2026-09-21", due = "2026-10-21")
    private val colours = service("Brand colours and type", 20000, received = 20000, date = "2026-09-02")
    private val photos = service("Menu photography with a rather long description", 8000, received = 5000, date = "2026-08-14", writtenOff = 3000, reason = "Rounded down as a thank-you")
    private val auditPayment = payment(audit, 12000, date = "2026-10-05", tip = 1000, note = "Paid by card")

    @Test
    fun clients() = shot("clients", Tab.More) {
        val rows = listOf(
            northwind,
            contact("Harbor Cafe"),
            contact("Overseas Print Shop", owed = 98000, oldest = "2026-10-01", balances = listOf(Money(80000, "EUR"), Money(18000, "USD")), unconverted = listOf("EUR")),
            contact("Willow Lane Studio with a long name", owed = 123456789, oldest = "2026-07-04", archived = true),
        )
        ClientsListContent("", ClientFilter.Open, Online.Ready(Paged(rows, hasMore = true)), ClientsListActions({}, {}, {}, {}, {}, {}, onAdd = {}))
    }

    @Test
    fun clientsArchivedChip() = shot("clients-archived", Tab.More) {
        val rows = listOf(northwind, contact("Willow Lane Studio with a long name", owed = 123456789, oldest = "2026-07-04", archived = true), contact("Old Harbor", archived = true))
        ClientsListContent("", ClientFilter.Archived, Online.Ready(Paged(rows, hasMore = false)), ClientsListActions({}, {}, {}, {}, {}, {}, onAdd = {}))
    }

    @Test
    fun clientsNoneArchived() = shot("clients-none-archived", Tab.More) {
        ClientsListContent("", ClientFilter.Archived, Online.Ready(Paged(listOf(northwind), hasMore = false)), ClientsListActions({}, {}, {}, {}, {}, {}, onAdd = {}))
    }

    @Test
    fun clientsSearch() = shot("clients-search", Tab.More) {
        ClientsListContent("north", ClientFilter.All, Online.Ready(Paged(listOf(northwind), hasMore = false)), ClientsListActions({}, {}, {}, {}, {}, {}))
    }

    @Test
    fun clientsEmpty() = shot("clients-empty", Tab.More) {
        ClientsListContent("zzz", ClientFilter.All, Online.Ready(Paged(emptyList<Contact>(), hasMore = false)), ClientsListActions({}, {}, {}, {}, {}, {}))
    }

    @Test
    fun clientsOffline() = shot("clients-offline", Tab.More) { ClientsListContent("", ClientFilter.Open, Online.Offline, ClientsListActions({}, {}, {}, {}, {}, {})) }

    @Test
    fun client() = shot("client", Tab.More) {
        ClientContent(
            Online.Ready(northwind),
            Online.Ready(Paged(listOf(logo, audit, colours, photos), hasMore = true)),
            Online.Loading,
            // A plain payment and one that belongs to a receipt: each has its copy icon (Duplicate payment, Duplicate receipt).
            mapOf("website-audit" to Online.Ready(listOf(auditPayment, payment(audit, 8000, date = "2026-10-09").copy(id = "pay-receipt", receiptId = "r1")))),
            today = "2026-10-23",
            tab = ClientTab.Paid,
            actions = ClientActions(
                {}, {}, {}, {}, {}, {}, {}, {}, {},
                onRecordPayment = {}, onRecordReceipt = {}, onLogService = {}, onEditService = {}, onDeleteService = {}, onMenu = {},
                onDuplicateService = {}, onDuplicatePayment = { _, _ -> },
            ),
        )
    }

    private val clientFormActions = app.ledgerline.android.ui.clients.ClientFormActions({}, {}, {})

    @Test
    fun clientFormAdd() = sheetShot("client-form-add") {
        app.ledgerline.android.ui.clients.ClientFormSheetContent(app.ledgerline.android.ui.clients.ClientFormUi(app.ledgerline.android.ui.clients.ClientForm()), clientFormActions)
    }

    @Test
    fun clientFormAddFilled() = sheetShot("client-form-add-filled") {
        val form = app.ledgerline.android.ui.clients.ClientForm("Willow Lane Studio", "accounts@willow.example.com", "555-0102", "Prefers invoices by email, paid within two weeks. Ask for the purchase order number first.")
        app.ledgerline.android.ui.clients.ClientFormSheetContent(app.ledgerline.android.ui.clients.ClientFormUi(form), clientFormActions)
    }

    @Test
    fun clientFormEdit() = sheetShot("client-form-edit") {
        app.ledgerline.android.ui.clients.ClientFormSheetContent(
            app.ledgerline.android.ui.clients.ClientFormUi(app.ledgerline.android.ui.clients.clientFormFor(northwind)), clientFormActions,
        )
    }

    @Test
    fun clientFormWithProblems() = sheetShot("client-form-problems") {
        app.ledgerline.android.ui.clients.ClientFormSheetContent(
            app.ledgerline.android.ui.clients.ClientFormUi(app.ledgerline.android.ui.clients.ClientForm(email = "ana@"), showProblems = true), clientFormActions,
        )
    }

    @Test
    fun clientFormWithAnError() = sheetShot("client-form-error") {
        app.ledgerline.android.ui.clients.ClientFormSheetContent(
            app.ledgerline.android.ui.clients.ClientFormUi(
                app.ledgerline.android.ui.clients.ClientForm(name = "Willow Lane Studio"), error = app.ledgerline.android.online.WriteError.Offline,
            ),
            clientFormActions,
        )
    }

    private val clientMenuActions = app.ledgerline.android.ui.clients.ClientMenuActions({}, {}, {})

    @Test
    fun clientActions() = sheetShot("client-actions") { app.ledgerline.android.ui.clients.ClientActionsContent(northwind, clientMenuActions) }

    @Test
    fun clientActionsForAnArchivedClient() = sheetShot("client-actions-archived") {
        app.ledgerline.android.ui.clients.ClientActionsContent(contact("Willow Lane Studio", archived = true), clientMenuActions)
    }

    @Test
    fun clientArchiveQuestion() = fullShot("client-archive-question") {
        QuestionCard(androidx.compose.ui.res.stringResource(R.string.client_archive_title), androidx.compose.ui.res.stringResource(R.string.client_archive_confirm), {}, {}) {
            androidx.compose.material3.Text("Northwind Design", style = androidx.compose.material3.MaterialTheme.typography.titleMedium)
            androidx.compose.material3.Text(androidx.compose.ui.res.stringResource(R.string.client_archive_body))
        }
    }

    @Test
    fun clientDeleteQuestionWithARefusal() = fullShot("client-delete-refused") {
        QuestionCard(androidx.compose.ui.res.stringResource(R.string.client_delete_title), androidx.compose.ui.res.stringResource(R.string.client_delete_confirm), {}, {}, danger = true) {
            androidx.compose.material3.Text("Northwind Design", style = androidx.compose.material3.MaterialTheme.typography.titleMedium)
            androidx.compose.material3.Text(androidx.compose.ui.res.stringResource(R.string.client_delete_body))
            androidx.compose.material3.Text("This client has a loan record. Archive the client instead.", color = androidx.compose.material3.MaterialTheme.colorScheme.error)
        }
    }

    @Test
    fun clientSettled() = shot("client-settled", Tab.More) {
        ClientContent(
            Online.Ready(northwind.copy(openBalance = Money(0, "USD"), openBalances = emptyList(), oldestOpenServiceDate = null)),
            Online.Ready(Paged(listOf(audit), hasMore = false)),
            Online.Loading,
            emptyMap(),
            today = "2026-10-23",
            tab = ClientTab.Paid,
            actions = ClientActions({}, {}, {}, {}, {}, {}, {}, {}, {}, onRecordPayment = {}, onRecordReceipt = {}, onLogService = {}),
        )
    }

    @Test
    fun clientNoServices() = shot("client-no-services", Tab.More) {
        ClientContent(
            Online.Ready(northwind.copy(openBalance = Money(0, "USD"), openBalances = emptyList(), oldestOpenServiceDate = null)),
            Online.Ready(Paged(emptyList<Service>(), hasMore = false)),
            Online.Loading,
            emptyMap(),
            today = "2026-10-23",
            tab = ClientTab.Paid,
            actions = ClientActions({}, {}, {}, {}, {}, {}, {}, {}, {}, onLogService = {}),
        )
    }

    @Test
    fun clientHistory() = shot("client-history", Tab.More) {
        val events = listOf(
            event("paymentCreated", audit, auditPayment, createdAt = "2026-10-23T09:09:00.000Z"),
            event("paymentEdited", audit, auditPayment, before = payment(audit, 10000), createdAt = "2026-10-22T09:09:00.000Z"),
            event("writtenOff", photos, createdAt = "2026-10-21T09:09:00.000Z"),
            event("created", logo, createdAt = "2026-10-02T09:09:00.000Z"),
        )
        ClientContent(
            Online.Ready(northwind.copy(oldestOpenServiceDate = null, phone = null, email = null, note = null)),
            Online.Ready(Paged(emptyList<Service>(), hasMore = false)),
            Online.Ready(Paged(events, hasMore = false)),
            emptyMap(),
            today = "2026-10-23",
            tab = ClientTab.History,
            actions = ClientActions({}, {}, {}, {}, {}, {}, {}, {}, {}),
        )
    }

    private val loanRows = listOf(person("Sam Rivera", "USD" to 20000L), person("Jo Chen", "USD" to -15000L, "EUR" to 4000L), person("Casey Morgan"), person("Alex Settled", "USD" to 0L))

    @Test
    fun loans() = shot("loans", Tab.More) {
        LoansListContent(Online.Ready(homeLoans(20000, 15000)), "", LoanFilter.Active, Online.Ready(Paged(loanRows, hasMore = false)), LoansListActions({}, {}, {}, {}, {}, {}, onAdd = {}))
    }

    /** Eight or more people and one archived: the search and the chips show. */
    @Test
    fun loansMany() = shot("loans-many", Tab.More) {
        val more = loanRows + List(5) { person("Person ${it + 1}", "USD" to 1000L * (it + 1)) } + person("Old Friend", "USD" to 0L, archived = true)
        LoansListContent(Online.Ready(homeLoans(20000, 15000)), "", LoanFilter.All, Online.Ready(Paged(more, hasMore = false)), LoansListActions({}, {}, {}, {}, {}, {}))
    }

    @Test
    fun loansEmpty() = shot("loans-empty", Tab.More) {
        LoansListContent(Online.Ready(homeLoans(0, 0)), "", LoanFilter.Active, Online.Ready(Paged(emptyList<LoanPerson>(), hasMore = false)), LoansListActions({}, {}, {}, {}, {}, {}))
    }

    @Test
    fun loan() = shot("loan", Tab.More) {
        PersonContent(
            Online.Ready(contact("Jo Chen", origin = "loan")),
            Online.Ready(listOf(loan("USD", -15000, opening = -5000), loan("EUR", 4000), loan("GBP", 0))),
            listOf(movement("m1", "2026-10-20", -2500, payee = "Birthday dinner"), movement("m2", "2026-10-02", 4000, note = "Flights", currency = "EUR")),
            PersonActions({}, {}, {}, {}, {}, {}),
        )
    }

    /** Nothing open: the one filled button is Lend money. */
    @Test
    fun loanNothingOpen() = shot("loan-nothing-open", Tab.More) {
        PersonContent(Online.Ready(contact("Casey Morgan", origin = "loan")), Online.Ready(listOf(loan("USD", 0, opening = 0))), emptyList(), PersonActions({}, {}, {}, {}, {}, {}))
    }

    /** A person with no loan yet can still be lent to. */
    @Test
    fun loanNoLoanYet() = shot("loan-none-yet", Tab.More) {
        PersonContent(Online.Ready(contact("Casey Morgan", origin = "loan")), Online.Ready(emptyList()), emptyList(), PersonActions({}, {}, {}, {}, {}, {}))
    }

    /** An archived person has no money button; the menu keeps Rename, Unarchive and the balances' own actions. */
    @Test
    fun loanArchived() = shot("loan-archived", Tab.More) {
        PersonContent(Online.Ready(contact("Casey Morgan", origin = "loan", archived = true)), Online.Ready(listOf(loan("USD", 2500))), emptyList(), PersonActions({}, {}, {}, {}, {}, {}, onRename = {}, onUnarchive = {}))
    }

    private val loanWho = app.ledgerline.android.ui.loans.LoanWho("sam-rivera", "Sam Rivera")
    private val loanAccounts = listOf(
        app.ledgerline.android.ui.loans.LoanAccount("a1", "Everyday checking", "USD"),
        app.ledgerline.android.ui.loans.LoanAccount("a2", "Savings", "USD"),
        app.ledgerline.android.ui.loans.LoanAccount("e1", "Euro account", "EUR"),
    )

    private fun loanShot(
        name: String,
        kind: app.ledgerline.android.ui.loans.LoanKind,
        open: List<app.ledgerline.android.ui.loans.OpenLoan> = emptyList(),
        error: app.ledgerline.android.online.WriteError? = null,
        errors: Set<app.ledgerline.android.ui.loans.LoanProblem> = emptySet(),
        change: (app.ledgerline.android.ui.loans.LoanForm) -> app.ledgerline.android.ui.loans.LoanForm = { it },
    ) = shot(name, Tab.More) {
        val form = change(app.ledgerline.android.ui.loans.LoanForm.start(loanWho, kind, open, loanAccounts, "2026-11-11"))
        app.ledgerline.android.ui.loans.LoanSheetContent(
            app.ledgerline.android.ui.loans.LoanUi(form, errors, error = error),
            app.ledgerline.android.ui.loans.LoanActions({}, {}, {}, {}, {}),
        )
    }

    private val loanPeopleToAdd = listOf(
        app.ledgerline.android.ui.loans.LoanPersonChoice("sam-rivera", "Sam Rivera", false, listOf(app.ledgerline.android.ui.loans.HeldLoan("USD", 20_000, 5_000, 1))),
    )

    private fun loanSheetShot(name: String, ui: app.ledgerline.android.ui.loans.LoanUi) = sheetShot(name) {
        app.ledgerline.android.ui.loans.LoanSheetContent(ui, app.ledgerline.android.ui.loans.LoanActions({}, {}, {}, {}, {}))
    }

    private fun loanAdding(people: List<app.ledgerline.android.ui.loans.LoanPersonChoice> = loanPeopleToAdd) =
        app.ledgerline.android.ui.loans.LoanForm.forPeople(people, loanAccounts, listOf("USD", "EUR"), "2026-11-11")

    @Test
    fun loanAddNewPerson() = loanSheetShot("loan-add-new", app.ledgerline.android.ui.loans.LoanUi(loanAdding(emptyList()).typeName("Noor Haddad").copy(amount = "50.00")))

    @Test
    fun loanAddAlreadyHad() = loanSheetShot(
        "loan-add-had",
        app.ledgerline.android.ui.loans.LoanUi(loanAdding().choosePerson("sam-rivera").withKind(app.ledgerline.android.ui.loans.LoanKind.Opening).copy(amount = "75.00")),
    )

    @Test
    fun loanWaiveSheet() = loanSheetShot(
        "loan-waive",
        app.ledgerline.android.ui.loans.LoanUi(
            app.ledgerline.android.ui.loans.LoanForm.start(loanWho, app.ledgerline.android.ui.loans.LoanKind.Waive, listOf(app.ledgerline.android.ui.loans.OpenLoan("USD", 20_000)), loanAccounts, "2026-11-11").copy(categoryId = "c1"),
            expenseCategories = listOf(app.ledgerline.android.ui.design.Choice("c1", "Gifts")),
        ),
    )

    @Test
    fun loanRenameSheet() = sheetShot("loan-rename") {
        app.ledgerline.android.ui.loans.RenameContent(
            app.ledgerline.android.ui.loans.PersonUi(app.ledgerline.android.ui.loans.PersonAsk(app.ledgerline.android.ui.loans.PersonTask.Rename, "sam-rivera", "Sam Rivera", null, null, null, 1)),
            app.ledgerline.android.ui.loans.LoanPersonTaps({}, {}, {}),
        )
    }

    @Test
    fun loanLendSheet() = loanShot("loan-lend", app.ledgerline.android.ui.loans.LoanKind.Lend) { it.copy(amount = "50.00") }

    @Test
    fun loanBorrowSheet() = loanShot("loan-borrow", app.ledgerline.android.ui.loans.LoanKind.Borrow)

    @Test
    fun loanRepaySheet() = loanShot(
        "loan-repay", app.ledgerline.android.ui.loans.LoanKind.Repay, listOf(app.ledgerline.android.ui.loans.OpenLoan("USD", 20_000)),
    ) { it.copy(amount = "75.00") }

    /** Two open loans: the Currency row shows, and only accounts in the chosen currency are offered. */
    @Test
    fun loanRepayTwoCurrencies() = loanShot(
        "loan-repay-currency", app.ledgerline.android.ui.loans.LoanKind.Repay,
        listOf(app.ledgerline.android.ui.loans.OpenLoan("USD", -15_000), app.ledgerline.android.ui.loans.OpenLoan("EUR", 4_000)),
    ) { it.withCurrency("EUR").copy(amount = "10.00") }

    @Test
    fun loanProblems() = loanShot(
        "loan-problems", app.ledgerline.android.ui.loans.LoanKind.Repay, listOf(app.ledgerline.android.ui.loans.OpenLoan("USD", 20_000)),
        change = { it.copy(amount = "250.00") }, error = app.ledgerline.android.online.WriteError.Offline,
    )

    private val moreSummaryFixture = app.ledgerline.android.ui.more.MoreSummary(
        owed = Money(35_400, "USD"), owedClients = 4, lent = Money(89_189, "USD"), categoryGroups = 9, categorySubs = 18, accounts = 4, version = "0.1.4",
    )

    @Test
    fun moreOffline() = shot("more-offline", Tab.More) {
        MoreContent(MoreActions({}, {}, {}, {}, {}), app.ledgerline.android.ui.more.MoreSummary(version = "0.1.4"), ListBottomSpace)
    }

    @Test
    fun more() = shot("more", Tab.More) { MoreContent(MoreActions({}, {}, {}, {}, {}), moreSummaryFixture, ListBottomSpace) }

    private val longNotes = "Check for updates from Settings, or let the app look when it opens.\n" +
        "- See what is new before you download.\n" +
        "- The file is checked against the release and the signing key before Android is asked to install it.\n" +
        "- Filters on Transactions can stay for as long as you choose.\n" +
        "- Fixes for lists that did not line up at the largest text size."

    private val sampleRelease = app.ledgerline.android.update.Release(
        "android-v0.1.3", "0.1.3", 103, longNotes, "ledgerline-android-0.1.3.apk", 12_582_912, "ledgerline-android-0.1.3.apk.sha256",
    )

    private val olderRelease = sampleRelease.copy(tag = "android-v0.1.2", name = "0.1.2", code = 102, notes = "- A fix for the lock screen on some phones.")
    private val oldestRelease = sampleRelease.copy(tag = "android-v0.1.1", name = "0.1.1", code = 101, notes = "")

    private fun updateScreen(name: String, state: app.ledgerline.android.update.UpdateState) = shot(name, Tab.More) {
        app.ledgerline.android.ui.update.UpdateContent(
            "0.1.2", state, listOf(sampleRelease, olderRelease, oldestRelease), true,
            app.ledgerline.android.ui.update.UpdateActions({}, {}, {}, {}, {}, {}), ListBottomSpace,
        )
    }

    @Test
    fun updateAvailable() = updateScreen("update-available", app.ledgerline.android.update.UpdateState.Available(sampleRelease))

    @Test
    fun updateDownloading() = updateScreen("update-downloading", app.ledgerline.android.update.UpdateState.Downloading(sampleRelease, 6_291_456))

    @Test
    fun updateReady() = updateScreen("update-ready", app.ledgerline.android.update.UpdateState.Ready(sampleRelease, needsPermission = true))

    @Test
    fun updateRefused() = updateScreen(
        "update-refused",
        app.ledgerline.android.update.UpdateState.Failed(
            app.ledgerline.android.update.UpdateProblem.Refused(app.ledgerline.android.update.Refusal.WrongCertificate),
            sampleRelease,
        ),
    )

    @Test
    fun updateUpToDate() = updateScreen("update-up-to-date", app.ledgerline.android.update.UpdateState.UpToDate)

    @Test
    fun homeWithUpdateNotice() = shot("home-update", Tab.Home) {
        val month = homeSummary(590005)
        HomeContent(
            homeStatus, Online.Ready(month), Mirrored.Ready(accounts.take(2)), null, false, homeActions,
            banner = { app.ledgerline.android.ui.update.UpdateNotice("0.1.3", {}, {}) },
        )
    }

    @Test
    fun moreWithUpdateNotice() = shot("more-update", Tab.More) {
        MoreContent(MoreActions({}, {}, {}, {}, {}), moreSummaryFixture, ListBottomSpace, notice = { app.ledgerline.android.ui.update.UpdateNotice("0.1.3", {}, {}) })
    }

    private val categoryItems = listOf(
        app.ledgerline.android.mirror.syncCategory(1, "Food and groceries for the whole household").toRow("l"),
        app.ledgerline.android.mirror.syncCategory(2, "Groceries", parentN = 1).toRow("l"),
        app.ledgerline.android.mirror.syncCategory(3, "Dining out", parentN = 1, archived = true).toRow("l"),
        app.ledgerline.android.mirror.syncCategory(4, "Transport").toRow("l"),
        app.ledgerline.android.mirror.syncCategory(5, "Old project", archived = true).toRow("l"),
        app.ledgerline.android.mirror.syncCategory(6, "Salary", kind = "income").toRow("l"),
    )

    private val categoryActions = app.ledgerline.android.ui.categories.Taps().actions()

    private fun categoriesShot(name: String, view: app.ledgerline.android.ui.categories.CategoriesView, items: List<app.ledgerline.android.mirror.CategoryRow> = categoryItems) = shot(name, Tab.More) {
        app.ledgerline.android.ui.categories.CategoriesContent(
            view,
            app.ledgerline.android.ui.categories.categoryGroups(
                items, view.kind, app.ledgerline.android.ui.categories.effectiveStatus(items, view.kind, view.status), view.search,
            ),
            items,
            categoryActions,
            ListBottomSpace,
        )
    }

    private fun tagRowFixture(n: Int, name: String, archived: Boolean = false) =
        app.ledgerline.android.mirror.TagRow("ledger-a", "tag-$n", 1, "2026-10-01T00:00:00Z", "2026-10-01T00:00:00Z", null, name, if (archived) "2026-10-02T00:00:00Z" else null)

    private val tagItems = listOf(
        tagRowFixture(1, "work"), tagRowFixture(2, "weekend trip"), tagRowFixture(3, "reimbursable"), tagRowFixture(4, "holiday"),
        tagRowFixture(5, "A tag with a rather long name that must wrap"), tagRowFixture(6, "old project", archived = true), tagRowFixture(7, "2024 taxes", archived = true),
    )
    private val tagUsage = mapOf("tag-1" to 128, "tag-2" to 14, "tag-3" to 1, "tag-4" to 0, "tag-5" to 3, "tag-6" to 9, "tag-7" to 41)
    private val tagActions = app.ledgerline.android.ui.tags.TagsActions({}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {})

    private fun tagsShot(
        name: String,
        view: app.ledgerline.android.ui.tags.TagsView = app.ledgerline.android.ui.tags.TagsView(),
        items: List<app.ledgerline.android.mirror.TagRow> = tagItems,
    ) = shot(name, Tab.More) {
        app.ledgerline.android.ui.tags.TagsContent(view, app.ledgerline.android.ui.tags.tagGroups(items, view.search), tagUsage, items, tagActions, ListBottomSpace)
    }

    @Test
    fun homeWithMissingRatesAsButtons() = shot("home-missing-rates", Tab.Home) {
        val month = homeSummary(590005).copy(
            moneyIn = Money(250000, "USD"),
            moneyOut = Money(71295, "USD"),
            owed = HomeOwed(Money(35400, "USD"), 4, listOf("BDT"), listOf("BDT")),
            loans = homeSummary().loans.copy(lent = Money(89189, "USD"), borrowed = Money(125000, "USD")),
            unconvertedCurrencies = listOf("EUR"),
        )
        HomeContent(homeStatus, Online.Ready(month), Mirrored.Ready(accounts), null, false, homeActions)
    }

    private fun currencyFixture(n: Int, code: String, rate: String?, source: String = "api") = app.ledgerline.android.ui.currencies.CurrencyItem(
        app.ledgerline.android.mirror.CurrencyRow("ledger-a", "cur-$n", 1, "2026-10-01T00:00:00Z", "2026-10-01T00:00:00Z", null, code),
        rate?.let { app.ledgerline.android.mirror.RateRow("ledger-a", "rate-$n", 1, "2026-10-01T00:00:00Z", "2026-10-01T00:00:00Z", null, code, "2026-10-21", it, source) },
    )

    private val currencyItems = listOf(
        currencyFixture(1, "BDT", "0.0081967213", "manual"), currencyFixture(2, "EUR", "1.1217"), currencyFixture(3, "GBP", "1.2658"),
        currencyFixture(4, "JPY", null),
    )
    private val currencyActions = app.ledgerline.android.ui.currencies.CurrenciesActions({}, {}, {}, {}, {}, {}, {}, {})

    private fun currenciesShot(
        name: String,
        view: app.ledgerline.android.ui.currencies.CurrenciesView = app.ledgerline.android.ui.currencies.CurrenciesView(),
        items: List<app.ledgerline.android.ui.currencies.CurrencyItem>? = currencyItems,
    ) = shot(name, Tab.More) {
        app.ledgerline.android.ui.currencies.CurrenciesContent(view, items, currencyActions, ListBottomSpace)
    }

    @Test
    fun currencies() = currenciesShot("currencies")

    @Test
    fun currenciesEmpty() = currenciesShot("currencies-empty", items = emptyList())

    @Test
    fun currenciesAfterARefresh() = currenciesShot(
        "currencies-refreshed",
        app.ledgerline.android.ui.currencies.CurrenciesView(
            notice = app.ledgerline.android.ui.currencies.CurrencyNotice.Refreshed(app.ledgerline.api.RefreshRatesResult(2, 1, listOf("JPY"))),
        ),
    )

    @Test
    fun currenciesRefreshing() = currenciesShot("currencies-refreshing", app.ledgerline.android.ui.currencies.CurrenciesView(refreshing = true))

    @Test
    fun currenciesRefreshFailed() = currenciesShot(
        "currencies-refresh-failed",
        app.ledgerline.android.ui.currencies.CurrenciesView(error = app.ledgerline.android.online.WriteError.Offline),
    )

    private fun currencySheetShot(name: String, item: app.ledgerline.android.ui.currencies.CurrencyItem, typed: String, problem: Boolean = false, error: app.ledgerline.android.online.WriteError? = null) =
        sheetShot(name) {
            app.ledgerline.android.ui.currencies.CurrencySheetContent(
                item, app.ledgerline.android.ui.currencies.CurrencySheet(item.code, typed, problem), false, error, currencyActions,
            )
        }

    @Test
    fun currencySheetOfAFetchedRate() = currencySheetShot("currency-sheet", currencyItems[1], "0.8915")

    @Test
    fun currencySheetOfARateSetByYou() = currencySheetShot("currency-sheet-manual", currencyItems[0], "122")

    @Test
    fun currencySheetWithNoRateYet() = currencySheetShot("currency-sheet-none", currencyItems[3], "")

    @Test
    fun currencySheetWithAProblemAndAnError() =
        currencySheetShot("currency-sheet-problem", currencyItems[1], "abc", problem = true, error = app.ledgerline.android.online.WriteError.Offline)

    @Test
    fun currencyDeleteQuestion() = fullShot("currency-delete") {
        QuestionCard(
            androidx.compose.ui.res.stringResource(R.string.currency_delete_title, "EUR"),
            androidx.compose.ui.res.stringResource(R.string.currency_delete_confirm), {}, {}, danger = true,
        ) { androidx.compose.material3.Text(androidx.compose.ui.res.stringResource(R.string.currency_delete_body)) }
    }

    @Test
    fun currencyAddSheet() = sheetShot("currency-add") {
        app.ledgerline.android.ui.currencies.AddCurrencyContent(app.ledgerline.android.ui.currencies.AddCurrencyForm(), false, null, currencyActions)
    }

    @Test
    fun currencyAddSheetWithOneChosenAndAProblem() = sheetShot("currency-add-chosen") {
        app.ledgerline.android.ui.currencies.AddCurrencyContent(
            app.ledgerline.android.ui.currencies.AddCurrencyForm("CAD"), false, app.ledgerline.android.online.WriteError.Offline, currencyActions,
        )
    }

    @Test
    fun currencyList() = sheetShot("currency-list") {
        PickerContent(
            title = "Currency",
            choices = app.ledgerline.android.ui.currencies.addableCurrencies(listOf("USD", "EUR")),
            selected = null,
            onSelect = {},
            onCancel = {},
        )
    }

    @Test
    fun tags() = tagsShot("tags")

    @Test
    fun tagsWithTheArchivedFoldOpen() = tagsShot("tags-archived-open", app.ledgerline.android.ui.tags.TagsView(archivedOpen = true))

    @Test
    fun tagsSearching() = tagsShot("tags-search", app.ledgerline.android.ui.tags.TagsView(search = "o"))

    @Test
    fun tagsWithANotice() = tagsShot("tags-notice", app.ledgerline.android.ui.tags.TagsView(notice = app.ledgerline.android.ui.tags.TagNotice.Added("holiday")))

    @Test
    fun tagsNone() = tagsShot("tags-empty", items = emptyList())

    @Test
    fun tagsNoMatch() = tagsShot("tags-none-match", app.ledgerline.android.ui.tags.TagsView(search = "zzz"))

    @Test
    fun tagAddSheet() = sheetShot("tag-add") {
        app.ledgerline.android.ui.tags.TagFormContent(app.ledgerline.android.ui.tags.TagForm("holiday 2026"), tagItems, false, null, tagActions)
    }

    @Test
    fun tagActionsForAnActiveTag() = sheetShot("tag-actions") {
        app.ledgerline.android.ui.tags.TagActionsContent(tagItems[0], tagActions)
    }

    @Test
    fun tagActionsForAnArchivedTag() = sheetShot("tag-actions-archived") {
        app.ledgerline.android.ui.tags.TagActionsContent(tagItems[5], tagActions)
    }

    @Test
    fun tagRenameSheet() = sheetShot("tag-rename") {
        app.ledgerline.android.ui.tags.TagFormContent(app.ledgerline.android.ui.tags.TagForm("office", tagItems[0]), tagItems, false, null, tagActions)
    }

    @Test
    fun tagRenameSheetUnchanged() = sheetShot("tag-rename-unchanged") {
        app.ledgerline.android.ui.tags.TagFormContent(app.ledgerline.android.ui.tags.TagForm("work", tagItems[0]), tagItems, false, null, tagActions)
    }

    @Test
    fun tagRenameSheetWithATakenName() = sheetShot("tag-rename-taken") {
        app.ledgerline.android.ui.tags.TagFormContent(app.ledgerline.android.ui.tags.TagForm("holiday", tagItems[0]), tagItems, false, null, tagActions)
    }

    @Test
    fun tagRenameSheetWithAnError() = sheetShot("tag-rename-error") {
        app.ledgerline.android.ui.tags.TagFormContent(
            app.ledgerline.android.ui.tags.TagForm("office", tagItems[0]), tagItems, false,
            app.ledgerline.android.online.WriteError.Rejected("This record changed. Reload and try again."), tagActions,
        )
    }

    private fun acct(n: Int, name: String, type: String, balance: Long, archived: Boolean = false, currency: String = "USD") =
        app.ledgerline.android.ui.accounts.AccountItem(
            app.ledgerline.android.mirror.AccountRow("l", "acct-$n", 3, app.ledgerline.android.mirror.Stamp, app.ledgerline.android.mirror.Stamp, null, name, type, currency, balance, currency, null, null, null, null, null, null, null, if (archived) app.ledgerline.android.mirror.Stamp else null),
            balance, 0,
        )

    private val accountFixture = listOf(
        acct(1, "Everyday checking", "bank", 184_250), acct(2, "Wallet", "cash", 4_500), acct(3, "Overdrawn current account", "bank", -1_200),
        acct(4, "Savings with a rather long name that must wrap", "savings", 1_250_000), acct(5, "Yen wallet", "wallet", 80_000, currency = "JPY"),
        acct(6, "Travel card", "card", -42_075), acct(7, "Car loan", "loan", -900_000), acct(8, "Card with credit", "card", 2_500),
        acct(9, "Old savings", "savings", 10_000, archived = true), acct(10, "Closed account", "bank", 0, archived = true),
    )
    private val accountActions = app.ledgerline.android.ui.accounts.AccountsActions({}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {})

    private fun accountsShot(name: String, view: app.ledgerline.android.ui.accounts.AccountsView = app.ledgerline.android.ui.accounts.AccountsView(), items: List<app.ledgerline.android.ui.accounts.AccountItem> = accountFixture) = shot(name, Tab.More) {
        app.ledgerline.android.ui.accounts.AccountsContent(view, app.ledgerline.android.ui.accounts.accountGroups(items), accountActions, ListBottomSpace)
    }

    // ---- Recurring (the rules, the rule's sheet and its delete question)

    private val recurringActions = app.ledgerline.android.ui.recurring.RecurringActions({}, {}, {}, {}, {}, {}, {}, {}, {})
    private val recurringNames = mapOf("acct-1" to "Everyday", "acct-2" to "Savings jar")
    private val recurringFixture = listOf(
        app.ledgerline.android.ui.recurring.recurringRule(),
        app.ledgerline.android.ui.recurring.recurringRule(id = "r2", title = "Salary", kind = "income", amount = 300_000, accountId = "acct-2", frequency = "week", interval = 2, nextDate = "2026-11-06"),
        app.ledgerline.android.ui.recurring.recurringRule(id = "r3", title = "Gym", amount = -4_500, needsAttention = 2),
        app.ledgerline.android.ui.recurring.recurringRule(id = "r4", title = "Move to savings", kind = "transfer", amount = 50_000, nextDate = "2026-11-01", paused = true, pausedReason = "manual"),
        app.ledgerline.android.ui.recurring.recurringRule(id = "r5", title = "Old subscription", amount = -999, nextDate = null),
    )
    private val recurringRuns = Online.Ready(
        listOf(
            app.ledgerline.android.ui.recurring.recurringRun(id = "u3", date = "2026-10-01"),
            app.ledgerline.android.ui.recurring.recurringRun(id = "u2", date = "2026-09-01", status = "attention", reason = "No rate for that day"),
            app.ledgerline.android.ui.recurring.recurringRun(id = "u1", date = "2026-08-01", status = "skipped"),
        ),
    )

    private fun recurringShot(
        name: String,
        state: Online<app.ledgerline.android.ui.recurring.RecurringData> = Online.Ready(app.ledgerline.android.ui.recurring.RecurringData(recurringFixture, "America/Chicago", true)),
        private: Boolean = false,
    ) = shot(name, Tab.More, private) {
        app.ledgerline.android.ui.recurring.RecurringContent(state, recurringNames, null, Online.Loading, recurringActions, ListBottomSpace, today = java.time.LocalDate.of(2026, 10, 25))
    }

    @Test
    fun recurring() = recurringShot("recurring")

    @Test
    fun recurringMasked() = recurringShot("recurring-private", private = true)

    @Test
    fun recurringEmpty() = recurringShot("recurring-empty", Online.Ready(app.ledgerline.android.ui.recurring.RecurringData(emptyList(), "America/Chicago", true)))

    @Test
    fun recurringWithNoTimeZone() = recurringShot("recurring-no-zone", Online.Ready(app.ledgerline.android.ui.recurring.RecurringData(emptyList(), null, true)))

    @Test
    fun recurringOffline() = recurringShot("recurring-offline", Online.Offline)

    private fun recurringSheetShot(name: String, rule: app.ledgerline.api.RecurringRule, ui: app.ledgerline.android.ui.recurring.RuleSheetUi, runs: Online<List<app.ledgerline.api.RecurringRun>> = recurringRuns) = sheetShot(name) {
        app.ledgerline.android.ui.recurring.RuleSheetContent(rule, ui, runs, java.time.LocalDate.of(2026, 10, 25), recurringActions)
    }

    @Test
    fun recurringSheet() = recurringSheetShot("recurring-sheet", recurringFixture[2], app.ledgerline.android.ui.recurring.RuleSheetUi("r3"))

    @Test
    fun recurringSheetOfAPausedRule() = recurringSheetShot("recurring-sheet-paused", recurringFixture[3], app.ledgerline.android.ui.recurring.RuleSheetUi("r4"), Online.Ready(emptyList()))

    @Test
    fun recurringSheetWithARefusal() = recurringSheetShot(
        "recurring-sheet-error", recurringFixture[0],
        app.ledgerline.android.ui.recurring.RuleSheetUi("rule-1", error = WriteError.Rejected("This rule changed somewhere else.")),
    )

    private val formActions = app.ledgerline.android.ui.recurring.RuleFormActions({}, {}, {}, {}, {}, {}, {})
    private val formToday = java.time.LocalDate.of(2026, 10, 25)
    private val formAccounts = listOf(
        app.ledgerline.android.ui.recurring.recurringAccount("acct-1", "Everyday"),
        app.ledgerline.android.ui.recurring.recurringAccount("acct-2", "Savings jar", "EUR"),
        app.ledgerline.android.ui.recurring.recurringAccount("acct-3", "Rainy day"),
    )
    private val formCategories = listOf(
        app.ledgerline.android.ui.recurring.recurringCategory("cat-1", "Rent"),
        app.ledgerline.android.ui.recurring.recurringCategory("cat-2", "Subscriptions"),
        app.ledgerline.android.ui.recurring.recurringCategory("cat-fee", "Bank fees"),
        app.ledgerline.android.ui.recurring.recurringCategory("cat-bonus", "Sign-up bonus", "income"),
    )
    private val formTags = listOf(Choice("tag-1", "Home"), Choice("tag-2", "Fixed costs"))

    private fun ruleFormUi(
        form: app.ledgerline.android.ui.recurring.RuleForm,
        editing: app.ledgerline.api.RecurringRule? = null,
        initial: app.ledgerline.android.ui.recurring.RuleForm = form,
    ) = app.ledgerline.android.ui.recurring.RuleFormUi(form, initial, editing, formToday, formAccounts, formCategories, formTags, formTags)

    private fun recurringFormShot(name: String, ui: app.ledgerline.android.ui.recurring.RuleFormUi) = sheetShot(name) {
        app.ledgerline.android.ui.recurring.RuleFormContent(ui, formActions)
    }

    private val newRuleForm = app.ledgerline.android.ui.recurring.RuleForm(accountId = "acct-1", startDate = "2026-10-25")
    private val filledRuleForm = newRuleForm.copy(title = "Rent", amount = "1200", categoryId = "cat-1", startDate = "2026-08-31")

    @Test
    fun recurringFormNew() = recurringFormShot("recurring-form-new", ruleFormUi(newRuleForm))

    @Test
    fun recurringFormFilledWithWhatIsAlreadyDue() = recurringFormShot("recurring-form-filled", ruleFormUi(filledRuleForm))

    @Test
    fun recurringFormWithProblems() = recurringFormShot("recurring-form-problems", ruleFormUi(newRuleForm.copy(interval = "0")).copy(showProblems = true))

    @Test
    fun recurringFormEditingWithMoreOpen() = recurringFormShot(
        "recurring-form-edit",
        ruleFormUi(
            filledRuleForm.copy(moreOpen = true, endDate = "2027-06-30", payee = "Landlord", note = "Flat 2", tagIds = listOf("tag-1", "tag-2")),
            editing = app.ledgerline.android.ui.recurring.recurringRule(accountId = "acct-1", categoryId = "cat-1"),
            initial = filledRuleForm,
        ),
    )

    private val transferRuleForm = newRuleForm.copy(
        kind = "transfer", title = "Top up savings", amount = "250", toAccountId = "acct-3", feeText = "1.5%", feeCategoryId = "cat-fee", startDate = "2026-10-25",
    )

    @Test
    fun recurringFormTransfer() = recurringFormShot("recurring-form-transfer", ruleFormUi(transferRuleForm))

    @Test
    fun recurringFormTransferBetweenTwoCurrencies() = recurringFormShot(
        "recurring-form-transfer-currencies",
        ruleFormUi(
            transferRuleForm.copy(
                toAccountId = "acct-2", receivedAmount = "230", feeText = "2", bonusOn = true, bonusAmount = "1.50", bonusCategoryId = "cat-bonus", moreOpen = true,
                tagIds = listOf("tag-1"),
            ),
        ),
    )

    @Test
    fun recurringFormTransferWithProblems() = recurringFormShot(
        "recurring-form-transfer-problems",
        ruleFormUi(newRuleForm.copy(kind = "transfer", title = "Top up", amount = "250", feeText = "2", bonusOn = true, moreOpen = true)).copy(showProblems = true),
    )

    @Test
    fun recurringFormEditingATransfer() = recurringFormShot(
        "recurring-form-transfer-edit",
        ruleFormUi(
            transferRuleForm,
            editing = app.ledgerline.android.ui.recurring.recurringRule(kind = "transfer", accountId = "acct-1"),
        ),
    )

    @Test
    fun recurringFormWithARefusal() = recurringFormShot(
        "recurring-form-error",
        ruleFormUi(filledRuleForm).copy(error = WriteError.Rejected("Set the ledger time zone first.")),
    )

    @Test
    fun recurringFormSaving() = recurringFormShot("recurring-form-saving", ruleFormUi(filledRuleForm).copy(saving = true))

    @Test
    fun recurringDeleteQuestion() = sheetShot("recurring-delete") {
        QuestionCard(androidx.compose.ui.res.stringResource(R.string.recurring_delete_title, "Rent"), androidx.compose.ui.res.stringResource(R.string.recurring_delete_confirm), {}, {}, danger = true) {
            androidx.compose.material3.Text(androidx.compose.ui.res.stringResource(R.string.recurring_delete_body))
        }
    }

    @Test
    fun accounts() = accountsShot("accounts")

    @Test
    fun accountsWithTheArchivedFoldOpen() = accountsShot("accounts-archived-open", app.ledgerline.android.ui.accounts.AccountsView(archivedOpen = true))

    @Test
    fun accountsWithANotice() = accountsShot("accounts-notice", app.ledgerline.android.ui.accounts.AccountsView(notice = app.ledgerline.android.ui.accounts.AccountNotice.Archived("Old savings")))

    @Test
    fun accountsEmpty() = accountsShot("accounts-empty", items = emptyList())

    @Test
    fun accountsWithARefusalUnderTheBar() = accountsShot(
        "accounts-error",
        app.ledgerline.android.ui.accounts.AccountsView(error = app.ledgerline.android.online.WriteError.Rejected("This account is used by a recurring rule. Remove the rule first, or archive the account.")),
    )

    @Test
    fun accountActionsForAnActiveAccount() = sheetShot("account-actions") { app.ledgerline.android.ui.accounts.AccountActionsContent(accountFixture[0].row, accountActions) }

    @Test
    fun accountActionsForAnArchivedAccount() = sheetShot("account-actions-archived") { app.ledgerline.android.ui.accounts.AccountActionsContent(accountFixture[8].row, accountActions) }

    // ---- Balance corrections (ADR 0059): Update balance, a saved correction and the rows that show one

    private val correctionActions = app.ledgerline.android.ui.correction.CorrectionActions({}, {}, {}, {})

    private fun updating(amount: String = "", negative: Boolean = false, liability: Boolean = false, balance: Long = 184_250, note: String = "") =
        app.ledgerline.android.ui.correction.CorrectionState(
            "s", app.ledgerline.android.ui.correction.CorrectionMode.UpdateBalance, "a1", "Everyday checking",
            app.ledgerline.android.ui.correction.CorrectionForm("USD", amount, negative, "2026-10-23", note), liability = liability, balance = balance,
        )

    private fun changing(amount: String = "42.50", negative: Boolean = false, note: String = "Found a receipt") =
        app.ledgerline.android.ui.correction.CorrectionState(
            "s", app.ledgerline.android.ui.correction.CorrectionMode.Change, "a1", "Everyday checking",
            app.ledgerline.android.ui.correction.CorrectionForm("USD", amount, negative, "2026-10-20", note),
            before = app.ledgerline.android.ui.correction.CorrectionForm("USD", "40.00", negative, "2026-10-20", note), canDelete = true,
        )

    @Test
    fun correctionUpdateBalanceEmpty() = fullShot("correction-update-empty") {
        app.ledgerline.android.ui.correction.CorrectionContent(updating(), correctionActions)
    }

    @Test
    fun correctionUpdateBalanceWithADifference() = fullShot("correction-update-difference") {
        app.ledgerline.android.ui.correction.CorrectionContent(updating("1900.00", note = "Counted the cash in the drawer"), correctionActions)
    }

    @Test
    fun correctionUpdateBalanceAlreadyMatches() = fullShot("correction-update-matches") {
        app.ledgerline.android.ui.correction.CorrectionContent(updating("1842.50"), correctionActions)
    }

    @Test
    fun correctionUpdateBalanceOfACardOwed() = fullShot("correction-update-card") {
        app.ledgerline.android.ui.correction.CorrectionContent(updating("400.75", negative = true, liability = true, balance = -42_075), correctionActions)
    }

    @Test
    fun correctionUpdateBalanceWithAProblem() = fullShot("correction-update-problem") {
        app.ledgerline.android.ui.correction.CorrectionContent(updating("12.345"), correctionActions)
    }

    @Test
    fun correctionUpdateBalanceHidden() = fullShot("correction-update-hidden") {
        CompositionLocalProvider(LocalPrivacy provides true) {
            app.ledgerline.android.ui.correction.CorrectionContent(updating("1900.00"), correctionActions)
        }
    }

    @Test
    fun correctionEdit() = fullShot("correction-edit") {
        app.ledgerline.android.ui.correction.CorrectionContent(changing(), correctionActions)
    }

    @Test
    fun correctionEditOfMoneyTakenOff() = fullShot("correction-edit-taken-off") {
        app.ledgerline.android.ui.correction.CorrectionContent(changing("12.00", negative = true, note = ""), correctionActions)
    }

    @Test
    fun correctionRefusedForAnArchivedAccount() = fullShot("correction-refused") {
        app.ledgerline.android.ui.correction.CorrectionContent(updating().copy(refusal = app.ledgerline.android.ui.correction.Refusal.Archived), correctionActions)
    }

    @Test
    fun transactionsWithBalanceCorrections() = shot("transactions-corrections", Tab.Transactions) {
        val lines = listOf(
            ShownLine(entry("c1", "2026-10-22", "adjustment", 4_250, null, null, "Everyday checking"), unsent = true),
            ShownLine(entry("e1", "2026-10-22", "expense", -5100, "Corner cafe", "Eating out", "Everyday checking"), unsent = false),
            ShownLine(entry("c2", "2026-10-21", "adjustment", -1_200, null, null, "Travel card"), unsent = false),
            ShownLine(entry("e4", "2026-10-21", "income", 250000, "Payroll", "Salary", "Everyday checking"), unsent = false),
        )
        TransactionsContent(homeStatus.copy(attention = 0), Mirrored.Ready(lines), canShowMore = false, onShowMore = {}, EntryFilters(), filterOptions, false, {}, {}, {}, {}, onOpen = {})
    }

    @Test
    fun attentionWithARejectedCorrection() = shot("attention-correction", Tab.Home) {
        app.ledgerline.android.ui.home.AttentionContent(
            listOf(
                app.ledgerline.android.overlay.AttentionItem(
                    "k1", "transaction.create", null, 4_250, "USD", app.ledgerline.android.overlay.AttentionReason.Rejected, "The account is archived.", canKeepMine = false, correction = true,
                ),
            ),
            attentionActions,
        )
    }

    private fun accountFormShot(name: String, form: app.ledgerline.android.ui.accounts.AccountForm, view: app.ledgerline.android.ui.accounts.AccountsView = app.ledgerline.android.ui.accounts.AccountsView(), centsFirst: Boolean = false) = fullShot(name, centsFirst) {
        app.ledgerline.android.ui.accounts.AccountsContent(view.copy(form = form), null, accountActions, ListBottomSpace)
    }

    @Test
    fun accountAdd() = accountFormShot("account-add", app.ledgerline.android.ui.accounts.accountFormFor(null, "USD"))

    @Test
    fun accountAddInALedgerWithAnotherCurrency() = accountFormShot(
        "account-add-currency", app.ledgerline.android.ui.accounts.accountFormFor(null, "USD").copy(name = "Euro savings", amount = "2500", currency = "EUR").let { it.copy(type = "savings") },
        app.ledgerline.android.ui.accounts.AccountsView(currencies = listOf("USD", "EUR")),
    )

    @Test
    fun accountAddACardOwingMoney() = accountFormShot(
        "account-add-card", app.ledgerline.android.ui.accounts.accountFormFor(null, "USD").copy(name = "Travel card", amount = "420.75").withType("card"),
    )

    @Test
    fun accountAddWithProblems() = accountFormShot(
        "account-add-problems", app.ledgerline.android.ui.accounts.accountFormFor(null, "USD").copy(name = "", amount = "12.5.5"), app.ledgerline.android.ui.accounts.AccountsView(showProblems = true),
    )

    private val settingsChoices = app.ledgerline.android.ui.accounts.AccountsView(
        incomeCategories = listOf(Choice("c1", "Interest"), Choice("c2", "Salary")),
        expenseCategories = listOf(Choice("c3", "Bank fees"), Choice("c4", "Transport")),
    )

    @Test
    fun accountAddWithTheTransferSettingsOpen() = accountFormShot(
        "account-add-settings", app.ledgerline.android.ui.accounts.accountFormFor(null, "USD").copy(name = "Mobile wallet", settingsOpen = true), settingsChoices,
    )

    @Test
    fun accountAddWithABonusAndAFee() = accountFormShot(
        "account-add-settings-filled",
        app.ledgerline.android.ui.accounts.accountFormFor(null, "USD").copy(
            name = "Mobile wallet", settingsOpen = true, bonusRate = "2.5", bonusCategoryId = "c1", fee = "1.5%", feeCategoryId = "c3",
        ),
        settingsChoices,
    )

    @Test
    fun accountEditWithSettingsAlreadyMade() = accountFormShot(
        "account-edit-settings",
        app.ledgerline.android.ui.accounts.accountFormFor(
            accountFixture[1].row.copy(inboundBonusBps = 250, bonusCategoryId = "c1", feeCategoryId = "c4", defaultFeeAmount = 200, defaultFeeCurrency = "USD"), "USD",
        ),
        settingsChoices,
    )

    @Test
    fun accountAddWithSettingsProblems() = accountFormShot(
        "account-add-settings-problems",
        app.ledgerline.android.ui.accounts.accountFormFor(null, "USD").copy(name = "Mobile wallet", settingsOpen = true, bonusRate = "101", fee = "0%"),
        settingsChoices.copy(showProblems = true),
    )

    @Test
    fun accountEdit() = accountFormShot("account-edit", app.ledgerline.android.ui.accounts.accountFormFor(accountFixture[2].row, "USD").copy(name = "Main account"), centsFirst = true)

    @Test
    fun accountEditUnchangedHasSaveOff() = accountFormShot("account-edit-unchanged", app.ledgerline.android.ui.accounts.accountFormFor(accountFixture[5].row, "USD"))

    @Test
    fun accountFormSavingWithAnError() = accountFormShot(
        "account-form-error", app.ledgerline.android.ui.accounts.accountFormFor(null, "USD").copy(name = "Savings jar", amount = "25"),
        app.ledgerline.android.ui.accounts.AccountsView(error = app.ledgerline.android.online.WriteError.Offline),
    )

    @Test
    fun accountArchiveQuestion() = fullShot("account-archive-question") {
        QuestionCard(
            androidx.compose.ui.res.stringResource(R.string.account_archive_title), androidx.compose.ui.res.stringResource(R.string.account_archive), {}, {},
        ) { androidx.compose.material3.Text(androidx.compose.ui.res.stringResource(R.string.account_archive_body, "Everyday checking")) }
    }

    @Test
    fun accountDeleteQuestionForAnUnusedAccount() = fullShot("account-delete-question") {
        QuestionCard(
            androidx.compose.ui.res.stringResource(R.string.account_delete_title), androidx.compose.ui.res.stringResource(R.string.account_delete), {}, {}, danger = true,
        ) { androidx.compose.material3.Text(androidx.compose.ui.res.stringResource(R.string.account_delete_body, "Travel card")) }
    }

    @Test
    fun accountDeleteQuestionForAnAccountInUse() = fullShot("account-delete-blocked") {
        QuestionCard(
            androidx.compose.ui.res.stringResource(R.string.account_delete_blocked_title), androidx.compose.ui.res.stringResource(R.string.account_delete_archive_instead), {}, {},
            cancel = androidx.compose.ui.res.stringResource(R.string.close),
        ) {
            androidx.compose.material3.Text(androidx.compose.ui.res.pluralStringResource(R.plurals.account_delete_blocked, 214, "Everyday checking", 214))
            androidx.compose.material3.Text(androidx.compose.ui.res.stringResource(R.string.account_delete_blocked_archive))
        }
    }

    @Test
    fun tagDeleteQuestionForAnUnusedTag() = fullShot("tag-delete-question") {
        QuestionCard(
            androidx.compose.ui.res.stringResource(R.string.tag_delete_title), androidx.compose.ui.res.stringResource(R.string.tag_delete_confirm), {}, {}, danger = true,
        ) { androidx.compose.material3.Text(androidx.compose.ui.res.stringResource(R.string.tag_delete_body, "holiday")) }
    }

    @Test
    fun tagDeleteQuestionForATagInUse() = fullShot("tag-delete-blocked") {
        QuestionCard(
            androidx.compose.ui.res.stringResource(R.string.tag_delete_blocked_title), androidx.compose.ui.res.stringResource(R.string.tag_delete_archive_instead), {}, {},
            cancel = androidx.compose.ui.res.stringResource(R.string.close),
        ) {
            androidx.compose.material3.Text(androidx.compose.ui.res.pluralStringResource(R.plurals.tag_delete_blocked, 128, "work", 128))
            androidx.compose.material3.Text(androidx.compose.ui.res.stringResource(R.string.tag_delete_blocked_archive))
        }
    }

    @Test
    fun tagDeleteQuestionForAnArchivedTagInUse() = fullShot("tag-delete-blocked-archived") {
        QuestionCard(
            androidx.compose.ui.res.stringResource(R.string.tag_delete_blocked_title), androidx.compose.ui.res.stringResource(R.string.close), {}, {}, cancel = null,
        ) { androidx.compose.material3.Text(androidx.compose.ui.res.pluralStringResource(R.plurals.tag_delete_blocked, 1, "old project", 1)) }
    }

    @Test
    fun tagsWithAnArchivedNotice() = tagsShot("tags-notice-archived", app.ledgerline.android.ui.tags.TagsView(notice = app.ledgerline.android.ui.tags.TagNotice.Archived("old project")))

    @Test
    fun tagsWithARefusalUnderTheBar() = tagsShot(
        "tags-error",
        app.ledgerline.android.ui.tags.TagsView(error = app.ledgerline.android.online.WriteError.Rejected("Remove this tag from its entries first, or archive it to keep its history.")),
    )

    @Test
    fun tagAddSheetWithATakenName() = sheetShot("tag-add-taken") {
        app.ledgerline.android.ui.tags.TagFormContent(app.ledgerline.android.ui.tags.TagForm("Work"), tagItems, false, null, tagActions)
    }

    @Test
    fun tagAddSheetWithAnError() = sheetShot("tag-add-error") {
        app.ledgerline.android.ui.tags.TagFormContent(
            app.ledgerline.android.ui.tags.TagForm("holiday 2026"), tagItems, false, app.ledgerline.android.online.WriteError.Offline, tagActions,
        )
    }

    /** A sheet's content on the sheet's own surface: the screenshot tool cannot capture the sheet itself (check that on the phone). */
    private fun sheetShot(name: String, content: @Composable () -> Unit) = shot(name, Tab.More) {
        androidx.compose.material3.Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.surface) { content() }
    }

    private val allOpen = categoryItems.filter { it.parentId == null }.map { it.id }.toSet()

    @Test
    fun categories() = categoriesShot("categories", app.ledgerline.android.ui.categories.CategoriesView())

    @Test
    fun categoriesOpen() = categoriesShot("categories-open", app.ledgerline.android.ui.categories.CategoriesView(expanded = allOpen))

    @Test
    fun categoriesSearching() = categoriesShot("categories-search", app.ledgerline.android.ui.categories.CategoriesView(search = "gro"))

    @Test
    fun categoriesIncome() = categoriesShot("categories-income", app.ledgerline.android.ui.categories.CategoriesView(kind = "income"))

    @Test
    fun categoriesEmpty() = categoriesShot("categories-empty", app.ledgerline.android.ui.categories.CategoriesView(), emptyList())

    @Test
    fun categoryAdd() = sheetShot("category-add") {
        app.ledgerline.android.ui.categories.CategoryFormContent(
            app.ledgerline.android.ui.categories.CategoryForm.forNew("expense").copy(name = "Pets", parentId = categoryItems[3].id),
            listOf(categoryItems[0], categoryItems[3]), false, false, null, categoryActions,
        )
    }

    @Test
    fun categoryEditWithAnError() = sheetShot("category-edit-error") {
        app.ledgerline.android.ui.categories.CategoryFormContent(
            app.ledgerline.android.ui.categories.CategoryForm.forEdit(categoryItems[1]).copy(name = "Dining out"),
            listOf(categoryItems[0], categoryItems[3]), false, false,
            app.ledgerline.android.online.WriteError.Rejected("A sibling category already has this name, including archived categories."),
            categoryActions,
        )
    }

    @Test
    fun categoryEditMainWithSubcategories() = sheetShot("category-edit-main") {
        app.ledgerline.android.ui.categories.CategoryFormContent(
            app.ledgerline.android.ui.categories.CategoryForm.forEdit(categoryItems[0]), emptyList(), true, false, null, categoryActions,
        )
    }

    @Test
    fun categoryActionsForAGroup() = sheetShot("category-actions") {
        app.ledgerline.android.ui.categories.CategoryActionsContent(categoryItems[3], categoryItems, categoryActions)
    }

    @Test
    fun categoryActionsForAnArchivedSubcategory() = sheetShot("category-actions-archived") {
        app.ledgerline.android.ui.categories.CategoryActionsContent(categoryItems[2], categoryItems, categoryActions)
    }

    @Test
    fun settingsUpdates() = shot("settings-updates", Tab.More) {
        SettingsContent(
            SettingsState(ThemeChoice.System, hideAmounts = false, centsFirst = true, allowScreenshots = false, filterKeep = FilterKeep(), showTotal = true, rollingRanges = true, updates = UpdatesInfo(auto = false, newVersion = "0.1.3"), unsent = 0, attention = 0, canLock = true, signingOut = false, pill = app.ledgerline.android.ui.settings.SyncPill.Synced),
            SettingsActions({}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}),
            ListBottomSpace,
            // The Updates card sits below the first screen of Settings; shift the page up so this shot shows it.
            androidx.compose.ui.Modifier.requiredHeight(2800.dp).offset(y = (-760).dp),
        )
    }

    @Test
    fun settings() = shot("settings", Tab.More) {
        SettingsContent(
            SettingsState(ThemeChoice.System, hideAmounts = false, centsFirst = true, allowScreenshots = false, filterKeep = FilterKeep(KeepMode.ForAWhile, 30, KeepUnit.Minutes), showTotal = true, rollingRanges = true, updates = UpdatesInfo(auto = true, newVersion = "0.1.3"), unsent = 0, attention = 2, canLock = true, signingOut = false, pill = app.ledgerline.android.ui.settings.SyncPill.Synced),
            SettingsActions({}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}),
            ListBottomSpace,
        )
    }

    /** The editor is full screen, outside the tab frame. */
    private fun fullShot(name: String, centsFirst: Boolean = false, content: @Composable () -> Unit) {
        val theme = if (dark) "dark" else "light"
        captureRoboImage("build/outputs/roborazzi/$name-${width}dp-$theme-font$fontScale.png") {
            LedgerlineTheme(darkTheme = dark) {
                CompositionLocalProvider(app.ledgerline.android.ui.editor.LocalCentsFirst provides centsFirst) {
                    androidx.compose.material3.Surface(androidx.compose.ui.Modifier.fillMaxSize(), color = androidx.compose.material3.MaterialTheme.colorScheme.background) { content() }
                }
            }
        }
    }

    private val editorAccounts = listOf(Choice("a1", "Everyday checking", "USD"), Choice("a2", "Wallet", "USD"), Choice("a3", "Savings account with a long name", "USD"))
    private val editorCategories = listOf(Choice("c1", "Food"), Choice("c2", "Food › Groceries"), Choice("c3", "Transport › Gas"), Choice("c4", "Home and garden", archived = true))
    private val editorTags = listOf(Choice("t1", "work"), Choice("t2", "weekend trip"), Choice("t3", "home"))
    private val editorActions = app.ledgerline.android.ui.editor.EditorActions({}, {}, {}, {}, {}, {}, {}, {})

    private fun editorForm(mode: app.ledgerline.android.ui.editor.EntryMode = app.ledgerline.android.ui.editor.EntryMode.Expense) = app.ledgerline.android.ui.editor.EditorForm(
        mode, "", "a1", null, null, "2026-10-23", "", "", emptyList(),
    )

    private fun editorState(
        form: app.ledgerline.android.ui.editor.EditorForm,
        isNew: Boolean = true,
        errors: Set<app.ledgerline.android.ui.editor.FormError> = emptySet(),
        readOnly: app.ledgerline.android.ui.editor.ReadOnly? = null,
    ) = app.ledgerline.android.ui.editor.EditorState(
        isNew, form,
        if (isNew) app.ledgerline.android.ui.editor.EntryMode.entries else listOf(form.mode),
        editorAccounts, editorAccounts.filter { it.id != form.accountId }, editorCategories, editorTags,
        readOnly = readOnly, canDelete = !isNew, canDuplicate = !isNew, errors = errors,
    )

    @Test
    fun editorNew() = fullShot("editor-new") {
        app.ledgerline.android.ui.editor.EditorContent(editorState(editorForm()), null, R.string.editor_title_new, editorActions)
    }

    private fun splitForm(vararg lines: app.ledgerline.android.ui.editor.SplitLine, amount: String = "30.00") =
        editorForm().copy(amount = amount, payee = "Corner market", splitLines = lines.toList())

    @Test
    fun editorSplit() = fullShot("editor-split") {
        val form = splitForm(
            app.ledgerline.android.ui.editor.SplitLine(null, "c1", "20.00", "Lunch for the team"),
            app.ledgerline.android.ui.editor.SplitLine(null, "c2", "", ""),
        )
        app.ledgerline.android.ui.editor.EditorContent(editorState(form), null, R.string.editor_title_new, editorActions)
    }

    @Test
    fun editorSplitAfterAFailedSave() = fullShot("editor-split-errors") {
        val form = splitForm(
            app.ledgerline.android.ui.editor.SplitLine(null, null, "", ""),
            app.ledgerline.android.ui.editor.SplitLine(null, "c1", "20.00", ""),
        )
        val state = editorState(form, errors = setOf(app.ledgerline.android.ui.editor.FormError.SplitsInvalid))
        app.ledgerline.android.ui.editor.EditorContent(state, null, R.string.editor_title_new, editorActions)
    }

    @Test
    fun editorSplitOverAssigned() = fullShot("editor-split-over") {
        val form = splitForm(
            app.ledgerline.android.ui.editor.SplitLine(null, "c1", "20.00", ""),
            app.ledgerline.android.ui.editor.SplitLine(null, "c3", "15.00", ""),
        )
        app.ledgerline.android.ui.editor.EditorContent(editorState(form), null, R.string.editor_title_new, editorActions)
    }

    @Test
    fun editorSplitOfAnEntryThatExists() = fullShot("editor-split-edit", centsFirst = true) {
        val form = splitForm(
            app.ledgerline.android.ui.editor.SplitLine("s1", "c1", "20.00", "Lunch"),
            app.ledgerline.android.ui.editor.SplitLine("s2", "c2", "7.50", ""),
            app.ledgerline.android.ui.editor.SplitLine("s3", "c4", "2.50", "Old pot"),
        )
        app.ledgerline.android.ui.editor.EditorContent(editorState(form, isNew = false), null, R.string.editor_title_entry, editorActions)
    }

    @Test
    fun editorEdit() = fullShot("editor-edit", centsFirst = true) {
        val form = editorForm().copy(
            amount = "37.71", categoryId = "c3", payee = "Corner station", note = "Trip to the lake house", time = "21:10",
            tagIds = listOf("t1", "t2"), pending = true,
        )
        app.ledgerline.android.ui.editor.EditorContent(editorState(form, isNew = false), null, R.string.editor_title_entry, editorActions)
    }

    /** A copy of a saved entry (ADR 0058): the Add form filled in, no amount, no trash and no copy icon. */
    @Test
    fun editorDuplicateOfAnEntry() = fullShot("editor-duplicate") {
        val form = editorForm().copy(categoryId = "c3", payee = "Corner station", tagIds = listOf("t1", "t2"))
        app.ledgerline.android.ui.editor.EditorContent(editorState(form), null, R.string.editor_title_duplicate_entry, editorActions)
    }

    @Test
    fun editorWithErrors() = fullShot("editor-errors") {
        val state = editorState(
            editorForm().copy(accountId = null),
            errors = setOf(
                app.ledgerline.android.ui.editor.FormError.AmountMissing, app.ledgerline.android.ui.editor.FormError.AccountMissing,
                app.ledgerline.android.ui.editor.FormError.CategoryMissing, app.ledgerline.android.ui.editor.FormError.CouldNotSave,
            ),
        )
        app.ledgerline.android.ui.editor.EditorContent(state, null, R.string.editor_title_new, editorActions)
    }

    @Test
    fun editorTransfer() = fullShot("editor-transfer") {
        val form = editorForm(app.ledgerline.android.ui.editor.EntryMode.Transfer)
            .copy(amount = "195.07", toAccountId = "a2", note = "Card payment", tagIds = listOf("t1", "t2"))
        app.ledgerline.android.ui.editor.EditorContent(editorState(form), null, R.string.editor_title_new, editorActions)
    }

    private val twoCurrencyAccounts = listOf(
        Choice("a1", "Everyday checking", "USD"), Choice("a2", "Euro account", "EUR"), Choice("a3", "Pound account with a long name", "GBP"),
    )

    private fun crossShot(
        name: String,
        from: String,
        to: String,
        form: app.ledgerline.android.ui.editor.EditorForm,
        stored: app.ledgerline.android.ui.clients.StoredRate = app.ledgerline.android.ui.clients.StoredRate.Looking,
        errors: Set<app.ledgerline.android.ui.editor.FormError> = emptySet(),
    ) = fullShot(name) {
        val cross = app.ledgerline.android.ui.editor.TransferCross(from, to, form.amount, form.received, form.rateTyped, stored)
        val state = app.ledgerline.android.ui.editor.EditorState(
            true, form, app.ledgerline.android.ui.editor.EntryMode.entries, twoCurrencyAccounts, twoCurrencyAccounts.filter { it.id != form.accountId },
            editorCategories, editorTags, errors = errors, cross = cross,
        )
        app.ledgerline.android.ui.editor.EditorContent(state, null, R.string.editor_title_new, editorActions)
    }

    private fun crossForm(from: String, to: String, amount: String, received: String, typed: String = "") =
        editorForm(app.ledgerline.android.ui.editor.EntryMode.Transfer).copy(accountId = from, toAccountId = to, amount = amount, received = received, rateTyped = typed)

    @Test
    fun editorTransferDollarsToEuros() = crossShot("editor-transfer-usd-eur", "USD", "EUR", crossForm("a1", "a2", "100.00", "89.15"))

    @Test
    fun editorTransferEurosToPoundsStoredRate() = crossShot(
        "editor-transfer-eur-gbp", "EUR", "GBP", crossForm("a2", "a3", "100.00", "86.00"),
        app.ledgerline.android.ui.clients.StoredRate.Found("1.0800000000", "2026-10-20"),
    )

    @Test
    fun editorTransferEurosToPoundsRateByHand() = crossShot(
        "editor-transfer-eur-gbp-typed", "EUR", "GBP", crossForm("a2", "a3", "100.00", "86.00", "0.93"),
        app.ledgerline.android.ui.clients.StoredRate.Found("1.0800000000", "2026-10-20"),
    )

    @Test
    fun editorTransferEurosToPoundsProblems() = crossShot(
        "editor-transfer-eur-gbp-problems", "EUR", "GBP", crossForm("a2", "a3", "100.00", ""),
        app.ledgerline.android.ui.clients.StoredRate.Missing,
        setOf(app.ledgerline.android.ui.editor.FormError.ReceivedMissing, app.ledgerline.android.ui.editor.FormError.RateMissing),
    )

    @Test
    fun editorTransferEditWithAFeeAndTwoCurrencies() = fullShot("editor-transfer-edit") {
        val form = crossForm("a2", "a3", "100.00", "86.00").copy(note = "Card payment for the trip", tagIds = listOf("t1"))
        val cross = app.ledgerline.android.ui.editor.TransferCross(
            "EUR", "GBP", form.amount, form.received, "", app.ledgerline.android.ui.clients.StoredRate.Found("1.0800000000", "2026-10-20"), "1.0800000000",
        )
        val state = app.ledgerline.android.ui.editor.EditorState(
            false, form, listOf(form.mode), twoCurrencyAccounts, twoCurrencyAccounts.filter { it.id != form.accountId },
            editorCategories, editorTags, canDelete = true, canDuplicate = true, cross = cross, hasFee = true,
        )
        app.ledgerline.android.ui.editor.EditorContent(state, null, R.string.editor_title_transfer, editorActions)
    }

    @Test
    fun editorTransferEditWithTheSavedRate() = fullShot("editor-transfer-edit-saved-rate") {
        val form = crossForm("a2", "a3", "100.00", "86.00")
        val cross = app.ledgerline.android.ui.editor.TransferCross(
            "EUR", "GBP", form.amount, form.received, "", app.ledgerline.android.ui.clients.StoredRate.Missing, "1.0800000000",
        )
        val state = app.ledgerline.android.ui.editor.EditorState(
            false, form, listOf(form.mode), twoCurrencyAccounts, twoCurrencyAccounts.filter { it.id != form.accountId },
            editorCategories, editorTags, canDelete = true, canDuplicate = true, cross = cross, hasBonus = true,
        )
        app.ledgerline.android.ui.editor.EditorContent(state, null, R.string.editor_title_transfer, editorActions)
    }

    private fun extrasAccount(id: String, name: String, currency: String, bonusBps: Long? = null) = app.ledgerline.android.mirror.AccountRow(
        "l", id, 1, "", "", null, name, "bank", currency, 0, currency, bonusBps, null, null, null, null, null, null, null,
    )

    private fun extrasShot(
        name: String,
        form: app.ledgerline.android.ui.editor.EditorForm,
        to: app.ledgerline.android.mirror.AccountRow,
        errors: Set<app.ledgerline.android.ui.editor.FormError> = emptySet(),
        title: Int = R.string.editor_title_new,
    ) = fullShot(name) {
        val from = extrasAccount("a1", "Everyday checking", "USD")
        val cross = if (to.currency != from.currency) {
            app.ledgerline.android.ui.editor.TransferCross(from.currency, to.currency, form.amount, form.received, form.rateTyped, app.ledgerline.android.ui.clients.StoredRate.Looking)
        } else {
            null
        }
        val state = app.ledgerline.android.ui.editor.EditorState(
            true, form, app.ledgerline.android.ui.editor.EntryMode.entries, twoCurrencyAccounts, twoCurrencyAccounts.filter { it.id != form.accountId },
            editorCategories, editorTags, errors = errors, cross = cross,
            extras = app.ledgerline.android.ui.editor.TransferExtras(form, from, to),
            feeCategories = listOf(Choice("x1", "Bank fees")), bonusCategories = listOf(Choice("i1", "Bonus income")),
        )
        app.ledgerline.android.ui.editor.EditorContent(state, null, title, editorActions)
    }

    /** A copy of a saved transfer (ADR 0058): the fee and the bonus it had, no amount, and no trash or copy icon. */
    @Test
    fun editorDuplicateOfATransferWithAFeeAndABonus() = extrasShot(
        "editor-duplicate-transfer",
        editorForm(app.ledgerline.android.ui.editor.EntryMode.Transfer).copy(
            accountId = "a1", toAccountId = "a2", feeText = "1.50", feeCategoryId = "x1", feeFor = "a1",
            bonusOn = true, bonusAmount = "0.50", bonusCategoryId = "i1", bonusFor = "a2", bonusKept = true, extrasOpen = true,
        ),
        extrasAccount("a2", "Wallet", "USD", bonusBps = 1_000),
        title = R.string.editor_title_duplicate_transfer,
    )

    @Test
    fun editorTransferWithAFeeAndABonus() = extrasShot(
        "editor-transfer-fee-bonus",
        crossForm("a1", "a2", "100.00", "89.15").copy(
            feeText = "1.5%", feeCategoryId = "x1", bonusOn = true, bonusAmount = "8.92", bonusCategoryId = "i1", extrasOpen = true,
        ),
        extrasAccount("a2", "Euro account", "EUR", bonusBps = 1_000),
    )

    @Test
    fun editorTransferWithAUsualFeeAndTheCategoriesShut() = extrasShot(
        "editor-transfer-fee-shut",
        editorForm(app.ledgerline.android.ui.editor.EntryMode.Transfer).copy(accountId = "a1", toAccountId = "a2", amount = "195.07", feeText = "2"),
        extrasAccount("a2", "Euro account", "USD"),
    )

    @Test
    fun editorTransferFeeAndBonusProblems() = extrasShot(
        "editor-transfer-fee-problems",
        editorForm(app.ledgerline.android.ui.editor.EntryMode.Transfer).copy(
            accountId = "a1", toAccountId = "a2", amount = "0.10", feeText = "1%", bonusOn = true, extrasOpen = true,
        ),
        extrasAccount("a2", "Euro account", "USD"),
        setOf(
            app.ledgerline.android.ui.editor.FormError.FeeTooSmall, app.ledgerline.android.ui.editor.FormError.FeeCategoryMissing,
            app.ledgerline.android.ui.editor.FormError.BonusInvalid, app.ledgerline.android.ui.editor.FormError.BonusCategoryMissing,
        ),
    )

    @Test
    fun editorReadOnly() = fullShot("editor-readonly") {
        val state = editorState(editorForm(), isNew = false, readOnly = app.ledgerline.android.ui.editor.ReadOnly.Linked)
        app.ledgerline.android.ui.editor.EditorContent(state, null, R.string.editor_title_entry, editorActions)
    }

    @Test
    fun editorAccountPicker() = sheetShot("editor-picker-accounts") {
        PickerContent("Account", editorAccounts, "a1", {}, {})
    }

    @Test
    fun editorCategoryPickerWithSearch() = sheetShot("editor-picker-categories") {
        val many = (1..9).map { Choice("c$it", if (it % 3 == 0) "Food › Category number $it" else "Category $it") }
        PickerContent("Category", many, "c2", {}, {}, onNew = {})
    }

    private fun tagCreate(creating: Boolean = false, error: String? = null) = PickerCreate(
        searchLabel = "Search or add a tag",
        label = { q -> q.takeIf { it.isNotBlank() && !it.contains(",") }?.let { "Create tag “$it”" } },
        invalid = { q -> "Tag names have 1–40 characters, no , or ;".takeIf { q.contains(",") } },
        onCreate = {},
        creating = creating,
        creatingLabel = "Adding…",
        error = error,
    )

    @Test
    fun editorTagPicker() = sheetShot("editor-tag-picker") {
        PickerContent("Tags", editorTags, null, {}, {}, create = tagCreate())
    }

    @Test
    fun editorTagPickerWithAName() = sheetShot("editor-tag-create") {
        PickerContent("Tags", editorTags, null, {}, {}, create = tagCreate(), startingText = "Holiday in the mountains")
    }

    @Test
    fun editorTagPickerWithAnError() = sheetShot("editor-tag-create-error") {
        PickerContent("Tags", editorTags, null, {}, {}, create = tagCreate(error = "Needs a connection."), startingText = "Holiday")
    }

    @Test
    fun editorTagPickerWithTheServersSentence() = sheetShot("editor-tag-create-sentence") {
        PickerContent(
            "Tags", editorTags, null, {}, {},
            create = tagCreate(error = "A tag with this name already exists, including archived tags."), startingText = "Holiday",
        )
    }

    @Test
    fun editorTagPickerWithANameThatCannotBeUsed() = sheetShot("editor-tag-invalid") {
        PickerContent("Tags", editorTags, null, {}, {}, create = tagCreate(), startingText = "a,b")
    }

    @Test
    fun editorTagPickerWhileCreating() = sheetShot("editor-tag-creating") {
        PickerContent("Tags", editorTags, null, {}, {}, create = tagCreate(creating = true), startingText = "Holiday")
    }

    @Test
    fun editorTagPickerOfALedgerWithNoTags() = sheetShot("editor-tag-none") {
        PickerContent("Tags", emptyList(), null, {}, {}, create = tagCreate(), startingText = "Holiday")
    }

    @Test
    fun editorNewWithNoTags() = fullShot("editor-new-no-tags") {
        app.ledgerline.android.ui.editor.EditorContent(editorState(editorForm()).copy(tags = emptyList()), null, R.string.editor_title_new, editorActions)
    }

    @Test
    fun editorNewCategorySheet() = sheetShot("editor-new-category") {
        app.ledgerline.android.ui.editor.NewCategorySheetContent(app.ledgerline.android.ui.editor.NewCategory("Pets"), {}, {}, {})
    }

    @Test
    fun editorNewCategoryWithAnError() = sheetShot("editor-new-category-error") {
        app.ledgerline.android.ui.editor.NewCategorySheetContent(
            app.ledgerline.android.ui.editor.NewCategory(
                "Food",
                error = app.ledgerline.android.online.WriteError.Rejected("A sibling category already has this name, including archived categories."),
            ),
            {}, {}, {},
        )
    }

    private val signInActions = app.ledgerline.android.ui.signin.SignInActions({}, {}, {}, {}, {}, {}, {}, {})
    private val signInOrigin = "https://ledgerline.example.com"

    private fun signIn(name: String, state: app.ledgerline.android.ui.signin.SignInUiState, ended: app.ledgerline.android.session.SessionEnd? = null) = fullShot(name) {
        app.ledgerline.android.ui.signin.SignInContent(state, ended, signInOrigin, signInActions)
    }

    @Test
    fun signInPassword() = signIn("signin-password", app.ledgerline.android.ui.signin.SignInUiState(email = "you@example.com", password = "secret"))

    @Test
    fun signInWithANoticeAndAProblem() = signIn(
        "signin-notice",
        app.ledgerline.android.ui.signin.SignInUiState(problem = app.ledgerline.android.ui.signin.SignInProblem.BadCredentials),
        app.ledgerline.android.session.SessionEnd.KeyLost,
    )

    @Test
    fun signInOnATemporaryPassword() = signIn(
        "signin-temporary-password",
        app.ledgerline.android.ui.signin.SignInUiState(email = "you@example.com", problem = app.ledgerline.android.ui.signin.SignInProblem.PasswordChangeRequired),
    )

    @Test
    fun signInWhileWorking() = signIn("signin-working", app.ledgerline.android.ui.signin.SignInUiState(email = "you@example.com", password = "secret", submitting = true))

    @Test
    fun signInCode() = signIn("signin-code", app.ledgerline.android.ui.signin.SignInUiState(step = app.ledgerline.android.ui.signin.SignInStep.Code, code = "123456"))

    @Test
    fun signInBackupCode() = signIn(
        "signin-backup",
        app.ledgerline.android.ui.signin.SignInUiState(
            step = app.ledgerline.android.ui.signin.SignInStep.Code, useBackupCode = true,
            problem = app.ledgerline.android.ui.signin.SignInProblem.WrongCode,
        ),
    )

    private val addressActions = app.ledgerline.android.ui.address.AddressActions({}, {}, {})

    @Test
    fun addressFirstRun() = fullShot("address-new") {
        app.ledgerline.android.ui.address.AddressContent(app.ledgerline.android.ui.address.AddressUiState(), false, addressActions)
    }

    @Test
    fun addressChangeWithAProblem() = fullShot("address-change") {
        app.ledgerline.android.ui.address.AddressContent(
            app.ledgerline.android.ui.address.AddressUiState("http://ledgerline.example.com", app.ledgerline.android.server.AddressProblem.Cleartext),
            true, addressActions,
        )
    }

    private val lockActions = app.ledgerline.android.ui.lock.LockActions({}, {})

    @Test
    fun locked() = fullShot("locked") { app.ledgerline.android.ui.lock.LockedContent(app.ledgerline.android.ui.lock.LockUiState(), lockActions) }

    @Test
    fun lockedWithAProblem() = fullShot("locked-problem") {
        app.ledgerline.android.ui.lock.LockedContent(
            app.ledgerline.android.ui.lock.LockUiState(problem = app.ledgerline.android.ui.lock.LockProblem.LockedOut), lockActions,
        )
    }

    @Test
    fun keepSignedIn() = fullShot("keep") {
        app.ledgerline.android.ui.lock.KeepSignedInContent(app.ledgerline.android.ui.lock.LockUiState(), app.ledgerline.android.session.Protection.Available, lockActions)
    }

    @Test
    fun keepSignedInWithoutAScreenLock() = fullShot("keep-no-lock") {
        app.ledgerline.android.ui.lock.KeepSignedInContent(app.ledgerline.android.ui.lock.LockUiState(), app.ledgerline.android.session.Protection.NoScreenLock, lockActions)
    }

    private val accounts = listOf(
        AccountBalance("a1", "Everyday checking", "bank", "USD", null, null, 365937, 0),
        AccountBalance("a2", "Wallet", "cash", "USD", null, null, -3800, 1),
        AccountBalance("a3", "Rainy day savings account with a long name", "savings", "USD", null, null, 1250000000, 0),
        AccountBalance("a4", "Travel card", "card", "EUR", null, null, -45210, 0),
        AccountBalance("a5", "Old account", "bank", "USD", "2026-01-01T00:00:00Z", null, 0, 0),
    )

    private fun entry(id: String, date: String, kind: String, amount: Long, payee: String?, category: String?, account: String, status: String = "cleared", tags: String? = null, split: Boolean = false) =
        EntryLine(id, date, null, kind, split, status, amount, "USD", payee, account, category, tags, if (kind == "transfer") "t$id" else null, "${date}T10:00:00Z")

    private val entries = listOf(
        ShownLine(entry("e1", "2026-10-22", "expense", -5100, "Corner cafe", "Eating out", "Everyday checking", tags = "work, trip"), unsent = true),
        ShownLine(entry("e2", "2026-10-22", "expense", -1234, "Pharmacy", "Health", "Everyday checking", status = "pending"), unsent = false),
        ShownLine(entry("e3", "2026-10-22", "transfer", -4800, null, null, "Everyday checking").copy(transferId = "te3"), unsent = false),
        ShownLine(entry("e3b", "2026-10-22", "transfer", 4800, null, null, "Wallet").copy(transferId = "te3"), unsent = false),
        ShownLine(entry("e4", "2026-10-21", "income", 250000, "Payroll", "Salary", "Everyday checking"), unsent = false),
        ShownLine(entry("e5", "2026-10-21", "expense", -3000, "Market", null, "Wallet", split = true), unsent = false),
        ShownLine(entry("e6", "2026-10-20", "expense", -123456789, "A very long payee name that keeps going and going", "Home and garden", "Rainy day savings account with a long name"), unsent = false),
    )

    // Questions are windows, which a screenshot does not draw; these draw the card a window holds (WP-16).
    private fun questionShot(name: String, card: @Composable () -> Unit) = shot(name, Tab.More) {
        androidx.compose.foundation.layout.Box(
            androidx.compose.ui.Modifier.fillMaxSize().padding(24.dp),
            contentAlignment = androidx.compose.ui.Alignment.Center,
        ) { card() }
    }

    @Test
    fun questionDelete() = questionShot("question-delete") {
        QuestionCard("Delete this transaction?", "Delete", {}, {}, danger = true) {
            androidx.compose.material3.Text("It is removed from your accounts and reports. This cannot be undone.")
        }
    }

    @Test
    fun questionPlain() = questionShot("question-plain") {
        QuestionCard("Record this payment?", "Record", {}, {}) {
            androidx.compose.material3.Text("$460.25 from Northwind Studio into Everyday account, with a $12.00 tip.")
            androidx.compose.material3.Text("It pays 2 services in full and part of a third.")
        }
    }

    @Test
    fun questionThreeChoices() = questionShot("question-three") {
        QuestionCard(
            "3 changes are not sent yet", "Send now", {}, {},
            extra = QuestionAction("Delete 3 unsent changes", {}, danger = true),
        ) { androidx.compose.material3.Text("Sign out only after they are sent, or delete them for good.") }
    }

    @Test
    fun questionNotice() = questionShot("question-notice") {
        QuestionCard("This category is in use", "Close", {}, {}, cancel = null) {
            androidx.compose.material3.Text("12 transactions use Groceries. Archive it instead, so they keep their category.")
        }
    }

    private val attentionActions = app.ledgerline.android.ui.home.AttentionActions({}, {}, {}, {}, {})

    @Test
    fun attention() = shot("attention", Tab.Home) {
        app.ledgerline.android.ui.home.AttentionContent(
            listOf(
                app.ledgerline.android.overlay.AttentionItem("1", "transaction.create", "Grocer", -12500, "USD", app.ledgerline.android.overlay.AttentionReason.Rejected, "The category is archived.", false),
                app.ledgerline.android.overlay.AttentionItem("2", "transaction.update", "Landlord", -90000, "USD", app.ledgerline.android.overlay.AttentionReason.ChangedElsewhere, null, true),
                app.ledgerline.android.overlay.AttentionItem("3", "transaction.delete", "Gym", -3000, "USD", app.ledgerline.android.overlay.AttentionReason.DeletedElsewhere, null, false),
            ),
            attentionActions,
        )
    }

    @Test
    fun attentionEmpty() = shot("attention-empty", Tab.Home) { app.ledgerline.android.ui.home.AttentionContent(emptyList(), attentionActions) }
}
