import { type Account, newId, type Transaction } from "@ledgerline/shared";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import {
  cleanup,
  render,
  screen,
  waitFor,
  within,
} from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import type { ReactNode } from "react";
import { afterEach, expect, it, vi } from "vitest";
import { json, ledgerId } from "../../test-support/category-fixtures";
import { TransactionWorkspace, useTransactionWorkspace } from "./workspace";

vi.mock("@tanstack/react-router", () => ({
  Link: ({ children, to }: { children: ReactNode; to: string }) => (
    <a href={to}>{children}</a>
  ),
}));

// ADR 0059: a saved balance correction opens its own small sheet, never the entry editor.
const stamp = "2026-10-07T00:00:00.000Z";
const bank: Account = {
  id: newId(),
  ledgerId,
  name: "Harbor Checking",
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
};
const correction: Transaction = {
  id: newId(),
  ledgerId,
  accountId: bank.id,
  categoryId: null,
  kind: "adjustment",
  date: "2026-10-07",
  time: null,
  amount: { amount: 4250, currency: "USD" },
  baseAmount: { amount: 4250, currency: "USD" },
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
  payee: null,
  note: "Counted the till",
  version: 3,
  createdAt: stamp,
  updatedAt: stamp,
};
const problem = (status: number, detail: string) =>
  new Response(
    JSON.stringify({ type: "about:blank", title: "Problem", status, detail }),
    { status },
  );
function Row() {
  const workspace = useTransactionWorkspace();
  return (
    <button
      type="button"
      id={`transaction-${correction.id}`}
      onClick={() => workspace?.openTransaction(correction)}
    >
      Open correction
    </button>
  );
}
type Handler = (method: string, url: string) => Response | undefined;
function route(handler: Handler = () => undefined) {
  const fetchMock = vi.fn<typeof fetch>(async (input, init) => {
    const url = String(input);
    const method = init?.method ?? "GET";
    const custom = handler(method, url);
    if (custom) return custom;
    if (url.includes("/accounts?"))
      return json({ items: [bank], nextCursor: null });
    if (url.includes("/categories?"))
      return json({ items: [], nextCursor: null });
    if (url.endsWith(`/transactions/${correction.id}`) && method === "GET")
      return json(correction);
    return json({ marker: "m" });
  });
  vi.stubGlobal("fetch", fetchMock);
  return fetchMock;
}
const setup = (writable = true) =>
  render(
    <QueryClientProvider
      client={
        new QueryClient({ defaultOptions: { queries: { retry: false } } })
      }
    >
      <TransactionWorkspace ledgerId={ledgerId} writable={writable}>
        <Row />
      </TransactionWorkspace>
    </QueryClientProvider>,
  );
const open = async () => {
  await userEvent.click(
    screen.getByRole("button", { name: "Open correction" }),
  );
  return screen.findByRole("dialog", { name: "Balance correction" });
};
const sent = (fetchMock: ReturnType<typeof route>, method: string) =>
  fetchMock.mock.calls.filter(([, init]) => init?.method === method);
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

it("opens the correction's own sheet with its account, amount, direction, date and note, and no Duplicate", async () => {
  route();
  setup();
  const sheet = await open();
  expect(screen.queryByRole("dialog", { name: "Edit transaction" })).toBeNull();
  expect(await within(sheet).findByText("Harbor Checking")).toBeInTheDocument();
  expect(within(sheet).getByLabelText("Amount (USD)")).toHaveValue("42.50");
  expect(
    within(sheet).getByRole("radio", { name: "Money added" }),
  ).toBeChecked();
  expect(within(sheet).getByLabelText("Date")).toHaveValue("2026-10-07");
  expect(within(sheet).getByLabelText("Note")).toHaveValue("Counted the till");
  expect(
    screen.queryByRole("button", { name: /Duplicate/ }),
  ).not.toBeInTheDocument();
  expect(
    within(sheet).getByRole("button", { name: "Delete balance correction" }),
  ).toBeInTheDocument();
});

it("saves an edit as a PATCH on the saved version, still a correction with no category", async () => {
  const updated = { ...correction, version: 4 };
  const fetchMock = route((method) =>
    method === "PATCH" ? json(updated) : undefined,
  );
  setup();
  const sheet = await open();
  const amount = await within(sheet).findByLabelText("Amount (USD)");
  await userEvent.clear(amount);
  await userEvent.type(amount, "3");
  await userEvent.click(
    within(sheet).getByRole("radio", { name: "Money taken off" }),
  );
  await userEvent.click(
    within(sheet).getByRole("button", { name: "Save changes" }),
  );
  expect(
    await screen.findByText("Balance correction updated."),
  ).toBeInTheDocument();
  const [patch] = sent(fetchMock, "PATCH");
  expect(patch?.[0]).toContain(`/transactions/${correction.id}`);
  expect(JSON.parse(String(patch?.[1]?.body))).toMatchObject({
    accountId: bank.id,
    categoryId: null,
    kind: "adjustment",
    amount: { amount: -300, currency: "USD" },
    date: "2026-10-07",
    note: "Counted the till",
    expectedVersion: 3,
  });
});

it("asks before deleting, deletes on the saved version and offers Undo", async () => {
  const fetchMock = route((method) =>
    method === "DELETE" ? new Response(null, { status: 204 }) : undefined,
  );
  setup();
  const sheet = await open();
  await userEvent.click(
    await within(sheet).findByRole("button", {
      name: "Delete balance correction",
    }),
  );
  const question = await screen.findByRole("dialog", {
    name: "Delete this balance correction?",
  });
  await userEvent.click(
    within(question).getByRole("button", { name: "Delete" }),
  );
  expect(
    await screen.findByText("Balance correction deleted."),
  ).toBeInTheDocument();
  expect(screen.getByRole("button", { name: "Undo" })).toBeInTheDocument();
  const [removed] = sent(fetchMock, "DELETE");
  expect(removed?.[0]).toContain(`/transactions/${correction.id}`);
  expect(JSON.parse(String(removed?.[1]?.body))).toEqual({
    expectedVersion: 3,
  });
});

