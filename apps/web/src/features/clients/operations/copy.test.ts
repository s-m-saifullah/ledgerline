import {
  type Account,
  type Category,
  type Contact,
  newId,
  type Receipt,
  type Receivable,
  type ReceivablePayment,
} from "@ledgerline/shared";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { isCopy, settleCopy } from "./copy";
import { type ClientOperation, empty, fieldsFor } from "./types";

beforeEach(() => {
  vi.useFakeTimers();
  vi.setSystemTime(new Date("2026-12-17T12:00:00"));
});
afterEach(() => vi.useRealTimers());

const money = (amount: number, currency = "USD") => ({ amount, currency });
const client = (balances = [money(30000)]) =>
  ({
    id: newId(),
    name: "Sam",
    archivedAt: null,
    openBalances: balances,
  }) as unknown as Contact;
const service = (over: Partial<Receivable> = {}) =>
  ({
    id: newId(),
    contactId: newId(),
    description: "Website work",
    serviceDate: "2026-10-07",
    serviceTime: "09:30",
    dueDate: "2026-11-01",
    amount: money(30000),
    outstanding: money(12000),
    status: "partial",
    ...over,
  }) as unknown as Receivable;
const transaction = (over = {}) => ({
  accountId: "acct",
  categoryId: "cat",
  amount: money(10000),
  date: "2026-10-08",
  time: "14:00",
  note: "Deposit",
  ...over,
});
const tip = (over = {}) => ({
  transactionId: newId(),
  amount: money(500),
  categoryId: "tipcat",
  deletedAt: null,
  ...over,
});
const payment = (over = {}) =>
  ({
    id: newId(),
    amount: money(10000),
    transaction: transaction(),
    tip: null,
    receivable: service(),
    ...over,
  }) as unknown as ReceivablePayment;
const receipt = (over = {}) =>
  ({
    id: newId(),
    amount: money(25000, "EUR"),
    payments: [payment(), payment()],
    ...over,
  }) as unknown as Receipt;

describe("a copy of a service", () => {
  it("keeps the description and the currency of the same client, and nothing else", () => {
    const sam = client();
    const f = fieldsFor({
      kind: "service",
      client: sam,
      from: service({ amount: money(30000, "EUR") }),
    });
    expect(f).toMatchObject({
      contactId: sam.id,
      description: "Website work",
      currency: "EUR",
      amount: "",
      serviceDate: "2026-12-17",
      serviceTime: "",
      dueDate: "",
    });
  });
});

describe("a copy of a payment", () => {
  const sam = client();
  const op = (from: ReceivablePayment): ClientOperation => ({
    kind: "payment",
    service: from.receivable,
    client: sam,
    from,
  });
  it("keeps the account and the category, and starts with no amount, not what is outstanding", () => {
    const f = fieldsFor(op(payment()));
    expect(f).toMatchObject({
      accountId: "acct",
      categoryId: "cat",
      amount: "",
      receivedAmount: "",
      tipAmount: "",
      fxRate: "",
      date: "2026-12-17",
      time: "",
      note: "",
    });
  });
  it("keeps the category of a tip that is still there, and no tip amount", () => {
    expect(fieldsFor(op(payment({ tip: tip() }))).tipCategoryId).toBe("tipcat");
    expect(
      fieldsFor(
        op(payment({ tip: tip({ deletedAt: "2026-11-01T00:00:00Z" }) })),
      ).tipCategoryId,
    ).toBe("");
    expect(fieldsFor(op(payment())).tipCategoryId).toBe("");
  });
  it("an ordinary new payment still starts with what is outstanding, and an edit with its own amount", () => {
    const s = service();
    expect(fieldsFor({ kind: "payment", service: s }).amount).toBe("120.00");
    expect(
      fieldsFor({ kind: "payment", service: s, payment: payment() }).amount,
    ).toBe("100.00");
  });
});

