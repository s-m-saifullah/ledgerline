import {
  type Account,
  type Category,
  type Contact,
  newId,
  type Receipt,
  type Receivable,
  type ReceivablePayment,
  type Transaction,
} from "@ledgerline/shared";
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
import { afterEach, describe, expect, it, vi } from "vitest";
import { category, json } from "../../test-support/category-fixtures";
import type { ClientOperation } from "./operations/types";
import { ClientsWorkspace, useClientsWorkspace } from "./workspace";

vi.mock("@tanstack/react-router", () => ({
  Link: ({ children, to }: { children: ReactNode; to: string }) => (
    <a href={to}>{children}</a>
  ),
}));

const ledgerId = newId();
const actorId = newId();
const stamp = "2026-10-01T00:00:00.000Z";
const usd = (amount: number) => ({ amount, currency: "USD" as const });
const sam = (over: Partial<Contact> = {}): Contact => ({
  id: newId(),
  ledgerId,
  name: "Sam",
  phone: null,
  email: null,
  note: null,
  origin: "client",
  archivedAt: null,
  version: 1,
  createdAt: stamp,
  updatedAt: stamp,
  openBalance: usd(12000),
  openBalances: [usd(12000)],
  unconvertedCurrencies: [],
  oldestOpenServiceDate: null,
  paidThisMonth: { base: usd(0), amounts: [] },
  ...over,
});
const person = sam();
const service = (over: Partial<Receivable> = {}): Receivable => ({
  id: newId(),
  ledgerId,
  contactId: person.id,
  description: "Website work",
  serviceDate: "2026-10-07",
  serviceTime: "09:30",
  dueDate: "2026-11-01",
  amount: usd(30000),
  version: 4,
  createdAt: stamp,
  updatedAt: stamp,
  received: usd(18000),
  remaining: usd(12000),
  outstanding: usd(12000),
  status: "partlyPaid",
  writtenOffAt: null,
  writtenOffAmount: null,
  writeOffReason: null,
  ...over,
});
const account = (name: string, over: Partial<Account> = {}): Account => ({
  id: newId(),
  ledgerId,
  name,
  type: "bank",
  currency: "USD",
  openingBalance: usd(0),
  inboundBonusBps: null,
  bonusCategoryId: null,
  feeCategoryId: null,
  defaultFee: null,
  contactId: null,
  balance: usd(0),
  archivedAt: null,
  version: 1,
  createdAt: stamp,
  updatedAt: stamp,
  ...over,
});
const income = (name: string, over: Partial<Category> = {}): Category =>
  category(name, { kind: "income", ...over });
const checking = account("Checking");
const services = income("Services");
const tips = income("Tips");
const leg = (over: Partial<Transaction> = {}): Transaction => ({
  id: newId(),
  ledgerId,
  accountId: checking.id,
  categoryId: services.id,
  kind: "income",
  date: "2026-10-08",
  time: "14:00",
  amount: usd(18000),
  baseAmount: usd(18000),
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
  note: "Deposit",
  version: 1,
  createdAt: stamp,
  updatedAt: stamp,
  ...over,
});
const payment = (
  svc: Receivable,
  over: Partial<ReceivablePayment> = {},
): ReceivablePayment => ({
  id: newId(),
  ledgerId,
  receivableId: svc.id,
  transactionId: newId(),
  amount: usd(18000),
  receiptId: null,
  version: 2,
  createdAt: stamp,
  updatedAt: stamp,
  tip: null,
  transaction: leg(),
  receivable: svc,
  ...over,
});
const today = () => new Date().toLocaleDateString("en-CA");

