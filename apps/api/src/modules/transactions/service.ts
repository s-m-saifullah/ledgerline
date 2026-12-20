import {
  type CreateTransaction,
  createTransactionSchema,
  type DeleteTransaction,
  type JsonValue,
  type Money,
  type RestoreTransaction,
  type TransactionListQuery,
  type TransactionTotalsQuery,
  transactionSchema,
  type UpdateTransaction,
} from "@ledgerline/shared";
import type { Database, DatabaseConnection } from "../../db/client";
import { ApiProblem } from "../../lib/problem";
import { lockTransactionAccounts } from "../accounts/service";
import {
  lockTransactionCategories,
  validateTransactionCategory,
} from "../categories/service";
import { requireLedgerRead } from "../ledgers/service";
import {
  runFinancialWrite,
  type WriteContext,
  type WriteIdentity,
  type WriteResponse,
} from "../writes/service";
import { nextVersion, requireVersionUpdate } from "../writes/version";
import { postedBalance, postedTransactionTotals } from "./balance-service";
import { transactionDto } from "./dto";
import { type EntryPricing, priceEntry, pricePayment } from "./pricing-service";
import { type TransactionRow, transactionRepository } from "./repo";

import { type SplitRow, splitRepository } from "./split-repo";
import { assignTags, entryTags } from "./tag-service";

async function dto(
  db: DatabaseConnection,
  ledgerId: string,
  row: TransactionRow,
) {
  return transactionDto(
    row,
    row.isSplit ? await splitRepository(db, ledgerId).forParent(row) : [],
    (await entryTags(db, ledgerId, [row.id])).get(row.id),
  );
}
function accountOf(
  rows: Awaited<ReturnType<typeof references>>,
  accountId: string,
) {
  const account = rows.find((row) => row.id === accountId.toLowerCase());
  if (!account) throw new ApiProblem(404, "Not found", "Account not found.");
  return account;
}
function required(row: TransactionRow | undefined) {
  if (!row) throw new ApiProblem(404, "Not found", "Transaction not found.");
  return row;
}
function ordinary(row: TransactionRow) {
  if (row.receivablePaymentId)
    throw new ApiProblem(
      409,
      "Conflict",
      "Use the payment endpoint to change linked income.",
    );
  if (row.transferId)
    throw new ApiProblem(
      409,
      "Conflict",
      "Use the transfer endpoint to change a transfer.",
    );
}

/** Internal paired payment operation: the caller owns one outer write/receipt. */
export async function paymentIncome(
  context: WriteContext,
  action: "create" | "edit" | "delete" | "restore",
  input: {
    id: string;
    paymentId: string;
    receivableId: string;
    expectedVersion: number;
    /** `body.amount` is what the payment settles, in the item's currency. */
    body?: CreateTransaction;
    /** What arrives in the account when its currency differs from the item's. */
    receivedAmount?: Money | undefined;
    fxRate?: string | undefined;
    deletedAt?: Date;
  },
) {
  const repo = transactionRepository(context.tx, context.ledgerId);
  const current =
    action === "create"
      ? undefined
      : required(await repo.find(input.id, true, action === "restore"));
  if (
    current &&
    (current.receivablePaymentId !== input.paymentId.toLowerCase() ||
      current.receivableId !== input.receivableId.toLowerCase())
  )
    throw new ApiProblem(404, "Not found", "Payment income not found.");
  const version = current
    ? nextVersion(current.version, input.expectedVersion)
    : 1;
  if (action === "restore" && !current?.deletedAt)
    throw new ApiProblem(409, "Conflict", "Payment is already active.");
  const body =
    input.body ??
    (current
      ? createTransactionSchema.parse({
          accountId: current.accountId,
          categoryId: current.categoryId,
          kind: "income",
          date: current.date,
          time: current.time,
          amount: { amount: current.amount, currency: current.currency },
          status: "cleared",
          payee: current.payee,
          note: current.note,
        })
      : null);
  if (!body) throw new Error("Missing payment fields");
  const rows = await references(context, body, current);
  // A new or changed payment is priced here; delete and restore keep the entry as it was saved.
  let entryBody = body;
  let pricing: EntryPricing | undefined = current
    ? { fxRate: current.fxRate, baseAmount: current.baseAmount }
    : undefined;
  if (input.body && (action === "create" || action === "edit")) {
    const account = accountOf(rows, body.accountId);
    const priced = await pricePayment(context, {
      accountCurrency: account.currency,
      item: body.amount,
      received: input.receivedAmount,
      date: body.date,
      manualRate: input.fxRate,
      // An edit keeps the entry's saved rate unless one is set by hand.
      keepRate:
        current?.currency === account.currency ? current.fxRate : undefined,
    });
    entryBody = { ...body, amount: priced.entry };
    pricing = priced.pricing;
  }
  if (!pricing) throw new Error("Missing payment pricing");
  const row = required(
    await repo.saveLinked(input.id, current?.version, entryBody, pricing, {
      paymentId: input.paymentId,
      receivableId: input.receivableId,
      version,
      deletedAt: action === "delete" ? (input.deletedAt ?? new Date()) : null,
    }),
  );
  await checkBalances(context, rows);
  return {
    ...(await dto(context.tx, context.ledgerId, row)),
    deletedAt: row.deletedAt?.toISOString() ?? null,
  };
}
/** What a payment's tip looks like in responses and history (ADR 0027). */
function tipDto(row: TransactionRow | undefined) {
  return row?.categoryId
    ? {
        transactionId: row.id,
        amount: { amount: row.amount, currency: row.currency },
        categoryId: row.categoryId,
        deletedAt: row.deletedAt?.toISOString() ?? null,
      }
    : null;
}
export function readTip(
  db: DatabaseConnection,
  ledgerId: string,
  paymentId: string,
) {
  return transactionRepository(db, ledgerId).tip(paymentId).then(tipDto);
}
/**
 * Save the extra money received with a payment as its own income entry (ADR 0027), inside the
 * caller's financial write. It lands in the payment's account, in that account's currency, dated
 * like the payment, and is priced like any entry.
 */
