import {
  amountBoundSchema,
  calendarDateSchema,
  idSchema,
  transactionStatusSchema,
} from "@ledgerline/shared";
import { z } from "zod";

// The router reads a bare ?minAmount=50 as a number.
const amountParam = z
  .preprocess(
    (value) => (typeof value === "number" ? String(value) : value),
    amountBoundSchema,
  )
  .optional()
  .catch(undefined);
// Validate each URL field separately so an invalid date range remains visible and correctable.
export const transactionSearchSchema = z.object({
  text: z.string().trim().max(200).optional().catch(undefined),
  accountId: idSchema.optional().catch(undefined),
  categoryId: idSchema.optional().catch(undefined),
  // Set by the Category filter so a main category also finds its subcategories' entries.
  includeSubcategories: z.boolean().optional().catch(undefined),
  tagId: idSchema.optional().catch(undefined),
  from: calendarDateSchema
    .refine((value) => value >= "0001-01-01")
    .optional()
    .catch(undefined),
  to: calendarDateSchema
    .refine((value) => value >= "0001-01-01")
    .optional()
    .catch(undefined),
  kind: z.enum(["expense", "income", "transfer"]).optional().catch(undefined),
  status: transactionStatusSchema.optional().catch(undefined),
  // The size of an amount, in each entry's own currency (ADR 0060).
  minAmount: amountParam,
  maxAmount: amountParam,
});
export type TransactionFilters = z.infer<typeof transactionSearchSchema>;
