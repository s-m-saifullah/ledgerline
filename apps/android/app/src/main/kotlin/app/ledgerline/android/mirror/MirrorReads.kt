package app.ledgerline.android.mirror

import androidx.room.Dao
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** An account with its balance computed on the phone: the opening balance plus its cleared, live entries. */
data class AccountBalance(
    val id: String,
    val name: String,
    val type: String,
    val currency: String,
    val archivedAt: String?,
    val contactId: String?,
    /** Minor units, never stored: computed the way the server computes it. */
    val balance: Long,
    /** Live entries still pending, which the balance leaves out. */
    val pending: Int,
)

/** An entry for the list, with names joined from the mirror. */
data class EntryLine(
    val id: String,
    val date: String,
    val time: String?,
    val kind: String,
    val isSplit: Boolean,
    val status: String,
    val amount: Long,
    val currency: String,
    val payee: String?,
    val accountName: String?,
    val categoryName: String?,
    /** Live tags on the entry, by name, separated by ", ". */
    val tagNames: String?,
    val transferId: String?,
    val createdAt: String,
    /** Read for the search (the list does not show it). */
    val note: String? = null,
)

data class TagLink(val transactionId: String, val tagId: String)

/** How many entries carry a tag, as the server counts them (a transfer once). */
data class TagCount(val tagId: String, val total: Int)

private const val AccountBalancesSql = """
    SELECT a.id, a.name, a.type, a.currency, a.archivedAt, a.contactId,
        a.openingAmount + COALESCE((
            SELECT SUM(t.amount) FROM transactions t
            WHERE t.ledgerId = a.ledgerId AND t.accountId = a.id AND t.deletedAt IS NULL AND t.status = 'cleared'
        ), 0) AS balance,
        (
            SELECT COUNT(*) FROM transactions t
            WHERE t.ledgerId = a.ledgerId AND t.accountId = a.id AND t.deletedAt IS NULL AND t.status = 'pending'
        ) AS pending
    FROM accounts a
    WHERE a.ledgerId = :ledgerId AND a.deletedAt IS NULL AND (:includeHidden OR a.contactId IS NULL)
    ORDER BY a.archivedAt IS NOT NULL, a.name COLLATE NOCASE, a.id
"""

private const val SelectEntryLines = """
    SELECT t.id, t.date, t.time, t.kind, t.isSplit, t.status, t.amount, t.currency, t.payee,
        a.name AS accountName, c.name AS categoryName,
        (
            SELECT group_concat(name, ', ') FROM (
                SELECT g.name AS name FROM transaction_tags l
                JOIN tags g ON g.ledgerId = l.ledgerId AND g.id = l.tagId AND g.deletedAt IS NULL
                WHERE l.ledgerId = t.ledgerId AND l.transactionId = t.id AND l.deletedAt IS NULL
                ORDER BY g.name COLLATE NOCASE
            )
        ) AS tagNames,
        t.transferId, t.createdAt, t.note
    FROM transactions t
    LEFT JOIN accounts a ON a.ledgerId = t.ledgerId AND a.id = t.accountId
    LEFT JOIN categories c ON c.ledgerId = t.ledgerId AND c.id = t.categoryId
    WHERE t.ledgerId = :ledgerId AND t.deletedAt IS NULL
"""

private const val NewestFirstLimited = """
    ORDER BY t.date DESC, t.time IS NULL, t.time DESC, t.createdAt DESC, t.id DESC
    LIMIT :limit
"""

private const val EntryLinesSql = SelectEntryLines + NewestFirstLimited

/**
 * The same list narrowed by the Transactions filters, with the meanings of the server's list: an account, a category
 * (the entry or one of its split lines is in it, or in a subcategory when asked), a tag, an inclusive date range, a
 * kind and a status. A null parameter means "any". The search text is not here: SQLite's `lower` changes only A to Z, so
 * the text is matched in code ([EntryFilters.matchesText]), which ignores case for every letter.
 */
private const val FilteredEntryLinesSql = SelectEntryLines + """
    AND (:accountId IS NULL OR t.accountId = :accountId)
    AND (:categoryId IS NULL
        OR t.categoryId IN (SELECT f.id FROM categories f WHERE f.ledgerId = t.ledgerId AND (f.id = :categoryId OR (:subcategories AND f.parentId = :categoryId)))
        OR EXISTS (
            SELECT 1 FROM transaction_splits s
            WHERE s.ledgerId = t.ledgerId AND s.transactionId = t.id AND s.deletedAt IS NULL
                AND s.categoryId IN (SELECT f.id FROM categories f WHERE f.ledgerId = t.ledgerId AND (f.id = :categoryId OR (:subcategories AND f.parentId = :categoryId)))
        ))
    AND (:tagId IS NULL OR EXISTS (
        SELECT 1 FROM transaction_tags l
        WHERE l.ledgerId = t.ledgerId AND l.transactionId = t.id AND l.tagId = :tagId AND l.deletedAt IS NULL
    ))
    AND (:from IS NULL OR t.date >= :from)
    AND (:to IS NULL OR t.date <= :to)
    AND (:kind IS NULL OR t.kind = :kind)
    AND (:status IS NULL OR t.status = :status)
""" + NewestFirstLimited

