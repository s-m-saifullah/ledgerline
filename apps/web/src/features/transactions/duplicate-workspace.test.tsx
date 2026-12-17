import {
  type Account,
  newId,
  type Transaction,
  type Transfer,
} from "@ledgerline/shared";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { cleanup, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import type { ReactNode } from "react";
import { afterEach, expect, it, vi } from "vitest";
import { category, json, ledgerId } from "../../test-support/category-fixtures";
import { QuickAdd } from "./quick-add";
import { TransactionWorkspace, useTransactionWorkspace } from "./workspace";

vi.mock("@tanstack/react-router", () => ({
  Link: ({ children, to }: { children: ReactNode; to: string }) => (
    <a href={to}>{children}</a>
  ),
}));

const stamp = "2026-10-07T00:00:00.000Z";
const account = (name: string): Account => ({
  id: newId(),
  ledgerId,
  name,
  type: "bank",
  currency: "USD",
  openingBalance: { amount: 0, currency: "USD" },
  inboundBonusBps: null,
  bonusCategoryId: null,
  feeCategoryId: null,
  defaultFee: null,
  contactId: null,
  balance: { amount: 0, currency: "USD" },
  archivedAt: null,
  version: 1,
  createdAt: stamp,
  updatedAt: stamp,
});
const bank = account("Bank");
const cash = account("Cash");
const food = category("Food");
const fees = category("Bank fees");
const salary = category("Salary", { kind: "income" });
const actorId = newId();
const expense: Transaction = {
  id: newId(),
  ledgerId,
  accountId: bank.id,
  categoryId: food.id,
  kind: "expense",
  date: "2026-10-07",
  time: "14:30",
  amount: { amount: -1234, currency: "USD" },
  baseAmount: { amount: -1234, currency: "USD" },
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
  status: "pending",
  payee: "Corner Shop",
  note: "weekly shop",
  version: 4,
  createdAt: stamp,
  updatedAt: stamp,
};
const transfer: Transfer = {
  id: newId(),
  ledgerId,
  fromAccountId: bank.id,
  toAccountId: cash.id,
  fromTransactionId: newId(),
  toTransactionId: newId(),
  amount: { amount: 5000, currency: "USD" },
  receivedAmount: { amount: 5000, currency: "USD" },
  baseAmount: { amount: 5000, currency: "USD" },
  bonus: null,
  fee: {
    transactionId: newId(),
    amount: { amount: -250, currency: "USD" },
    categoryId: fees.id,
    deletedAt: null,
  },
  tags: [],
  date: "2026-10-07",
  time: null,
  note: "rent top-up",
  version: 2,
  createdAt: stamp,
  updatedAt: stamp,
};
const transferLeg = {
  ...expense,
  id: transfer.fromTransactionId,
  transferId: transfer.id,
  categoryId: null,
  kind: "transfer",
  payee: null,
};

function Row({ row }: { row: Transaction }) {
  const workspace = useTransactionWorkspace();
  return (
    <button
      type="button"
      id={`transaction-${row.id}`}
      onClick={() => workspace?.openTransaction(row)}
    >
      Open {row.kind === "transfer" ? "transfer" : "expense"}
    </button>
  );
}
const page = (items: unknown[]) => json({ items, nextCursor: null });
function route(created?: unknown) {
  const fetchMock = vi.fn<typeof fetch>(async (input, init) => {
    const url = String(input);
    const method = init?.method ?? "GET";
    if (method === "POST" && /\/transactions$/.test(url))
      return json(created, 201);
    if (url.includes("/accounts?")) return page([bank, cash]);
    if (url.includes("/categories?")) return page([food, fees, salary]);
    if (url.includes("/tags?")) return page([]);
    if (url.endsWith(`/transactions/${expense.id}`)) return json(expense);
    if (url.endsWith(`/transfers/${transfer.id}`)) return json(transfer);
    return json({ marker: "m" });
  });
  vi.stubGlobal("fetch", fetchMock);
  return fetchMock;
}
const dismissAdd = vi.fn();
const tree = (writable: boolean, addOpen: boolean) => (
  <QueryClientProvider
    client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}
  >
    <TransactionWorkspace
      ledgerId={ledgerId}
      actorId={actorId}
      writable={writable}
    >
      <Row row={expense} />
      <Row row={transferLeg as unknown as Transaction} />
      <QuickAdd
        actorId={actorId}
        ledgerId={ledgerId}
        writable={writable}
        open={addOpen}
        onDismiss={dismissAdd}
        returnFocusId="add-transaction"
      />
    </TransactionWorkspace>
  </QueryClientProvider>
);
const setup = (writable = true) => render(tree(writable, false));
afterEach(() => {
  cleanup();
  dismissAdd.mockClear();
  vi.unstubAllGlobals();
  localStorage.clear();
});

