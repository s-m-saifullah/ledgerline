import type { Transaction } from "@ledgerline/shared";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import {
  cleanup,
  fireEvent,
  render,
  screen,
  waitFor,
  within,
} from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import type { ReactNode } from "react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { getAllAccounts } from "../../lib/accounts";
import { ApiError, getLedgers } from "../../lib/api";
import { getCategories, prepareCategorySave } from "../../lib/categories";
import {
  DateRangeContext,
  PrivacyContext,
  TotalCardContext,
} from "../../lib/preferences";
import { queryKeys } from "../../lib/query-keys";
import { getTags, prepareTagCreate } from "../../lib/tags";
import { getTransactions, getTransactionTotals } from "../../lib/transactions";
import { TransactionsPage } from "./transactions-page";

const router = vi.hoisted(() => ({
  search: {} as Record<string, unknown>,
  navigate: vi.fn(),
}));
vi.mock("@tanstack/react-router", () => ({
  useSearch: () => router.search,
  useNavigate: () => router.navigate,
  Link: ({
    children,
    to,
    className,
  }: {
    children: ReactNode;
    to: string;
    className?: string;
  }) => (
    <a href={to} className={className}>
      {children}
    </a>
  ),
}));
const workspace = vi.hoisted(() => ({
  current: null as null | {
    blocked: boolean;
    openTransaction: (t: unknown) => void;
  },
}));
vi.mock("./workspace", () => ({
  useTransactionWorkspace: () => workspace.current,
}));
const ledgerList = (role: string) => ({
  items: [
    {
      id: "l1",
      name: "Personal",
      baseCurrency: "USD",
      timeZone: null,
      version: 1,
      role,
    },
  ],
});
vi.mock("../../lib/api", async (original) => ({
  ...(await original<typeof import("../../lib/api")>()),
  getLedgers: vi.fn(),
}));
vi.mock("../../lib/transactions", () => ({
  getTransactions: vi.fn(),
  getTransactionTotals: vi.fn(),
}));
vi.mock("../../lib/accounts", async (original) => ({
  ...(await original<typeof import("../../lib/accounts")>()),
  getAllAccounts: vi.fn(),
}));
vi.mock("../../lib/categories", () => ({
  getCategories: vi.fn(),
  prepareCategorySave: vi.fn(),
}));
vi.mock("../../lib/tags", () => ({
  getTags: vi.fn(),
  prepareTagCreate: vi.fn(),
}));
vi.mock("../exports/export-button", () => ({
  ExportButton: ({
    filters,
    disabled,
  }: {
    filters: Record<string, unknown>;
    disabled: boolean;
  }) => (
    <button
      type="button"
      disabled={disabled}
      data-filters={JSON.stringify(filters)}
    >
      Export CSV
    </button>
  ),
}));

let counter = 0;
type Over = Omit<Partial<Transaction>, "amount"> & {
  amount?: number;
  currency?: string;
};
function entry(over: Over = {}): Transaction {
  counter++;
  const currency = over.currency ?? "USD";
  const { amount, currency: _c, ...rest } = over;
  return {
    id: `t${counter}`,
    ledgerId: "l1",
    accountId: "a1",
    categoryId: "c1",
    kind: "expense",
    date: "2026-10-05",
    time: null,
    amount: { amount: amount ?? -765, currency },
    status: "cleared",
    payee: null,
    note: null,
    fxRate: "1",
    baseAmount: { amount: amount ?? -765, currency: "USD" },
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
    ...rest,
  } as Transaction;
}
const accounts = [
  { id: "a1", name: "Checking", archivedAt: null },
  { id: "a2", name: "Cash", archivedAt: null },
  { id: "a3", name: "Old account", archivedAt: "2026-01-01T00:00:00.000Z" },
];
const categories = [
  { id: "c1", name: "Food", parentId: null, archivedAt: null },
  { id: "c2", name: "Groceries", parentId: "c1", archivedAt: null },
  { id: "c3", name: "Pay", parentId: null, archivedAt: null },
];
const tags = [
  { id: "g1", name: "Holiday", archivedAt: null },
  { id: "g2", name: "Old trip", archivedAt: "2026-01-01T00:00:00.000Z" },
];
const tag = (name: string) => ({ id: `tag-${name}`, name, archived: false });

let client: QueryClient;
function pages(...lists: Transaction[][]) {
  const mock = vi.mocked(getTransactions);
  for (const [index, items] of lists.entries())
    mock.mockResolvedValueOnce({
      items,
      nextCursor: index < lists.length - 1 ? `cursor-${index}` : null,
    } as never);
}
type Card = { show: boolean; open: boolean; setOpen: (open: boolean) => void };
function mount(
  search: Record<string, unknown> = {},
  {
    privacy = false,
    card = { show: true, open: false, setOpen: () => {} } as Card,
    rolling = true,
  } = {},
) {
  router.search = search;
  client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  // A new element each time, so a rerender really renders (React skips an element it has seen).
  const tree = () => (
    <QueryClientProvider client={client}>
      <PrivacyContext value={privacy}>
        <TotalCardContext value={{ ...card, setShow: () => {} }}>
          <DateRangeContext value={{ rolling, setRolling: () => {} }}>
            <TransactionsPage />
          </DateRangeContext>
        </TotalCardContext>
      </PrivacyContext>
    </QueryClientProvider>
  );
  const view = render(tree());
  return {
    view,
    rerender: (next: Record<string, unknown>) => {
      router.search = next;
      view.rerender(tree());
    },
  };
}
beforeEach(() => {
  router.navigate.mockReset();
  router.search = {};
  workspace.current = null;
  vi.mocked(getTransactions).mockReset();
  vi.mocked(getTransactionTotals).mockReset();
  vi.mocked(getLedgers).mockResolvedValue(ledgerList("owner") as never);
  vi.mocked(prepareCategorySave).mockReset();
  vi.mocked(prepareTagCreate).mockReset();
  vi.mocked(getAllAccounts).mockResolvedValue(accounts as never);
  vi.mocked(getCategories).mockResolvedValue(categories as never);
  vi.mocked(getTags).mockResolvedValue(tags as never);
});
afterEach(() => {
  cleanup();
  client?.clear();
});
const rowOf = (name: RegExp | string) => screen.findByRole("button", { name });