type World = {
  contact?: Contact;
  services?: Receivable[];
  payments?: ReceivablePayment[];
  receipts?: Receipt[];
  accounts?: Account[];
  categories?: Category[];
  /** What a save answers with. */
  created?: unknown;
  /** A save that never answers, to look at the sheet while it works. */
  hangWrites?: boolean;
};
function server(world: World) {
  const contact = world.contact ?? person;
  const fetchMock = vi.fn<typeof fetch>(async (input, init) => {
    const url = String(input);
    const method = init?.method ?? "GET";
    if (method !== "GET" && world.hangWrites)
      return new Promise<Response>(() => {});
    if (method === "POST") return json(world.created, 201);
    const page = (items: unknown[]) => json({ items, nextCursor: null });
    if (url.includes("/accounts?")) return page(world.accounts ?? [checking]);
    if (url.includes("/categories?"))
      return page(world.categories ?? [services, tips]);
    if (url.includes("/receipt-preview")) {
      const amount = Number(
        new URL(url, "http://x").searchParams.get("amount"),
      );
      const target = (world.services ?? [])[0] as Receivable;
      return json({
        contactId: contact.id,
        amount: usd(amount),
        openTotal: usd(12000),
        exceedsBalance: false,
        tooManyServices: false,
        allocations: [
          {
            receivableId: target.id,
            description: target.description,
            serviceDate: target.serviceDate,
            version: target.version,
            outstanding: target.outstanding,
            applied: usd(amount),
            remainingAfter: usd(target.outstanding.amount - amount),
          },
        ],
      });
    }
    for (const r of world.receipts ?? [])
      if (url.endsWith(`/receipts/${r.id}`)) return json(r);
    for (const p of world.payments ?? [])
      if (url.endsWith(`/payments/${p.id}`)) return json(p);
    for (const s of world.services ?? [])
      if (url.endsWith(`/receivables/${s.id}`)) return json(s);
    if (url.includes(`/contacts/${contact.id}`)) return json(contact);
    return json({ marker: "m" });
  });
  vi.stubGlobal("fetch", fetchMock);
  return fetchMock;
}
const writes = (fetchMock: ReturnType<typeof server>, method: string) =>
  fetchMock.mock.calls.filter(([, init]) => init?.method === method);

function Opener({ op }: { op: ClientOperation }) {
  const workspace = useClientsWorkspace();
  return (
    <button
      type="button"
      id="opener"
      onClick={() => workspace?.open(op, "opener")}
    >
      Open it
    </button>
  );
}
const tree = (op: ClientOperation, writable = true, blocked = false) => (
  <QueryClientProvider
    client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}
  >
    <ClientsWorkspace
      ledgerId={ledgerId}
      actorId={actorId}
      writable={writable}
      blocked={blocked}
      onLock={vi.fn()}
      linkedTransaction={null}
      onLinkedOpened={vi.fn()}
    >
      <Opener op={op} />
    </ClientsWorkspace>
  </QueryClientProvider>
);
const mount = (op: ClientOperation, writable = true) =>
  render(tree(op, writable));
const open = async () => userEvent.click(screen.getByText("Open it"));
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  localStorage.clear();
});