it("Duplicate closes the edit sheet and opens Add filled from the saved transaction; saving creates a new one with the Undo toast", async () => {
  const created = { ...expense, id: newId(), version: 1, status: "cleared" };
  const fetchMock = route(created);
  setup();
  await userEvent.click(screen.getByRole("button", { name: "Open expense" }));
  await userEvent.click(
    await screen.findByRole("button", { name: "Duplicate transaction" }),
  );
  const sheet = await screen.findByRole("dialog", {
    name: "Duplicate transaction",
  });
  expect(sheet).toBeInTheDocument();
  expect(screen.queryByRole("dialog", { name: "Edit transaction" })).toBeNull();
  expect(screen.getByLabelText("Payee")).toHaveValue("Corner Shop");
  expect(screen.getByLabelText("Category")).toHaveValue("Food");
  expect(screen.getByLabelText("Note")).toHaveValue("");
  expect(screen.getByLabelText("Amount (USD)")).toHaveValue("");
  await userEvent.type(screen.getByLabelText("Amount (USD)"), "7");
  await userEvent.click(
    screen.getByRole("button", { name: "Save transaction" }),
  );
  expect(await screen.findByText("Transaction saved.")).toBeInTheDocument();
  expect(screen.getByRole("button", { name: "Undo" })).toBeInTheDocument();
  const posts = fetchMock.mock.calls.filter(
    ([, init]) => init?.method === "POST",
  );
  expect(posts).toHaveLength(1);
  expect(JSON.parse(String(posts[0]?.[1]?.body))).toMatchObject({
    amount: { amount: -700, currency: "USD" },
    accountId: bank.id,
    categoryId: food.id,
    payee: "Corner Shop",
    note: null,
    time: null,
    status: "cleared",
  });
  expect(fetchMock.mock.calls.some(([, i]) => i?.method === "PATCH")).toBe(
    false,
  );
  await waitFor(() =>
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument(),
  );
});

it("Duplicate on a transfer opens the transfer form with its fee, not its amount or note", async () => {
  route();
  setup();
  await userEvent.click(screen.getByRole("button", { name: "Open transfer" }));
  await userEvent.click(
    await screen.findByRole("button", { name: "Duplicate transfer" }),
  );
  await screen.findByRole("dialog", { name: "Duplicate transfer" });
  expect(screen.queryByRole("dialog", { name: "Edit transfer" })).toBeNull();
  expect(screen.getByLabelText("From account")).toHaveValue(bank.id);
  expect(screen.getByLabelText("To account")).toHaveValue(cash.id);
  expect(screen.getByLabelText("Fee (optional)")).toHaveValue("2.50");
  expect(screen.getByLabelText("Fee category")).toHaveValue("Bank fees");
  expect(screen.getByLabelText("Amount (USD)")).toHaveValue("");
  expect(screen.getByLabelText("Note")).toHaveValue("");
});

it("Cancel on a copy leaves nothing behind: the next plain Add is an empty expense", async () => {
  route();
  const view = setup();
  await userEvent.click(screen.getByRole("button", { name: "Open transfer" }));
  await userEvent.click(
    await screen.findByRole("button", { name: "Duplicate transfer" }),
  );
  await screen.findByRole("dialog", { name: "Duplicate transfer" });
  await userEvent.click(screen.getByRole("button", { name: "Cancel" }));
  await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
  view.rerender(tree(true, true));
  const sheet = await screen.findByRole("dialog", { name: "Add transaction" });
  expect(sheet).toBeInTheDocument();
  expect(await screen.findByLabelText("Payee")).toHaveValue("");
  expect(screen.getByLabelText("Category")).toHaveValue("");
});

