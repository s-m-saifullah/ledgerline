import {
  type Account,
  createTransactionSchema,
  currencyDigits,
  currencySchema,
  idSchema,
  rateSchema,
  type Transaction,
  tagIdsSchema,
  transactionKindSchema,
  transactionStatusSchema,
  transactionTimeSchema,
} from "@ledgerline/shared";
import { z } from "zod";
import {
  amountMessage,
  isPositiveAmount,
  typedMinor,
} from "../../lib/amount-input";
import { cleanAmountText, decimalFromCents } from "../../lib/money";
import { localToday } from "../../lib/time";
export const transactionFormSchema = z
  .object({
    amount: z.string().trim().transform(cleanAmountText),
    // The chosen account's currency, and a rate set by hand ("" means use the stored rate).
    currency: currencySchema,
    fxRate: z.string(),
    accountId: idSchema,
    categoryId: z.string(),
    splitEnabled: z.boolean().optional(),
    splits: z
      .array(
        z.object({
          id: idSchema.optional(),
          categoryId: z.string(),
          amount: z.string(),
          note: z.string().trim().max(2000),
        }),
      )
      .optional(),
    kind: transactionKindSchema,
    date: createTransactionSchema.shape.date,
    time: z.union([z.literal(""), transactionTimeSchema]),
    status: transactionStatusSchema,
    payee: z.string().trim().max(200),
    note: z.string().trim().max(2000),
    tagIds: tagIdsSchema,
  })
  .superRefine((values, ctx) => {
    const digits = currencyDigits(values.currency);
    const valid = (text: string) => isPositiveAmount(text, values.currency);
    if (!valid(values.amount))
      ctx.addIssue({
        code: "custom",
        path: ["amount"],
        message: amountMessage(values.currency),
      });
    if (values.fxRate !== "" && !rateSchema.safeParse(values.fxRate).success)
      ctx.addIssue({
        code: "custom",
        path: ["fxRate"],
        message: "Enter a valid exchange rate.",
      });
    if (!values.splitEnabled) {
      if (!idSchema.safeParse(values.categoryId).success)
        ctx.addIssue({
          code: "custom",
          path: ["categoryId"],
          message: "Choose a category.",
        });
      return;
    }
    const lines = values.splits ?? [];
    if (lines.length < 2 || lines.length > 50)
      ctx.addIssue({
        code: "custom",
        path: ["splits"],
        message: "Use 2–50 split lines.",
      });
    let total = 0n;
    for (const [index, line] of lines.entries()) {
      if (!idSchema.safeParse(line.categoryId).success)
        ctx.addIssue({
          code: "custom",
          path: ["splits", index, "categoryId"],
          message: "Choose a category.",
        });
      const text = cleanAmountText(line.amount);
      if (valid(text)) total += BigInt(typedMinor(text, digits));
      else
        ctx.addIssue({
          code: "custom",
          path: ["splits", index, "amount"],
          message: `Enter a positive exact ${values.currency} amount.`,
        });
    }
    try {
      if (total !== BigInt(typedMinor(values.amount, digits)))
        ctx.addIssue({
          code: "custom",
          path: ["splits"],
          message: "Split lines must total the transaction exactly.",
        });
    } catch {
      /* Main amount reports its own error. */
    }
  });
export type TransactionFormValues = z.infer<typeof transactionFormSchema>;
export function transactionBody(values: TransactionFormValues) {
  const parsed = transactionFormSchema.parse(values);
  const digits = currencyDigits(parsed.currency);
  const cents = typedMinor(parsed.amount, digits);
  const { splitEnabled, splits, currency, fxRate, tagIds, ...fields } = parsed;
  return createTransactionSchema.parse({
    ...fields,
    ...(fxRate ? { fxRate } : {}),
    ...(tagIds.length > 0 ? { tagIds } : {}),
    categoryId: splitEnabled ? null : parsed.categoryId,
    ...(splitEnabled
      ? {
          splits: (splits ?? []).map((line) => ({
            ...(line.id ? { id: line.id } : {}),
            categoryId: line.categoryId,
            amount: {
              amount:
                (parsed.kind === "expense" ? -1 : 1) *
                typedMinor(cleanAmountText(line.amount), digits),
              currency,
            },
            note: line.note || null,
          })),
        }
      : {}),
    amount: {
      amount: parsed.kind === "expense" ? -cents : cents,
      currency,
    },
    time: parsed.time || null,
    payee: parsed.payee || null,
    note: parsed.note || null,
  });
}
const accountKey = (actorId: string, ledgerId: string) =>
  `ledgerline.last-account.${actorId}.${ledgerId}`;
export function lastActiveAccount(
  actorId: string,
  ledgerId: string,
  accounts: readonly Account[],
) {
  let stored: string | null = null;
  try {
    stored = localStorage.getItem(accountKey(actorId, ledgerId));
  } catch {
    /* Storage may be disabled. */
  }
  return (
    accounts.find((row) => row.id === stored && !row.archivedAt)?.id ??
    accounts.find((row) => !row.archivedAt)?.id ??
    ""
  );
}
export function rememberAccount(actorId: string, ledgerId: string, id: string) {
  try {
    localStorage.setItem(accountKey(actorId, ledgerId), id);
  } catch {
    /* A preference failure must not turn a confirmed save into a retry. */
  }
}
export function transactionDefaults(
  actorId: string,
  ledgerId: string,
  accounts: readonly Account[],
): TransactionFormValues {
  const accountId = lastActiveAccount(actorId, ledgerId, accounts);
  return {
    amount: "",
    currency: accounts.find((row) => row.id === accountId)?.currency ?? "USD",
    fxRate: "",
    accountId,
    categoryId: "",
    splitEnabled: false,
    splits: [],
    kind: "expense",
    date: localToday(),
    time: "",
    status: "cleared",
    payee: "",
    note: "",
    tagIds: [],
  };
}

export function transactionEditDefaults(
  row: Transaction,
): TransactionFormValues {
  const digits = currencyDigits(row.amount.currency);
  return {
    amount: decimalFromCents(row.amount.amount, digits).replace(/^-/, ""),
    currency: row.amount.currency,
    // The entry keeps its saved rate unless one is set here.
    fxRate: "",
    accountId: row.accountId,
    categoryId: row.categoryId ?? "",
    splitEnabled: row.isSplit,
    splits: row.splits.map((line) => ({
      id: line.id,
      categoryId: line.categoryId,
      amount: decimalFromCents(line.amount.amount, digits).replace(/^-/, ""),
      note: line.note ?? "",
    })),
    // Transfers and balance corrections have their own sheets; this form only ever edits income and expense.
    kind:
      row.kind === "transfer" || row.kind === "adjustment"
        ? "expense"
        : row.kind,
    date: row.date,
    time: row.time ?? "",
    status: row.status,
    payee: row.payee ?? "",
    note: row.note ?? "",
    tagIds: row.tags.map((tag) => tag.id),
  };
}
