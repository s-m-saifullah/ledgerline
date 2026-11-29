import {
  transactionListSchema,
  transactionTotalsSchema,
} from "@ledgerline/shared";
import { api } from "./api";

type Filters = Record<string, string | boolean | undefined>;

/** The filters a person set, as the query the list and its totals both understand. */
function filterQuery(filters: Filters, query = new URLSearchParams()) {
  for (const [key, value] of Object.entries(filters))
    if (value) query.set(key, String(value));
  return query;
}

export async function getTransactions(
  ledgerId: string,
  filters: Filters,
  cursor: string | null,
  signal?: AbortSignal,
) {
  const query = filterQuery(filters, new URLSearchParams({ limit: "50" }));
  if (cursor) query.set("cursor", cursor);
  return transactionListSchema.parse(
    await api(`/ledgers/${ledgerId}/transactions?${query}`, {
      ...(signal ? { signal } : {}),
    }),
  );
}

/** What everything those filters find adds up to, per currency (the list is paged, so only the server can say). */
export async function getTransactionTotals(
  ledgerId: string,
  filters: Filters,
  signal?: AbortSignal,
) {
  return transactionTotalsSchema.parse(
    await api(
      `/ledgers/${ledgerId}/transactions/totals?${filterQuery(filters)}`,
      { ...(signal ? { signal } : {}) },
    ),
  ).totals;
}
