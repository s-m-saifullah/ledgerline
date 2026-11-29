import { v7 } from "uuid";
import { calendarDateSchema, type Money, moneySchema } from "./contracts";

export * from "./accounts";
export * from "./budgets";
export * from "./categories";
export * from "./contracts";
export * from "./csv-parse";
export * from "./currency";
export * from "./date-ranges";
export * from "./dates";
export * from "./exports";
export * from "./me";
export * from "./sessions";
export * from "./sync";
export * from "./tags";
export * from "./transactions";
export * from "./users";

export const newId = v7;

/** Parse decimal text without ever rounding through floating-point arithmetic. */
export function parseMinorUnits(value: string, decimals = 2): number {
  if (!Number.isInteger(decimals) || decimals < 0 || decimals > 6)
    throw new RangeError("Invalid decimal precision");
  const match = /^(-?)(\d+)(?:\.(\d+))?$/.exec(value.trim());
  if (!match) throw new Error("Invalid amount");
  const fraction = match[3] ?? "";
  if (fraction.length > decimals) throw new Error("Too many decimal places");
  const amount =
    BigInt(match[2] ?? "0") * 10n ** BigInt(decimals) +
    BigInt(fraction.padEnd(decimals, "0") || "0");
  const signed = match[1] ? -amount : amount;
  if (
    signed > BigInt(Number.MAX_SAFE_INTEGER) ||
    signed < BigInt(Number.MIN_SAFE_INTEGER)
  )
    throw new RangeError("Amount exceeds safe integer range");
  return Number(signed);
}

/** Decimal text for an integer in minor units ("1250" with 2 decimals is "12.50"), by integer math. */
export function formatMinorUnits(amount: number, decimals = 2): string {
  if (!Number.isSafeInteger(amount))
    throw new RangeError("Amount must be a safe integer");
  if (!Number.isInteger(decimals) || decimals < 0 || decimals > 6)
    throw new RangeError("Invalid decimal precision");
  const units = BigInt(amount);
  const magnitude = units < 0n ? -units : units;
  const scale = 10n ** BigInt(decimals);
  const whole = String(magnitude / scale);
  const fraction = String(magnitude % scale).padStart(decimals, "0");
  return `${units < 0n ? "-" : ""}${whole}${decimals ? `.${fraction}` : ""}`;
}

export function addMoney(a: Money, b: Money): Money {
  moneySchema.parse(a);
  moneySchema.parse(b);
  if (a.currency !== b.currency) throw new Error("Currency mismatch");
  return moneySchema.parse({
    amount: a.amount + b.amount,
    currency: a.currency,
  });
}

export function isoDate(value: string): string {
  return calendarDateSchema.parse(value);
}

export * from "./home";
export * from "./imports";
export * from "./loans";
export * from "./receipts";
export * from "./receivables";
export * from "./recurring";
export * from "./reports";
export * from "./transfers";
export * from "./typed";
