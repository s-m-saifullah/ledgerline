import { type Account, newId, type Transfer } from "@ledgerline/shared";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { cleanup, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import type { ReactNode } from "react";
import { afterEach, expect, it, vi } from "vitest";
import {
  category,
  chooseCategory,
  json,
  ledgerId,
} from "../../test-support/category-fixtures";
import type { TransactionFormValues } from "./form";
import { QuickAddForm } from "./quick-add-form";
import { defaults as transferDefaults, type Values } from "./transfer/schema";
import { TransferForm } from "./transfer-form";

vi.mock("@tanstack/react-router", () => ({
  Link: ({ children, to }: { children: ReactNode; to: string }) => (
    <a href={to}>{children}</a>
  ),
}));

const stamp = "2026-10-07T00:00:00.000Z";
const account = (name: string, over: Partial<Account> = {}): Account => ({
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
  ...over,
});
const food = category("Food");
const fees = category("Bank fees");
const bonuses = category("Bonuses", { kind: "income" });
const bank = account("Bank");
const cash = account("Cash");
const actorId = newId();
const client = () =>
  new QueryClient({ defaultOptions: { queries: { retry: false } } });
const wrap = (ui: ReactNode) => (
  <QueryClientProvider client={client()}>{ui}</QueryClientProvider>
);
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  vi.clearAllMocks();
  localStorage.clear();
});

const template: TransactionFormValues = {
  amount: "",
  currency: "USD",
  fxRate: "",
  accountId: bank.id,
  categoryId: food.id,
  splitEnabled: false,
  splits: [],
  kind: "expense",
  date: "2026-12-17",
  time: "",
  status: "cleared",
  payee: "Corner Shop",
  note: "",
  tagIds: [],
};
const formProps = {
  actorId,
  ledgerId,
  accounts: [bank, cash],
  categories: [food],
  writable: true,
  blocked: false,
  onDismiss: vi.fn(),
  onSaved: vi.fn(),
  onCategorySaved: vi.fn(),
  onRefresh: vi.fn(async () => {}),
};
const created = {
  id: newId(),
  ledgerId,
  accountId: bank.id,
  categoryId: food.id,
  kind: "expense",
  date: "2026-12-17",
  time: null,
  amount: { amount: -500, currency: "USD" },
  baseAmount: { amount: -500, currency: "USD" },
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
  payee: "Corner Shop",
  note: null,
  status: "cleared",
  version: 1,
  createdAt: stamp,
  updatedAt: stamp,
};

it("opens the Add sheet prefilled from a template, titled Duplicate transaction", async () => {
  render(wrap(<QuickAddForm {...formProps} open template={template} />));
  expect(
    screen.getByRole("dialog", { name: "Duplicate transaction" }),
  ).toBeInTheDocument();
  expect(screen.getByLabelText("Payee")).toHaveValue("Corner Shop");
  expect(screen.getByLabelText("Account")).toHaveValue(bank.id);
  expect(screen.getByLabelText("Category")).toHaveValue("Food");
  expect(screen.getByLabelText("Amount (USD)")).toHaveValue("");
  expect(screen.getByLabelText("Note")).toHaveValue("");
  expect(screen.getByLabelText("Amount (USD)")).toHaveFocus();
});

it("saves a new transaction from the template with the typed amount, never touching the original", async () => {
  const fetchMock = vi.fn<typeof fetch>(async () => json(created, 201));
  vi.stubGlobal("fetch", fetchMock);
  const saved = vi.fn();
  render(
    wrap(
      <QuickAddForm {...formProps} open template={template} onSaved={saved} />,
    ),
  );
  await userEvent.type(screen.getByLabelText("Amount (USD)"), "5");
  await userEvent.click(
    screen.getByRole("button", { name: "Save transaction" }),
  );
  await waitFor(() => expect(saved).toHaveBeenCalledWith(created));
  expect(fetchMock).toHaveBeenCalledTimes(1);
  const [url, init] = fetchMock.mock.calls[0] ?? [];
  expect(String(url)).toMatch(/\/transactions$/);
  expect(init?.method).toBe("POST");
  expect(JSON.parse(String(init?.body))).toMatchObject({
    amount: { amount: -500, currency: "USD" },
    kind: "expense",
    accountId: bank.id,
    categoryId: food.id,
    payee: "Corner Shop",
    note: null,
    time: null,
    status: "cleared",
    date: "2026-12-17",
  });
  expect(new Headers(init?.headers).get("Idempotency-Key")).toBeTruthy();
});

