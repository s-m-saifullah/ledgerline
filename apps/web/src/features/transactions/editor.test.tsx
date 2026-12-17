import { type Account, newId, type Transaction } from "@ledgerline/shared";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { cleanup, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, expect, it, vi } from "vitest";
import { PrivacyContext } from "../../lib/preferences";
import { category, json, ledgerId } from "../../test-support/category-fixtures";
import { TransactionEditor } from "./editor";

const food = category("Food");
const bank = {
  id: newId(),
  ledgerId,
  name: "Bank",
  archivedAt: null,
} as Account;
const row: Transaction = {
  id: newId(),
  ledgerId,
  accountId: bank.id,
  categoryId: food.id,
  kind: "expense",
  date: "2026-10-07",
  time: "14:30",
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
};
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
const client = () =>
  new QueryClient({ defaultOptions: { queries: { retry: false } } });
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  vi.clearAllMocks();
});
it("preserves an uncertain edit across close/resume and freezes the original key, body and version", async () => {
  const fetchMock = vi
    .fn<typeof fetch>()
    .mockRejectedValueOnce(new TypeError("Disconnected"))
    .mockResolvedValueOnce(json({ ...row, version: 2, payee: "Correction" }));
  vi.stubGlobal("fetch", fetchMock);
  const queryClient = client();
  const wrapper = ({ open }: { open: boolean }) => (
    <QueryClientProvider client={queryClient}>
      <TransactionEditor {...props} open={open} />
    </QueryClientProvider>
  );
  const view = render(wrapper({ open: true }));
  await userEvent.clear(screen.getByLabelText("Payee"));
  await userEvent.type(screen.getByLabelText("Payee"), "Correction");
  await userEvent.click(screen.getByRole("button", { name: "Save changes" }));
  expect(
    await screen.findByText(/couldn't confirm this action/),
  ).toBeInTheDocument();
  expect(screen.getByLabelText("Payee")).toBeDisabled();
  view.rerender(wrapper({ open: false }));
  view.rerender(wrapper({ open: true }));
  await userEvent.click(screen.getByRole("button", { name: "Retry save" }));
  await waitFor(() => expect(props.onSaved).toHaveBeenCalled());
  expect(fetchMock.mock.calls[1]?.[1]?.body).toBe(
    fetchMock.mock.calls[0]?.[1]?.body,
  );
  expect(fetchMock.mock.calls[1]?.[1]?.headers).toEqual(
    fetchMock.mock.calls[0]?.[1]?.headers,
  );
  expect(JSON.parse(String(fetchMock.mock.calls[0]?.[1]?.body))).toMatchObject({
    expectedVersion: 1,
    payee: "Correction",
    amount: { amount: -123, currency: "USD" },
    time: "14:30",
  });
});
it("requires latest details after a stale conflict and saves with the new version", async () => {
  const fetchMock = vi
    .fn<typeof fetch>()
    .mockResolvedValueOnce(
      json({ title: "Conflict", detail: "Changed", errors: [] }, 409),
    )
    .mockResolvedValueOnce(json({ ...row, version: 3, time: null }))
    // The reload reads the ledger's change marker (the next request), then the save is the one after it.
    .mockResolvedValueOnce(json({ marker: "m" }))
    .mockResolvedValueOnce(json({ ...row, version: 4, time: null }));
  vi.stubGlobal("fetch", fetchMock);
  render(
    <QueryClientProvider client={client()}>
      <TransactionEditor {...props} />
    </QueryClientProvider>,
  );
  await userEvent.click(screen.getByRole("button", { name: "Save changes" }));
  await userEvent.click(
    await screen.findByRole("button", { name: "Reload latest details" }),
  );
  await waitFor(() =>
    expect(screen.getByLabelText("Time (optional)")).toHaveValue(""),
  );
  await userEvent.click(screen.getByRole("button", { name: "Save changes" }));
  await waitFor(() => expect(props.onSaved).toHaveBeenCalled());
  expect(JSON.parse(String(fetchMock.mock.calls[3]?.[1]?.body))).toMatchObject({
    expectedVersion: 3,
    time: null,
  });
});
it("confirms deletion and retries its original expected version and key", async () => {
  const fetchMock = vi
    .fn<typeof fetch>()
    .mockRejectedValueOnce(new TypeError("Disconnected"))
    .mockResolvedValueOnce(new Response(null, { status: 204 }));
  vi.stubGlobal("fetch", fetchMock);
  render(
    <QueryClientProvider client={client()}>
      <TransactionEditor {...props} />
    </QueryClientProvider>,
  );
  await userEvent.click(
    screen.getByRole("button", { name: "Delete transaction" }),
  );
  expect(fetchMock).not.toHaveBeenCalled();
  await userEvent.click(screen.getByRole("button", { name: "Delete" }));
  await userEvent.click(
    await screen.findByRole("button", { name: "Retry delete" }),
  );
  await waitFor(() => expect(props.onDeleted).toHaveBeenCalledWith(row));
  expect(fetchMock.mock.calls[1]?.[1]?.headers).toEqual(
    fetchMock.mock.calls[0]?.[1]?.headers,
  );
  expect(fetchMock.mock.calls[1]?.[1]?.body).toBe('{"expectedVersion":1}');
});
it("retains archived historical assignments, masks money and prevents viewer writes", () => {
  render(
    <QueryClientProvider client={client()}>
      <PrivacyContext value={true}>
        <TransactionEditor
          {...props}
          accounts={[{ ...bank, archivedAt: row.createdAt }]}
          categories={[{ ...food, archivedAt: row.createdAt }]}
          writable={false}
        />
      </PrivacyContext>
    </QueryClientProvider>,
  );
  expect(screen.getByLabelText("Amount (USD)")).toHaveAttribute(
    "type",
    "password",
  );
  expect(screen.getByLabelText("Account", { exact: true })).toHaveValue(
    bank.id,
  );
  expect(screen.getByLabelText("Category", { exact: true })).toHaveValue(
    "Food (archived)",
  );
  expect(screen.getByLabelText("Amount (USD)")).toBeDisabled();
  expect(
    screen.queryByRole("button", { name: "Save changes" }),
  ).not.toBeInTheDocument();
  expect(
    screen.queryByRole("button", { name: "Delete transaction" }),
  ).not.toBeInTheDocument();
});

const euroBank = {
  id: newId(),
  ledgerId,
  name: "Euro bank",
  type: "bank",
  currency: "EUR",
  archivedAt: null,
} as Account;
const euroRow: Transaction = {
  ...row,
  accountId: euroBank.id,
  amount: { amount: -10000, currency: "EUR" },
  baseAmount: { amount: -11217, currency: "USD" },
  fxRate: "1.1217",
};
function mountEuro() {
  const fetchMock = vi.fn<typeof fetch>(async (url, init) => {
    const target = String(url);
    if (init?.method === "PATCH") return json({ ...euroRow, version: 2 });
    if (target.endsWith("/currencies"))
      return json({ baseCurrency: "USD", items: [] });
    // Today's stored rate differs from the entry's own, to prove the saved one is kept.
    return json({
      code: "EUR",
      date: "2026-10-07",
      baseCurrency: "USD",
      rate: "1.5",
      rateDate: "2026-10-07",
      source: "api",
    });
  });
  vi.stubGlobal("fetch", fetchMock);
  render(
    <QueryClientProvider client={client()}>
      <TransactionEditor
        {...props}
        transaction={euroRow}
        accounts={[euroBank]}
      />
    </QueryClientProvider>,
  );
  return fetchMock;
}
const patched = (fetchMock: ReturnType<typeof mountEuro>) =>
  JSON.parse(
    String(
      fetchMock.mock.calls.find(([, init]) => init?.method === "PATCH")?.[1]
        ?.body,
    ),
  );

it("shows a foreign transaction in its own currency with its saved rate, and keeps that rate on an edit", async () => {
  const fetchMock = mountEuro();
  expect(screen.getByLabelText("Amount (EUR)")).toHaveValue("100.00");
  expect(await screen.findByText(/About/)).toHaveTextContent(
    "About $112.17 · 1 USD = 0.891504 EUR (this transaction's saved rate)",
  );
  await userEvent.clear(screen.getByLabelText("Payee"));
  await userEvent.type(screen.getByLabelText("Payee"), "Cafe");
  await userEvent.click(screen.getByRole("button", { name: "Save changes" }));
  await waitFor(() => expect(props.onSaved).toHaveBeenCalled());
  const body = patched(fetchMock);
  expect(body.amount).toEqual({ amount: -10000, currency: "EUR" });
  // The saved rate is kept by the server; the form sends none unless one is set here.
  expect(body.fxRate).toBeUndefined();
  expect(body.expectedVersion).toBe(1);
});

it("sends a new rate only when it is set by hand", async () => {
  const fetchMock = mountEuro();
  await userEvent.click(
    await screen.findByRole("button", { name: "Set the rate yourself" }),
  );
  const field = screen.getByLabelText("1 USD is worth (EUR)");
  await userEvent.clear(field);
  await userEvent.type(field, "1.25");
  await userEvent.click(screen.getByRole("button", { name: "Save changes" }));
  await waitFor(() => expect(props.onSaved).toHaveBeenCalled());
  expect(patched(fetchMock).fxRate).toBe("0.8");
});

it("offers Duplicate beside Delete and hands the saved transaction to onDuplicate", async () => {
  const onDuplicate = vi.fn();
  render(
    <QueryClientProvider client={client()}>
      <TransactionEditor {...props} onDuplicate={onDuplicate} />
    </QueryClientProvider>,
  );
  await userEvent.click(
    screen.getByRole("button", { name: "Duplicate transaction" }),
  );
  expect(onDuplicate).toHaveBeenCalledTimes(1);
  expect(onDuplicate).toHaveBeenCalledWith(row);
  expect(props.onSaved).not.toHaveBeenCalled();
  expect(props.onDeleted).not.toHaveBeenCalled();
});
it("duplicates the saved transaction, not what was typed in the form", async () => {
  const onDuplicate = vi.fn();
  render(
    <QueryClientProvider client={client()}>
      <TransactionEditor {...props} onDuplicate={onDuplicate} />
    </QueryClientProvider>,
  );
  await userEvent.clear(screen.getByLabelText("Payee"));
  await userEvent.type(screen.getByLabelText("Payee"), "Typed");
  await userEvent.click(
    screen.getByRole("button", { name: "Duplicate transaction" }),
  );
  expect(onDuplicate.mock.calls[0]?.[0].payee).toBe("Shop");
});
it("has no Duplicate for a viewer, without a handler, or for what belongs to a transfer or a payment", () => {
  const view = (extra: object, rowOver: Partial<Transaction> = {}) =>
    render(
      <QueryClientProvider client={client()}>
        <TransactionEditor
          {...props}
          transaction={{ ...row, ...rowOver }}
          {...extra}
        />
      </QueryClientProvider>,
    );
  const none = () =>
    expect(
      screen.queryByRole("button", { name: "Duplicate transaction" }),
    ).not.toBeInTheDocument();
  view({ writable: false, onDuplicate: vi.fn() });
  none();
  cleanup();
  view({});
  none();
  cleanup();
  view({ onDuplicate: vi.fn() }, { feeTransferId: newId() });
  none();
  cleanup();
  view({ onDuplicate: vi.fn() }, { relatedTransferId: newId() });
  none();
  cleanup();
  view({ onDuplicate: vi.fn() }, { tipPaymentId: newId() });
  none();
  cleanup();
  view({ onDuplicate: vi.fn() }, { transferId: newId() });
  none();
  cleanup();
  view({ onDuplicate: vi.fn() }, { receivablePaymentId: newId() });
  none();
  cleanup();
  view({ onDuplicate: vi.fn() }, { receivableId: newId() });
  none();
});
it("has no Duplicate while a save needs a retry or the details need a reload", async () => {
  vi.stubGlobal(
    "fetch",
    vi
      .fn<typeof fetch>()
      .mockResolvedValueOnce(
        json({ title: "Conflict", detail: "Changed", errors: [] }, 409),
      ),
  );
  render(
    <QueryClientProvider client={client()}>
      <TransactionEditor {...props} onDuplicate={vi.fn()} />
    </QueryClientProvider>,
  );
  await userEvent.click(screen.getByRole("button", { name: "Save changes" }));
  await screen.findByRole("button", { name: "Reload latest details" });
  expect(
    screen.queryByRole("button", { name: "Duplicate transaction" }),
  ).not.toBeInTheDocument();
});
it("duplicates the reloaded transaction after a conflict, not the one first opened", async () => {
  const onDuplicate = vi.fn();
  vi.stubGlobal(
    "fetch",
    vi
      .fn<typeof fetch>()
      .mockResolvedValueOnce(
        json({ title: "Conflict", detail: "Changed", errors: [] }, 409),
      )
      .mockResolvedValueOnce(json({ ...row, version: 3, payee: "Fresh" }))
      .mockResolvedValueOnce(json({ marker: "m" })),
  );
  render(
    <QueryClientProvider client={client()}>
      <TransactionEditor {...props} onDuplicate={onDuplicate} />
    </QueryClientProvider>,
  );
  await userEvent.click(screen.getByRole("button", { name: "Save changes" }));
  await userEvent.click(
    await screen.findByRole("button", { name: "Reload latest details" }),
  );
  await waitFor(() =>
    expect(screen.getByLabelText("Payee")).toHaveValue("Fresh"),
  );
  await userEvent.click(
    screen.getByRole("button", { name: "Duplicate transaction" }),
  );
  expect(onDuplicate).toHaveBeenCalledTimes(1);
  expect(onDuplicate.mock.calls[0]?.[0]).toMatchObject({
    version: 3,
    payee: "Fresh",
  });
});
