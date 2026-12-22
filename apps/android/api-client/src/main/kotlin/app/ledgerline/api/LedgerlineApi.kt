package app.ledgerline.api

import kotlinx.serialization.json.Json
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.HTTP
import retrofit2.http.Header
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query

/**
 * The routes the app calls. A route is added here in the slice that uses it, with its types in Models.kt
 * and a case in ContractTest.
 */
interface LedgerlineApi {
    @GET("api/health")
    suspend fun health(): Health

    /** The signed-in person. A person on a temporary password may call this and nothing else (ADR 0048). */
    @GET("api/v1/me")
    suspend fun me(): Me

    @GET("api/v1/ledgers")
    suspend fun ledgers(): LedgerList

    /** The pull (ADR 0042). No cursor is a full refresh; `limit` is rows per table, at most 1000. */
    @GET("api/v1/ledgers/{ledgerId}/sync")
    suspend fun sync(
        @Path("ledgerId") ledgerId: String,
        @Query("cursor") cursor: String?,
        @Query("limit") limit: Int,
    ): SyncResponse

    /** The month on Home (slice 5): read online, never stored on the phone. [month] is YYYY-MM. */
    @GET("api/v1/ledgers/{ledgerId}/home")
    suspend fun home(@Path("ledgerId") ledgerId: String, @Query("month") month: String): HomeSummary

    /** A month of budgets (slice 5): read online, never stored on the phone. [month] is YYYY-MM. */
    @GET("api/v1/ledgers/{ledgerId}/budgets")
    suspend fun budgets(@Path("ledgerId") ledgerId: String, @Query("month") month: String): BudgetMonth

    /** Insights (slice 5): spending by category for [month], then [months] months of cash flow and net worth to [to]. */
    @GET("api/v1/ledgers/{ledgerId}/reports/spending")
    suspend fun spending(@Path("ledgerId") ledgerId: String, @Query("month") month: String): SpendingReport

    @GET("api/v1/ledgers/{ledgerId}/reports/cash-flow")
    suspend fun cashFlow(@Path("ledgerId") ledgerId: String, @Query("to") to: String, @Query("months") months: Int): CashFlowReport

    @GET("api/v1/ledgers/{ledgerId}/reports/net-worth")
    suspend fun netWorth(@Path("ledgerId") ledgerId: String, @Query("to") to: String, @Query("months") months: Int): NetWorthReport

    /** Clients (slice 5): [kind] is `clients`, [status] `all`, `active` or `archived`; read online, never stored. */
    @GET("api/v1/ledgers/{ledgerId}/contacts")
    suspend fun contacts(
        @Path("ledgerId") ledgerId: String,
        @Query("kind") kind: String,
        @Query("status") status: String,
        @Query("text") text: String?,
        @Query("cursor") cursor: String?,
        @Query("limit") limit: Int,
    ): ContactList

    @GET("api/v1/ledgers/{ledgerId}/contacts/{contactId}")
    suspend fun contact(@Path("ledgerId") ledgerId: String, @Path("contactId") contactId: String): Contact

    @GET("api/v1/ledgers/{ledgerId}/receivables")
    suspend fun services(
        @Path("ledgerId") ledgerId: String,
        @Query("contactId") contactId: String,
        @Query("cursor") cursor: String?,
        @Query("limit") limit: Int,
    ): ServiceList

    @GET("api/v1/ledgers/{ledgerId}/receivables/{receivableId}/payments")
    suspend fun payments(
        @Path("ledgerId") ledgerId: String,
        @Path("receivableId") receivableId: String,
        @Query("cursor") cursor: String?,
        @Query("limit") limit: Int,
    ): PaymentList

    @GET("api/v1/ledgers/{ledgerId}/contacts/{contactId}/history")
    suspend fun history(
        @Path("ledgerId") ledgerId: String,
        @Path("contactId") contactId: String,
        @Query("cursor") cursor: String?,
        @Query("limit") limit: Int,
    ): HistoryList