it("asks for the amount when it is saved empty", async () => {
  const fetchMock = vi.fn<typeof fetch>();
  vi.stubGlobal("fetch", fetchMock);
  render(wrap(<QuickAddForm {...formProps} open template={template} />));
  await userEvent.click(
    screen.getByRole("button", { name: "Save transaction" }),
  );
  expect(
    await screen.findByText(/Enter a positive amount/),
  ).toBeInTheDocument();
  expect(fetchMock).not.toHaveBeenCalled();
});

it("fills the form when a template arrives while the sheet is already mounted, and forgets it on close", async () => {
  const view = render(
    wrap(<QuickAddForm {...formProps} open={false} template={undefined} />),
  );
  const again = (open: boolean, values?: TransactionFormValues) =>
    view.rerender(
      wrap(<QuickAddForm {...formProps} open={open} template={values} />),
    );
  again(true, template);
  expect(await screen.findByLabelText("Payee")).toHaveValue("Corner Shop");
  expect(screen.getByLabelText("Category")).toHaveValue("Food");
  again(false);
  await waitFor(() =>
    expect(screen.queryByLabelText("Payee")).not.toBeInTheDocument(),
  );
  again(true);
  expect(await screen.findByLabelText("Payee")).toHaveValue("");
  expect(screen.getByLabelText("Category")).toHaveValue("");
});

it("an ordinary Add is still titled Add transaction and starts empty", () => {
  render(wrap(<QuickAddForm {...formProps} open />));
  expect(
    screen.getByRole("dialog", { name: "Add transaction" }),
  ).toBeInTheDocument();
  expect(screen.getByLabelText("Payee")).toHaveValue("");
});

const sourceTransfer: Transfer = {
  id: newId(),
  ledgerId,
  fromAccountId: bank.id,
  toAccountId: cash.id,
  fromTransactionId: newId(),
  toTransactionId: newId(),
  amount: { amount: 10000, currency: "USD" },
  receivedAmount: { amount: 10000, currency: "USD" },
  bonus: null,
  fee: null,
  tags: [],
  baseAmount: { amount: 10000, currency: "USD" },
  date: "2026-10-07",
  time: null,
  note: null,
  version: 1,
  createdAt: stamp,
  updatedAt: stamp,
};
const transferTemplate = (over: Partial<Values> = {}): Values => ({
  ...transferDefaults(undefined, [bank, cash], actorId, ledgerId),
  fromAccountId: bank.id,
  toAccountId: cash.id,
  date: "2026-12-17",
  ...over,
});
const transferProps = {
  ledgerId,
  actorId,
  categories: [food, fees, bonuses],
  open: true,
  writable: true,
  onDismiss: vi.fn(),
  onSaved: vi.fn(),
  onLock: vi.fn(),
};
const savedTransfer = (over: Partial<Transfer> = {}) =>
  json({ ...sourceTransfer, id: newId(), date: "2026-12-17", ...over }, 201);

it("opens the transfer form prefilled from a template, titled Duplicate transfer", () => {
  render(
    wrap(
      <TransferForm
        {...transferProps}
        accounts={[bank, cash]}
        template={transferTemplate({ feeText: "2.50", feeCategoryId: fees.id })}
      />,
    ),
  );
  expect(
    screen.getByRole("dialog", { name: "Duplicate transfer" }),
  ).toBeInTheDocument();
  expect(screen.getByLabelText("From account")).toHaveValue(bank.id);
  expect(screen.getByLabelText("To account")).toHaveValue(cash.id);
  expect(screen.getByLabelText("Amount (USD)")).toHaveValue("");
  expect(screen.getByLabelText("Fee (optional)")).toHaveValue("2.50");
  expect(screen.getByLabelText("Note")).toHaveValue("");
});

it("keeps the copied fee and its category instead of the sending account's usual fee", async () => {
  const withUsual = {
    ...bank,
    defaultFee: { amount: { amount: 100, currency: "USD" } },
    feeCategoryId: food.id,
  } as Account;
  const fetchMock = vi.fn<typeof fetch>(async () =>
    savedTransfer({
      fee: {
        transactionId: newId(),
        amount: { amount: -250, currency: "USD" },
        categoryId: fees.id,
        deletedAt: null,
      },
    }),
  );
  vi.stubGlobal("fetch", fetchMock);
  render(
    wrap(
      <TransferForm
        {...transferProps}
        accounts={[withUsual, cash]}
        template={transferTemplate({ feeText: "2.50", feeCategoryId: fees.id })}
      />,
    ),
  );
  expect(screen.getByLabelText("Fee (optional)")).toHaveValue("2.50");
  await userEvent.type(screen.getByLabelText("Amount (USD)"), "100");
  await userEvent.click(screen.getByRole("button", { name: "Save transfer" }));
  await waitFor(() => expect(transferProps.onSaved).toHaveBeenCalled());
  expect(JSON.parse(String(fetchMock.mock.calls[0]?.[1]?.body))).toMatchObject({
    fromAccountId: withUsual.id,
    toAccountId: cash.id,
    amount: { amount: 10000, currency: "USD" },
    fee: { amount: { amount: 250, currency: "USD" }, categoryId: fees.id },
    note: null,
    date: "2026-12-17",
  });
});