export async function createTip(
  context: WriteContext,
  input: {
    paymentId: string;
    accountId: string;
    categoryId: string;
    amount: Money;
    date: string;
    time: string | null;
    payee: string | null;
  },
) {
  const rows = await lockTransactionAccounts(context.tx, context.ledgerId, [
    input.accountId,
  ]);
  const account = accountOf(rows, input.accountId);
  if (input.amount.currency !== account.currency)
    throw new ApiProblem(
      409,
      "Conflict",
      `The receiving account uses ${account.currency}. Enter the tip in ${account.currency}.`,
      [
        {
          field: "tip.amount.currency",
          message: `Use ${account.currency}, the receiving account's currency.`,
        },
      ],
    );
  await validateTransactionCategory(
    context.tx,
    context.ledgerId,
    input.categoryId,
    "income",
    true,
  );
  const pricing = await priceEntry(context, {
    accountCurrency: account.currency,
    amount: input.amount,
    date: input.date,
  });
  const row = required(
    await transactionRepository(context.tx, context.ledgerId).createTip(
      input.paymentId,
      {
        accountId: account.id,
        categoryId: input.categoryId,
        amount: input.amount.amount,
        currency: account.currency,
        date: input.date,
        time: input.time,
        payee: input.payee,
      },
      pricing,
    ),
  );
  await checkBalances(context, rows);
  return row;
}
/**
 * Delete a payment's tip with the payment, or restore the tip that went at the same moment
 * (ADR 0027). Returns nothing when the payment has no such tip.
 */
