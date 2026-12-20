import { describe, expect, it } from "vitest";
import { newId } from "./index";
import {
  createTransactionSchema,
  transactionCursorSchema,
  transactionListQuerySchema,
  updateTransactionSchema,
} from "./transactions";

const input = {
  accountId: newId(),
  categoryId: newId(),
  kind: "expense",
  date: "2024-02-29",
  amount: { amount: -29, currency: "USD" },
};
describe("transaction contracts", () => {
  it("sets cleared/default empty text and preserves exact signed cents", () => {
    expect(createTransactionSchema.parse(input)).toMatchObject({
      status: "cleared",
      payee: null,
      note: null,
      amount: { amount: -29, currency: "USD" },
    });
    for (const amount of [Number.MIN_SAFE_INTEGER, Number.MAX_SAFE_INTEGER])
      expect(
        createTransactionSchema.parse({
          ...input,
          kind: amount < 0 ? "expense" : "income",
          amount: { amount, currency: "USD" },
        }).amount.amount,
      ).toBe(amount);
  });
  it("rejects zero, wrong signs, floats, unknown currency and invalid calendar dates", () => {
    for (const changes of [
      { amount: { amount: 0, currency: "USD" } },
      { kind: "income" },
      { amount: { amount: -1.1, currency: "USD" } },
      { amount: { amount: -29, currency: "ZZZ" } },
      { date: "2025-02-29" },
      { date: "0000-01-01" },
      { fxRate: 1 },
      { fxRate: "0" },
      { fxRate: "1e3" },
      { transferId: newId() },
    ])
      expect(
        createTransactionSchema.safeParse({ ...input, ...changes }).success,
      ).toBe(false);
  });
  it("accepts a balance correction of either sign and refuses what it cannot have (ADR 0059)", () => {
    const correction = {
      accountId: newId(),
      categoryId: null,
      kind: "adjustment",
      date: "2026-10-07",
      amount: { amount: 4250, currency: "USD" },
    };
    expect(createTransactionSchema.parse(correction)).toMatchObject({
      kind: "adjustment",
      categoryId: null,
      status: "cleared",
      payee: null,
    });
    expect(
      createTransactionSchema.safeParse({
        ...correction,
        amount: { amount: -1, currency: "USD" },
      }).success,
    ).toBe(true);
    const refused = [
      { amount: { amount: 0, currency: "USD" } },
      { categoryId: newId() },
      { payee: "Shop" },
      { time: "09:30" },
      { status: "pending" },
      { tagIds: [newId()] },
      {
        splits: [
          { categoryId: newId(), amount: { amount: 1, currency: "USD" } },
          { categoryId: newId(), amount: { amount: 2, currency: "USD" } },
        ],
        amount: { amount: 3, currency: "USD" },
      },
    ];
    for (const over of refused)
      expect(
        createTransactionSchema.safeParse({ ...correction, ...over }).success,
        JSON.stringify(over),
      ).toBe(false);
    // An empty tag list and a null time say the same as leaving them out.
    expect(
      createTransactionSchema.safeParse({
        ...correction,
        tagIds: [],
        time: null,
      }).success,
    ).toBe(true);
  });
  it("accepts a foreign-currency entry and an exact manual rate", () => {
    const parsed = createTransactionSchema.parse({
      ...input,
      amount: { amount: -29, currency: "BDT" },
      fxRate: "0.00812",
    });
    expect(parsed.amount.currency).toBe("BDT");
    expect(parsed.fxRate).toBe("0.00812");
    expect(createTransactionSchema.parse(input).fxRate).toBeUndefined();
  });
  it("accepts optional local minute precision and explicit clears, rejecting timestamps and invalid times", () => {
    for (const time of ["00:00", "12:34", "23:59", null]) {
      expect(createTransactionSchema.parse({ ...input, time }).time).toBe(time);
      expect(
        updateTransactionSchema.parse({ time, expectedVersion: 1 }).time,
      ).toBe(time);
    }
    for (const time of [
      "",
      "24:00",
      "12:60",
      "9:05",
      "12:34:56",
      "12:34Z",
      "12:34\n",
      "2026-10-07T12:34:00Z",
    ])
      expect(
        createTransactionSchema.safeParse({ ...input, time }).success,
      ).toBe(false);
  });
  it("requires a real partial change, preserves nullable clears and bounds versions", () => {
    expect(
      updateTransactionSchema.parse({ note: null, expectedVersion: 1 }),
    ).toEqual({ note: null, expectedVersion: 1 });
    for (const body of [
      { expectedVersion: 1 },
      { note: "Edit" },
      { note: "Edit", expectedVersion: 2147483648 },
    ])
      expect(updateTransactionSchema.safeParse(body).success).toBe(false);
  });
  it("validates self-contained date/UUID cursors and inclusive ordered date ranges", () => {
    expect(transactionCursorSchema.parse(`2024-02-29_${newId()}`)).toContain(
      "2024-02-29_",
    );
    expect(
      transactionCursorSchema.safeParse(`2025-02-29_${newId()}`).success,
    ).toBe(false);
    expect(
      transactionListQuerySchema.parse({ from: "2026-10-07", to: "2026-10-07" })
        .limit,
    ).toBe(50);
    expect(
      transactionListQuerySchema.safeParse({
        from: "2026-10-08",
        to: "2026-10-07",
      }).success,
    ).toBe(false);
  });
});

