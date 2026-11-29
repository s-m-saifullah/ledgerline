import { getTableName } from "drizzle-orm";
import {
  accounts,
  budgets,
  categories,
  contacts,
  currencies,
  exchangeRates,
  importBatches,
  ledgerMembers,
  receivableEvents,
  receivablePayments,
  receivables,
  recurringRules,
  recurringRuns,
  tags,
  transactionSplits,
  transactions,
  transactionTags,
  writeReceipts,
} from "./schema";

// ADR 0049: the tables that hold a ledger's rows and how long a deleted person or a cleared ledger waits before the
// hourly job removes it for good. The people code (`users/lifecycle`) and the ledger clear (`ledgers/clear`) both
// need them, so they live here and neither module imports the other for them.

/** How long a deleted person or a cleared ledger can be restored, counted from the moment it was deleted. */
export const RETENTION_DAYS = 30;

/**
 * Every table that holds a ledger's rows, children before the rows they point at, so one pass over a ledger's
 * ids removes everything (the deferred constraints settle the few circular links at commit). A test walks the
 * database's own table list and fails when a table that points at a ledger or a person is missing here.
 */
export const PURGE_ORDER = [
  transactionTags,
  transactionSplits,
  receivableEvents,
  recurringRuns,
  transactions,
  receivablePayments,
  receivables,
  recurringRules,
  budgets,
  writeReceipts,
  importBatches,
  accounts,
  categories,
  contacts,
  tags,
  currencies,
  exchangeRates,
  ledgerMembers,
] as const;
export const PURGED_TABLES: readonly string[] = PURGE_ORDER.map((table) =>
  getTableName(table),
);