    /** Loans (slice 5): the people you lend to or borrow from, and one person's loans. */
    @GET("api/v1/ledgers/{ledgerId}/loans")
    suspend fun loanPeople(
        @Path("ledgerId") ledgerId: String,
        @Query("status") status: String,
        @Query("text") text: String?,
        @Query("cursor") cursor: String?,
        @Query("limit") limit: Int,
    ): LoanPersonList

    @GET("api/v1/ledgers/{ledgerId}/contacts/{contactId}/loans")
    suspend fun loans(@Path("ledgerId") ledgerId: String, @Path("contactId") contactId: String): LoanList

    /** Categories (PRs after slice 5): each write is one idempotent REST call; [key] is the `Idempotency-Key` (8 to 128 safe characters). */
    @POST("api/v1/ledgers/{ledgerId}/categories")
    suspend fun createCategory(
        @Path("ledgerId") ledgerId: String,
        @Header("Idempotency-Key") key: String,
        @Body body: CreateCategory,
    ): Category

    /** Accounts: each write is one idempotent REST call; [key] is the `Idempotency-Key` (8 to 128 safe characters). */
    @POST("api/v1/ledgers/{ledgerId}/accounts")
    suspend fun createAccount(
        @Path("ledgerId") ledgerId: String,
        @Header("Idempotency-Key") key: String,
        @Body body: CreateAccount,
    ): Account

    @PATCH("api/v1/ledgers/{ledgerId}/accounts/{accountId}")
    suspend fun updateAccount(
        @Path("ledgerId") ledgerId: String,
        @Path("accountId") accountId: String,
        @Header("Idempotency-Key") key: String,
        @Body body: UpdateAccount,
    ): Account

    @POST("api/v1/ledgers/{ledgerId}/accounts/{accountId}/archive")
    suspend fun archiveAccount(
        @Path("ledgerId") ledgerId: String,
        @Path("accountId") accountId: String,
        @Header("Idempotency-Key") key: String,
        @Body body: ExpectedVersion,
    ): Account

    @POST("api/v1/ledgers/{ledgerId}/accounts/{accountId}/unarchive")
    suspend fun unarchiveAccount(
        @Path("ledgerId") ledgerId: String,
        @Path("accountId") accountId: String,
        @Header("Idempotency-Key") key: String,
        @Body body: ExpectedVersion,
    ): Account

    /** Deletes an account (a soft delete); the server answers 204, and refuses while a live entry or recurring rule uses it. */
    @HTTP(method = "DELETE", path = "api/v1/ledgers/{ledgerId}/accounts/{accountId}", hasBody = true)
    suspend fun deleteAccount(
        @Path("ledgerId") ledgerId: String,
        @Path("accountId") accountId: String,
        @Header("Idempotency-Key") key: String,
        @Body body: ExpectedVersion,
    )

    /** Tags: making one is one idempotent REST call; [key] is the `Idempotency-Key` (8 to 128 safe characters). */
    @POST("api/v1/ledgers/{ledgerId}/tags")
    suspend fun createTag(
        @Path("ledgerId") ledgerId: String,
        @Header("Idempotency-Key") key: String,
        @Body body: CreateTag,
    ): Tag

    @PATCH("api/v1/ledgers/{ledgerId}/tags/{tagId}")
    suspend fun updateTag(
        @Path("ledgerId") ledgerId: String,
        @Path("tagId") tagId: String,
        @Header("Idempotency-Key") key: String,
        @Body body: UpdateTag,
    ): Tag

    @POST("api/v1/ledgers/{ledgerId}/tags/{tagId}/archive")
    suspend fun archiveTag(
        @Path("ledgerId") ledgerId: String,
        @Path("tagId") tagId: String,
        @Header("Idempotency-Key") key: String,
        @Body body: ExpectedVersion,
    ): Tag