it("a copied transfer with no fee does not pick up the account's usual fee", () => {
  const withUsual = {
    ...bank,
    defaultFee: { amount: { amount: 100, currency: "USD" } },
    feeCategoryId: fees.id,
  } as Account;
  render(
    wrap(
      <TransferForm
        {...transferProps}
        accounts={[withUsual, cash]}
        template={transferTemplate()}
      />,
    ),
  );
  expect(screen.getByLabelText("Fee (optional)")).toHaveValue("");
});

it("copies the bonus as a fixed amount when the receiving account has no rate", async () => {
  const fetchMock = vi.fn<typeof fetch>(async () => savedTransfer());
  vi.stubGlobal("fetch", fetchMock);
  render(
    wrap(
      <TransferForm
        {...transferProps}
        accounts={[bank, cash]}
        template={transferTemplate({
          bonusOn: true,
          bonusAmount: "1.00",
          bonusCategoryId: bonuses.id,
        })}
      />,
    ),
  );
  expect(screen.getByLabelText("Bonus (USD)")).toHaveValue("1.00");
  await userEvent.type(screen.getByLabelText("Amount (USD)"), "100");
  expect(screen.getByLabelText("Bonus (USD)")).toHaveValue("1.00");
  await userEvent.click(screen.getByRole("button", { name: "Save transfer" }));
  await waitFor(() => expect(transferProps.onSaved).toHaveBeenCalled());
  expect(JSON.parse(String(fetchMock.mock.calls[0]?.[1]?.body))).toMatchObject({
    bonus: { amount: { amount: 100, currency: "USD" }, categoryId: bonuses.id },
  });
});

it("works the copied bonus out again from the new amount when the receiving account has a rate", async () => {
  const rated = {
    ...cash,
    inboundBonusBps: 250,
    bonusCategoryId: bonuses.id,
  } as Account;
  render(
    wrap(
      <TransferForm
        {...transferProps}
        accounts={[bank, rated]}
        template={transferTemplate({
          bonusOn: true,
          bonusAmount: "9.99",
          bonusCategoryId: bonuses.id,
        })}
      />,
    ),
  );
  expect(screen.getByLabelText("Bonus (USD)")).toHaveValue("9.99");
  await userEvent.type(screen.getByLabelText("Amount (USD)"), "200");
  await waitFor(() =>
    expect(screen.getByLabelText("Bonus (USD)")).toHaveValue("5.00"),
  );
});

it("keeps the bonus switch off for a copied transfer that had none, even with a rate", () => {
  const rated = {
    ...cash,
    inboundBonusBps: 250,
    bonusCategoryId: bonuses.id,
  } as Account;
  render(
    wrap(
      <TransferForm
        {...transferProps}
        accounts={[bank, rated]}
        template={transferTemplate()}
      />,
    ),
  );
  expect(screen.queryByLabelText("Bonus (USD)")).not.toBeInTheDocument();
  expect(screen.getByRole("switch", { name: /Add a bonus/ })).not.toBeChecked();
});

it("opens More and asks for a category when the copied one is gone", async () => {
  const fetchMock = vi.fn<typeof fetch>();
  vi.stubGlobal("fetch", fetchMock);
  render(
    wrap(
      <TransferForm
        {...transferProps}
        accounts={[bank, cash]}
        template={transferTemplate({ feeText: "2.50", feeCategoryId: "" })}
      />,
    ),
  );
  await userEvent.type(screen.getByLabelText("Amount (USD)"), "100");
  await userEvent.click(screen.getByRole("button", { name: "Save transfer" }));
  expect(
    await screen.findByText("Choose a category for the fee."),
  ).toBeInTheDocument();
  expect(fetchMock).not.toHaveBeenCalled();
});

