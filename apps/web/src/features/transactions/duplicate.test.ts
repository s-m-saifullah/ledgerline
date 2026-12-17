import {
  type Account,
  type Category,
  newId,
  type Transaction,
  type Transfer,
} from "@ledgerline/shared";
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { category, ledgerId } from "../../test-support/category-fixtures";
import {
  duplicateTransactionValues,
  duplicateTransferValues,
} from "./duplicate";

const account = (name: string, overrides: Partial<Account> = {}) =>
  ({
    id: newId(),
    ledgerId,
    name,
    currency: "USD",
    archivedAt: null,
    ...overrides,
  }) as Account;
const bank = account("Bank");
const cash = account("Cash");
const food = category("Food");
const fuel = category("Fuel");
const salary = category("Salary", { kind: "income" });
const fees = category("Bank fees");
const bonuses = category("Bonuses", { kind: "income" });
const categories: Category[] = [food, fuel, salary, fees, bonuses];
const tag = (name: string, archived = false) => ({
  id: newId(),
  name,
  archived,
});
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
  version: 3,
  createdAt: "2026-10-07T00:00:00Z",
  updatedAt: "2026-10-07T00:00:00Z",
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
  fee: null,
  tags: [],
  date: "2026-10-07",
  time: "09:05",
  note: "rent top-up",
  version: 2,
  createdAt: "2026-10-07T00:00:00Z",
  updatedAt: "2026-10-07T00:00:00Z",
};
const withFee = (over: Partial<NonNullable<Transfer["fee"]>> = {}) => ({
  transactionId: newId(),
  amount: { amount: -250, currency: "USD" },
  categoryId: fees.id,
  deletedAt: null,
  ...over,
});
const withBonus = (over: Partial<NonNullable<Transfer["bonus"]>> = {}) => ({
  transactionId: newId(),
  amount: { amount: 100, currency: "USD" },
  categoryId: bonuses.id,
  deletedAt: null,
  ...over,
});

beforeEach(() => {
  vi.useFakeTimers();
  vi.setSystemTime(new Date("2026-12-17T12:00:00"));
});
afterEach(() => vi.useRealTimers());

it("copies kind, account, category and payee of a transaction, and nothing about its amount, date, time, status or note", () => {
  const values = duplicateTransactionValues(
    { ...expense, fxRate: "1.25" },
    [bank, cash],
    categories,
  );
  expect(values).toMatchObject({
    kind: "expense",
    accountId: bank.id,
    currency: "USD",
    categoryId: food.id,
    payee: "Corner Shop",
    splitEnabled: false,
    splits: [],
    tagIds: [],
  });
  expect(values.amount).toBe("");
  expect(values.fxRate).toBe("");
  expect(values.date).toBe("2026-12-17");
  expect(values.time).toBe("");
  expect(values.status).toBe("cleared");
  expect(values.note).toBe("");
});

it("copies an income's kind and category", () => {
  const values = duplicateTransactionValues(
    {
      ...expense,
      kind: "income",
      categoryId: salary.id,
      amount: { amount: 9900, currency: "USD" },
    },
    [bank],
    categories,
  );
  expect(values).toMatchObject({ kind: "income", categoryId: salary.id });
});

it("keeps the tags that are still in use and drops an archived one", () => {
  const kept = tag("Trip");
  const values = duplicateTransactionValues(
    { ...expense, tags: [kept, tag("Old", true)] },
    [bank],
    categories,
  );
  expect(values.tagIds).toEqual([kept.id]);
});

it("keeps every split line's category with an empty amount and no id, and the transaction's own category empty", () => {
  const values = duplicateTransactionValues(
    {
      ...expense,
      categoryId: null,
      isSplit: true,
      splits: [
        {
          id: newId(),
          categoryId: food.id,
          amount: { amount: -1000, currency: "USD" },
          note: "milk",
        },
        {
          id: newId(),
          categoryId: fuel.id,
          amount: { amount: -234, currency: "USD" },
          note: null,
        },
      ],
    } as Transaction,
    [bank],
    categories,
  );
  expect(values.splitEnabled).toBe(true);
  expect(values.categoryId).toBe("");
  expect(values.splits).toEqual([
    { categoryId: food.id, amount: "", note: "" },
    { categoryId: fuel.id, amount: "", note: "" },
  ]);
});

it("leaves an archived account and an archived or missing category empty", () => {
  const gone = category("Gone", { archivedAt: "2026-11-01T00:00:00Z" });
  const archived = account("Old bank", {
    archivedAt: "2026-11-01T00:00:00Z",
  });
  const values = duplicateTransactionValues(
    { ...expense, accountId: archived.id, categoryId: gone.id },
    [archived, bank],
    [...categories, gone],
  );
  expect(values.accountId).toBe("");
  expect(values.categoryId).toBe("");
  const missing = duplicateTransactionValues(
    { ...expense, categoryId: newId() },
    [bank],
    categories,
  );
  expect(missing.categoryId).toBe("");
});