it("a viewer gets no Duplicate", async () => {
  route();
  setup(false);
  await userEvent.click(screen.getByRole("button", { name: "Open expense" }));
  await screen.findByRole("dialog", { name: "Transaction details" });
  expect(
    screen.queryByRole("button", { name: "Duplicate transaction" }),
  ).toBeNull();
});

it("closing a plain Add tells whoever opened it", async () => {
  route();
  const view = setup();
  view.rerender(tree(true, true));
  await screen.findByRole("dialog", { name: "Add transaction" });
  await userEvent.click(screen.getByRole("button", { name: "Cancel" }));
  expect(dismissAdd).toHaveBeenCalledTimes(1);
});

it("focus goes back to the row that was copied, for a transaction and for a transfer", async () => {
  route();
  setup();
  await userEvent.click(screen.getByRole("button", { name: "Open expense" }));
  await userEvent.click(
    await screen.findByRole("button", { name: "Duplicate transaction" }),
  );
  await screen.findByRole("dialog", { name: "Duplicate transaction" });
  await userEvent.click(screen.getByRole("button", { name: "Cancel" }));
  await waitFor(() =>
    expect(document.getElementById(`transaction-${expense.id}`)).toHaveFocus(),
  );
  await userEvent.click(screen.getByRole("button", { name: "Open transfer" }));
  await userEvent.click(
    await screen.findByRole("button", { name: "Duplicate transfer" }),
  );
  await screen.findByRole("dialog", { name: "Duplicate transfer" });
  await userEvent.click(screen.getByRole("button", { name: "Cancel" }));
  await waitFor(() =>
    expect(
      document.getElementById(`transaction-${transferLeg.id}`),
    ).toHaveFocus(),
  );
});

it("the next plain Add opens on the kind it had before a copy", async () => {
  route();
  const view = setup();
  view.rerender(tree(true, true));
  await screen.findByRole("dialog", { name: "Add transaction" });
  await userEvent.click(screen.getByRole("radio", { name: "Income" }));
  expect(screen.getByRole("radio", { name: "Income" })).toBeChecked();
  view.rerender(tree(true, false));
  await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
  await userEvent.click(screen.getByRole("button", { name: "Open expense" }));
  await userEvent.click(
    await screen.findByRole("button", { name: "Duplicate transaction" }),
  );
  await screen.findByRole("dialog", { name: "Duplicate transaction" });
  expect(screen.getByRole("radio", { name: "Expense" })).toBeChecked();
  await userEvent.click(screen.getByRole("button", { name: "Cancel" }));
  await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
  view.rerender(tree(true, true));
  await screen.findByRole("dialog", { name: "Add transaction" });
  expect(screen.getByRole("radio", { name: "Income" })).toBeChecked();
});

it("a copy of a transaction does not fill the transfer form when the type is moved to Transfer", async () => {
  route();
  setup();
  await userEvent.click(screen.getByRole("button", { name: "Open expense" }));
  await userEvent.click(
    await screen.findByRole("button", { name: "Duplicate transaction" }),
  );
  await screen.findByRole("dialog", { name: "Duplicate transaction" });
  await userEvent.click(screen.getByRole("radio", { name: "Transfer" }));
  await screen.findByRole("dialog", { name: "Add transaction" });
  expect(screen.getByLabelText("From account")).toHaveValue(bank.id);
  expect(screen.getByLabelText("To account")).toHaveValue(cash.id);
  expect(screen.getByLabelText("Fee (optional)")).toHaveValue("");
});

it("opening the row again after a copy shows the saved transaction, not what was typed before", async () => {
  route();
  setup();
  await userEvent.click(screen.getByRole("button", { name: "Open expense" }));
  const payee = await screen.findByLabelText("Payee");
  await userEvent.clear(payee);
  await userEvent.type(payee, "Typed and not saved");
  await userEvent.click(
    screen.getByRole("button", { name: "Duplicate transaction" }),
  );
  await screen.findByRole("dialog", { name: "Duplicate transaction" });
  await userEvent.click(screen.getByRole("button", { name: "Cancel" }));
  await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
  await userEvent.click(screen.getByRole("button", { name: "Open expense" }));
  expect(await screen.findByLabelText("Payee")).toHaveValue("Corner Shop");
});