export async function tipLifecycle(
  context: WriteContext,
  paymentId: string,
  change: { deletedAt: Date } | { restoreFrom: Date },
) {
  const repo = transactionRepository(context.tx, context.ledgerId);
  const tip = await repo.tip(paymentId, true);
  if (!tip) return;
  const rows = await lockTransactionAccounts(context.tx, context.ledgerId, [
    tip.accountId,
  ]);
  await repo.tipLifecycle(paymentId, change);
  await checkBalances(context, rows);
}
export async function readPaymentIncome(
  db: DatabaseConnection,
  ledgerId: string,
  id: string,
) {
  const row = required(
    await transactionRepository(db, ledgerId).find(id, false, true),
  );
  return {
    ...(await dto(db, ledgerId, row)),
    deletedAt: row.deletedAt?.toISOString() ?? null,
  };
}
async function write(
  db: Database,
  identity: WriteIdentity,
  operation: string,
  request: unknown,
  mutate: (context: WriteContext) => Promise<WriteResponse>,
) {
  const result = await runFinancialWrite(
    db,
    {
      ...identity,
      operation,
      request: JSON.parse(JSON.stringify(request)) as JsonValue,
    },
    async (context) => {
      await lockTransactionCategories(context.tx, context.ledgerId);
      return mutate(context);
    },
  );
  // Normalize historical receipts before serialization; no saved request/receipt is mutated.
  return {
    ...result,
    body: result.status === 204 ? null : transactionSchema.parse(result.body),
  };
}
export async function listTransactions(
  db: Database,
  actorId: string,
  ledgerId: string,
  query: TransactionListQuery,
) {
  return db.transaction(
    async (tx) => {
      await requireLedgerRead(tx, actorId, ledgerId);
      const rows = await transactionRepository(tx, ledgerId).list(query);
      const page = rows.slice(0, query.limit);
      const last = page.at(-1);
      const splits = page.length
        ? await splitRepository(tx, ledgerId).list(page.map((row) => row.id))
        : [];
      const tags = await entryTags(
        tx,
        ledgerId,
        page.map((row) => row.id),
      );
      return {
        items: page.map((row) =>
          transactionDto(
            row,
            splits.filter((line) => line.transactionId === row.id),
            tags.get(row.id),
          ),
        ),
        nextCursor:
          rows.length > query.limit && last ? `${last.date}_${last.id}` : null,
      };
    },
    { isolationLevel: "repeatable read" },
  );
}
/** What the entries a list filter finds add up to, per currency; a sum past the exact range answers 409 like Home's. */
export async function filteredTotals(
  db: Database,
  actorId: string,
  ledgerId: string,
  query: TransactionTotalsQuery,
) {
  await requireLedgerRead(db, actorId, ledgerId);
  const exact = (value: string) => {
    const amount = BigInt(value);
    if (
      amount < BigInt(Number.MIN_SAFE_INTEGER) ||
      amount > BigInt(Number.MAX_SAFE_INTEGER)
    )
      throw new ApiProblem(
        409,
        "Conflict",
        "These totals exceed the supported exact money range. Narrow the filters.",
      );
    return Number(amount);
  };
  const rows = await transactionRepository(db, ledgerId).totals(query);
  return {
    totals: rows.map((row) => {
      const money = (value: string) => ({
        amount: exact(value),
        currency: row.currency,
      });
      return {
        currency: row.currency,
        moneyIn: money(row.moneyIn),
        moneyOut: money(row.moneyOut),
        net: money(row.net),
        count: Number(row.count),
      };
    }),
  };
}
export async function getTransaction(
  db: Database,
  actorId: string,
  ledgerId: string,
  id: string,
) {
  return db.transaction(
    async (tx) => {
      await requireLedgerRead(tx, actorId, ledgerId);
      return dto(
        tx,
        ledgerId,
        required(await transactionRepository(tx, ledgerId).find(id)),
      );
    },
    { isolationLevel: "repeatable read" },
  );
}
async function references(
  context: WriteContext,
  body: CreateTransaction,
  current?: TransactionRow,
  previous: SplitRow[] = [],
) {
  const { tx, ledgerId } = context;
  const rows = await lockTransactionAccounts(tx, ledgerId, [
    body.accountId,
    ...(current ? [current.accountId] : []),
  ]);
  const target = rows.find((row) => row.id === body.accountId.toLowerCase());
  if (target?.archivedAt && body.accountId.toLowerCase() !== current?.accountId)
    throw new ApiProblem(409, "Conflict", "Choose an active account.", [
      { field: "accountId", message: "Choose an active account." },
    ]);
  // A client's balance comes from its services and payments, so it is never corrected by hand (ADR 0059).
  if (body.kind === "adjustment" && target?.contactId)
    throw new ApiProblem(
      409,
      "Conflict",
      "A client's balance comes from its services and payments.",
      [{ field: "accountId", message: "Choose one of your own accounts." }],
    );
  if (body.splits) {
    for (const line of body.splits) {
      const old = previous.find((row) => row.id === line.id?.toLowerCase());
      if (line.id && !old)
        throw new ApiProblem(404, "Not found", "Split line not found.");
      await validateTransactionCategory(
        tx,
        ledgerId,
        line.categoryId,
        body.kind,
        line.categoryId.toLowerCase() !== old?.categoryId ||
          body.kind !== old?.kind,
      );
    }
  } else if (body.categoryId) {
    await validateTransactionCategory(
      tx,
      ledgerId,
      body.categoryId,
      body.kind,
      body.categoryId.toLowerCase() !== current?.categoryId ||
        body.kind !== current?.kind,
    );
  }
  return rows;
}
export async function checkBalances(
  context: WriteContext,
  rows: Awaited<ReturnType<typeof lockTransactionAccounts>>,
) {
  const totals = await postedTransactionTotals(
    context.tx,
    context.ledgerId,
    rows.map((row) => row.id),
  );
  for (const row of rows) postedBalance(row.openingBalance, totals.get(row.id));
}
/** Saves an entry inside a write that is already open. */
export async function createTransactionInContext(
  context: WriteContext,
  body: CreateTransaction,
  extra: { id?: string } = {},
) {
  if (body.splits?.some((line) => line.id))
    throw new ApiProblem(
      400,
      "Invalid request",
      "New split lines must not supply IDs.",
    );
  const rows = await references(context, body);
  const pricing = await priceEntry(context, {
    accountCurrency: accountOf(rows, body.accountId).currency,
    amount: body.amount,
    date: body.date,
    manualRate: body.fxRate,
  });
  const row = required(
    await transactionRepository(context.tx, context.ledgerId).create(
      body,
      pricing,
      extra,
    ),
  );
  await splitRepository(context.tx, context.ledgerId).replace(
    row,
    body.splits ?? [],
    [],
  );
  if (body.tagIds?.length)
    await assignTags(context.tx, context.ledgerId, [row.id], body.tagIds);
  await checkBalances(context, rows);
  return { status: 201, body: await dto(context.tx, context.ledgerId, row) };
}
export function createTransaction(
  db: Database,
  identity: WriteIdentity,
  body: CreateTransaction,
) {
  const { time, ...fields } = body;
  const request = time === undefined ? fields : { ...fields, time };
  return write(db, identity, "POST transactions", request, (context) =>
    createTransactionInContext(context, body),
  );
}
/** The edit's fields without the version, and the version, split apart. */
function editParts(body: UpdateTransaction) {
  const { expectedVersion, ...input } = body;
  const changes = Object.fromEntries(
    Object.entries(input).filter(([, value]) => value !== undefined),
  );
  return { expectedVersion, changes };
}
export function updateTransaction(
  db: Database,
  identity: WriteIdentity,
  id: string,
  body: UpdateTransaction,
) {
  const { expectedVersion, changes } = editParts(body);
  return write(
    db,
    identity,
    `PATCH transactions/${id.toLowerCase()}`,
    { expectedVersion, ...changes },
    (context) => updateTransactionInContext(context, id, body),
  );
}
/** Edits an entry inside a write that is already open (the web route and the sync push share it). */
export async function updateTransactionInContext(
  context: WriteContext,
  id: string,
  body: UpdateTransaction,
) {
  const { expectedVersion, changes } = editParts(body);
  const repo = transactionRepository(context.tx, context.ledgerId);
  const current = required(await repo.find(id, true));
  ordinary(current);
  // A fee, bonus or tip stays one plain, unsplit entry of its kind (ADRs 0023, 0025, 0027).
  if (
    (current.feeTransferId ||
      current.relatedTransferId ||
      current.tipPaymentId) &&
    ((changes.kind !== undefined && changes.kind !== current.kind) ||
      (changes.splits !== undefined && changes.splits !== null))
  )
    throw new ApiProblem(
      409,
      "Conflict",
      "A transfer's fee or bonus, or a payment's tip, keeps its kind and cannot be split.",
    );
  // A balance correction stays one, and no other entry becomes one (ADR 0059).
  if (
    changes.kind !== undefined &&
    (changes.kind === "adjustment") !== (current.kind === "adjustment")
  )
    throw new ApiProblem(
      409,
      "Conflict",
      "A balance correction cannot change into another kind of entry, nor another entry into one.",
    );
  const version = nextVersion(current.version, expectedVersion);
  const previous = await splitRepository(
    context.tx,
    context.ledgerId,
  ).forParent(current);
  const parsed = createTransactionSchema.safeParse({
    accountId: current.accountId,
    categoryId: current.categoryId,
    kind: current.kind,
    date: current.date,
    time: current.time,
    amount: { amount: current.amount, currency: current.currency },
    status: current.status,
    payee: current.payee,
    note: current.note,
    ...(current.isSplit
      ? {
          splits: previous.map((line) => ({
            id: line.id,
            categoryId: line.categoryId,
            amount: { amount: line.amount, currency: current.currency },
            note: line.note,
          })),
        }
      : {}),
    ...changes,
    ...(body.splits === null ? { splits: undefined } : {}),
  });
  if (!parsed.success)
    throw new ApiProblem(
      400,
      "Invalid request",
      "Check the transaction fields.",
      parsed.error.issues.map((issue) => ({
        field: issue.path.join(".") || "transaction",
        message: issue.message,
      })),
    );
  const rows = await references(context, parsed.data, current, previous);
  // An edit keeps the entry's saved rate unless it is changed by hand or the currency changes.
  const pricing = await priceEntry(context, {
    accountCurrency: accountOf(rows, parsed.data.accountId).currency,
    amount: parsed.data.amount,
    date: parsed.data.date,
    manualRate: parsed.data.fxRate,
    keepRate:
      current.currency === parsed.data.amount.currency
        ? current.fxRate
        : undefined,
  });
  const row = requireVersionUpdate(
    await repo.update(id, expectedVersion, parsed.data, version, pricing),
  );
  await splitRepository(context.tx, context.ledgerId).replace(
    row,
    parsed.data.splits ?? [],
    previous,
  );
  if (parsed.data.tagIds !== undefined)
    await assignTags(
      context.tx,
      context.ledgerId,
      [row.id],
      parsed.data.tagIds,
    );
  await checkBalances(context, rows);
  return {
    status: 200,
    body: await dto(context.tx, context.ledgerId, row),
  };
}
export function deleteTransaction(
  db: Database,
  identity: WriteIdentity,
  id: string,
  body: DeleteTransaction,
) {
  return write(
    db,
    identity,
    `DELETE transactions/${id.toLowerCase()}`,
    body,
    (context) => deleteTransactionInContext(context, id, body),
  );
}
/** Deletes an entry inside a write that is already open. */
export async function deleteTransactionInContext(
  context: WriteContext,
  id: string,
  body: DeleteTransaction,
) {
  const repo = transactionRepository(context.tx, context.ledgerId);
  const current = required(await repo.find(id, true));
  ordinary(current);
  const version = nextVersion(current.version, body.expectedVersion);
  const rows = await lockTransactionAccounts(context.tx, context.ledgerId, [
    current.accountId,
  ]);
  const previous = await splitRepository(
    context.tx,
    context.ledgerId,
  ).forParent(current);
  const row = requireVersionUpdate(
    await repo.remove(id, body.expectedVersion, version),
  );
  await splitRepository(context.tx, context.ledgerId).tombstone(
    row,
    previous,
    row.deletedAt,
  );
  await checkBalances(context, rows);
  return { status: 204, body: null };
}