it("leaves an archived or missing split category empty", () => {
  const gone = category("Gone", { archivedAt: "2026-11-01T00:00:00Z" });
  const values = duplicateTransactionValues(
    {
      ...expense,
      categoryId: null,
      isSplit: true,
      splits: [
        {
          id: newId(),
          categoryId: gone.id,
          amount: { amount: -600, currency: "USD" },
          note: null,
        },
        {
          id: newId(),
          categoryId: food.id,
          amount: { amount: -634, currency: "USD" },
          note: null,
        },
      ],
    } as Transaction,
    [bank],
    [...categories, gone],
  );
  expect(values.splits?.map((line) => line.categoryId)).toEqual(["", food.id]);
});

it("keeps the currency of a foreign account", () => {
  const euro = account("Euro", { currency: "EUR" });
  const values = duplicateTransactionValues(
    {
      ...expense,
      accountId: euro.id,
      amount: { amount: -500, currency: "EUR" },
    },
    [euro],
    categories,
  );
  expect(values.currency).toBe("EUR");
});

it("copies a transfer's accounts and tags and nothing about its amounts, date, time or note", () => {
  const kept = tag("Trip");
  const values = duplicateTransferValues(
    { ...transfer, tags: [kept, tag("Old", true)] },
    [bank, cash],
    categories,
  );
  expect(values).toMatchObject({
    fromAccountId: bank.id,
    toAccountId: cash.id,
    tagIds: [kept.id],
    bonusOn: false,
    feeText: "",
    feeCategoryId: "",
    bonusAmount: "",
    bonusCategoryId: "",
  });
  expect(values.amount).toBe("");
  expect(values.receivedAmount).toBe("");
  expect(values.fxRate).toBe("");
  expect(values.date).toBe("2026-12-17");
  expect(values.time).toBe("");
  expect(values.note).toBe("");
});

it("copies a transfer's fee as a fixed amount with its category", () => {
  const values = duplicateTransferValues(
    { ...transfer, fee: withFee() },
    [bank, cash],
    categories,
  );
  expect(values.feeText).toBe("2.50");
  expect(values.feeCategoryId).toBe(fees.id);
});

it("copies a transfer's bonus: the switch on, its amount and its category", () => {
  const values = duplicateTransferValues(
    { ...transfer, bonus: withBonus() },
    [bank, cash],
    categories,
  );
  expect(values.bonusOn).toBe(true);
  expect(values.bonusAmount).toBe("1.00");
  expect(values.bonusCategoryId).toBe(bonuses.id);
});

it("does not copy a fee or a bonus that was deleted", () => {
  const values = duplicateTransferValues(
    {
      ...transfer,
      fee: withFee({ deletedAt: "2026-11-01T00:00:00Z" }),
      bonus: withBonus({ deletedAt: "2026-11-01T00:00:00Z" }),
    },
    [bank, cash],
    categories,
  );
  expect(values).toMatchObject({
    feeText: "",
    feeCategoryId: "",
    bonusOn: false,
    bonusAmount: "",
    bonusCategoryId: "",
  });
});

it("leaves an archived account and an unusable fee or bonus category empty, keeping the amounts", () => {
  const archived = account("Old bank", {
    archivedAt: "2026-11-01T00:00:00Z",
  });
  const goneFee = category("Gone fee", { archivedAt: "2026-11-01T00:00:00Z" });
  const values = duplicateTransferValues(
    {
      ...transfer,
      fromAccountId: archived.id,
      fee: withFee({ categoryId: goneFee.id }),
      bonus: withBonus({ categoryId: newId() }),
    },
    [archived, bank, cash],
    [...categories, goneFee],
  );
  expect(values.fromAccountId).toBe("");
  expect(values.toAccountId).toBe(cash.id);
  expect(values.feeText).toBe("2.50");
  expect(values.feeCategoryId).toBe("");
  expect(values.bonusOn).toBe(true);
  expect(values.bonusAmount).toBe("1.00");
  expect(values.bonusCategoryId).toBe("");
});

it("reads a fee and a bonus in each side's own number of decimals", () => {
  const yen = account("Yen", { currency: "JPY" });
  const dinar = account("Dinar", { currency: "KWD" });
  const values = duplicateTransferValues(
    {
      ...transfer,
      fromAccountId: yen.id,
      toAccountId: dinar.id,
      amount: { amount: 5000, currency: "JPY" },
      receivedAmount: { amount: 5000, currency: "KWD" },
      fee: withFee({ amount: { amount: -300, currency: "JPY" } }),
      bonus: withBonus({ amount: { amount: 1500, currency: "KWD" } }),
    },
    [yen, dinar],
    categories,
  );
  expect(values.feeText).toBe("300");
  expect(values.bonusAmount).toBe("1.500");
});
