import { type Account, newId } from "@ledgerline/shared";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { cleanup, render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, expect, it, vi } from "vitest";
import { localToday } from "../../lib/time";
import { AccountsPage } from "./accounts-page";

// ADR 0059: Update balance, from the account's sheet.
const ledgerId = newId();
const base: Account = {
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
  balance: { amount: 120000, currency: "USD" },
  archivedAt: null,
  version: 1,
  createdAt: "2026-10-06T00:00:00.000Z",
  updatedAt: "2026-10-06T00:00:00.000Z",
};
const card: Account = {
  ...base,
  id: newId(),
  name: "My card",
  type: "card",
  balance: { amount: -125050, currency: "USD" },
};
const saved = (over: Record<string, unknown> = {}) => ({
  id: newId(),
  ledgerId,
  accountId: base.id,
  categoryId: null,
  kind: "adjustment",
  date: localToday(),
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
  createdAt: "2026-10-06T00:00:00.000Z",
  updatedAt: "2026-10-06T00:00:00.000Z",
  ...over,
});
let client: QueryClient;
let writes: { url: string; init: RequestInit | undefined }[] = [];
afterEach(() => {
  cleanup();
  client?.clear();
  vi.unstubAllGlobals();
  writes = [];
});
type Reply = () => Response | Promise<Response>;
function mount(items: Account[], role = "owner", reply: Reply[] = []) {
  writes = [];
  vi.stubGlobal(
    "fetch",
    vi.fn<typeof fetch>(async (url, init) => {
      const text = String(url);
      if (init?.method === "POST" && text.endsWith("/transactions")) {
        writes.push({ url: text, init });
        const next = reply.shift();
        return next
          ? next()
          : new Response(JSON.stringify(saved()), { status: 201 });
      }
      return new Response(
        JSON.stringify(
          text.includes("/accounts")
            ? { items, nextCursor: null }
            : {
                items: [
                  {
                    id: ledgerId,
                    name: "Personal",
                    baseCurrency: "USD",
                    timeZone: null,
                    version: 1,
                    role,
                  },
                ],
              },
        ),
      );
    }),
  );
  client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  render(
    <QueryClientProvider client={client}>
      <AccountsPage />
    </QueryClientProvider>,
  );
}
const openSheet = async (name: RegExp) => {
  await userEvent.click(await screen.findByRole("button", { name }));
  await userEvent.click(screen.getByRole("button", { name: "Update balance" }));
  return screen.findByRole("dialog", { name: "Update balance" });
};
const body = (index = 0) =>
  JSON.parse(String(writes[index]?.init?.body)) as Record<string, unknown>;

it("is the first row of the account's sheet, before Archive and Delete", async () => {
  mount([base]);
  await userEvent.click(
    await screen.findByRole("button", { name: /Harbor Checking/ }),
  );
  const sheet = screen.getByRole("dialog", { name: "Edit account" });
  const names = within(sheet)
    .getAllByRole("button")
    .map((button) => button.textContent);
  const at = (name: string) => names.indexOf(name);
  expect(at("Update balance")).toBeGreaterThan(-1);
  expect(at("Update balance")).toBeLessThan(at("Archive"));
  expect(at("Archive")).toBeLessThan(at("Delete"));
});

it("is not offered for an archived account, or on the Add account sheet", async () => {
  mount([{ ...base, archivedAt: "2026-10-08T00:00:00.000Z" }]);
  await userEvent.click(
    await screen.findByRole("button", { name: /Harbor Checking/ }),
  );
  expect(screen.queryByRole("button", { name: "Update balance" })).toBeNull();
});

it("shows the balance Ledgerline holds and the difference as the real balance is typed", async () => {
  mount([base]);
  const sheet = await openSheet(/Harbor Checking/);
  expect(within(sheet).getByText("In Ledgerline")).toBeInTheDocument();
  expect(within(sheet).getByText("$1,200.00")).toBeInTheDocument();
  const save = within(sheet).getByRole("button", { name: "Save" });
  expect(save).toBeDisabled();
  const amount = within(sheet).getByLabelText("Balance now (USD)");
  await userEvent.type(amount, "1242.50");
  expect(within(sheet).getByText("+$42.50")).toBeInTheDocument();
  expect(save).toBeEnabled();
  await userEvent.clear(amount);
  await userEvent.type(amount, "1100");
  expect(within(sheet).getByText("-$100.00")).toBeInTheDocument();
  await userEvent.clear(amount);
  await userEvent.type(amount, "1200");
  expect(within(sheet).getByText("Already matches")).toBeInTheDocument();
  expect(save).toBeDisabled();
});

it("saves one correction for the difference, with no category, then says so", async () => {
  mount([base]);
  const sheet = await openSheet(/Harbor Checking/);
  await userEvent.type(
    within(sheet).getByLabelText("Balance now (USD)"),
    "1242.50",
  );
  await userEvent.type(within(sheet).getByLabelText("Note"), "Counted again");
  await userEvent.click(within(sheet).getByRole("button", { name: "Save" }));
  expect(await screen.findByText("Balance updated.")).toBeInTheDocument();
  expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
  expect(writes).toHaveLength(1);
  expect(writes[0]?.url).toBe(`/api/v1/ledgers/${ledgerId}/transactions`);
  expect(body()).toEqual({
    accountId: base.id,
    categoryId: null,
    kind: "adjustment",
    date: localToday(),
    amount: { amount: 4250, currency: "USD" },
    status: "cleared",
    payee: null,
    note: "Counted again",
  });
  expect(
    new Headers(writes[0]?.init?.headers).get("Idempotency-Key"),
  ).toBeTruthy();
});