describe("the page", () => {
  it("has the heading, a search and a Filters button, and none of the old chrome", async () => {
    pages([entry({ payee: "Corner Cafe" })]);
    mount();
    expect(
      screen.getByRole("heading", { level: 1, name: "Transactions" }),
    ).toHaveAttribute("id", "transactions-title");
    expect(
      screen.getByLabelText("Search payer, payee or note"),
    ).toBeInTheDocument();
    expect(
      screen.getByRole("button", { name: /^Filters/ }),
    ).toBeInTheDocument();
    await rowOf(/Corner Cafe/);
    expect(screen.queryByText("YOUR LEDGER")).toBeNull();
    expect(
      screen.queryByText(/Find a transaction, check its details/),
    ).toBeNull();
    expect(screen.queryByRole("button", { name: "Apply filters" })).toBeNull();
    expect(screen.queryByText("Filter transactions")).toBeNull();
    expect(screen.queryByText("Import and export")).toBeNull();
    expect(document.querySelector("details")).toBeNull();
  });

  it("passes the applied filters to Export CSV and turns it off for an invalid range", async () => {
    pages([entry()]);
    mount({ accountId: "a1", text: "x" });
    const button = await screen.findByRole("button", { name: "Export CSV" });
    expect(JSON.parse(button.getAttribute("data-filters") ?? "{}")).toEqual({
      accountId: "a1",
      text: "x",
    });
    expect(button).toBeEnabled();
    cleanup();
    mount({ from: "2026-10-10", to: "2026-10-01" });
    expect(
      await screen.findByRole("button", { name: "Export CSV" }),
    ).toBeDisabled();
  });

  it("shows loading, then the rows", async () => {
    pages([entry({ payee: "Corner Cafe" })]);
    mount();
    expect(screen.getByRole("status")).toHaveTextContent(
      "Loading transactions",
    );
    await rowOf(/Corner Cafe/);
    expect(screen.queryByRole("status")).toBeNull();
  });

  it("explains an empty list differently with and without filters", async () => {
    pages([]);
    mount();
    expect(await screen.findByText("No transactions yet.")).toBeInTheDocument();
    cleanup();
    pages([]);
    mount({ text: "zzz" });
    expect(
      await screen.findByText("No matching transactions."),
    ).toBeInTheDocument();
  });

  it("says it could not load, and tries again", async () => {
    vi.mocked(getTransactions).mockRejectedValueOnce(new Error("boom"));
    pages([entry({ payee: "Corner Cafe" })]);
    mount();
    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent("Couldn't load all transaction details.");
    await userEvent.click(
      within(alert.parentElement as HTMLElement).getByRole("button", {
        name: "Try again",
      }),
    );
    await rowOf(/Corner Cafe/);
  });

  it("shows no list and an alert for a range that ends before it starts, and does not ask for transactions", async () => {
    mount({ from: "2026-10-10", to: "2026-10-01" });
    expect(await screen.findByRole("alert")).toHaveTextContent(
      "Choose an end date on or after the start date.",
    );
    expect(getTransactions).not.toHaveBeenCalled();
    expect(screen.queryByText("No transactions yet.")).toBeNull();
  });

  it("loads more, and does not show a row twice", async () => {
    const first = entry({ payee: "First" });
    pages([first], [first, entry({ payee: "Second" })]);
    mount();
    await rowOf(/First/);
    await userEvent.click(screen.getByRole("button", { name: "Load more" }));
    await rowOf(/Second/);
    expect(screen.getAllByRole("button", { name: /First/ })).toHaveLength(1);
    expect(screen.queryByRole("button", { name: "Load more" })).toBeNull();
  });

  it("stops and says so when the server keeps sending the same page", async () => {
    vi.mocked(getTransactions).mockResolvedValue({
      items: [entry({ payee: "Loop" })],
      nextCursor: "same",
    } as never);
    mount();
    await rowOf(/Loop/);
    await userEvent.click(screen.getByRole("button", { name: "Load more" }));
    expect(
      await screen.findByText(
        "Pagination stopped advancing. Refresh the list before continuing.",
      ),
    ).toBeInTheDocument();
  });
});

const money = (amount: number, currency = "USD") => ({ amount, currency });
const total = (
  currency: string,
  moneyIn: number,
  moneyOut: number,
  count = 1,
) => ({
  currency,
  moneyIn: money(moneyIn, currency),
  moneyOut: money(moneyOut, currency),
  net: money(moneyIn + moneyOut, currency),
  count,
});
const strip = () => document.querySelector<HTMLElement>(".tx-totals");
const stripShown = () => screen.findByText("Total");

describe("the total of the filtered transactions", () => {
  it("is not asked for and not shown while no filter is applied", async () => {
    pages([entry({ payee: "Corner Cafe" })]);
    mount();
    await rowOf(/Corner Cafe/);
    expect(getTransactionTotals).not.toHaveBeenCalled();
    expect(strip()).toBeNull();
  });

  it("shows money in, out and net for the filters, one line per currency", async () => {
    pages([entry({ payee: "Corner Cafe" })]);
    vi.mocked(getTransactionTotals).mockResolvedValue([
      total("USD", 200000, -45050, 7),
      total("EUR", 0, -1200),
    ] as never);
    mount({ accountId: "a1", kind: "expense" });
    await stripShown();
    const table = strip() as HTMLElement;
    expect(getTransactionTotals).toHaveBeenCalledWith(
      "l1",
      { accountId: "a1", kind: "expense" },
      expect.anything(),
    );
    const lines = [...table.querySelectorAll("dl")];
    expect(lines.map((line) => line.textContent)).toEqual([
      "In+$2,000.00Out-$450.50Net+$1,549.50",
      "In€0.00Out-€12.00Net-€12.00",
    ]);
    // Money in is the accent, as everywhere; money out and a negative net are plain.
    const accent = (line: Element | undefined) =>
      [...(line?.querySelectorAll("dd") ?? [])].map((cell) =>
        cell.classList.contains("tx-pos"),
      );
    expect(accent(lines[0])).toEqual([true, false, true]);
    expect(accent(lines[1])).toEqual([false, false, false]);
  });

  it("is hidden when nothing matches, and for a range that ends before it starts", async () => {
    pages([]);
    vi.mocked(getTransactionTotals).mockResolvedValue([] as never);
    mount({ text: "nothing" });
    await screen.findByText("No matching transactions.");
    expect(strip()).toBeNull();
    cleanup();
    vi.mocked(getTransactionTotals).mockClear();
    vi.mocked(getAllAccounts).mockClear();
    mount({ from: "2026-10-10", to: "2026-10-01" });
    await screen.findByRole("alert");
    // The ledger is known once its accounts are asked for; only then could a total have been.
    await waitFor(() => expect(getAllAccounts).toHaveBeenCalled());
    expect(getTransactionTotals).not.toHaveBeenCalled();
    expect(strip()).toBeNull();
  });

  it("keeps the figures, dimmed, while new filters load, and the list stays if the total fails", async () => {
    pages([entry({ payee: "Corner Cafe" })], [entry({ payee: "Other" })]);
    vi.mocked(getTransactionTotals).mockResolvedValueOnce([
      total("USD", 1000, -500),
    ] as never);
    const { rerender } = mount({ kind: "expense" });
    await stripShown();
    expect(strip()).toHaveAttribute("aria-busy", "false");
    vi.mocked(getTransactionTotals).mockReturnValueOnce(new Promise(() => {}));
    rerender({ kind: "income" });
    await waitFor(() => expect(strip()).toHaveAttribute("aria-busy", "true"));
    expect(
      within(strip() as HTMLElement).getByText("+$10.00"),
    ).toBeInTheDocument();
  });

  it("goes away when the filters are cleared, though its figures are still held", async () => {
    pages([entry({ payee: "Corner Cafe" })], [entry({ payee: "Corner Cafe" })]);
    vi.mocked(getTransactionTotals).mockResolvedValue([
      total("USD", 1000, -500),
    ] as never);
    const { rerender } = mount({ kind: "expense" });
    await stripShown();
    rerender({});
    await rowOf(/Corner Cafe/);
    expect(strip()).toBeNull();
  });

  it("loads shut, opens when pressed and tells the saved choice; a card left open loads open", async () => {
    pages([entry({ payee: "Corner Cafe" })]);
    vi.mocked(getTransactionTotals).mockResolvedValue([
      total("USD", 1000, -500),
    ] as never);
    const setOpen = vi.fn();
    mount({ kind: "expense" }, { card: { show: true, open: false, setOpen } });
    const label = await stripShown();
    const details = label.closest("details") as HTMLDetailsElement;
    expect(details.open).toBe(false);
    await userEvent.click(label);
    await waitFor(() => expect(setOpen).toHaveBeenLastCalledWith(true));
    cleanup();
    pages([entry({ payee: "Corner Cafe" })]);
    mount({ kind: "expense" }, { card: { show: true, open: true, setOpen } });
    const again = await stripShown();
    expect((again.closest("details") as HTMLDetailsElement).open).toBe(true);
  });

  it("is neither shown nor asked for when Settings turned it off", async () => {
    pages([entry({ payee: "Corner Cafe" })]);
    vi.mocked(getTransactionTotals).mockResolvedValue([
      total("USD", 1000, -500),
    ] as never);
    mount(
      { kind: "expense" },
      { card: { show: false, open: true, setOpen: () => {} } },
    );
    await rowOf(/Corner Cafe/);
    await waitFor(() => expect(getAllAccounts).toHaveBeenCalled());
    expect(getTransactionTotals).not.toHaveBeenCalled();
    expect(screen.queryByText("Total")).toBeNull();
  });

  it("leaves the list alone when the total cannot load", async () => {
    pages([entry({ payee: "Corner Cafe" })]);
    vi.mocked(getTransactionTotals).mockRejectedValue(new ApiError(500, "x"));
    mount({ kind: "expense" });
    await rowOf(/Corner Cafe/);
    expect(strip()).toBeNull();
  });

  it("hides every figure in privacy mode", async () => {
    pages([entry({ payee: "Corner Cafe" })]);
    vi.mocked(getTransactionTotals).mockResolvedValue([
      total("USD", 1000, -500),
    ] as never);
    mount({ kind: "expense" }, { privacy: true });
    await stripShown();
    const table = strip() as HTMLElement;
    expect(table.textContent).not.toMatch(/\d/);
    expect(within(table).getAllByText("Amount hidden")).toHaveLength(3);
  });
});