/** What the screens read. Only live rows (no `deletedAt`) are ever shown. */
@Dao
interface MirrorReads {
    /** The ledger the mirror holds: after a full refresh there is exactly one cursor row. */
    @Query("SELECT ledgerId FROM sync_cursors ORDER BY ledgerId LIMIT 1")
    fun mirroredLedger(): Flow<String?>

    @Query("SELECT * FROM sync_cursors WHERE ledgerId = :ledgerId")
    fun cursorOf(ledgerId: String): Flow<SyncCursorRow?>

    /** [includeHidden] adds the balance accounts kept for clients and loans, which the screens leave out. */
    @Query(AccountBalancesSql)
    fun accountBalances(ledgerId: String, includeHidden: Boolean): Flow<List<AccountBalance>>

    @Query(AccountBalancesSql)
    suspend fun accountBalancesNow(ledgerId: String, includeHidden: Boolean): List<AccountBalance>

    /** The ledger's live accounts as stored (versions and settings), by name; the balances come from [accountBalances]. */
    /** What kind of entry a row is (an expense, a balance correction and so on), or null when this ledger's mirror does not hold it. */
    @Query("SELECT kind FROM transactions WHERE ledgerId = :ledgerId AND id = :id")
    suspend fun transactionKind(ledgerId: String, id: String): String?

    @Query("SELECT * FROM accounts WHERE ledgerId = :ledgerId AND deletedAt IS NULL ORDER BY name COLLATE NOCASE, id")
    fun liveAccounts(ledgerId: String): Flow<List<AccountRow>>

    /**
     * How many entries use an account, counted as the server counts when it refuses a delete (live transactions, a transfer's
     * two legs each) plus the changes made on the phone and not sent yet that name it. Zero means the phone knows of nothing
     * that stops a delete (the server also refuses while a recurring rule uses it).
     */
    @Query(
        """
        SELECT (SELECT COUNT(*) FROM transactions WHERE ledgerId = :ledgerId AND accountId = :accountId AND deletedAt IS NULL)
             + (SELECT COUNT(*) FROM outbox WHERE ledgerId = :ledgerId AND action != 'delete' AND body LIKE '%' || :accountId || '%')
        """,
    )
    suspend fun entriesUsingAccount(ledgerId: String, accountId: String): Int

    @Query("SELECT * FROM categories WHERE ledgerId = :ledgerId AND deletedAt IS NULL")
    fun liveCategories(ledgerId: String): Flow<List<CategoryRow>>

    /**
     * How many entries use a category, counted as the server counts when it refuses a delete: live transactions and live
     * split lines, plus the changes made on the phone and not sent yet (a create or an update that names the category),
     * which the server would refuse later. Zero means the phone knows of nothing that stops a delete.
     */
    @Query(
        """
        SELECT (SELECT COUNT(*) FROM transactions WHERE ledgerId = :ledgerId AND categoryId = :categoryId AND deletedAt IS NULL)
             + (SELECT COUNT(*) FROM transaction_splits WHERE ledgerId = :ledgerId AND categoryId = :categoryId AND deletedAt IS NULL)
             + (SELECT COUNT(*) FROM outbox WHERE ledgerId = :ledgerId AND action != 'delete' AND body LIKE '%' || :categoryId || '%')
        """,
    )
    suspend fun entriesUsingCategory(ledgerId: String, categoryId: String): Int

    /** The currencies the ledger has added besides the base one, as codes. */
    @Query("SELECT code FROM currencies WHERE ledgerId = :ledgerId AND deletedAt IS NULL ORDER BY code")
    suspend fun liveCurrencyCodes(ledgerId: String): List<String>

    /** The currencies the ledger has added besides the base one, as stored, by code. */
    @Query("SELECT * FROM currencies WHERE ledgerId = :ledgerId AND deletedAt IS NULL ORDER BY code")
    fun liveCurrencies(ledgerId: String): Flow<List<CurrencyRow>>

    /** The newest stored rate of each currency (the server's `latestRate`: the latest date, a removed rate counting for nothing). */
    @Query(
        """
        SELECT r.* FROM exchange_rates r
        WHERE r.ledgerId = :ledgerId AND r.deletedAt IS NULL
          AND r.date = (SELECT MAX(x.date) FROM exchange_rates x WHERE x.ledgerId = r.ledgerId AND x.code = r.code AND x.deletedAt IS NULL)
        """,
    )
    fun newestRates(ledgerId: String): Flow<List<RateRow>>

    @Query("SELECT * FROM tags WHERE ledgerId = :ledgerId AND deletedAt IS NULL")
    fun liveTags(ledgerId: String): Flow<List<TagRow>>

