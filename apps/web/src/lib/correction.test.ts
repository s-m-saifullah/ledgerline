import { type Account, newId, type Transaction } from "@ledgerline/shared";
import { describe, expect, it } from "vitest";
import {
  type CorrectionFormValues,
  correctionEditBody,
  correctionEditDefaults,
  correctionFormSchema,
  difference,
  signedMinor,
  updateBalanceBody,
  updateBalanceDefaults,
} from "./correction";

const account = (balance: number, currency = "USD"): Account => ({
  id: newId(),
  ledgerId: newId(),
  name: "Checking",
  type: "bank",
  currency,
  openingBalance: { amount: 0, currency },
  inboundBonusBps: null,
  bonusCategoryId: null,
  feeCategoryId: null,
  defaultFee: null,
  contactId: null,
  balance: { amount: balance, currency },
  archivedAt: null,
  version: 1,
  createdAt: "2026-10-06T00:00:00.000Z",
  updatedAt: "2026-10-06T00:00:00.000Z",
});
const values = (
  over: Partial<CorrectionFormValues> = {},
): CorrectionFormValues => ({
  currency: "USD",
  direction: "positive" as const,
  amount: "100.00",
  date: "2026-10-07",
  note: "",
  ...over,
});
const saved = (amount: number, note: string | null = null) =>
  ({
    id: newId(),
    ledgerId: newId(),
    accountId: newId(),
    categoryId: null,
    kind: "adjustment",
    date: "2026-10-07",
    time: null,
    amount: { amount, currency: "USD" },
    status: "cleared",
    payee: null,
    note,
    version: 1,
  }) as unknown as Transaction;

describe("what was typed as a signed amount", () => {
  it("reads money as it is meant, with the direction as the sign", () => {
    expect(signedMinor(values())).toBe(10000);
    expect(signedMinor(values({ direction: "negative" }))).toBe(-10000);
    expect(signedMinor(values({ amount: "$1,234.5" }))).toBe(123450);
    expect(signedMinor(values({ amount: ".8" }))).toBe(80);
    expect(signedMinor(values({ amount: "8." }))).toBe(800);
    expect(signedMinor(values({ amount: "0" }))).toBe(0);
    expect(signedMinor(values({ amount: "0", direction: "negative" }))).toBe(0);
  });
  it("is null for text that is not one amount in the currency", () => {
    for (const amount of ["", "abc", "1.234", "-5", "1e3", "12.3.4"])
      expect(signedMinor(values({ amount })), amount).toBeNull();
    expect(signedMinor(values({ currency: "JPY", amount: "10.5" }))).toBeNull();
    expect(signedMinor(values({ currency: "JPY", amount: "10" }))).toBe(10);
    expect(signedMinor(values({ amount: "99999999999999999" }))).toBeNull();
  });
});

describe("the difference to close", () => {
  it("is the real balance minus Ledgerline's", () => {
    expect(difference(values({ amount: "150.00" }), 10000)).toBe(5000);
    expect(difference(values({ amount: "80.00" }), 10000)).toBe(-2000);
    expect(difference(values({ amount: "100.00" }), 10000)).toBe(0);
  });
  it("works across zero, for an account that is owed", () => {
    expect(
      difference(values({ amount: "20.00", direction: "negative" }), -5000),
    ).toBe(-(2000 - 5000)); // owed 20.00 now, owed 50.00 before: 30.00 less owed
    expect(difference(values({ amount: "5.00" }), -2000)).toBe(2500);
    expect(difference(values({ amount: "0" }), 4250)).toBe(-4250);
  });
  it("is null while the amount is not valid or the gap is not exact", () => {
    expect(difference(values({ amount: "" }), 100)).toBeNull();
    expect(
      difference(
        values({ amount: "90071992547409.91", direction: "positive" }),
        -9007199254740991,
      ),
    ).toBeNull();
  });
});

describe("the Update balance entry", () => {
  it("starts empty, today, in the direction of the balance", () => {
    expect(updateBalanceDefaults(account(500), "2026-10-07")).toEqual({
      currency: "USD",
      direction: "positive",
      amount: "",
      date: "2026-10-07",
      note: "",
    });
    expect(updateBalanceDefaults(account(-500), "2026-10-07").direction).toBe(
      "negative",
    );
    expect(updateBalanceDefaults(account(0), "2026-10-07").direction).toBe(
      "positive",
    );
  });
  it("is one correction for the gap, with no category", () => {
    const checking = account(10000);
    const body = updateBalanceBody(
      checking,
      values({ amount: "142.50", note: "Counted the till" }),
    );
    expect(body).toMatchObject({
      accountId: checking.id,
      categoryId: null,
      kind: "adjustment",
      date: "2026-10-07",
      amount: { amount: 4250, currency: "USD" },
      note: "Counted the till",
      status: "cleared",
      payee: null,
    });
    expect(
      updateBalanceBody(checking, values({ amount: "60.00" }))?.amount.amount,
    ).toBe(-4000);
  });
  it("leaves an empty note out as null, and keeps the account's currency", () => {
    const euros = account(10000, "EUR");
    const body = updateBalanceBody(
      euros,
      values({ currency: "EUR", amount: "1" }),
    );
    expect(body?.note).toBeNull();
    expect(body?.amount.currency).toBe("EUR");
  });
  it("is nothing when the balances already match or the amount is not valid", () => {
    expect(updateBalanceBody(account(10000), values())).toBeNull();
    expect(
      updateBalanceBody(account(10000), values({ amount: "x" })),
    ).toBeNull();
  });
});

describe("the form's own checks", () => {
  it("accepts a valid form and refuses a bad amount or date, and a long note", () => {
    expect(correctionFormSchema.safeParse(values()).success).toBe(true);
    for (const bad of [
      values({ amount: "" }),
      values({ amount: "1.234" }),
      values({ date: "2026-02-30" }),
      values({ date: "" }),
      values({ note: "x".repeat(2001) }),
    ])
      expect(correctionFormSchema.safeParse(bad).success).toBe(false);
  });
});

describe("editing a saved correction", () => {
  it("shows the saved difference as a direction and an amount", () => {
    expect(correctionEditDefaults(saved(4250, "Counted"))).toEqual({
      currency: "USD",
      direction: "positive",
      amount: "42.50",
      date: "2026-10-07",
      note: "Counted",
    });
    expect(correctionEditDefaults(saved(-100)).direction).toBe("negative");
    expect(correctionEditDefaults(saved(-100)).amount).toBe("1.00");
  });
  it("keeps the saved correction's own currency, not the base one", () => {
    const euros = {
      ...saved(4250),
      amount: { amount: 4250, currency: "EUR" },
    } as Transaction;
    expect(
      correctionEditBody(euros, values({ currency: "EUR", amount: "3" }))
        .amount,
    ).toEqual({ amount: 300, currency: "EUR" });
    expect(correctionEditDefaults(euros).currency).toBe("EUR");
  });
  it("saves the edited difference on the same account and currency, never zero", () => {
    const row = saved(4250);
    const body = correctionEditBody(
      row,
      values({ direction: "negative", amount: "3.00", note: "" }),
    );
    expect(body).toMatchObject({
      accountId: row.accountId,
      kind: "adjustment",
      categoryId: null,
      amount: { amount: -300, currency: "USD" },
      note: null,
    });
    expect(() => correctionEditBody(row, values({ amount: "0" }))).toThrow();
    expect(() => correctionEditBody(row, values({ amount: "" }))).toThrow();
  });
});