    @POST("api/v1/ledgers/{ledgerId}/tags/{tagId}/unarchive")
    suspend fun unarchiveTag(
        @Path("ledgerId") ledgerId: String,
        @Path("tagId") tagId: String,
        @Header("Idempotency-Key") key: String,
        @Body body: ExpectedVersion,
    ): Tag

    /** Deletes a tag (a soft delete); the server answers 204, and refuses while a live entry still carries it. */
    @HTTP(method = "DELETE", path = "api/v1/ledgers/{ledgerId}/tags/{tagId}", hasBody = true)
    suspend fun deleteTag(
        @Path("ledgerId") ledgerId: String,
        @Path("tagId") tagId: String,
        @Header("Idempotency-Key") key: String,
        @Body body: ExpectedVersion,
    )

    @PATCH("api/v1/ledgers/{ledgerId}/categories/{categoryId}")
    suspend fun updateCategory(
        @Path("ledgerId") ledgerId: String,
        @Path("categoryId") categoryId: String,
        @Header("Idempotency-Key") key: String,
        @Body body: UpdateCategory,
    ): Category

    @POST("api/v1/ledgers/{ledgerId}/categories/{categoryId}/archive")
    suspend fun archiveCategory(
        @Path("ledgerId") ledgerId: String,
        @Path("categoryId") categoryId: String,
        @Header("Idempotency-Key") key: String,
        @Body body: ExpectedVersion,
    ): Category

    @POST("api/v1/ledgers/{ledgerId}/categories/{categoryId}/unarchive")
    suspend fun unarchiveCategory(
        @Path("ledgerId") ledgerId: String,
        @Path("categoryId") categoryId: String,
        @Header("Idempotency-Key") key: String,
        @Body body: ExpectedVersion,
    ): Category

    /** Deletes a category (a soft delete); the server answers 204, and refuses while it has subcategories, entries or rules. */
    @HTTP(method = "DELETE", path = "api/v1/ledgers/{ledgerId}/categories/{categoryId}", hasBody = true)
    suspend fun deleteCategory(
        @Path("ledgerId") ledgerId: String,
        @Path("categoryId") categoryId: String,
        @Header("Idempotency-Key") key: String,
        @Body body: ExpectedVersion,
    )

    /** Budgets: a limit is set (created or edited) or removed with one idempotent call; the server answers 201, 200 or, for a removal, 204. */
    @PUT("api/v1/ledgers/{ledgerId}/budgets")
    suspend fun setBudget(
        @Path("ledgerId") ledgerId: String,
        @Header("Idempotency-Key") key: String,
        @Body body: SetBudget,
    ): Budget

    @HTTP(method = "DELETE", path = "api/v1/ledgers/{ledgerId}/budgets/{budgetId}", hasBody = true)
    suspend fun deleteBudget(
        @Path("ledgerId") ledgerId: String,
        @Path("budgetId") budgetId: String,
        @Header("Idempotency-Key") key: String,
        @Body body: ExpectedVersion,
    )

    /** Copies one month's budgets into another, skipping categories that already have one; the server answers 201 with what it created. */
    @POST("api/v1/ledgers/{ledgerId}/budgets/copy")
    suspend fun copyBudgets(
        @Path("ledgerId") ledgerId: String,
        @Header("Idempotency-Key") key: String,
        @Body body: CopyBudgets,
    ): BudgetCopyResult

    /** Adding a client: one idempotent write; the server answers 201 with the client. */
    @POST("api/v1/ledgers/{ledgerId}/contacts")
    suspend fun createContact(
        @Path("ledgerId") ledgerId: String,
        @Header("Idempotency-Key") key: String,
        @Body body: CreateContact,
    ): Contact

    /** Editing a client: one idempotent write with the version the phone held; the server answers 200 with the client. */
    @PATCH("api/v1/ledgers/{ledgerId}/contacts/{contactId}")
    suspend fun updateContact(
        @Path("ledgerId") ledgerId: String,
        @Path("contactId") contactId: String,
        @Header("Idempotency-Key") key: String,
        @Body body: UpdateContact,
    ): Contact

