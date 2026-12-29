import { z } from "zod";
import {
  calendarDateSchema,
  idSchema,
  ledgerParamsSchema,
  moneySchema,
  pageLimitSchema,
  pageOfCursor,
  usdMoneySchema,
  versionSchema,
} from "./contracts";
import { rateSchema } from "./currency";
import { tagIdsSchema, tagRefSchema } from "./tags";

// The kinds a person picks in the ordinary entry form.
export const transactionKindSchema = z.enum(["expense", "income"]);
// What the write routes accept: also a balance correction (ADR 0059), which only moves an account's balance.
export const entryKindSchema = z.enum(["expense", "income", "adjustment"]);
export const transactionStatusSchema = z.enum(["cleared", "pending"]);
export const transactionDateSchema = calendarDateSchema.refine(
  (date) => date >= "0001-01-01",
  "Use a calendar year from 0001 through 9999.",
);
export const transactionTimeSchema = z
  .string()
  .length(5)
  .regex(
    /^(?:[01][0-9]|2[0-3]):[0-5][0-9]$/,
    "Use a local time in HH:mm format.",
  );
export const transactionSplitInputSchema = z.strictObject({
  id: idSchema.optional(),
  categoryId: idSchema,
  amount: moneySchema,
  note: z.string().trim().max(2000).nullable().default(null),
});
export const transactionSplitSchema = transactionSplitInputSchema.extend({
  id: idSchema,
  version: versionSchema,
  createdAt: z.iso.datetime(),
  updatedAt: z.iso.datetime(),
});
const splitsInputSchema = z.array(transactionSplitInputSchema).min(2).max(50);
const fields = {
  accountId: idSchema,
  categoryId: idSchema.nullable(),
  kind: entryKindSchema,
  date: transactionDateSchema,
  time: transactionTimeSchema.nullable(),
  amount: moneySchema,
  status: transactionStatusSchema,
  payee: z.string().trim().max(200).nullable(),
  note: z.string().trim().max(2000).nullable(),
};
function validSign(body: { kind: string; amount: { amount: number } }) {
  if (body.kind === "adjustment") return body.amount.amount !== 0;
  return body.kind === "expense"
    ? body.amount.amount < 0
    : body.amount.amount > 0;
}
export const createTransactionSchema = z
  .strictObject({
    ...fields,
    // Omission preserves ordinary pre-upgrade receipt fingerprints.
    splits: splitsInputSchema.optional(),
    // Omission keeps ordinary fingerprints unchanged and means no tags (ADR 0035).
    tagIds: tagIdsSchema.optional(),
    // Set the rate by hand: base-currency value of one unit of the entry's currency. Omit it
    // and the newest stored rate on or before the date is used.
    fxRate: rateSchema.optional(),
    // Keep omitted time absent from the write fingerprint so pre-upgrade retries match.
    time: fields.time.optional(),
    status: fields.status.default("cleared"),
    payee: fields.payee.default(null),
    note: fields.note.default(null),
  })
  .refine(validSign, {
    path: ["amount", "amount"],
    message:
      "Expenses must be negative and income positive; a balance correction may be either, but not zero.",
  })
  .superRefine((body, ctx) => {
    if (body.kind === "adjustment") {
      // A balance correction is one plain, cleared entry: no category, split, tag, payee or time (ADR 0059).
      const refuse = (path: string, message: string) =>
        ctx.addIssue({ code: "custom", path: [path], message });
      if (body.categoryId !== null)
        refuse("categoryId", "A balance correction has no category.");
      if (body.splits)
        refuse("splits", "A balance correction cannot be split.");
      if (body.tagIds?.length)
        refuse("tagIds", "A balance correction has no tags.");
      if (body.payee !== null)
        refuse("payee", "A balance correction has no payee.");
      if (body.time != null)
        refuse("time", "A balance correction has no time.");
      if (body.status !== "cleared")
        refuse("status", "A balance correction is always cleared.");
      return;
    }
    if (body.splits) {
      if (body.categoryId !== null)
        ctx.addIssue({
          code: "custom",
          path: ["categoryId"],
          message: "Split transactions have no parent category.",
        });
      if (
        body.splits.some(
          (line) => !validSign({ kind: body.kind, amount: line.amount }),
        )
      )
        ctx.addIssue({
          code: "custom",
          path: ["splits"],
          message:
            "Every line must have the transaction's direction and a nonzero amount.",
        });
      if (
        body.splits.some(
          (line) => line.amount.currency !== body.amount.currency,
        )
      )
        ctx.addIssue({
          code: "custom",
          path: ["splits"],
          message: "Every line must use the transaction's currency.",
        });
      if (
        body.splits.reduce(
          (total, line) => total + BigInt(line.amount.amount),
          0n,
        ) !== BigInt(body.amount.amount)
      )
        ctx.addIssue({
          code: "custom",
          path: ["splits"],
          message: "Split lines must total the transaction exactly.",
        });
      const ids = body.splits.flatMap((line) =>
        line.id ? [line.id.toLowerCase()] : [],
      );
      if (new Set(ids).size !== ids.length)
        ctx.addIssue({
          code: "custom",
          path: ["splits"],
          message: "Each split ID may appear only once.",
        });
    } else if (body.categoryId === null)
      ctx.addIssue({
        code: "custom",
        path: ["categoryId"],
        message: "Choose a category or provide split lines.",
      });
  });