it("fills the transfer form when a template arrives on a mounted sheet and forgets it on close", async () => {
  const again = (open: boolean, values?: Values) =>
    wrap(
      <TransferForm
        {...transferProps}
        accounts={[bank, cash]}
        open={open}
        template={values}
      />,
    );
  const view = render(again(false));
  view.rerender(
    again(true, transferTemplate({ feeText: "2.50", feeCategoryId: fees.id })),
  );
  await waitFor(() =>
    expect(screen.getByLabelText("Fee (optional)")).toHaveValue("2.50"),
  );
  view.rerender(again(false));
  await waitFor(() =>
    expect(screen.queryByLabelText("Fee (optional)")).not.toBeInTheDocument(),
  );
  view.rerender(again(true));
  expect(await screen.findByLabelText("Fee (optional)")).toHaveValue("");
});

// ---- What the copy must not disturb, and what a closed sheet must forget ----
const rated = { ...cash, inboundBonusBps: 250, bonusCategoryId: bonuses.id };
const rerenderTransfer = (
  view: ReturnType<typeof render>,
  open: boolean,
  values?: Values,
  accounts: Account[] = [bank, cash],
) =>
  view.rerender(
    wrap(
      <TransferForm
        {...transferProps}
        accounts={accounts}
        open={open}
        template={values}
      />,
    ),
  );
const rerenderAdd = (
  view: ReturnType<typeof render>,
  open: boolean,
  values?: TransactionFormValues,
) =>
  view.rerender(
    wrap(<QuickAddForm {...formProps} open={open} template={values} />),
  );

it("a blank open transfer sheet keeps what is typed when the accounts are read again", async () => {
  const view = render(
    wrap(<TransferForm {...transferProps} accounts={[bank, cash]} />),
  );
  await userEvent.type(screen.getByLabelText("Amount (USD)"), "100");
  rerenderTransfer(view, true, undefined, [{ ...bank }, { ...cash }]);
  expect(screen.getByLabelText("Amount (USD)")).toHaveValue("100");
});

it("an edit sheet keeps its values when it is closed and opened again", async () => {
  const view = render(
    wrap(
      <TransferForm
        {...transferProps}
        accounts={[bank, cash]}
        transfer={sourceTransfer}
        onDeleted={vi.fn()}
      />,
    ),
  );
  expect(screen.getByLabelText("Amount (USD)")).toHaveValue("100.00");
  const again = (open: boolean) =>
    view.rerender(
      wrap(
        <TransferForm
          {...transferProps}
          accounts={[bank, cash]}
          transfer={sourceTransfer}
          onDeleted={vi.fn()}
          open={open}
        />,
      ),
    );
  again(false);
  again(true);
  expect(screen.getByLabelText("Amount (USD)")).toHaveValue("100.00");
});