    @POST("api/v1/ledgers/{ledgerId}/contacts/{contactId}/archive")
    suspend fun archiveContact(
        @Path("ledgerId") ledgerId: String,
        @Path("contactId") contactId: String,
        @Header("Idempotency-Key") key: String,
        @Body body: ExpectedVersion,
    ): Contact

    @POST("api/v1/ledgers/{ledgerId}/contacts/{contactId}/unarchive")
    suspend fun unarchiveContact(
        @Path("ledgerId") ledgerId: String,
        @Path("contactId") contactId: String,
        @Header("Idempotency-Key") key: String,
        @Body body: ExpectedVersion,
    ): Contact

    /** Deleting a client (a soft delete); the server answers 204, and refuses (409) while the client has services or a loan record. */
    @HTTP(method = "DELETE", path = "api/v1/ledgers/{ledgerId}/contacts/{contactId}", hasBody = true)
    suspend fun deleteContact(
        @Path("ledgerId") ledgerId: String,
        @Path("contactId") contactId: String,
        @Header("Idempotency-Key") key: String,
        @Body body: ExpectedVersion,
    )

    /** Logging a service for a client (ADR 0050, slice 5): one idempotent write; the server answers 201 with the service. */
    @POST("api/v1/ledgers/{ledgerId}/receivables")
    suspend fun createService(
        @Path("ledgerId") ledgerId: String,
        @Header("Idempotency-Key") key: String,
        @Body body: CreateService,
    ): Service

    /** Editing a service (ADR 0050, slice 5b): one idempotent write; the server answers 200 with the service. */
    @PATCH("api/v1/ledgers/{ledgerId}/receivables/{receivableId}")
    suspend fun updateService(
        @Path("ledgerId") ledgerId: String,
        @Path("receivableId") receivableId: String,
        @Header("Idempotency-Key") key: String,
        @Body body: UpdateService,
    ): Service

    /** Deleting a service (a soft delete); the server answers 204, and refuses while it has live payments. */
    @HTTP(method = "DELETE", path = "api/v1/ledgers/{ledgerId}/receivables/{receivableId}", hasBody = true)
    suspend fun deleteService(
        @Path("ledgerId") ledgerId: String,
        @Path("receivableId") receivableId: String,
        @Header("Idempotency-Key") key: String,
        @Body body: ExpectedVersion,
    )

    /** Receiving a payment for a service (ADR 0050): one idempotent write; the server answers 201 with the payment and the service as it is now. */
    @POST("api/v1/ledgers/{ledgerId}/receivables/{receivableId}/payments")
    suspend fun createPayment(
        @Path("ledgerId") ledgerId: String,
        @Path("receivableId") receivableId: String,
        @Header("Idempotency-Key") key: String,
        @Body body: CreatePayment,
    ): ServicePayment

    /** Lending, borrowing and repaying (ADR 0050, slice 6): one idempotent write each; the server answers 201 with the loan as it is now. */
    @POST("api/v1/ledgers/{ledgerId}/contacts/{contactId}/loans/lend")
    suspend fun lendLoan(
        @Path("ledgerId") ledgerId: String,
        @Path("contactId") contactId: String,
        @Header("Idempotency-Key") key: String,
        @Body body: LoanMove,
    ): LoanResult

    @POST("api/v1/ledgers/{ledgerId}/contacts/{contactId}/loans/borrow")
    suspend fun borrowLoan(
        @Path("ledgerId") ledgerId: String,
        @Path("contactId") contactId: String,
        @Header("Idempotency-Key") key: String,
        @Body body: LoanMove,
    ): LoanResult

    @POST("api/v1/ledgers/{ledgerId}/contacts/{contactId}/loans/repay")
    suspend fun repayLoan(
        @Path("ledgerId") ledgerId: String,
        @Path("contactId") contactId: String,
        @Header("Idempotency-Key") key: String,
        @Body body: LoanMove,
    ): LoanResult