describe("the search box", () => {
  it("says what it searches", async () => {
    pages([entry()]);
    mount();
    const box = await screen.findByLabelText("Search payer, payee or note");
    expect(box).toHaveAttribute("placeholder", "Payee or note");
  });
});

describe("a new search or filter", () => {
  it("keeps the rows on screen while the next ones load, instead of a loading line", async () => {
    pages([entry({ payee: "Corner Cafe" })]);
    const { rerender } = mount();
    await rowOf(/Corner Cafe/);
    let finish: (page: unknown) => void = () => {};
    vi.mocked(getTransactions).mockReturnValueOnce(
      new Promise((resolve) => {
        finish = resolve;
      }) as never,
    );
    rerender({ text: "tea" });
    await waitFor(() => expect(getTransactions).toHaveBeenCalledTimes(2));
    expect(
      screen.getByRole("button", { name: /Corner Cafe/ }),
    ).toBeInTheDocument();
    expect(screen.queryByRole("status")).toBeNull();
    expect(document.querySelector(".tx-days")).toHaveAttribute(
      "aria-busy",
      "true",
    );
    finish({ items: [entry({ payee: "Green Tea Shop" })], nextCursor: null });
    await rowOf(/Green Tea Shop/);
    expect(screen.queryByRole("button", { name: /Corner Cafe/ })).toBeNull();
    expect(document.querySelector(".tx-days")).toHaveAttribute(
      "aria-busy",
      "false",
    );
  });

  it("still shows the loading line the very first time", async () => {
    pages([entry()]);
    mount();
    expect(screen.getByRole("status")).toHaveTextContent(
      "Loading transactions",
    );
    await screen.findByRole("button", { name: /Open transaction/ });
  });
});

describe("rows", () => {
  it("shows a title, one hint with the category and the account, and the amount", async () => {
    pages([entry({ payee: "Corner Cafe", amount: -765 })]);
    mount();
    const row = await rowOf("Open transaction: Corner Cafe");
    expect(row).toHaveAttribute("id", expect.stringMatching(/^transaction-/));
    expect(within(row).getByText("Corner Cafe")).toBeInTheDocument();
    expect(row).toHaveTextContent("Food");
    expect(row).toHaveTextContent("Checking");
    expect(within(row).getByText("-$7.65")).toBeInTheDocument();
  });

  it("does not repeat the category when it is already the title", async () => {
    pages([entry({ payee: null }), entry({ payee: "Corner Cafe" })]);
    mount();
    const bare = await rowOf("Open transaction: Food");
    expect(within(bare).getAllByText(/Food/)).toHaveLength(1);
    // The account still follows, without a stray separator.
    expect(bare.querySelector(".tx-inline-account")?.textContent).toBe(
      "Checking",
    );
    const named = await rowOf("Open transaction: Corner Cafe");
    expect(within(named).getByText(/Food/)).toBeInTheDocument();
    expect(named.querySelector(".tx-inline-account")?.textContent).toBe(
      " · Checking",
    );
  });

  it("names a split, an unavailable category and an archived account", async () => {
    pages([
      entry({ isSplit: true, splits: [{}, {}] as never, categoryId: null }),
      entry({ categoryId: "gone", accountId: "a3" }),
    ]);
    mount();
    expect(
      await rowOf("Open transaction: Split transaction"),
    ).toHaveTextContent("Split · 2 categories");
    const lost = await rowOf("Open transaction: Category unavailable");
    expect(lost).toHaveTextContent("Old account (archived)");
  });

  it("adds the time, a service payment, a fee and a tip to the hint", async () => {
    pages([
      entry({
        payee: "A",
        time: "09:05",
        receivablePaymentId: "r1",
        feeTransferId: "f1",
        tipPaymentId: "p1",
      }),
    ]);
    mount();
    const row = await rowOf(/Open transaction: A/);
    expect(row).toHaveTextContent("9:05 AM");
    expect(row).toHaveTextContent("Service payment");
    expect(row).toHaveTextContent("Transfer fee");
    expect(row).toHaveTextContent("Tip");
  });

  it("shows income with a plus sign, a pending transaction with a Pending marker, and a note and tags", async () => {
    pages([
      entry({ payee: "Acme", amount: 125000, kind: "income" }),
      entry({
        payee: "Waiting",
        status: "pending",
        note: "check it",
        tags: [tag("Holiday")],
      }),
    ]);
    mount();
    const income = await rowOf("Open transaction: Acme");
    expect(within(income).getByText("+$1,250.00")).toBeInTheDocument();
    expect(within(income).queryByText("Pending")).toBeNull();
    const pending = await rowOf("Open transaction: Waiting");
    expect(within(pending).getByText("Pending")).toBeInTheDocument();
    expect(within(pending).getByText("check it")).toBeInTheDocument();
    expect(within(pending).getByText("Holiday")).toHaveClass("tag-chip");
  });

  it("shows a foreign transaction in its own currency with the base value", async () => {
    pages([entry({ payee: "Paris", amount: -1250, currency: "EUR" })]);
    mount();
    const row = await rowOf("Open transaction: Paris");
    expect(within(row).getByText("-€12.50")).toBeInTheDocument();
    expect(row).toHaveTextContent("About -$12.50");
  });

  it("opens the transaction in place, and is off while the workspace is blocked or the accounts are still loading", async () => {
    const openTransaction = vi.fn();
    workspace.current = { blocked: false, openTransaction };
    const first = entry({ payee: "Corner Cafe" });
    pages([first]);
    mount();
    await userEvent.click(await rowOf(/Corner Cafe/));
    expect(openTransaction).toHaveBeenCalledWith(first);
    cleanup();
    workspace.current = { blocked: true, openTransaction };
    pages([entry({ payee: "Corner Cafe" })]);
    mount();
    expect(await rowOf(/Corner Cafe/)).toBeDisabled();
  });

  it("hides every amount in privacy mode", async () => {
    pages([entry({ payee: "Corner Cafe", amount: -765 })]);
    const { view } = mount({}, { privacy: true });
    await rowOf(/Corner Cafe/);
    expect(view.container.textContent).not.toMatch(/\$\s?\d/);
    expect(screen.getAllByText("Amount hidden").length).toBeGreaterThan(0);
    expect(view.container.textContent).not.toContain("+");
  });
});