it("undoes the deletion with a restore on the next version", async () => {
  const fetchMock = route((method, url) =>
    method === "DELETE"
      ? new Response(null, { status: 204 })
      : method === "POST" && url.endsWith("/restore")
        ? json({ ...correction, version: 5 })
        : undefined,
  );
  setup();
  const sheet = await open();
  await userEvent.click(
    await within(sheet).findByRole("button", {
      name: "Delete balance correction",
    }),
  );
  const question = await screen.findByRole("dialog", {
    name: "Delete this balance correction?",
  });
  await userEvent.click(
    within(question).getByRole("button", { name: "Delete" }),
  );
  await userEvent.click(await screen.findByRole("button", { name: "Undo" }));
  expect(await screen.findByText("Deletion undone.")).toBeInTheDocument();
  const [restored] = sent(fetchMock, "POST");
  expect(restored?.[0]).toContain(`/transactions/${correction.id}/restore`);
  expect(JSON.parse(String(restored?.[1]?.body))).toEqual({
    expectedVersion: 4,
  });
});

it("is read-only for a viewer: no Save, no Delete, nothing to change", async () => {
  route();
  setup(false);
  const sheet = await open();
  expect(await within(sheet).findByLabelText("Amount (USD)")).toBeDisabled();
  expect(
    within(sheet).queryByRole("button", { name: "Save changes" }),
  ).not.toBeInTheDocument();
  expect(
    within(sheet).queryByRole("button", { name: "Delete balance correction" }),
  ).not.toBeInTheDocument();
});

it("retries an unconfirmed save as the same request", async () => {
  let failures = 1;
  const fetchMock = vi.fn<typeof fetch>(async (input, init) => {
    const url = String(input);
    const method = init?.method ?? "GET";
    if (method === "PATCH") {
      if (failures-- > 0) throw new TypeError("Connection lost");
      return json({ ...correction, version: 4 });
    }
    if (url.includes("/accounts?"))
      return json({ items: [bank], nextCursor: null });
    if (url.includes("/categories?"))
      return json({ items: [], nextCursor: null });
    return json(correction);
  });
  vi.stubGlobal("fetch", fetchMock);
  setup();
  const sheet = await open();
  await userEvent.click(
    await within(sheet).findByRole("button", { name: "Save changes" }),
  );
  await userEvent.click(
    await within(sheet).findByRole("button", { name: "Retry save" }),
  );
  expect(
    await screen.findByText("Balance correction updated."),
  ).toBeInTheDocument();
  const patches = sent(
    fetchMock as unknown as ReturnType<typeof route>,
    "PATCH",
  );
  expect(patches).toHaveLength(2);
  expect(patches[1]?.[1]?.body).toBe(patches[0]?.[1]?.body);
  expect(new Headers(patches[1]?.[1]?.headers).get("Idempotency-Key")).toBe(
    new Headers(patches[0]?.[1]?.headers).get("Idempotency-Key"),
  );
});

it("on a conflict asks to reload the latest details, and the reload replaces the form", async () => {
  const latest = {
    ...correction,
    version: 5,
    amount: { amount: 999, currency: "USD" },
    note: "Changed elsewhere",
  };
  let reads = 0;
  route((method, url) => {
    if (method === "PATCH") return problem(409, "Version conflict.");
    if (method === "GET" && url.endsWith(`/transactions/${correction.id}`))
      return json(reads++ === 0 ? correction : latest);
    return undefined;
  });
  setup();
  const sheet = await open();
  await userEvent.click(
    await within(sheet).findByRole("button", { name: "Save changes" }),
  );
  expect(await within(sheet).findByRole("alert")).toHaveTextContent(
    "This correction changed.",
  );
  await userEvent.click(
    within(sheet).getByRole("button", { name: "Reload latest details" }),
  );
  await waitFor(() =>
    expect(within(sheet).getByLabelText("Note")).toHaveValue(
      "Changed elsewhere",
    ),
  );
  expect(within(sheet).getByLabelText("Amount (USD)")).toHaveValue("9.99");
});

it("takes a server error for an answer that never arrived: Retry sends the same request", async () => {
  let failures = 1;
  const fetchMock = vi.fn<typeof fetch>(async (input, init) => {
    const url = String(input);
    const method = init?.method ?? "GET";
    if (method === "PATCH")
      return failures-- > 0
        ? problem(500, "Try later.")
        : json({ ...correction, version: 4 });
    if (url.includes("/accounts?"))
      return json({ items: [bank], nextCursor: null });
    if (url.includes("/categories?"))
      return json({ items: [], nextCursor: null });
    return json(correction);
  });
  vi.stubGlobal("fetch", fetchMock);
  setup();
  const sheet = await open();
  await userEvent.click(
    await within(sheet).findByRole("button", { name: "Save changes" }),
  );
  expect(await within(sheet).findByRole("alert")).toHaveTextContent(
    "We couldn't confirm this action.",
  );
  await userEvent.click(
    within(sheet).getByRole("button", { name: "Retry save" }),
  );
  expect(
    await screen.findByText("Balance correction updated."),
  ).toBeInTheDocument();
  const patches = sent(
    fetchMock as unknown as ReturnType<typeof route>,
    "PATCH",
  );
  expect(patches).toHaveLength(2);
  expect(patches[1]?.[1]?.body).toBe(patches[0]?.[1]?.body);
});