    @POST("api/v1/ledgers/{ledgerId}/contacts/{contactId}/loans/waive")
    suspend fun waiveLoan(
        @Path("ledgerId") ledgerId: String,
        @Path("contactId") contactId: String,
        @Header("Idempotency-Key") key: String,
        @Body body: WaiveLoan,
    ): LoanResult

    @POST("api/v1/ledgers/{ledgerId}/contacts/{contactId}/loans/opening")
    suspend fun openingLoan(
        @Path("ledgerId") ledgerId: String,
        @Path("contactId") contactId: String,
        @Header("Idempotency-Key") key: String,
        @Body body: LoanOpening,
    ): LoanResult

    /** Removing one currency's loan of a person; the server answers 204, and refuses (409) while entries still use it. */
    @HTTP(method = "DELETE", path = "api/v1/ledgers/{ledgerId}/contacts/{contactId}/loans/{accountId}", hasBody = true)
    suspend fun removeLoan(
        @Path("ledgerId") ledgerId: String,
        @Path("contactId") contactId: String,
        @Path("accountId") accountId: String,
        @Header("Idempotency-Key") key: String,
        @Body body: ExpectedVersion,
    )

    /** Which services an amount from a client would pay, oldest first (ADR 0050, slice 4c). A read; nothing is changed. */
    @GET("api/v1/ledgers/{ledgerId}/contacts/{contactId}/receipt-preview")
    suspend fun receiptPreview(
        @Path("ledgerId") ledgerId: String,
        @Path("contactId") contactId: String,
        @Query("amount") amount: Long,
        @Query("currency") currency: String,
    ): ReceiptPreview

    /** A payment from a client, applied to their oldest unpaid services (ADR 0050, slice 4c): one idempotent write; the server answers 201. */
    @POST("api/v1/ledgers/{ledgerId}/contacts/{contactId}/receipts")
    suspend fun createReceipt(
        @Path("ledgerId") ledgerId: String,
        @Path("contactId") contactId: String,
        @Header("Idempotency-Key") key: String,
        @Body body: CreateReceipt,
    ): Receipt

    /** The rate an entry in [code] on [date] would be saved with: a read, nothing is changed (ADR 0050, slice 4b-2). */
    @GET("api/v1/ledgers/{ledgerId}/exchange-rates/lookup")
    suspend fun rateLookup(
        @Path("ledgerId") ledgerId: String,
        @Query("code") code: String,
        @Query("date") date: String,
    ): RateLookup

    /** Adds a currency to the ledger (ADR 0043, currencies PRs): one idempotent write; the server answers 201 with it and its newest rate, null until one is fetched. */
    @POST("api/v1/ledgers/{ledgerId}/currencies")
    suspend fun pinCurrency(
        @Path("ledgerId") ledgerId: String,
        @Header("Idempotency-Key") key: String,
        @Body body: PinCurrency,
    ): PinnedCurrency

    /** Sets a rate by hand (ADR 0043, currencies PRs): one idempotent write, 201 when it makes the day's rate and 200 when it edits it. */
    @PUT("api/v1/ledgers/{ledgerId}/exchange-rates")
    suspend fun setRate(
        @Path("ledgerId") ledgerId: String,
        @Header("Idempotency-Key") key: String,
        @Body body: SetExchangeRate,
    ): ExchangeRate

    /** Removes a currency from the ledger (a soft delete); its stored rates and the entries in it are kept. The server answers 204. */
    @HTTP(method = "DELETE", path = "api/v1/ledgers/{ledgerId}/currencies/{currencyId}", hasBody = true)
    suspend fun unpinCurrency(
        @Path("ledgerId") ledgerId: String,
        @Path("currencyId") currencyId: String,
        @Header("Idempotency-Key") key: String,
        @Body body: ExpectedVersion,
    )

