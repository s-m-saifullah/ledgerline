import { keepPreviousData, useQuery } from "@tanstack/react-query";
import { Amount } from "../../components/amount-text";
import { queryKeys } from "../../lib/query-keys";
import { getTransactionTotals } from "../../lib/transactions";
import type { TransactionFilters } from "./filters";

/**
 * What everything the filters find adds up to (the list is paged, so the server adds it up): money in, money out
 * and the net, one line per currency. The labels are written once, above the figures; a currency shows by its own
 * symbol in each amount. Not shown without a filter (there is nothing narrowed to add up), when nothing matches, or
 * while the total cannot load: the list does not depend on it.
 */
export function FilteredTotals({
  ledgerId,
  filters,
  enabled,
  listBusy,
}: {
  ledgerId: string | undefined;
  filters: TransactionFilters;
  enabled: boolean;
  listBusy: boolean;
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
  return (
    <div
      className="ui-card tx-totals"
      aria-busy={totals.isPlaceholderData || listBusy}
    >
      <table>
        <caption className="sr-only">
          Total of the filtered transactions
        </caption>
        <thead>
          <tr>
            <th scope="col">In</th>
            <th scope="col">Out</th>
            <th scope="col">Net</th>
          </tr>
        </thead>
        <tbody>
          {totals.data.map((row) => (
            <tr key={row.currency}>
              <td className={row.moneyIn.amount > 0 ? "tx-pos" : undefined}>
                <Amount
                  cents={row.moneyIn.amount}
                  currency={row.currency}
                  plus
                />
              </td>
              <td>
                <Amount cents={row.moneyOut.amount} currency={row.currency} />
              </td>
              <td
                className={
                  row.net.amount > 0 ? "tx-net-total tx-pos" : "tx-net-total"
                }
              >
                <Amount cents={row.net.amount} currency={row.currency} plus />
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}