describe("Duplicate a payment", () => {
  const svc = service();
  const saved = payment(svc);
  const op: ClientOperation = {
    kind: "payment",
    service: svc,
    client: person,
    payment: saved,
  };

  it("swaps the correction for a new payment filled from it, with no amount, and saves it as a new one", async () => {
    const fetchMock = server({
      services: [svc],
      payments: [saved],
      created: payment(svc, { amount: usd(4000) }),
    });
    mount(op);
    await open();
    await userEvent.click(
      await screen.findByRole("button", { name: "Duplicate payment" }),
    );
    const sheet = await screen.findByRole("dialog", {
      name: "Duplicate payment",
    });
    expect(
      screen.queryByRole("dialog", { name: "Edit payment" }),
    ).not.toBeInTheDocument();
    const amount = await within(sheet).findByLabelText("Payment amount (USD)");
    expect(amount).toHaveValue("");
    expect(within(sheet).getByText("Outstanding")).toBeInTheDocument();
    expect(within(sheet).getByLabelText("Receiving account")).toHaveValue(
      checking.id,
    );
    expect(
      within(sheet).getByLabelText("Category for the payment"),
    ).toHaveValue("Services");
    expect(within(sheet).getByLabelText("Payment date")).toHaveValue(today());
    expect(within(sheet).getByLabelText("Payment note")).toHaveValue("");
    await userEvent.type(amount, "40");
    await userEvent.click(
      within(sheet).getByRole("button", { name: "Save payment" }),
    );
    expect(await screen.findByText("Payment saved.")).toBeInTheDocument();
    const posts = writes(fetchMock, "POST");
    expect(posts).toHaveLength(1);
    expect(String(posts[0]?.[0])).toMatch(
      new RegExp(`/receivables/${svc.id}/payments$`),
    );
    const body = JSON.parse(String(posts[0]?.[1]?.body));
    expect(body).toMatchObject({
      amount: { amount: 4000, currency: "USD" },
      accountId: checking.id,
      categoryId: services.id,
      date: today(),
      note: null,
      time: null,
      expectedReceivableVersion: svc.version,
    });
    expect(body).not.toHaveProperty("expectedVersion");
    expect(writes(fetchMock, "PATCH")).toHaveLength(0);
    expect(writes(fetchMock, "DELETE")).toHaveLength(0);
  });

  it("keeps the category of the tip, never its amount", async () => {
    const withTip = payment(svc, {
      tip: {
        transactionId: newId(),
        amount: usd(500),
        categoryId: tips.id,
        deletedAt: null,
      },
    });
    server({ services: [svc], payments: [withTip] });
    mount({ ...op, payment: withTip });
    await open();
    await userEvent.click(
      await screen.findByRole("button", { name: "Duplicate payment" }),
    );
    const sheet = await screen.findByRole("dialog", {
      name: "Duplicate payment",
    });
    await within(sheet).findByLabelText("Payment amount (USD)");
    // The tip box appears once the amount goes over what is owed; its category was kept.
    await userEvent.type(
      within(sheet).getByLabelText("Payment amount (USD)"),
      "125",
    );
    expect(
      await within(sheet).findByLabelText("Category for the tip"),
    ).toHaveValue("Tips");
  });

  it("leaves an account that was archived since empty", async () => {
    const gone = account("Old bank", { archivedAt: stamp });
    const old = payment(svc, { transaction: leg({ accountId: gone.id }) });
    server({ services: [svc], payments: [old], accounts: [gone, checking] });
    mount({ ...op, payment: old });
    await open();
    await userEvent.click(
      await screen.findByRole("button", { name: "Duplicate payment" }),
    );
    const sheet = await screen.findByRole("dialog", {
      name: "Duplicate payment",
    });
    await within(sheet).findByLabelText("Payment amount (USD)");
    expect(within(sheet).getByLabelText("Receiving account")).toHaveValue("");
  });

  it("is not offered to a viewer, on a fully paid or a written-off service", async () => {
    const none = () =>
      expect(
        screen.queryByRole("button", { name: "Duplicate payment" }),
      ).not.toBeInTheDocument();
    server({ services: [svc], payments: [saved] });
    const view = mount(op, false);
    await open();
    await screen.findByRole("dialog", { name: "Edit payment" });
    none();
    view.unmount();
    cleanup();
    const paid = service({
      status: "paid",
      outstanding: usd(0),
      remaining: usd(0),
      received: usd(30000),
    });
    const onPaid = payment(paid);
    server({ services: [paid], payments: [onPaid] });
    mount({ kind: "payment", service: paid, client: person, payment: onPaid });
    await open();
    await screen.findByRole("dialog", { name: "Edit payment" });
    none();
    cleanup();
    const off = service({ status: "writtenOff", outstanding: usd(0) });
    const onOff = payment(off);
    server({ services: [off], payments: [onOff] });
    mount({ kind: "payment", service: off, client: person, payment: onOff });
    await open();
    await screen.findByRole("dialog", { name: "Edit payment" });
    none();
  });

  it("keeps Delete in its place, saying just Delete", async () => {
    server({ services: [svc], payments: [saved] });
    mount(op);
    await open();
    const sheet = await screen.findByRole("dialog", { name: "Edit payment" });
    const trash = await within(sheet).findByRole("button", {
      name: "Delete payment",
    });
    expect(trash).toHaveTextContent(/^Delete$/);
  });
});