    /** Fetches the newest rates from the public source; manual rates are kept and a currency it cannot give is listed, the answer still 200. */
    @POST("api/v1/ledgers/{ledgerId}/exchange-rates/refresh")
    suspend fun refreshRates(
        @Path("ledgerId") ledgerId: String,
        @Header("Idempotency-Key") key: String,
        @Body body: RefreshRates,
    ): RefreshRatesResult

    /** Recurring rules (ADR 0043): read online, newest rules as the server lists them; the list is not paged. */
    @GET("api/v1/ledgers/{ledgerId}/recurring-rules")
    suspend fun recurringRules(@Path("ledgerId") ledgerId: String): RecurringRuleList

    /** Makes a rule; the server answers 201 with it, and makes the occurrences already due right away (at most 100). */
    @POST("api/v1/ledgers/{ledgerId}/recurring-rules")
    suspend fun createRule(
        @Path("ledgerId") ledgerId: String,
        @Header("Idempotency-Key") key: String,
        @Body body: CreateRecurringRule,
    ): RecurringRule

    /** Edits a rule with the version the phone read: only occurrences not yet made change. */
    @PATCH("api/v1/ledgers/{ledgerId}/recurring-rules/{ruleId}")
    suspend fun updateRule(
        @Path("ledgerId") ledgerId: String,
        @Path("ruleId") ruleId: String,
        @Header("Idempotency-Key") key: String,
        @Body body: UpdateRecurringRule,
    ): RecurringRule

    /** What a rule has done: its newest 100 occurrences. */
    @GET("api/v1/ledgers/{ledgerId}/recurring-rules/{ruleId}/runs")
    suspend fun recurringRuns(@Path("ledgerId") ledgerId: String, @Path("ruleId") ruleId: String): RecurringRunList

    /** Pauses a rule; the server answers 200 with the rule. Each write is one idempotent call with its own [key]. */
    @POST("api/v1/ledgers/{ledgerId}/recurring-rules/{ruleId}/pause")
    suspend fun pauseRule(
        @Path("ledgerId") ledgerId: String,
        @Path("ruleId") ruleId: String,
        @Header("Idempotency-Key") key: String,
        @Body body: ExpectedVersion,
    ): RecurringRule

    /** Resumes a paused rule; what came due meanwhile is skipped, not caught up. */
    @POST("api/v1/ledgers/{ledgerId}/recurring-rules/{ruleId}/resume")
    suspend fun resumeRule(
        @Path("ledgerId") ledgerId: String,
        @Path("ruleId") ruleId: String,
        @Header("Idempotency-Key") key: String,
        @Body body: ExpectedVersion,
    ): RecurringRule

    /** Deletes a rule (the entries it made stay); the server answers 204. */
    @HTTP(method = "DELETE", path = "api/v1/ledgers/{ledgerId}/recurring-rules/{ruleId}", hasBody = true)
    suspend fun deleteRule(
        @Path("ledgerId") ledgerId: String,
        @Path("ruleId") ruleId: String,
        @Header("Idempotency-Key") key: String,
        @Body body: ExpectedVersion,
    )

    /** Skips an occurrence that needs attention: it is not tried again and nothing is created for it. */
    @POST("api/v1/ledgers/{ledgerId}/recurring-runs/{runId}/skip")
    suspend fun skipRun(
        @Path("ledgerId") ledgerId: String,
        @Path("runId") runId: String,
        @Header("Idempotency-Key") key: String,
        @Body body: ExpectedVersion,
    ): RecurringRun

    /** The push (ADR 0042): each mutation is its own idempotent write, so a batch may be sent again safely. */
    @POST("api/v1/ledgers/{ledgerId}/sync")
    suspend fun push(@Path("ledgerId") ledgerId: String, @Body body: SyncPush): SyncPushResponse
}

/** A newer server may add fields; the app ignores what it does not know. The contract test is strict. */
val ApiJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = true
}