it("validates exact split sums at safe integer boundaries without intermediate floating-point arithmetic", () => {
  const body = {
    ...input,
    categoryId: null,
    amount: { amount: Number.MIN_SAFE_INTEGER, currency: "USD" },
    splits: [
      { categoryId: newId(), amount: { amount: -23, currency: "USD" } },
      {
        categoryId: newId(),
        amount: { amount: Number.MIN_SAFE_INTEGER + 23, currency: "USD" },
      },
    ],
  };
  expect(createTransactionSchema.parse(body).splits).toHaveLength(2);
  expect(
    createTransactionSchema.safeParse({
      ...body,
      amount: { amount: Number.MIN_SAFE_INTEGER + 1, currency: "USD" },
    }).success,
  ).toBe(false);
});
it("says transaction, never entry, in the messages a person can read about a split", () => {
  const messages = (body: unknown) => {
    const result = createTransactionSchema.safeParse(body);
    return result.success ? [] : result.error.issues.map((i) => i.message);
  };
  const line = (amount: number, currency = "USD") => ({
    categoryId: newId(),
    amount: { amount, currency },
  });
  expect(
    messages({ ...input, categoryId: newId(), splits: [line(-10), line(-19)] }),
  ).toContain("Split transactions have no parent category.");
  expect(
    messages({ ...input, categoryId: null, splits: [line(10), line(-39)] }),
  ).toContain(
    "Every line must have the transaction's direction and a nonzero amount.",
  );
  expect(
    messages({
      ...input,
      categoryId: null,
      splits: [line(-10), line(-19, "EUR")],
    }),
  ).toContain("Every line must use the transaction's currency.");
});
it("rejects invalid split directions, duplicate IDs and invalid category allocation shapes", () => {
  const id = newId();
  const lines = [
    { id, categoryId: newId(), amount: { amount: -10, currency: "USD" } },
    { id, categoryId: newId(), amount: { amount: -19, currency: "USD" } },
  ];
  expect(
    createTransactionSchema.safeParse({
      ...input,
      categoryId: null,
      splits: lines,
    }).success,
  ).toBe(false);
  expect(
    createTransactionSchema.safeParse({
      ...input,
      categoryId: null,
      splits: lines.slice(0, 1),
    }).success,
  ).toBe(false);
  expect(
    createTransactionSchema.safeParse({ ...input, categoryId: null }).success,
  ).toBe(false);
  expect(
    createTransactionSchema.safeParse({
      ...input,
      splits: lines.map(({ id: _, ...line }) => line),
    }).success,
  ).toBe(false);
});