describe("a transfer", () => {
  const out = () =>
    entry({
      kind: "transfer",
      transferId: "t-1",
      categoryId: null,
      amount: -5000,
      accountId: "a1",
    });
  const into = () =>
    entry({
      kind: "transfer",
      transferId: "t-1",
      categoryId: null,
      amount: 5000,
      accountId: "a2",
    });

  it("is one row from one account to the other, with no sign", async () => {
    pages([into(), out()]);
    mount();
    const row = await rowOf("Open transaction: Transfer from Checking to Cash");
    expect(within(row).getByText("Checking → Cash")).toBeInTheDocument();
    expect(within(row).getByText("$50.00")).toBeInTheDocument();
    expect(row).toHaveTextContent("Transfer");
    expect(
      screen.getAllByRole("button", { name: /^Open transaction/ }),
    ).toHaveLength(1);
  });

  it("opens from the leg that left", async () => {
    const openTransaction = vi.fn();
    workspace.current = { blocked: false, openTransaction };
    const leaving = out();
    pages([into(), leaving]);
    mount();
    await userEvent.click(await rowOf(/Transfer from Checking to Cash/));
    expect(openTransaction).toHaveBeenCalledWith(leaving);
  });

  it("stays a row of its own while the other leg is not loaded", async () => {
    pages([out()]);
    mount({ accountId: "a1" });
    expect(
      await rowOf("Open transaction: Transfer from Checking"),
    ).toHaveTextContent("Transfer");
  });

  it("shows a lone incoming leg with no plus sign or income colour", async () => {
    pages([into()]);
    mount({ accountId: "a2" });
    const row = await rowOf("Open transaction: Transfer to Cash");
    expect(within(row).getByText("$50.00")).toBeInTheDocument();
    expect(row).not.toHaveTextContent("+");
    expect(within(row).getByText("$50.00").parentElement).not.toHaveClass(
      "tx-pos",
    );
  });

  it("is two rows when the amounts differ", async () => {
    pages([
      entry({
        kind: "transfer",
        transferId: "t-2",
        categoryId: null,
        amount: -5000,
      }),
      entry({
        kind: "transfer",
        transferId: "t-2",
        categoryId: null,
        amount: 4600,
        accountId: "a2",
        currency: "EUR",
      }),
    ]);
    mount();
    await rowOf("Open transaction: Transfer from Checking");
    expect(
      screen.getAllByRole("button", { name: /^Open transaction/ }),
    ).toHaveLength(2);
  });
});

describe("days", () => {
  it("has a heading per day with the day's net, a plus sign when it came out ahead", async () => {
    pages([
      entry({
        date: "2026-10-06",
        payee: "Pay",
        amount: 10000,
        kind: "income",
      }),
      entry({ date: "2026-10-06", payee: "Lunch", amount: -2500 }),
      entry({ date: "2026-10-05", payee: "Dinner", amount: -4000 }),
    ]);
    mount();
    await rowOf(/Lunch/);
    const days = screen.getAllByRole("heading", { level: 2 });
    expect(days.map((d) => d.textContent)).toEqual([
      "Tue, Oct 6, 2026",
      "Mon, Oct 5, 2026",
    ]);
    const first = screen.getByRole("region", { name: "Tue, Oct 6, 2026" });
    expect(within(first).getByText("+$75.00")).toBeInTheDocument();
    const second = screen.getByRole("region", { name: "Mon, Oct 5, 2026" });
    // The day's net and the one row it adds up.
    expect(within(second).getAllByText("-$40.00")).toHaveLength(2);
  });

  it("waits to show the oldest day's net while more transactions may come", async () => {
    pages(
      [
        entry({ date: "2026-10-06", amount: -100 }),
        entry({ date: "2026-10-05", amount: -200, payee: "Old" }),
      ],
      [entry({ date: "2026-10-05", amount: -300 })],
    );
    const { view } = mount();
    await rowOf(/Old/);
    // Only the first day has a net: the oldest may still be partial.
    expect(view.container.querySelectorAll(".tx-net")).toHaveLength(1);
    await userEvent.click(screen.getByRole("button", { name: "Load more" }));
    await screen.findByText("-$3.00");
    expect(view.container.querySelectorAll(".tx-net")).toHaveLength(2);
    expect(
      within(
        screen.getByRole("region", { name: "Mon, Oct 5, 2026" }),
      ).getAllByText("-$5.00"),
    ).toHaveLength(1);
  });
});

describe("kind chips", () => {
  it("show which kind is applied, and All when none is", async () => {
    pages([entry()]);
    mount({ kind: "income" });
    await screen.findByRole("button", { name: /Open transaction/ });
    const group = screen.getByRole("group", { name: "Transaction type" });
    expect(
      within(group).getByRole("button", { name: "Income" }),
    ).toHaveAttribute("aria-pressed", "true");
    expect(within(group).getByRole("button", { name: "All" })).toHaveAttribute(
      "aria-pressed",
      "false",
    );
  });

  it("apply at once and keep the other filters", async () => {
    pages([entry()]);
    mount({ text: "x", accountId: "a1" });
    await userEvent.click(
      await screen.findByRole("button", { name: "Expenses" }),
    );
    expect(router.navigate).toHaveBeenCalledWith({
      to: "/transactions",
      search: { text: "x", accountId: "a1", kind: "expense" },
    });
  });

  it("All removes the kind and keeps the rest", async () => {
    pages([entry()]);
    mount({ kind: "transfer", tagId: "g1" });
    await userEvent.click(await screen.findByRole("button", { name: "All" }));
    expect(router.navigate).toHaveBeenCalledWith({
      to: "/transactions",
      search: { tagId: "g1" },
    });
  });
});

describe("search", () => {
  it("applies after a pause and keeps the other filters", async () => {
    pages([entry()]);
    mount({ kind: "expense" });
    const box = await screen.findByLabelText("Search payer, payee or note");
    fireEvent.change(box, { target: { value: "coffee" } });
    expect(router.navigate).not.toHaveBeenCalled();
    await waitFor(() => expect(router.navigate).toHaveBeenCalledTimes(1), {
      timeout: 2000,
    });
    expect(router.navigate).toHaveBeenCalledWith(
      expect.objectContaining({
        search: { kind: "expense", text: "coffee" },
        replace: true,
      }),
    );
  });

  it("applies at once on Enter", async () => {
    pages([entry()]);
    mount();
    const box = await screen.findByLabelText("Search payer, payee or note");
    fireEvent.change(box, { target: { value: "tea" } });
    fireEvent.submit(box.closest("form") as HTMLFormElement);
    expect(router.navigate).toHaveBeenCalledWith(
      expect.objectContaining({ search: { text: "tea" } }),
    );
  });

  it("does not navigate for a search that is already applied", async () => {
    pages([entry()]);
    mount({ text: "tea" });
    const box = await screen.findByLabelText("Search payer, payee or note");
    expect(box).toHaveValue("tea");
    fireEvent.submit(box.closest("form") as HTMLFormElement);
    await new Promise((resolve) => setTimeout(resolve, 600));
    expect(router.navigate).not.toHaveBeenCalled();
  });

  it("keeps what is typed when its own earlier change comes back in the address", async () => {
    pages([entry()], [entry()]);
    const { rerender } = mount();
    const box = await screen.findByLabelText("Search payer, payee or note");
    fireEvent.change(box, { target: { value: "a" } });
    await waitFor(() => expect(router.navigate).toHaveBeenCalledTimes(1), {
      timeout: 2000,
    });
    fireEvent.change(box, { target: { value: "ab" } });
    rerender({ text: "a" });
    expect(box).toHaveValue("ab");
  });

  it("follows the address when the filters are cleared elsewhere", async () => {
    pages([entry()], [entry()]);
    const { rerender } = mount({ text: "tea" });
    const box = await screen.findByLabelText("Search payer, payee or note");
    expect(box).toHaveValue("tea");
    rerender({});
    await waitFor(() => expect(box).toHaveValue(""));
  });
});