export function restoreTransaction(
  db: Database,
  identity: WriteIdentity,
  id: string,
  body: RestoreTransaction,
) {
  return write(
    db,
    identity,
    `POST transactions/${id.toLowerCase()}/restore`,
    body,
    async (context) => {
      const repo = transactionRepository(context.tx, context.ledgerId);
      const current = required(await repo.find(id, true, true));
      ordinary(current);
      const version = nextVersion(current.version, body.expectedVersion);
      if (!current.deletedAt)
        throw new ApiProblem(
          409,
          "Conflict",
          "This transaction is already active.",
        );
      const previous = await splitRepository(
        context.tx,
        context.ledgerId,
      ).forParent(current);
      const entry = createTransactionSchema.parse({
        accountId: current.accountId,
        categoryId: current.categoryId,
        kind: current.kind,
        date: current.date,
        time: current.time,
        amount: { amount: current.amount, currency: current.currency },
        status: current.status,
        payee: current.payee,
        note: current.note,
        ...(current.isSplit
          ? {
              splits: previous.map((line) => ({
                id: line.id,
                categoryId: line.categoryId,
                amount: { amount: line.amount, currency: current.currency },
                note: line.note,
              })),
            }
          : {}),
      });
      const rows = await references(context, entry, current, previous);
      const row = requireVersionUpdate(
        await repo.restore(id, body.expectedVersion, version),
      );
      await splitRepository(context.tx, context.ledgerId).tombstone(
        row,
        previous,
        null,
      );
      await checkBalances(context, rows);
      return {
        status: 200,
        body: await dto(context.tx, context.ledgerId, row),
      };
    },
  );
}