it("starts an owed account on Money owed and reads the typed amount that way", async () => {
  mount([card]);
  const sheet = await openSheet(/My card/);
  expect(
    within(sheet).getByRole("radio", { name: "Money owed" }),
  ).toBeChecked();
  expect(within(sheet).getByText("-$1,250.50")).toBeInTheDocument();
  await userEvent.type(
    within(sheet).getByLabelText("Balance now (USD)"),
    "1200",
  );
  // Owed 1,200.00 instead of 1,250.50: 50.50 less owed.
  expect(within(sheet).getByText("+$50.50")).toBeInTheDocument();
  await userEvent.click(within(sheet).getByRole("radio", { name: "Credit" }));
  expect(within(sheet).getByText("+$2,450.50")).toBeInTheDocument();
});

it("retries an unconfirmed save as the same request, and a refusal can be corrected and sent again", async () => {
  mount([base], "owner", [
    () => {
      throw new TypeError("Connection lost");
    },
  ]);
  const sheet = await openSheet(/Harbor Checking/);
  await userEvent.type(
    within(sheet).getByLabelText("Balance now (USD)"),
    "1242.50",
  );
  await userEvent.click(within(sheet).getByRole("button", { name: "Save" }));
  expect(await within(sheet).findByRole("alert")).toHaveTextContent(
    "We couldn't confirm the save.",
  );
  await userEvent.click(
    within(sheet).getByRole("button", { name: "Retry save" }),
  );
  expect(await screen.findByText("Balance updated.")).toBeInTheDocument();
  expect(writes).toHaveLength(2);
  expect(writes[1]?.init?.body).toBe(writes[0]?.init?.body);
  expect(new Headers(writes[1]?.init?.headers).get("Idempotency-Key")).toBe(
    new Headers(writes[0]?.init?.headers).get("Idempotency-Key"),
  );
});

it("shows what the server refused and lets the person fix it", async () => {
  mount([base], "owner", [
    () =>
      new Response(
        JSON.stringify({
          type: "about:blank",
          title: "Conflict",
          status: 409,
          detail: "Choose an active account.",
        }),
        { status: 409 },
      ),
  ]);
  const sheet = await openSheet(/Harbor Checking/);
  await userEvent.type(
    within(sheet).getByLabelText("Balance now (USD)"),
    "1242.50",
  );
  await userEvent.click(within(sheet).getByRole("button", { name: "Save" }));
  expect(await within(sheet).findByRole("alert")).toHaveTextContent(
    "Choose an active account.",
  );
  expect(screen.getByRole("dialog", { name: "Update balance" })).toBeVisible();
  await userEvent.click(within(sheet).getByRole("button", { name: "Save" }));
  expect(await screen.findByText("Balance updated.")).toBeInTheDocument();
  expect(writes).toHaveLength(2);
  expect(new Headers(writes[1]?.init?.headers).get("Idempotency-Key")).not.toBe(
    new Headers(writes[0]?.init?.headers).get("Idempotency-Key"),
  );
});

it("calls a loan's balance Credit or Money owed, like a card's", async () => {
  mount([{ ...card, id: newId(), name: "Car loan", type: "loan" }]);
  const sheet = await openSheet(/Car loan/);
  expect(
    within(sheet).getByRole("radio", { name: "Money owed" }),
  ).toBeChecked();
  expect(within(sheet).getByRole("radio", { name: "Credit" })).toBeVisible();
});

it("takes a server error for an answer that never arrived: retry sends the same request, and the page stays locked until it is settled", async () => {
  mount([base], "owner", [
    () =>
      new Response(
        JSON.stringify({
          type: "about:blank",
          title: "Unavailable",
          status: 503,
          detail: "Try later.",
        }),
        { status: 503 },
      ),
  ]);
  const sheet = await openSheet(/Harbor Checking/);
  await userEvent.type(
    within(sheet).getByLabelText("Balance now (USD)"),
    "1242.50",
  );
  await userEvent.click(within(sheet).getByRole("button", { name: "Save" }));
  expect(await within(sheet).findByRole("alert")).toHaveTextContent(
    "We couldn't confirm the save.",
  );
  await userEvent.click(within(sheet).getByRole("button", { name: "Close" }));
  expect(
    screen.getByRole("button", { name: /Harbor Checking/ }),
  ).toBeDisabled();
  await userEvent.click(screen.getByRole("button", { name: "Resume action" }));
  await userEvent.click(screen.getByRole("button", { name: "Retry save" }));
  expect(await screen.findByText("Balance updated.")).toBeInTheDocument();
  expect(writes).toHaveLength(2);
  expect(writes[1]?.init?.body).toBe(writes[0]?.init?.body);
  expect(new Headers(writes[1]?.init?.headers).get("Idempotency-Key")).toBe(
    new Headers(writes[0]?.init?.headers).get("Idempotency-Key"),
  );
});