describe("Clear filters", () => {
  it("is there only when something is applied, and clears everything", async () => {
    pages([entry()]);
    mount();
    await screen.findByRole("button", { name: /Open transaction/ });
    expect(screen.queryByRole("button", { name: "Clear filters" })).toBeNull();
    cleanup();
    pages([entry()]);
    mount({ text: "x", kind: "income", status: "pending" });
    await userEvent.click(
      await screen.findByRole("button", { name: "Clear filters" }),
    );
    expect(router.navigate).toHaveBeenCalledWith({
      to: "/transactions",
      search: {},
    });
  });
});

describe("the Filters sheet", () => {
  // Today is 2026-11-14 for every test here, so the date range choices (and the one a range in the address is) are the same each day.
  beforeEach(() => {
    vi.useFakeTimers({ toFake: ["Date"] });
    vi.setSystemTime(new Date("2026-11-14T12:00:00"));
  });
  afterEach(() => vi.useRealTimers());
  async function open(
    search: Record<string, unknown> = {},
    options: { rolling?: boolean } = {},
  ) {
    pages([entry()]);
    mount(search, options);
    await screen.findByRole("button", { name: /Open transaction/ });
    await userEvent.click(screen.getByRole("button", { name: /^Filters/ }));
    return screen.findByRole("dialog", { name: "Filters" });
  }
  const field = (dialog: HTMLElement, name: string) =>
    within(dialog).getByRole("combobox", { name });
  const rangeSelect = (dialog: HTMLElement) =>
    within(dialog).getByRole("combobox", { name: "Date range" });
  const sent = (search: Record<string, unknown>) => ({
    to: "/transactions",
    search,
    replace: true,
  });

  it("shows how many of its filters are set on the button", async () => {
    pages([entry()]);
    mount({ accountId: "a1", status: "pending", text: "x", kind: "income" });
    expect(
      await screen.findByRole("button", { name: /^Filters.*2/ }),
    ).toBeInTheDocument();
    cleanup();
    pages([entry()]);
    mount({});
    expect(
      await screen.findByRole("button", { name: "Filters" }),
    ).toBeInTheDocument();
  });

  it("has no Apply button: it closes with Done", async () => {
    const dialog = await open();
    expect(within(dialog).queryByRole("button", { name: "Apply" })).toBeNull();
    expect(within(dialog).queryByRole("button", { name: "Cancel" })).toBeNull();
    await userEvent.click(
      within(dialog).getByRole("button", { name: "Close" }),
    );
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
    expect(router.navigate).not.toHaveBeenCalled();
  });

  it("starts from the applied filters", async () => {
    const dialog = await open({
      accountId: "a2",
      categoryId: "c3",
      tagId: "g1",
      from: "2026-09-10",
      to: "2026-10-20",
      status: "cleared",
    });
    expect(field(dialog, "Account")).toHaveValue("Cash");
    expect(field(dialog, "Category")).toHaveValue("Pay");
    expect(field(dialog, "Tag")).toHaveValue("Holiday");
    expect(rangeSelect(dialog)).toHaveValue("custom");
    expect(
      within(dialog).getByLabelText("From date", { exact: true }),
    ).toHaveValue("2026-09-10");
    expect(
      within(dialog).getByLabelText("To date", { exact: true }),
    ).toHaveValue("2026-10-20");
    expect(
      within(dialog).getByRole("radio", { name: "Cleared" }),
    ).toBeChecked();
  });

  it("lists every account, category and tag, with archived ones marked", async () => {
    const dialog = await open();
    await userEvent.click(field(dialog, "Account"));
    expect(
      within(screen.getByRole("listbox"))
        .getAllByRole("option")
        .map((o) => o.textContent),
    ).toEqual(["All accounts", "Checking", "Cash", "Old account (archived)"]);
    await userEvent.keyboard("{Escape}");
    await userEvent.click(field(dialog, "Category"));
    expect(
      screen.getByRole("option", { name: "Food / Groceries" }),
    ).toBeInTheDocument();
    await userEvent.keyboard("{Escape}");
    await userEvent.click(field(dialog, "Tag"));
    expect(
      screen.getByRole("option", { name: "Old trip (archived)" }),
    ).toBeInTheDocument();
  });

  it("applies a choice at once and keeps the search and the kind", async () => {
    const dialog = await open({ text: "x", kind: "income" });
    await userEvent.click(field(dialog, "Account"));
    await userEvent.click(screen.getByRole("option", { name: "Cash" }));
    expect(router.navigate).toHaveBeenCalledTimes(1);
    expect(router.navigate).toHaveBeenCalledWith(
      sent({ text: "x", kind: "income", accountId: "a2" }),
    );
  });

  it("finds an account by typing its name", async () => {
    const dialog = await open();
    await userEvent.type(field(dialog, "Account"), "cas");
    await userEvent.click(screen.getByRole("option", { name: "Cash" }));
    expect(router.navigate).toHaveBeenCalledWith(sent({ accountId: "a2" }));
  });

  it("clears a filter with the All choice", async () => {
    const dialog = await open({ accountId: "a2", tagId: "g1" });
    await userEvent.click(field(dialog, "Account"));
    await userEvent.click(screen.getByRole("option", { name: "All accounts" }));
    expect(router.navigate).toHaveBeenCalledWith(sent({ tagId: "g1" }));
  });

  it("applies a category with its subcategories, and says so only for one that has them", async () => {
    const dialog = await open();
    await userEvent.click(field(dialog, "Category"));
    await userEvent.click(screen.getByRole("option", { name: "Food" }));
    expect(router.navigate).toHaveBeenLastCalledWith(
      sent({ categoryId: "c1", includeSubcategories: true }),
    );
  });

  it("says a chosen category includes its subcategories, only for one that has them", async () => {
    const dialog = await open({ categoryId: "c1", includeSubcategories: true });
    expect(
      within(dialog).getByText("Includes its subcategories."),
    ).toBeInTheDocument();
    cleanup();
    const other = await open({ categoryId: "c3", includeSubcategories: true });
    expect(within(other).queryByText("Includes its subcategories.")).toBeNull();
  });

  it("applies a status at once", async () => {
    const dialog = await open({ text: "x" });
    await userEvent.click(
      within(dialog).getByRole("radio", { name: "Pending" }),
    );
    expect(router.navigate).toHaveBeenCalledWith(
      sent({ text: "x", status: "pending" }),
    );
    router.navigate.mockClear();
    await userEvent.click(within(dialog).getByRole("radio", { name: "All" }));
    expect(router.navigate).toHaveBeenCalledWith(sent({ text: "x" }));
  });

  it("applies a date once it is a whole date, and accepts the same day for both ends", async () => {
    const dialog = await open();
    await userEvent.selectOptions(rangeSelect(dialog), "Custom");
    fireEvent.change(
      within(dialog).getByLabelText("From date", { exact: true }),
      { target: { value: "2026-10-10" } },
    );
    expect(router.navigate).toHaveBeenLastCalledWith(
      sent({ from: "2026-10-10" }),
    );
    router.search = { from: "2026-10-10" };
    fireEvent.change(
      within(dialog).getByLabelText("To date", { exact: true }),
      { target: { value: "2026-10-10" } },
    );
    expect(router.navigate).toHaveBeenLastCalledWith(
      sent({ from: "2026-10-10", to: "2026-10-10" }),
    );
    expect(within(dialog).queryByRole("alert")).toBeNull();
  });

  it("refuses an end date before the start: it says so and applies nothing", async () => {
    const dialog = await open({ from: "2026-10-10" });
    fireEvent.change(
      within(dialog).getByLabelText("To date", { exact: true }),
      { target: { value: "2026-10-01" } },
    );
    expect(within(dialog).getByRole("alert")).toHaveTextContent(
      "Choose an end date on or after the start date.",
    );
    expect(router.navigate).not.toHaveBeenCalled();
  });

  it("follows the address when the filters change behind it", async () => {
    pages([entry()]);
    const { rerender } = mount({ from: "2026-10-01", accountId: "a2" });
    await screen.findByRole("button", { name: /Open transaction/ });
    await userEvent.click(screen.getByRole("button", { name: /^Filters/ }));
    const dialog = await screen.findByRole("dialog", { name: "Filters" });
    expect(
      within(dialog).getByLabelText("From date", { exact: true }),
    ).toHaveValue("2026-10-01");
    rerender({});
    await waitFor(() => expect(rangeSelect(dialog)).toHaveValue("any"));
    expect(
      within(dialog).queryByLabelText("From date", { exact: true }),
    ).toBeNull();
    expect(field(dialog, "Account")).toHaveValue("");
  });

  it("Reset all clears the sheet's filters, keeps the search and the kind, and empties the dates", async () => {
    pages([entry()]);
    const { rerender } = mount({
      text: "x",
      kind: "income",
      accountId: "a2",
      from: "2026-10-01",
      status: "pending",
    });
    await screen.findByRole("button", { name: /Open transaction/ });
    await userEvent.click(screen.getByRole("button", { name: /^Filters/ }));
    const dialog = await screen.findByRole("dialog", { name: "Filters" });
    await userEvent.click(
      within(dialog).getByRole("button", { name: "Reset all" }),
    );
    expect(router.navigate).toHaveBeenCalledWith(
      sent({ text: "x", kind: "income" }),
    );
    // The address follows what was sent.
    rerender({ text: "x", kind: "income" });
    await waitFor(() => expect(rangeSelect(dialog)).toHaveValue("any"));
    expect(
      within(dialog).queryByLabelText("From date", { exact: true }),
    ).toBeNull();
  });

  it("closes the open list on Escape first, then the sheet", async () => {
    const dialog = await open();
    await userEvent.click(field(dialog, "Account"));
    await userEvent.keyboard("{Escape}");
    expect(screen.queryByRole("listbox")).toBeNull();
    expect(screen.getByRole("dialog", { name: "Filters" })).toBeInTheDocument();
    await userEvent.keyboard("{Escape}");
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
  });

  it("gives focus back to the Filters button", async () => {
    await open();
    await userEvent.keyboard("{Escape}");
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
    await waitFor(() =>
      expect(screen.getByRole("button", { name: /^Filters/ })).toHaveFocus(),
    );
  });

  describe("creating a category or a tag that does not exist", () => {
    const saved = (id: string) => async () => ({ id }) as never;

    it("offers to create an expense or an income category, then applies the new one", async () => {
      vi.mocked(prepareCategorySave).mockReturnValue(saved("new-cat"));
      const dialog = await open({ text: "x" });
      await userEvent.type(field(dialog, "Category"), "Pets");
      expect(
        within(screen.getByRole("listbox"))
          .getAllByRole("option")
          .map((o) => o.textContent),
      ).toEqual([
        "Create expense category “Pets”",
        "Create income category “Pets”",
      ]);
      await userEvent.click(
        screen.getByRole("option", { name: "Create income category “Pets”" }),
      );
      expect(prepareCategorySave).toHaveBeenCalledWith("l1", undefined, {
        name: "Pets",
        kind: "income",
        parentId: null,
        icon: null,
        color: null,
      });
      await waitFor(() =>
        expect(router.navigate).toHaveBeenCalledWith(
          sent({
            text: "x",
            categoryId: "new-cat",
            includeSubcategories: true,
          }),
        ),
      );
    });

    it("offers to create a tag, then applies it", async () => {
      vi.mocked(prepareTagCreate).mockReturnValue(saved("new-tag"));
      const dialog = await open();
      await userEvent.type(field(dialog, "Tag"), "Trip");
      await userEvent.click(
        screen.getByRole("option", { name: "Create tag “Trip”" }),
      );
      expect(prepareTagCreate).toHaveBeenCalledWith("l1", "Trip");
      await waitFor(() =>
        expect(router.navigate).toHaveBeenCalledWith(
          sent({ tagId: "new-tag" }),
        ),
      );
    });

    it("refreshes the lists after it creates, so the new name is there", async () => {
      vi.mocked(prepareTagCreate).mockReturnValue(saved("new-tag"));
      const dialog = await open();
      const invalidate = vi.spyOn(client, "invalidateQueries");
      await userEvent.type(field(dialog, "Tag"), "Trip");
      await userEvent.click(
        screen.getByRole("option", { name: "Create tag “Trip”" }),
      );
      await waitFor(() =>
        expect(invalidate).toHaveBeenCalledWith({
          queryKey: queryKeys.ledger("l1"),
        }),
      );
    });

    it("refreshes the category list after it creates one", async () => {
      vi.mocked(prepareCategorySave).mockReturnValue(saved("new-cat"));
      const dialog = await open();
      const invalidate = vi.spyOn(client, "invalidateQueries");
      await userEvent.type(field(dialog, "Category"), "Pets");
      await userEvent.click(
        screen.getByRole("option", { name: "Create expense category “Pets”" }),
      );
      await waitFor(() =>
        expect(invalidate).toHaveBeenCalledWith({
          queryKey: queryKeys.ledger("l1"),
        }),
      );
    });

    it("says a tag with that name already exists when the server says so", async () => {
      vi.mocked(prepareTagCreate).mockReturnValue(async () => {
        throw new ApiError(409, "conflict");
      });
      const dialog = await open();
      await userEvent.type(field(dialog, "Tag"), "Trip");
      await userEvent.click(
        screen.getByRole("option", { name: "Create tag “Trip”" }),
      );
      expect(await within(dialog).findByRole("alert")).toHaveTextContent(
        "A tag with this name already exists. Pick it from the list.",
      );
    });

    it("offers nothing to create for a name that exists, and never for an account", async () => {
      const dialog = await open();
      await userEvent.type(field(dialog, "Tag"), "holiday");
      expect(screen.queryByRole("option", { name: /Create/ })).toBeNull();
      await userEvent.keyboard("{Escape}");
      await userEvent.type(field(dialog, "Account"), "Brand new");
      expect(screen.queryByRole("option", { name: /Create/ })).toBeNull();
      expect(screen.getByText("No matching accounts.")).toBeInTheDocument();
    });

    it("offers nothing to create to a viewer", async () => {
      vi.mocked(getLedgers).mockResolvedValue(ledgerList("viewer") as never);
      const dialog = await open();
      await userEvent.type(field(dialog, "Category"), "Pets");
      expect(screen.queryByRole("option", { name: /Create/ })).toBeNull();
    });

    it("says why a create failed and applies nothing", async () => {
      vi.mocked(prepareTagCreate).mockReturnValue(async () => {
        throw new Error("Boom");
      });
      const dialog = await open();
      await userEvent.type(field(dialog, "Tag"), "Trip");
      await userEvent.click(
        screen.getByRole("option", { name: "Create tag “Trip”" }),
      );
      expect(await within(dialog).findByRole("alert")).toHaveTextContent(
        /Couldn't add the tag|Boom/,
      );
      expect(router.navigate).not.toHaveBeenCalled();
    });

    it("refuses a tag name that is too long without asking the server", async () => {
      const dialog = await open();
      await userEvent.type(field(dialog, "Tag"), "x".repeat(41));
      await userEvent.click(
        screen.getByRole("option", { name: /^Create tag/ }),
      );
      expect(await within(dialog).findByRole("alert")).toBeInTheDocument();
      expect(prepareTagCreate).not.toHaveBeenCalled();
    });
  });
});