it("a copy does not overwrite a transfer save that is waiting to be confirmed", async () => {
  vi.stubGlobal(
    "fetch",
    vi.fn<typeof fetch>().mockRejectedValue(new TypeError("Disconnected")),
  );
  const view = render(
    wrap(<TransferForm {...transferProps} accounts={[bank, cash]} />),
  );
  await userEvent.type(screen.getByLabelText("Amount (USD)"), "100");
  await userEvent.click(screen.getByRole("button", { name: "Save transfer" }));
  await screen.findByText(/couldn't confirm this transfer/);
  rerenderTransfer(
    view,
    true,
    transferTemplate({ feeText: "2.50", feeCategoryId: fees.id }),
  );
  expect(screen.getByLabelText("Amount (USD)")).toHaveValue("100");
  expect(screen.getByLabelText("Fee (optional)")).toHaveValue("");
});

it("a copy does not overwrite a transaction save that is waiting to be confirmed", async () => {
  vi.stubGlobal(
    "fetch",
    vi.fn<typeof fetch>().mockRejectedValue(new TypeError("Disconnected")),
  );
  const view = render(wrap(<QuickAddForm {...formProps} open />));
  await userEvent.type(screen.getByLabelText("Amount (USD)"), "5");
  await userEvent.type(screen.getByLabelText("Payee"), "Mine");
  await chooseCategory("Category", "Food");
  await userEvent.click(
    screen.getByRole("button", { name: "Save transaction" }),
  );
  await screen.findByText(/couldn't confirm the save/);
  rerenderAdd(view, true, template);
  expect(screen.getByLabelText("Payee")).toHaveValue("Mine");
  expect(screen.getByLabelText("Amount (USD)")).toHaveValue("5");
});

it("a sheet closed with a copy still passed forgets it when it opens again without one", () => {
  const values = transferTemplate({ feeText: "2.50", feeCategoryId: fees.id });
  const view = render(
    wrap(
      <TransferForm
        {...transferProps}
        accounts={[bank, cash]}
        template={values}
      />,
    ),
  );
  expect(screen.getByLabelText("Fee (optional)")).toHaveValue("2.50");
  rerenderTransfer(view, false, values);
  rerenderTransfer(view, true);
  expect(screen.getByLabelText("Fee (optional)")).toHaveValue("");
});

it("the sending account's usual fee does not replace a copy's fee when the copy starts from another account", () => {
  const usual = {
    ...cash,
    defaultFee: { amount: { amount: 100, currency: "USD" } },
    feeCategoryId: fees.id,
  } as Account;
  render(
    wrap(
      <TransferForm
        {...transferProps}
        accounts={[bank, usual]}
        template={transferTemplate({
          fromAccountId: usual.id,
          toAccountId: bank.id,
          feeText: "2.50",
          feeCategoryId: fees.id,
        })}
      />,
    ),
  );
  expect(screen.getByLabelText("From account")).toHaveValue(usual.id);
  expect(screen.getByLabelText("Fee (optional)")).toHaveValue("2.50");
});

it("a bonus typed on an earlier sheet does not stop a copy's bonus being worked out again", async () => {
  const accounts = [bank, rated as Account];
  const view = render(
    wrap(<TransferForm {...transferProps} accounts={accounts} />),
  );
  await userEvent.clear(screen.getByLabelText("Bonus (USD)"));
  await userEvent.type(screen.getByLabelText("Bonus (USD)"), "9");
  rerenderTransfer(view, false, undefined, accounts);
  rerenderTransfer(
    view,
    true,
    transferTemplate({
      toAccountId: rated.id,
      bonusOn: true,
      bonusAmount: "9.99",
      bonusCategoryId: bonuses.id,
    }),
    accounts,
  );
  await userEvent.type(screen.getByLabelText("Amount (USD)"), "200");
  await waitFor(() =>
    expect(screen.getByLabelText("Bonus (USD)")).toHaveValue("5.00"),
  );
});

it("More is shut on a copy even if it was left open on the sheet before", async () => {
  const view = render(
    wrap(<TransferForm {...transferProps} accounts={[bank, cash]} />),
  );
  await userEvent.click(screen.getByText(/^More/));
  expect(screen.getByText(/^More/).closest("details")).toHaveAttribute("open");
  rerenderTransfer(view, false);
  rerenderTransfer(
    view,
    true,
    transferTemplate({ feeText: "2.50", feeCategoryId: fees.id }),
  );
  expect(screen.getByText(/^More/).closest("details")).not.toHaveAttribute(
    "open",
  );
});

it("an error left on a closed transfer sheet is gone when it opens again", async () => {
  vi.stubGlobal(
    "fetch",
    vi.fn<typeof fetch>().mockResolvedValue(
      json(
        {
          type: "about:blank",
          title: "Conflict",
          status: 409,
          detail: "Not allowed here.",
          errors: [],
        },
        409,
      ),
    ),
  );
  const view = render(
    wrap(<TransferForm {...transferProps} accounts={[bank, cash]} />),
  );
  await userEvent.type(screen.getByLabelText("Amount (USD)"), "100");
  await userEvent.click(screen.getByRole("button", { name: "Save transfer" }));
  expect(await screen.findByText("Not allowed here.")).toBeInTheDocument();
  rerenderTransfer(view, false);
  rerenderTransfer(
    view,
    true,
    transferTemplate({ feeText: "2.50", feeCategoryId: fees.id }),
  );
  expect(screen.queryByText("Not allowed here.")).not.toBeInTheDocument();
});

it("a copy that arrives from another sending account keeps its fee over that account's usual one", async () => {
  const usual = {
    ...cash,
    defaultFee: { amount: { amount: 100, currency: "USD" } },
    feeCategoryId: fees.id,
  } as Account;
  const accounts = [bank, usual];
  const view = render(
    wrap(<TransferForm {...transferProps} accounts={accounts} open={false} />),
  );
  rerenderTransfer(
    view,
    true,
    transferTemplate({
      fromAccountId: usual.id,
      toAccountId: bank.id,
      feeText: "2.50",
      feeCategoryId: fees.id,
    }),
    accounts,
  );
  await waitFor(() =>
    expect(screen.getByLabelText("From account")).toHaveValue(usual.id),
  );
  expect(screen.getByLabelText("Fee (optional)")).toHaveValue("2.50");
});