describe("a copy of a receipt", () => {
  const sam = client([money(30000), money(9000, "EUR")]);
  const op = (from: Receipt, who = sam): ClientOperation => ({
    kind: "receipt",
    client: who,
    from,
  });
  it("keeps the currency, the account and the category of its first payment, and starts with no amount", () => {
    const f = fieldsFor(op(receipt()));
    expect(f).toMatchObject({
      receiptCurrency: "EUR",
      accountId: "acct",
      categoryId: "cat",
      amount: "",
      receivedAmount: "",
      tipAmount: "",
      date: "2026-12-17",
      time: "",
      note: "",
    });
  });
  it("keeps the category of a tip on any of its payments that is still there", () => {
    const withTip = receipt({
      payments: [payment(), payment({ tip: tip() })],
    });
    expect(fieldsFor(op(withTip)).tipCategoryId).toBe("tipcat");
    const deleted = receipt({
      payments: [payment({ tip: tip({ deletedAt: "2026-11-01T00:00:00Z" }) })],
    });
    expect(fieldsFor(op(deleted)).tipCategoryId).toBe("");
  });
  it("falls back to what the client owes when they no longer owe in its currency", () => {
    expect(
      fieldsFor(op(receipt(), client([money(30000)]))).receiptCurrency,
    ).toBe("USD");
    expect(
      fieldsFor(op(receipt(), client([money(9000, "EUR")]))).receiptCurrency,
    ).toBe("EUR");
    expect(
      fieldsFor(
        op(receipt({ amount: money(5, "GBP") }), client([money(1, "JPY")])),
      ).receiptCurrency,
    ).toBe("JPY");
  });
});

describe("what makes an operation a copy", () => {
  const sam = client();
  it("is a copy only with a record to copy from", () => {
    expect(isCopy({ kind: "service", client: sam, from: service() })).toBe(
      true,
    );
    expect(
      isCopy({ kind: "payment", service: service(), from: payment() }),
    ).toBe(true);
    expect(isCopy({ kind: "receipt", client: sam, from: receipt() })).toBe(
      true,
    );
    expect(isCopy({ kind: "service", client: sam })).toBe(false);
    expect(isCopy({ kind: "service", client: sam, service: service() })).toBe(
      false,
    );
    expect(
      isCopy({ kind: "payment", service: service(), payment: payment() }),
    ).toBe(false);
    expect(isCopy({ kind: "receipt", client: sam, receipt: receipt() })).toBe(
      false,
    );
    expect(isCopy({ kind: "contact" })).toBe(false);
    expect(isCopy(null)).toBe(false);
  });
});

describe("settling a copy against the latest accounts and categories", () => {
  const acct = (over = {}) =>
    ({ id: "acct", archivedAt: null, ...over }) as unknown as Account;
  const cat = (id: string, over = {}) =>
    ({
      id,
      kind: "income",
      archivedAt: null,
      parentId: null,
      ...over,
    }) as unknown as Category;
  const values = {
    ...empty(),
    accountId: "acct",
    categoryId: "cat",
    tipCategoryId: "tipcat",
    amount: "",
    note: "kept as given",
  };
  const settle = (accounts: Account[], categories: Category[]) =>
    settleCopy(values, accounts, categories);
  it("keeps what is still usable and touches nothing else", () => {
    expect(settle([acct()], [cat("cat"), cat("tipcat")])).toEqual(values);
  });
  it("leaves an archived or missing account empty", () => {
    const cats = [cat("cat"), cat("tipcat")];
    expect(
      settle([acct({ archivedAt: "2026-11-01T00:00:00Z" })], cats).accountId,
    ).toBe("");
    expect(settle([], cats).accountId).toBe("");
  });
  it("leaves a category that is archived, missing or not income empty", () => {
    const accounts = [acct()];
    expect(
      settle(accounts, [
        cat("cat", { archivedAt: "2026-11-01T00:00:00Z" }),
        cat("tipcat"),
      ]).categoryId,
    ).toBe("");
    expect(settle(accounts, [cat("tipcat")]).categoryId).toBe("");
    expect(
      settle(accounts, [cat("cat", { kind: "expense" }), cat("tipcat")])
        .categoryId,
    ).toBe("");
  });
  it("treats the tip category the same way, apart from the payment's", () => {
    const accounts = [acct()];
    const out = settle(accounts, [
      cat("cat"),
      cat("tipcat", { kind: "expense" }),
    ]);
    expect(out.tipCategoryId).toBe("");
    expect(out.categoryId).toBe("cat");
    expect(
      settle(accounts, [
        cat("cat", { archivedAt: "2026-11-01T00:00:00Z" }),
        cat("tipcat"),
      ]).tipCategoryId,
    ).toBe("tipcat");
  });
});
