import { z } from "zod";

export const idSchema = z.uuid({ version: "v7" });
export const currencySchema = z
  .string()
  .regex(/^[A-Z]{3}$/)
  .refine(
    (code) => Intl.supportedValuesOf("currency").includes(code),
    "Unknown ISO currency",
  );
export const moneySchema = z.object({
  amount: z
    .number()
    .int()
    .refine(Number.isSafeInteger, "Amount exceeds safe integer range"),
  currency: currencySchema,
});
export type Money = z.infer<typeof moneySchema>;
export const usdMoneySchema = moneySchema.extend({
  currency: z.literal("USD"),
});
export const calendarDateSchema = z.iso.date();
export const versionSchema = z.number().int().min(1).max(2_147_483_647);
export const expectedVersionSchema = z.strictObject({
  expectedVersion: versionSchema,
});
export const ledgerParamsSchema = z.object({ ledgerId: idSchema });
/** How many rows a page may hold: 1 to 100, `defaultLimit` when the caller leaves it out (50 unless a list says otherwise). */
export const pageLimitSchema = (defaultLimit = 50) =>
  z.coerce.number().int().min(1).max(100).default(defaultLimit);
/** The query fields of a list read page by page: where to start (the last page's `nextCursor`) and how many rows. */
export const pageFields = (defaultLimit = 50) => ({
  cursor: idSchema.optional(),
  limit: pageLimitSchema(defaultLimit),
});
/** A page of rows whose cursor is some other string than an ID (transactions); `nextCursor` is null on the last page. */
export const pageOfCursor = <T extends z.ZodType, C extends z.ZodType>(
  item: T,
  cursor: C,
) => z.object({ items: z.array(item), nextCursor: cursor.nullable() });
/** A page of rows, with the ID to start the next page from, or null on the last page. */
export const pageOf = <T extends z.ZodType>(item: T) =>
  pageOfCursor(item, idSchema);
export const idempotencyKeySchema = z
  .string()
  .regex(/^[A-Za-z0-9._:-]{8,128}$/, "Provide a valid Idempotency-Key.");
export type JsonValue =
  | null
  | boolean
  | number
  | string
  | JsonValue[]
  | { [key: string]: JsonValue };
/** An IANA time zone name such as America/Chicago (offsets like +05:00 are not accepted). */
export function isTimeZone(value: string): boolean {
  if (!/^[A-Za-z][A-Za-z0-9_+-]*(\/[A-Za-z0-9_+-]+)*$/.test(value))
    return false;
  try {
    new Intl.DateTimeFormat("en-US", { timeZone: value });
    return true;
  } catch {
    return false;
  }
}
export const timeZoneSchema = z
  .string()
  .max(64)
  .refine(isTimeZone, "Use a time zone name such as America/Chicago.");
export const ledgerSchema = z.object({
  id: idSchema,
  name: z.string(),
  baseCurrency: currencySchema,
  /** Decides what "today" means for scheduled work; null until the owner sets it. */
  timeZone: timeZoneSchema.nullable(),
  version: versionSchema,
  role: z.enum(["owner", "editor", "viewer"]),
  /**
   * When the ledger was cleared and can still be restored (30 days); null when there is nothing to restore. The
   * server always sends it; it is optional so an older server, or a copy of an answer made before it existed, still parses.
   */
  clearedAt: z.iso.datetime().nullable().optional(),
});
/** Clearing a ledger asks for the word, so it is never a slip (ADR 0049). */
export const clearLedgerSchema = z.strictObject({
  confirm: z.literal("CLEAR"),
});
export const updateLedgerSchema = z.strictObject({
  timeZone: timeZoneSchema,
  expectedVersion: versionSchema,
});
export type Ledger = z.infer<typeof ledgerSchema>;
export type UpdateLedger = z.infer<typeof updateLedgerSchema>;
export type ClearLedger = z.infer<typeof clearLedgerSchema>;
export const problemSchema = z.object({
  type: z.string(),
  title: z.string(),
  status: z.number().int(),
  detail: z.string(),
  errors: z
    .array(z.object({ field: z.string(), message: z.string() }))
    .default([]),
});
export const signInSchema = z.object({
  email: z.email(),
  password: z.string().min(12).max(128),
});
