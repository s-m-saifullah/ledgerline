import { type Account, newId, type Transaction } from "@ledgerline/shared";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { cleanup, render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, expect, it, vi } from "vitest";
import { category, ledgerId } from "../../test-support/category-fixtures";
import { TransactionEditor } from "./editor";

// A new category whose save is unconfirmed freezes the sheet's other actions.
const categoryCreate = vi.hoisted(() => ({ uncertain: false }));
vi.mock("../../lib/use-category-create", () => ({
  useCategoryCreate: () => ({
    create: vi.fn(),
    uncertain: categoryCreate.uncertain,
  }),
}));

const food = category("Food");
const bank = {
  id: newId(),
  ledgerId,
  name: "Bank",
  archivedAt: null,
} as Account;
const row = {
  id: newId(),
  ledgerId,
  accountId: bank.id,
  categoryId: food.id,
  kind: "expense",
  date: "2026-10-07",
  time: null,
  amount: { amount: -123, currency: "USD" },
  baseAmount: { amount: -123, currency: "USD" },
  fxRate: "1",
  transferId: null,
  relatedTransferId: null,
  feeTransferId: null,
  tipPaymentId: null,
  receivablePaymentId: null,
  receivableId: null,
  isSplit: false,
  splits: [],
  tags: [],
  status: "cleared",
  payee: "Shop",
  note: null,
  version: 1,
  createdAt: "2026-10-07T00:00:00Z",
  updatedAt: "2026-10-07T00:00:00Z",
} as Transaction;
const props = {
  ledgerId,
  transaction: row,
  accounts: [bank],
  categories: [food],
  writable: true,
  open: true,
  onDismiss: vi.fn(),
  onSaved: vi.fn(),
  onDeleted: vi.fn(),
  onLock: vi.fn(),
};
const view = (onDuplicate = vi.fn()) =>
  render(
    <QueryClientProvider client={new QueryClient()}>
      <TransactionEditor {...props} onDuplicate={onDuplicate} />
    </QueryClientProvider>,
  );
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  categoryCreate.uncertain = false;
});

it("Duplicate waits while a new category is unconfirmed, as Save does", () => {
  categoryCreate.uncertain = true;
  view();
  expect(
    screen.getByRole("button", { name: "Duplicate transaction" }),
  ).toBeDisabled();
  expect(screen.getByRole("button", { name: "Save changes" })).toBeDisabled();
});

it("Duplicate waits while a save is on its way", async () => {
  vi.stubGlobal(
    "fetch",
    vi.fn<typeof fetch>(() => new Promise<Response>(() => {})),
  );
  view();
  const duplicate = screen.getByRole("button", {
    name: "Duplicate transaction",
  });
  expect(duplicate).toBeEnabled();
  await userEvent.click(screen.getByRole("button", { name: "Save changes" }));
  expect(await screen.findByRole("button", { name: "Saving…" })).toBeDisabled();
  expect(duplicate).toBeDisabled();
});