describe("Duplicate a service", () => {
  const svc = service();
  it("opens Log service for the same client with the description and currency, and saves a new one", async () => {
    const fetchMock = server({
      services: [svc],
      created: service({
        amount: usd(25000),
        received: usd(0),
        outstanding: usd(25000),
        remaining: usd(25000),
        status: "unpaid",
      }),
    });
    mount({ kind: "service", client: person, from: svc });
    await open();
    const sheet = await screen.findByRole("dialog", {
      name: "Duplicate service",
    });
    expect(await within(sheet).findByLabelText("Description")).toHaveValue(
      "Website work",
    );
    expect(within(sheet).getByLabelText("Service amount (USD)")).toHaveValue(
      "",
    );
    expect(within(sheet).getByLabelText("Service date")).toHaveValue(today());
    expect(within(sheet).getByLabelText(/^Due date/)).toHaveValue("");
    expect(within(sheet).getByLabelText(/^Time/)).toHaveValue("");
    await userEvent.type(
      within(sheet).getByLabelText("Service amount (USD)"),
      "250",
    );
    await userEvent.click(
      within(sheet).getByRole("button", { name: "Save service" }),
    );
    await waitFor(() => expect(writes(fetchMock, "POST")).toHaveLength(1));
    const [url, init] = writes(fetchMock, "POST")[0] ?? [];
    expect(String(url)).toMatch(/\/receivables$/);
    expect(JSON.parse(String(init?.body))).toMatchObject({
      contactId: person.id,
      description: "Website work",
      amount: { amount: 25000, currency: "USD" },
      serviceDate: today(),
    });
    expect(writes(fetchMock, "PATCH")).toHaveLength(0);
  });
});

describe("Duplicate a receipt", () => {
  const first = service({ description: "Logo" });
  const pay = payment(first, { receiptId: "r" });
  const receipt: Receipt = {
    id: newId(),
    contactId: person.id,
    amount: usd(18000),
    payments: [{ ...pay, receiptId: null }],
  };
  const op: ClientOperation = { kind: "receipt", client: person, receipt };

  it("opens Record payment from the client filled from it, with no amount, and saves a new receipt", async () => {
    const fetchMock = server({
      services: [first],
      receipts: [receipt],
      created: { ...receipt, id: newId() },
    });
    mount(op);
    await open();
    await userEvent.click(
      await screen.findByRole("button", { name: "Duplicate receipt" }),
    );
    const sheet = await screen.findByRole("dialog", {
      name: "Duplicate receipt",
    });
    expect(
      screen.queryByRole("dialog", { name: "Edit receipt" }),
    ).not.toBeInTheDocument();
    const amount = await within(sheet).findByLabelText("Payment amount (USD)");
    expect(amount).toHaveValue("");
    expect(within(sheet).getByLabelText("Receiving account")).toHaveValue(
      checking.id,
    );
    expect(
      within(sheet).getByLabelText("Category for the payment"),
    ).toHaveValue("Services");
    expect(within(sheet).getByLabelText("Payment note")).toHaveValue("");
    await userEvent.type(amount, "70");
    await waitFor(() =>
      expect(
        within(sheet).getByRole("button", { name: "Save payment" }),
      ).toBeEnabled(),
    );
    await userEvent.click(
      within(sheet).getByRole("button", { name: "Save payment" }),
    );
    await waitFor(() => expect(writes(fetchMock, "POST")).toHaveLength(1));
    const [url, init] = writes(fetchMock, "POST")[0] ?? [];
    expect(String(url)).toMatch(new RegExp(`/contacts/${person.id}/receipts$`));
    const body = JSON.parse(String(init?.body));
    expect(body).toMatchObject({
      amount: { amount: 7000, currency: "USD" },
      accountId: checking.id,
      categoryId: services.id,
      note: null,
    });
    expect(body).not.toHaveProperty("expectedPayments");
    expect(writes(fetchMock, "PATCH")).toHaveLength(0);
  });

  it("is not offered to a viewer or when the client owes nothing", async () => {
    const none = () =>
      expect(
        screen.queryByRole("button", { name: "Duplicate receipt" }),
      ).not.toBeInTheDocument();
    server({ services: [first], receipts: [receipt] });
    const view = mount(op, false);
    await open();
    await screen.findByRole("dialog", { name: "Edit receipt" });
    none();
    view.unmount();
    cleanup();
    const settled = sam({
      id: person.id,
      openBalance: usd(0),
      openBalances: [],
    });
    server({ services: [first], receipts: [receipt], contact: settled });
    mount({ kind: "receipt", client: settled, receipt });
    await open();
    await screen.findByRole("dialog", { name: "Edit receipt" });
    none();
  });
});