describe("the amount boxes in the Filters sheet", () => {
  const sent = (search: Record<string, unknown>) => ({
    to: "/transactions",
    search,
    replace: true,
  });
  async function open(search: Record<string, unknown> = {}) {
    pages([entry()]);
    const view = mount(search);
    await screen.findByRole("button", { name: /Open transaction/ });
    await userEvent.click(screen.getByRole("button", { name: /^Filters/ }));
    const dialog = await screen.findByRole("dialog", { name: "Filters" });
    const box = (name: "Min amount" | "Max amount") =>
      within(dialog).getByRole("textbox", { name });
    return { ...view, dialog, box };
  }
  const pause = () => new Promise((done) => setTimeout(done, 600));
  const backwards = "Max amount can't be less than min amount.";

  it("shows the amounts the address holds", async () => {
    const { box } = await open({ minAmount: "25", maxAmount: "90.5" });
    expect(box("Min amount")).toHaveValue("25");
    expect(box("Max amount")).toHaveValue("90.5");
  });

  it("applies a typed amount after a pause, not at each key", async () => {
    const { box } = await open();
    await userEvent.type(box("Min amount"), "250");
    expect(router.navigate).not.toHaveBeenCalled();
    await waitFor(() =>
      expect(router.navigate).toHaveBeenCalledWith(sent({ minAmount: "250" })),
    );
    expect(router.navigate).toHaveBeenCalledTimes(1);
  });

  it.each([
    [".8", "0.8"],
    ["8.", "8"],
    ["1,000", "1000"],
  ])("reads %s as %s", async (typed, read) => {
    const { box, rerender } = await open();
    await userEvent.type(box("Max amount"), typed);
    await waitFor(() =>
      expect(router.navigate).toHaveBeenLastCalledWith(
        sent({ maxAmount: read }),
      ),
    );
    // The address following does not rewrite what is in the box.
    const shown = (box("Max amount") as HTMLInputElement).value;
    rerender({ maxAmount: read });
    expect(box("Max amount")).toHaveValue(shown);
  });

  it("sends nothing for what is not an amount", async () => {
    const { box } = await open();
    await userEvent.type(box("Min amount"), ".");
    await pause();
    expect(router.navigate).not.toHaveBeenCalled();
  });

  it("keeps the other filters and drops a bound that is emptied", async () => {
    const { box } = await open({ minAmount: "25", status: "pending" });
    await userEvent.clear(box("Min amount"));
    await waitFor(() =>
      expect(router.navigate).toHaveBeenCalledWith(sent({ status: "pending" })),
    );
  });

  it("says so and sends nothing when the largest is below the smallest", async () => {
    const { box, dialog } = await open({ minAmount: "20" });
    await userEvent.type(box("Max amount"), "5");
    expect(within(dialog).getByRole("alert")).toHaveTextContent(backwards);
    await pause();
    expect(router.navigate).not.toHaveBeenCalled();
    await userEvent.type(box("Max amount"), "0");
    expect(within(dialog).queryByRole("alert")).toBeNull();
    await waitFor(() =>
      expect(router.navigate).toHaveBeenCalledWith(
        sent({ minAmount: "20", maxAmount: "50" }),
      ),
    );
  });

  it("still applies what was typed when the sheet is closed at once", async () => {
    const { box } = await open();
    await userEvent.type(box("Min amount"), "7");
    await userEvent.keyboard("{Escape}");
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
    await waitFor(() =>
      expect(router.navigate).toHaveBeenCalledWith(sent({ minAmount: "7" })),
    );
  });

  it("is emptied by Reset all", async () => {
    const { box, dialog, rerender } = await open({ minAmount: "20" });
    await userEvent.type(box("Max amount"), "1");
    await userEvent.click(
      within(dialog).getByRole("button", { name: "Reset all" }),
    );
    rerender({});
    expect(box("Min amount")).toHaveValue("");
    expect(box("Max amount")).toHaveValue("");
    await pause();
    expect(router.navigate).toHaveBeenLastCalledWith(sent({}));
  });

  it("is emptied by Reset all before the pause is over, so the amount does not come back", async () => {
    const { box, dialog } = await open();
    await userEvent.type(box("Min amount"), "5");
    await userEvent.click(
      within(dialog).getByRole("button", { name: "Reset all" }),
    );
    expect(box("Min amount")).toHaveValue("");
    await pause();
    expect(router.navigate).toHaveBeenLastCalledWith(sent({}));
    expect(router.navigate).toHaveBeenCalledTimes(1);
  });

  it("follows the address when something else changes it", async () => {
    const { box, rerender } = await open({ minAmount: "20" });
    rerender({});
    await waitFor(() => expect(box("Min amount")).toHaveValue(""));
    await pause();
    expect(router.navigate).not.toHaveBeenCalled();
  });

  it("counts the two amounts as one filter", async () => {
    pages([entry()]);
    mount({ minAmount: "1", maxAmount: "2", accountId: "a1" });
    expect(
      await screen.findByRole("button", { name: /^Filters.*2/ }),
    ).toBeInTheDocument();
  });

  it("shows the message and reads nothing for an address whose amounts are backwards", async () => {
    pages([entry()]);
    mount({ minAmount: "9", maxAmount: "8" });
    expect(await screen.findByRole("alert")).toHaveTextContent(backwards);
    expect(getTransactions).not.toHaveBeenCalled();
    expect(screen.getByRole("button", { name: "Export CSV" })).toBeDisabled();
  });
});

