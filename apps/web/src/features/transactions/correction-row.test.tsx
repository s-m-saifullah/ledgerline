import type { Transaction } from "@ledgerline/shared";
import { cleanup, render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, expect, it, vi } from "vitest";
import { EntryRow } from "./entry-row";

const names = {
  account: (id: string) => (id === "a1" ? "Checking" : "Other"),
  category: (id: string | null) => (id ? "Food" : "Uncategorized"),
};
const correction = (over: Partial<Transaction> = {}): Transaction =>
  ({
    id: "c1",
    ledgerId: "l",
    accountId: "a1",
    categoryId: null,
    kind: "adjustment",
    date: "2026-10-05",
    time: null,
    amount: { amount: 4250, currency: "USD" },
    status: "cleared",
    payee: null,
    note: null,
    fxRate: "1",
    baseAmount: { amount: 4250, currency: "USD" },
    transferId: null,
    relatedTransferId: null,
    feeTransferId: null,
    tipPaymentId: null,
    receivablePaymentId: null,
    receivableId: null,
    isSplit: false,
    splits: [],
    tags: [],
    version: 1,
    createdAt: "2026-10-05T00:00:00.000Z",
    updatedAt: "2026-10-05T00:00:00.000Z",
    ...over,
  }) as Transaction;
const show = (row: Transaction, onOpen = vi.fn()) => {
  render(
    <EntryRow
      entry={{ kind: "single", row }}
      names={names}
      disabled={false}
      onOpen={onOpen}
    />,
  );
  return onOpen;
};
afterEach(cleanup);

it("is titled Balance correction, with the account and the note, and opens like any row", async () => {
  const row = correction({ note: "Counted the till" });
  const open = show(row);
  expect(screen.getByText("Balance correction")).toBeInTheDocument();
  expect(screen.getByText("Counted the till")).toBeInTheDocument();
  expect(screen.queryByText("Uncategorized")).toBeNull();
  const button = screen.getByRole("button", {
    name: "Open transaction: Balance correction",
  });
  await userEvent.click(button);
  expect(open).toHaveBeenCalledWith(row);
});

it("shows a plus sign only when it adds, and never the money-in color", () => {
  show(correction());
  const added = screen.getByText("+$42.50");
  expect(added.closest(".tx-pos")).toBeNull();
  cleanup();
  show(correction({ amount: { amount: -900, currency: "USD" } }));
  expect(screen.getByText("-$9.00")).toBeInTheDocument();
  expect(screen.queryByText(/^\+/)).toBeNull();
});