describe("what a copy reads again, and what an ordinary payment keeps", () => {
  const svc = service();
  const other = account("Savings");
  const saved = payment(svc);
  it("a service copy is made from the latest saved service, not the one the list held", async () => {
    server({ services: [svc] });
    mount({
      kind: "service",
      client: person,
      from: { ...svc, description: "Old name" },
    });
    await open();
    const sheet = await screen.findByRole("dialog", {
      name: "Duplicate service",
    });
    expect(await within(sheet).findByLabelText("Description")).toHaveValue(
      "Website work",
    );
  });

  it("a payment copy is made from the latest saved payment", async () => {
    server({
      services: [svc],
      payments: [saved],
      accounts: [checking, other],
    });
    mount({
      kind: "payment",
      service: svc,
      client: person,
      from: payment(svc, {
        id: saved.id,
        transaction: leg({ accountId: other.id }),
      }),
    });
    await open();
    const sheet = await screen.findByRole("dialog", {
      name: "Duplicate payment",
    });
    await within(sheet).findByLabelText("Payment amount (USD)");
    expect(within(sheet).getByLabelText("Receiving account")).toHaveValue(
      checking.id,
    );
  });

  it("a receipt copy is made from the latest saved receipt", async () => {
    const first = service({ description: "Logo" });
    const pay = payment(first);
    const receipt: Receipt = {
      id: newId(),
      contactId: person.id,
      amount: usd(18000),
      payments: [pay],
    };
    server({
      services: [first],
      receipts: [receipt],
      accounts: [checking, other],
    });
    mount({
      kind: "receipt",
      client: person,
      from: {
        ...receipt,
        payments: [{ ...pay, transaction: leg({ accountId: other.id }) }],
      },
    });
    await open();
    const sheet = await screen.findByRole("dialog", {
      name: "Duplicate receipt",
    });
    await within(sheet).findByLabelText("Payment amount (USD)");
    expect(within(sheet).getByLabelText("Receiving account")).toHaveValue(
      checking.id,
    );
  });

  it("an ordinary new payment still starts with the first account, the Services category and what is outstanding", async () => {
    server({ services: [svc], accounts: [checking, other] });
    mount({ kind: "payment", service: svc, client: person });
    await open();
    const sheet = await screen.findByRole("dialog", { name: "Record payment" });
    expect(
      await within(sheet).findByLabelText("Payment amount (USD)"),
    ).toHaveValue("120.00");
    expect(within(sheet).getByLabelText("Receiving account")).toHaveValue(
      checking.id,
    );
    expect(
      within(sheet).getByLabelText("Category for the payment"),
    ).toHaveValue("Services");
  });

  it("an ordinary payment from a client starts with the first account and the Services category too", async () => {
    const first = service({ description: "Logo" });
    server({ services: [first], accounts: [checking, other] });
    mount({ kind: "receipt", client: person });
    await open();
    const sheet = await screen.findByRole("dialog", {
      name: "Record payment from Sam",
    });
    await within(sheet).findByLabelText("Payment amount (USD)");
    expect(within(sheet).getByLabelText("Receiving account")).toHaveValue(
      checking.id,
    );
    expect(
      within(sheet).getByLabelText("Category for the payment"),
    ).toHaveValue("Services");
  });

  it("Duplicate waits while a save is on its way", async () => {
    server({ services: [svc], payments: [saved], hangWrites: true });
    mount({ kind: "payment", service: svc, client: person, payment: saved });
    await open();
    const copy = await screen.findByRole("button", {
      name: "Duplicate payment",
    });
    expect(copy).toBeEnabled();
    await userEvent.click(screen.getByRole("button", { name: "Save payment" }));
    await waitFor(() => expect(copy).toBeDisabled());
  });

  it("Duplicate waits while another action holds the page", async () => {
    server({ services: [svc], payments: [saved] });
    const op: ClientOperation = {
      kind: "payment",
      service: svc,
      client: person,
      payment: saved,
    };
    const view = render(tree(op));
    await open();
    const copy = await screen.findByRole("button", {
      name: "Duplicate payment",
    });
    expect(copy).toBeEnabled();
    view.rerender(tree(op, true, true));
    expect(
      screen.getByRole("button", { name: "Duplicate payment" }),
    ).toBeDisabled();
  });
});