// Partial edits are validated against the complete saved entry in the service.
export const updateTransactionSchema = z
  .strictObject({
    splits: splitsInputSchema.nullable().optional(),
    // Omitted keeps the entry's tags; an empty list clears them.
    tagIds: tagIdsSchema.optional(),
    fxRate: rateSchema.optional(),
    accountId: fields.accountId.optional(),
    categoryId: fields.categoryId.optional(),
    kind: fields.kind.optional(),
    date: fields.date.optional(),
    time: fields.time.optional(),
    amount: fields.amount.optional(),
    status: fields.status.optional(),
    payee: fields.payee.optional(),
    note: fields.note.optional(),
    expectedVersion: versionSchema,
  })
  .refine(
    (body) =>
      Object.entries(body).some(
        ([key, value]) => key !== "expectedVersion" && value !== undefined,
      ),
    "Provide a transaction field to update.",
  );
export const deleteTransactionSchema = z.strictObject({
  expectedVersion: versionSchema,
});
export const restoreTransactionSchema = z.strictObject({
  expectedVersion: versionSchema,
});
export type RestoreTransaction = z.infer<typeof restoreTransactionSchema>;
export const transactionParamsSchema = ledgerParamsSchema.extend({
  transactionId: idSchema,
});
// A self-contained date/UUID key remains usable when the cursor row is edited or deleted.
export const transactionCursorSchema = z
  .string()
  .regex(/^\d{4}-\d{2}-\d{2}_[0-9a-fA-F-]{36}$/)
  .refine((value) => {
    const [date, id] = value.split("_");
    return (
      transactionDateSchema.safeParse(date).success &&
      idSchema.safeParse(id).success
    );
  }, "Provide a valid transaction cursor.");
// The filters the list and its totals share, so the two can never mean different things.
/**
 * One end of an amount filter: the size of an amount as a plain decimal, without a sign. It is compared with each
 * entry in that entry's own currency (ADR 0060).
 */
export const amountBoundSchema = z.string().regex(/^\d{1,15}(\.\d{1,10})?$/);

/** An amount bound as a whole number of ten-billionths, so two of them compare exactly. */
function boundUnits(text: string) {
  const [whole, fraction = ""] = text.split(".");
  return BigInt(`${whole}${fraction.padEnd(10, "0")}`);
}
/** Whether the smallest amount asked for is not above the largest. */
export const amountsInOrder = (body: {
  minAmount?: string | undefined;
  maxAmount?: string | undefined;
}) =>
  body.minAmount === undefined ||
  body.maxAmount === undefined ||
  boundUnits(body.minAmount) <= boundUnits(body.maxAmount);