describe("the Date range choice in the Filters sheet", () => {
  // Today is 2026-11-14. Counting back from today: the last 3 months are 2026-08-15 to 2026-11-14; as whole calendar months, 2026-08-01 to 2026-10-31.
  beforeEach(() => {
    vi.useFakeTimers({ toFake: ["Date"] });
    vi.setSystemTime(new Date("2026-11-14T12:00:00"));
  });
  afterEach(() => vi.useRealTimers());
  async function open(
    search: Record<string, unknown> = {},
    options: { rolling?: boolean } = {},
  ) {
    pages([entry()]);
    mount(search, options);
    await screen.findByRole("button", { name: /Open transaction/ });
    await userEvent.click(screen.getByRole("button", { name: /^Filters/ }));
    return screen.findByRole("dialog", { name: "Filters" });
  }
  const select = (dialog: HTMLElement) =>
    within(dialog).getByRole("combobox", { name: "Date range" });
  const sent = (search: Record<string, unknown>) => ({
    to: "/transactions",
    search,
    replace: true,
  });
  const dateBox = (dialog: HTMLElement, name: "From date" | "To date") =>
    within(dialog).queryByLabelText(name, { exact: true });

  it("offers Any date, the five ranges and Custom, in that order", async () => {
    const dialog = await open();
    expect(
      within(select(dialog))
        .getAllByRole("option")
        .map((option) => option.textContent),
    ).toEqual([
      "Any date",
      "This month",
      "Previous month",
      "Last 3 months",
      "Last 6 months",
      "Last year",
      "Custom",
    ]);
  });

  it("starts on Any date with no date boxes", async () => {
    const dialog = await open();
    expect(select(dialog)).toHaveValue("any");
    expect(dateBox(dialog, "From date")).toBeNull();
    expect(dateBox(dialog, "To date")).toBeNull();
  });

  it("applies both dates of a range at once and keeps the search, the kind and the other filters", async () => {
    const dialog = await open({ text: "x", kind: "income", accountId: "a2" });
    await userEvent.selectOptions(select(dialog), "This month");
    expect(router.navigate).toHaveBeenLastCalledWith(
      sent({
        text: "x",
        kind: "income",
        accountId: "a2",
        from: "2026-11-01",
        to: "2026-11-30",
      }),
    );
  });

  it.each([
    ["Previous month", "2026-10-01", "2026-10-31"],
    ["Last 3 months", "2026-08-15", "2026-11-14"],
    ["Last 6 months", "2026-05-15", "2026-11-14"],
    ["Last year", "2025-11-15", "2026-11-14"],
  ])(
    "%s counts back from today by default: %s to %s",
    async (label, from, to) => {
      const dialog = await open();
      await userEvent.selectOptions(select(dialog), label);
      expect(router.navigate).toHaveBeenLastCalledWith(sent({ from, to }));
    },
  );

  it.each([
    ["This month", "2026-11-01", "2026-11-30"],
    ["Previous month", "2026-10-01", "2026-10-31"],
    ["Last 3 months", "2026-08-01", "2026-10-31"],
    ["Last 6 months", "2026-05-01", "2026-10-31"],
    ["Last year", "2025-01-01", "2025-12-31"],
  ])(
    "%s is whole calendar months when the setting is off: %s to %s",
    async (label, from, to) => {
      const dialog = await open({}, { rolling: false });
      await userEvent.selectOptions(select(dialog), label);
      expect(router.navigate).toHaveBeenLastCalledWith(sent({ from, to }));
    },
  );

  it("shows the range a date range in the address is, and no date boxes", async () => {
    const dialog = await open({ from: "2026-11-01", to: "2026-11-30" });
    expect(select(dialog)).toHaveValue("thisMonth");
    expect(dateBox(dialog, "From date")).toBeNull();
    cleanup();
    const other = await open({ from: "2026-08-15", to: "2026-11-14" });
    expect(select(other)).toHaveValue("last3Months");
  });

  it("knows the range of the setting that is on, and Custom for the other one", async () => {
    const calendar = { from: "2026-08-01", to: "2026-10-31" };
    const dialog = await open(calendar, { rolling: false });
    expect(select(dialog)).toHaveValue("last3Months");
    cleanup();
    const counting = await open(calendar);
    expect(select(counting)).toHaveValue("custom");
    expect(dateBox(counting, "From date")).toHaveValue("2026-08-01");
  });

  it("shows Custom, with the dates in their boxes, for a range that is not one of them or has only one end", async () => {
    const dialog = await open({ from: "2026-11-01", to: "2026-11-13" });
    expect(select(dialog)).toHaveValue("custom");
    expect(dateBox(dialog, "From date")).toHaveValue("2026-11-01");
    expect(dateBox(dialog, "To date")).toHaveValue("2026-11-13");
    cleanup();
    const one = await open({ to: "2026-11-30" });
    expect(select(one)).toHaveValue("custom");
    expect(dateBox(one, "To date")).toHaveValue("2026-11-30");
  });

  it("clears both dates with Any date", async () => {
    const dialog = await open({
      text: "x",
      from: "2026-11-01",
      to: "2026-11-30",
    });
    await userEvent.selectOptions(select(dialog), "Any date");
    expect(router.navigate).toHaveBeenLastCalledWith(sent({ text: "x" }));
  });

  it("opens the date boxes with Custom, keeping the dates the range had, and applies nothing by itself", async () => {
    const dialog = await open({ from: "2026-11-01", to: "2026-11-30" });
    await userEvent.selectOptions(select(dialog), "Custom");
    expect(router.navigate).not.toHaveBeenCalled();
    expect(select(dialog)).toHaveValue("custom");
    expect(dateBox(dialog, "From date")).toHaveValue("2026-11-01");
    expect(dateBox(dialog, "To date")).toHaveValue("2026-11-30");
  });

  it("stays on Custom while a date is typed, even when it makes a range that has a name", async () => {
    const dialog = await open();
    await userEvent.selectOptions(select(dialog), "Custom");
    fireEvent.change(dateBox(dialog, "From date") as HTMLElement, {
      target: { value: "2026-11-01" },
    });
    router.search = { from: "2026-11-01" };
    fireEvent.change(dateBox(dialog, "To date") as HTMLElement, {
      target: { value: "2026-11-30" },
    });
    expect(router.navigate).toHaveBeenLastCalledWith(
      sent({ from: "2026-11-01", to: "2026-11-30" }),
    );
    expect(select(dialog)).toHaveValue("custom");
  });

  it("closes the date boxes again when another choice is made", async () => {
    const dialog = await open();
    await userEvent.selectOptions(select(dialog), "Custom");
    expect(dateBox(dialog, "From date")).not.toBeNull();
    await userEvent.selectOptions(select(dialog), "Any date");
    expect(dateBox(dialog, "From date")).toBeNull();
  });

  it("says a backwards range is wrong only while Custom shows", async () => {
    pages([entry()]);
    const { rerender } = mount({ from: "2026-11-10" });
    await screen.findByRole("button", { name: /Open transaction/ });
    await userEvent.click(screen.getByRole("button", { name: /^Filters/ }));
    const dialog = await screen.findByRole("dialog", { name: "Filters" });
    fireEvent.change(dateBox(dialog, "To date") as HTMLElement, {
      target: { value: "2026-11-02" },
    });
    expect(within(dialog).getByRole("alert")).toHaveTextContent(
      "Choose an end date on or after the start date.",
    );
    await userEvent.selectOptions(select(dialog), "Last year");
    rerender({ from: "2025-11-15", to: "2026-11-14" });
    await waitFor(() => expect(select(dialog)).toHaveValue("lastYear"));
    expect(within(dialog).queryByRole("alert")).toBeNull();
  });

  it("Reset all closes Custom and shows Any date", async () => {
    const dialog = await open();
    await userEvent.selectOptions(select(dialog), "Custom");
    expect(dateBox(dialog, "From date")).not.toBeNull();
    await userEvent.click(
      within(dialog).getByRole("button", { name: "Reset all" }),
    );
    expect(select(dialog)).toHaveValue("any");
    expect(dateBox(dialog, "From date")).toBeNull();
  });

  it("counts the date range once on the Filters button", async () => {
    pages([entry()]);
    mount({ from: "2026-11-01", to: "2026-11-30" });
    expect(
      await screen.findByRole("button", { name: /^Filters.*1/ }),
    ).toBeInTheDocument();
    cleanup();
    pages([entry()]);
    mount({ from: "2026-11-01", to: "2026-11-30", accountId: "a1" });
    expect(
      await screen.findByRole("button", { name: /^Filters.*2/ }),
    ).toBeInTheDocument();
  });
});
