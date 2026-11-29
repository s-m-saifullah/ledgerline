import { describe, expect, it } from "vitest";
import {
  computeBudgetPositions,
  copyBudgetsSchema,
  previousMonth,
  rolloverStart,
  setBudgetSchema,
} from "./budgets";
import { newId } from "./index";

describe("budget rollover", () => {
  it("steps back across a year boundary", () => {
    expect(previousMonth("2026-01")).toBe("2025-12");
    expect(previousMonth("2026-10")).toBe("2026-09");
  });
  it("carries leftovers forward, overspending as a negative", () => {
    const rows = [
      { month: "2026-08", amount: 10000, rollover: true },
      { month: "2026-09", amount: 10000, rollover: true },
      { month: "2026-10", amount: 10000, rollover: true },
    ];
    const spent = new Map([
      ["2026-08", 4000],
      ["2026-09", 16000],
      ["2026-10", 1000],
    ]);
    const result = computeBudgetPositions(rows, spent);
    expect(result.get("2026-08")).toEqual({
      carriedIn: 0,
      spent: 4000,
      left: 6000,
    });
    expect(result.get("2026-09")?.carriedIn).toBe(6000);
    expect(result.get("2026-09")?.left).toBe(0);
    expect(result.get("2026-10")?.carriedIn).toBe(0);
    expect(result.get("2026-10")?.left).toBe(9000);
  });
  it("carries a negative balance", () => {
    const rows = [
      { month: "2026-09", amount: 5000, rollover: true },
      { month: "2026-10", amount: 5000, rollover: true },
    ];
    const result = computeBudgetPositions(rows, new Map([["2026-09", 8000]]));
    expect(result.get("2026-10")?.carriedIn).toBe(-3000);
    expect(result.get("2026-10")?.left).toBe(2000);
  });
  it("does not carry without the flag or across a gap", () => {
    const rows = [
      { month: "2026-07", amount: 5000, rollover: true },
      { month: "2026-09", amount: 5000, rollover: true },
      { month: "2026-10", amount: 5000, rollover: false },
    ];
    const result = computeBudgetPositions(rows, new Map());
    expect(result.get("2026-09")?.carriedIn).toBe(0);
    expect(result.get("2026-10")?.carriedIn).toBe(0);
  });
});

describe("budget requests", () => {
  const body = {
    categoryId: newId(),
    month: "2026-10",
    amount: { amount: 12000, currency: "USD" },
    rollover: false,
  };
  it("accepts a budget and rejects negatives and other currencies", () => {
    expect(setBudgetSchema.safeParse(body).success).toBe(true);
    expect(
      setBudgetSchema.safeParse({
        ...body,
        amount: { amount: -1, currency: "USD" },
      }).success,
    ).toBe(false);
    expect(
      setBudgetSchema.safeParse({
        ...body,
        amount: { amount: 100, currency: "EUR" },
      }).success,
    ).toBe(false);
    expect(
      setBudgetSchema.safeParse({ ...body, month: "2026-13" }).success,
    ).toBe(false);
  });
  it("needs two different months to copy", () => {
    expect(
      copyBudgetsSchema.safeParse({ fromMonth: "2026-09", toMonth: "2026-09" })
        .success,
    ).toBe(false);
    expect(
      copyBudgetsSchema.safeParse({ fromMonth: "2026-09", toMonth: "2026-10" })
        .success,
    ).toBe(true);
  });
});

describe("where a rollover chain starts", () => {
  const rows = (...spec: [string, boolean][]) =>
    spec.map(([month, rollover]) => ({ month, rollover }));

  it("is the month itself when it has no budget or does not roll over", () => {
    expect(rolloverStart(rows(["2026-08", true]), "2026-09")).toBe("2026-09");
    expect(
      rolloverStart(rows(["2026-08", true], ["2026-09", false]), "2026-09"),
    ).toBe("2026-09");
  });

  it("goes back while each month rolls over and the month before has a budget", () => {
    expect(
      rolloverStart(
        rows(
          ["2026-06", true],
          ["2026-07", true],
          ["2026-08", true],
          ["2026-09", true],
        ),
        "2026-09",
      ),
    ).toBe("2026-06");
    // A month with no budget breaks the chain; a month that does not roll over starts it.
    expect(
      rolloverStart(
        rows(["2026-06", true], ["2026-08", true], ["2026-09", true]),
        "2026-09",
      ),
    ).toBe("2026-08");
    expect(
      rolloverStart(
        rows(
          ["2026-06", true],
          ["2026-07", false],
          ["2026-08", true],
          ["2026-09", true],
        ),
        "2026-09",
      ),
    ).toBe("2026-07");
  });

  it("crosses a year", () => {
    expect(
      rolloverStart(rows(["2025-12", false], ["2026-01", true]), "2026-01"),
    ).toBe("2025-12");
  });

  it("leaves a month's position the same when only the chain's rows and spending are used", () => {
    // Many small cases made from a fixed pattern: every month from 2025-10 to 2026-09, some missing, some not rolling over.
    for (let seed = 1; seed <= 60; seed++) {
      const all: { month: string; amount: number; rollover: boolean }[] = [];
      const spent = new Map<string, number>();
      for (let i = 0; i < 12; i++) {
        const month = `${2025 + Math.floor((9 + i) / 12)}-${String(((9 + i) % 12) + 1).padStart(2, "0")}`;
        if ((seed * (i + 3)) % 7 !== 0)
          all.push({
            month,
            amount: 1000 + ((seed * 131 + i * 17) % 900),
            rollover: (seed + i) % 4 !== 0,
          });
        spent.set(month, (seed * 37 + i * 211) % 1700);
      }
      const target = "2026-09";
      const full = computeBudgetPositions(all, spent).get(target);
      const start = rolloverStart(all, target);
      const part = computeBudgetPositions(
        all.filter((row) => row.month >= start),
        new Map([...spent].filter(([month]) => month >= start)),
      ).get(target);
      expect(part, `seed ${seed}`).toEqual(full);
    }
  });
});