    /**
     * How many live entries carry each tag, as the server counts them for a tag's usage: a transfer is one entry (its two
     * legs share a transfer id), and a deleted entry or a deleted link counts for nothing. Changes not yet sent are laid
     * over this by [app.ledgerline.android.overlay.LedgerView.tagUsage].
     */
    @Query(
        """
        SELECT l.tagId AS tagId, COUNT(DISTINCT COALESCE(t.transferId, t.id)) AS total
        FROM transaction_tags l
        JOIN transactions t ON t.ledgerId = l.ledgerId AND t.id = l.transactionId
        WHERE l.ledgerId = :ledgerId AND l.deletedAt IS NULL AND t.deletedAt IS NULL
        GROUP BY l.tagId
        """,
    )
    fun tagCounts(ledgerId: String): Flow<List<TagCount>>

    @Query(EntryLinesSql)
    fun entryLines(ledgerId: String, limit: Int): Flow<List<EntryLine>>

    @Query(EntryLinesSql)
    suspend fun entryLinesNow(ledgerId: String, limit: Int): List<EntryLine>

    @Query(FilteredEntryLinesSql)
    fun filteredEntryLines(
        ledgerId: String,
        limit: Int,
        accountId: String?,
        categoryId: String?,
        subcategories: Boolean,
        tagId: String?,
        from: String?,
        to: String?,
        kind: String?,
        status: String?,
    ): Flow<List<EntryLine>>

    @Query(FilteredEntryLinesSql)
    suspend fun filteredEntryLinesNow(
        ledgerId: String,
        limit: Int,
        accountId: String?,
        categoryId: String?,
        subcategories: Boolean,
        tagId: String?,
        from: String?,
        to: String?,
        kind: String?,
        status: String?,
    ): List<EntryLine>

    @Query("SELECT * FROM transactions WHERE ledgerId = :ledgerId AND deletedAt IS NULL AND id IN (:ids)")
    suspend fun liveByIds(ledgerId: String, ids: List<String>): List<TransactionRow>

    @Query("SELECT * FROM transactions WHERE ledgerId = :ledgerId AND deletedAt IS NULL AND transferId IN (:transferIds)")
    suspend fun liveByTransfer(ledgerId: String, transferIds: List<String>): List<TransactionRow>

    /** Whether the transfer has a live bonus entry: the form says so, and the delete question offers it. */
    @Query("SELECT COUNT(*) > 0 FROM transactions WHERE ledgerId = :ledgerId AND deletedAt IS NULL AND relatedTransferId = :transferId")
    suspend fun transferHasBonus(ledgerId: String, transferId: String): Boolean

    /** Whether the transfer has a live fee entry. */
    @Query("SELECT COUNT(*) > 0 FROM transactions WHERE ledgerId = :ledgerId AND deletedAt IS NULL AND feeTransferId = :transferId")
    suspend fun transferHasFee(ledgerId: String, transferId: String): Boolean

    /** The transfer's live bonus entry, which a copy of the transfer takes its amount and category from. */
    @Query("SELECT * FROM transactions WHERE ledgerId = :ledgerId AND deletedAt IS NULL AND relatedTransferId = :transferId LIMIT 1")
    suspend fun liveBonusOf(ledgerId: String, transferId: String): TransactionRow?

    /** The transfer's live fee entry. */
    @Query("SELECT * FROM transactions WHERE ledgerId = :ledgerId AND deletedAt IS NULL AND feeTransferId = :transferId LIMIT 1")
    suspend fun liveFeeOf(ledgerId: String, transferId: String): TransactionRow?

    /** The live lines of the entries [ids], in the order the entry lists them. */
    @Query("SELECT * FROM transaction_splits WHERE ledgerId = :ledgerId AND deletedAt IS NULL AND transactionId IN (:ids) ORDER BY position, id")
    suspend fun liveSplits(ledgerId: String, ids: List<String>): List<SplitRow>

    /** Live tag links to live tags. */
    @Query(
        """SELECT l.transactionId, l.tagId FROM transaction_tags l
        JOIN tags g ON g.ledgerId = l.ledgerId AND g.id = l.tagId AND g.deletedAt IS NULL
        WHERE l.ledgerId = :ledgerId AND l.deletedAt IS NULL AND l.transactionId IN (:ids)""",
    )
    suspend fun liveTagLinks(ledgerId: String, ids: List<String>): List<TagLink>
}

/** The list narrowed by [filters] (a flow that re-emits when the mirror changes). */
fun MirrorReads.entryLines(ledgerId: String, limit: Int, filters: EntryFilters): Flow<List<EntryLine>> =
    with(filters) { filteredEntryLines(ledgerId, limit, accountId, categoryId, includeSubcategories, tagId, from, to, kind, status) }

suspend fun MirrorReads.entryLinesNow(ledgerId: String, limit: Int, filters: EntryFilters): List<EntryLine> =
    with(filters) { filteredEntryLinesNow(ledgerId, limit, accountId, categoryId, includeSubcategories, tagId, from, to, kind, status) }
