import {
  type Account,
  type CreateTransaction,
  createTransactionSchema,
  currencyDigits,
  type Transaction,
} from "@ledgerline/shared";
import { z } from "zod";
import { typedMinor } from "./amount-input";
import { cleanAmountText, decimalFromCents } from "./money";
import { localToday } from "./time";

/**
 * Balance corrections on the web (ADR 0059). One small form serves both sheets: "Update balance", where the typed
 * amount is the balance the account really has and the entry saved is the difference, and the sheet that edits a
 * saved correction, where the typed amount is the difference itself. The direction picks the sign in both.
 */
export const correctionFormSchema = z
  .object({
    currency: createTransactionSchema.shape.amount.shape.currency,
    direction: z.enum(["positive", "negative"]),
    amount: z.string().trim().transform(cleanAmountText),
    date: createTransactionSchema.shape.date,
    note: z.string().trim().max(2000),
  })
  .superRefine((values, ctx) => {
    if (signedMinor(values) === null)
      ctx.addIssue({
        code: "custom",
        path: ["amount"],
        message: amountMessage(values.currency),
      });
  });
export type CorrectionFormValues = z.infer<typeof correctionFormSchema>;

function amountMessage(currency: string) {
  const digits = currencyDigits(currency);
  return digits === 0
    ? "Enter a whole amount, within the supported range."
    : `Enter an amount with up to ${digits === 2 ? "two" : digits} decimal places, within the supported range.`;
}

/** What was typed as signed minor units (the direction decides the sign), or null while it is not one amount. */
export function signedMinor(values: {
  currency: string;
  direction: "positive" | "negative";
  amount: string;
}): number | null {
  const digits = currencyDigits(values.currency);
  const text = cleanAmountText(values.amount);
  const pattern =
    digits === 0 ? /^\d+$/ : new RegExp(`^\\d+(?:\\.\\d{1,${digits}})?$`);
  if (!pattern.test(text)) return null;
  try {
    const minor = typedMinor(text, digits);
    // Zero stays 0 (not -0) whichever way the direction points.
    return values.direction === "negative" && minor !== 0 ? -minor : minor;
  } catch {
    return null;
  }
}

/**
 * What the correction would be for the balance typed: the real balance minus the one Ledgerline holds. Null while
 * the typed amount is not valid, or when the difference is too large to keep exactly.
 */
export function difference(
  values: Parameters<typeof signedMinor>[0],
  balance: number,
): number | null {
  const real = signedMinor(values);
  if (real === null) return null;
  const gap = real - balance;
  return Number.isSafeInteger(gap) ? gap : null;
}

/** A new, empty Update balance form: the direction starts where the balance is (owed or not), the date on today. */
export function updateBalanceDefaults(
  account: Account,
  today = localToday(),
): CorrectionFormValues {
  return {
    currency: account.currency,
    direction: account.balance.amount < 0 ? "negative" : "positive",
    amount: "",
    date: today,
    note: "",
  };
}

/** The entry that closes the gap, or null when there is none to close (the balances already match). */
export function updateBalanceBody(
  account: Account,
  values: CorrectionFormValues,
): CreateTransaction | null {
  const gap = difference(values, account.balance.amount);
  if (gap === null || gap === 0) return null;
  return correctionBody(account.id, account.currency, gap, values);
}

function correctionBody(
  accountId: string,
  currency: string,
  amount: number,
  values: Pick<CorrectionFormValues, "date" | "note">,
): CreateTransaction {
  return createTransactionSchema.parse({
    accountId,
    categoryId: null,
    kind: "adjustment",
    date: values.date,
    amount: { amount, currency },
    note: values.note === "" ? null : values.note,
  });
}

/** The edit sheet's values: the saved difference as a direction and an amount. */
export function correctionEditDefaults(
  transaction: Transaction,
): CorrectionFormValues {
  const { amount, currency } = transaction.amount;
  return {
    currency,
    direction: amount < 0 ? "negative" : "positive",
    amount: decimalFromCents(Math.abs(amount), currencyDigits(currency)),
    date: transaction.date,
    note: transaction.note ?? "",
  };
}

/** The saved correction with the edit applied (the account, and so the currency, stay). */
export function correctionEditBody(
  transaction: Transaction,
  values: CorrectionFormValues,
): CreateTransaction {
  const amount = signedMinor(values);
  if (amount === null || amount === 0)
    throw new Error("A correction needs an amount.");
  return correctionBody(
    transaction.accountId,
    transaction.amount.currency,
    amount,
    values,
  );
}
