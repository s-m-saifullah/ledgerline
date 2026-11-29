import { keepPreviousData, useQuery } from "@tanstack/react-query";
import { Amount } from "../../components/amount-text";
import { queryKeys } from "../../lib/query-keys";
import { getTransactionTotals } from "../../lib/transactions";
import type { TransactionFilters } from "./filters";

/**
 * What everything the filters find adds up to (the list is paged, so the server adds it up): money in, money out
 * and the net, one block per currency (a currency shows by its own symbol in each amount): the three stacked on a
 * phone, side by side from 700 px. Not shown without a filter (there is nothing narrowed to add up), when nothing matches, or
 * while the total cannot load: the list does not depend on it.
 */
export function FilteredTotals({
  ledgerId,
  filters,
  enabled,
}: {
  ledgerId: string | undefined;
  filters: TransactionFilters;
  enabled: boolean;
}) {
  const totals = useQuery({
    queryKey: queryKeys.transactionTotals(ledgerId, filters),
    queryFn: ({ signal }) =>
      getTransactionTotals(ledgerId as string, filters, signal),
    enabled: !!ledgerId && enabled,
    // The figures stay, dimmed, while the next ones load, like the rows.
    placeholderData: keepPreviousData,
  });
  if (!enabled || !totals.data?.length) return null;
  const pos = (amount: number) => (amount > 0 ? "tx-pos" : undefined);
  return (
    <section
      className="ui-card tx-totals"
      aria-label="Total of the filtered transactions"
      aria-busy={totals.isPlaceholderData}
    >
      {totals.data.map((row) => (
        <dl className="tx-total-line" key={row.currency}>
          <div>
            <dt>In</dt>
            <dd className={pos(row.moneyIn.amount)}>
              <Amount cents={row.moneyIn.amount} currency={row.currency} plus />
            </dd>
          </div>
          <div>
            <dt>Out</dt>
            <dd>
              <Amount cents={row.moneyOut.amount} currency={row.currency} />
            </dd>
          </div>
          <div>
            <dt>Net</dt>
            <dd className={`tx-net-total ${pos(row.net.amount) ?? ""}`.trim()}>
              <Amount cents={row.net.amount} currency={row.currency} plus />
            </dd>
          </div>
        </dl>
      ))}
    </section>
  );
}