export const amountsOrderIssue = {
  path: ["maxAmount"],
  message: "Maximum amount must be at least the minimum.",
};

const transactionFilterFields = {
  accountId: idSchema.optional(),
  categoryId: idSchema.optional(),
  // With "true", categoryId also matches the entries filed under its subcategories.
  includeSubcategories: z.enum(["true"]).optional(),
  from: transactionDateSchema.optional(),
  to: transactionDateSchema.optional(),
  text: z.string().trim().min(1).max(200).optional(),
  status: transactionStatusSchema.optional(),
  kind: z.enum(["expense", "income", "transfer", "adjustment"]).optional(),
  tagId: idSchema.optional(),
  minAmount: amountBoundSchema.optional(),
  maxAmount: amountBoundSchema.optional(),
};
const rangeInOrder = (body: {
  from?: string | undefined;
  to?: string | undefined;
}) => !body.from || !body.to || body.from <= body.to;
const rangeMessage = {
  path: ["to"],
  message: "End date must be on or after start date.",
};
export const transactionListQuerySchema = z
  .object({
    cursor: transactionCursorSchema.optional(),
    limit: pageLimitSchema(),
    ...transactionFilterFields,
  })
  .refine(rangeInOrder, rangeMessage)
  .refine(amountsInOrder, amountsOrderIssue);
export const transactionTotalsQuerySchema = z
  .object(transactionFilterFields)
  .refine(rangeInOrder, rangeMessage)
  .refine(amountsInOrder, amountsOrderIssue);
// What the filtered list adds up to, one row per currency: positive amounts, negative amounts and their sum.
export const transactionTotalsSchema = z.object({
  totals: z.array(
    z.object({
      currency: moneySchema.shape.currency,
      moneyIn: moneySchema,
      moneyOut: moneySchema,
      net: moneySchema,
      count: z.number().int().min(1),
    }),
  ),
});
export const transactionSchema = z.object({
  ...fields,
  categoryId: idSchema.nullable(),
  kind: z.enum(["expense", "income", "transfer", "adjustment"]),
  // Old idempotency receipts predate this optional field.
  time: fields.time.default(null),
  id: idSchema,
  ledgerId: idSchema,
  // Exact decimal text: base-currency value of one unit of this entry's currency.
  fxRate: rateSchema,
  baseAmount: usdMoneySchema,
  transferId: idSchema.nullable(),
  // Set on the income entry a transfer's bonus created (ADR 0023).
  relatedTransferId: idSchema.nullable().default(null),
  // Set on the expense entry a transfer's fee created (ADR 0025).
  feeTransferId: idSchema.nullable().default(null),
  // The payment this income entry is the tip of, if any (ADR 0027).
  tipPaymentId: idSchema.nullable().default(null),
  receivablePaymentId: idSchema.nullable().default(null),
  receivableId: idSchema.nullable().default(null),
  isSplit: z.boolean().default(false),
  splits: z.array(transactionSplitSchema).default([]),
  // Old idempotency receipts predate tags.
  tags: z.array(tagRefSchema).default([]),
  version: versionSchema,
  createdAt: z.iso.datetime(),
  updatedAt: z.iso.datetime(),
});
export const transactionListSchema = pageOfCursor(
  transactionSchema,
  transactionCursorSchema,
);
export type Transaction = z.infer<typeof transactionSchema>;
export type CreateTransaction = z.infer<typeof createTransactionSchema>;
export type UpdateTransaction = z.infer<typeof updateTransactionSchema>;
export type DeleteTransaction = z.infer<typeof deleteTransactionSchema>;
export type TransactionListQuery = z.infer<typeof transactionListQuerySchema>;
export type TransactionTotalsQuery = z.infer<
  typeof transactionTotalsQuerySchema
>;
export type TransactionTotals = z.infer<typeof transactionTotalsSchema>;

export type TransactionSplit = z.infer<typeof transactionSplitSchema>;
