import {
  createTransactionSchema,
  deleteTransactionSchema,
  ledgerParamsSchema,
  restoreTransactionSchema,
  transactionListQuerySchema,
  transactionListSchema,
  transactionParamsSchema,
  transactionSchema,
  transactionTotalsQuerySchema,
  transactionTotalsSchema,
  updateTransactionSchema,
} from "@ledgerline/shared";
import type { FastifyInstance } from "fastify";
import type { ZodTypeProvider } from "fastify-type-provider-zod";
import { z } from "zod";
import type { Config } from "../../config";
import type { Database } from "../../db/client";
import {
  createActor,
  errors,
  security,
  writeHeaders,
} from "../../lib/route-helpers";
import type { Auth } from "../auth/service";
import { financialWriteIdentity, sendFinancialWrite } from "../writes/http";
import {
  createTransaction,
  deleteTransaction,
  filteredTotals,
  getTransaction,
  listTransactions,
  restoreTransaction,
  updateTransaction,
} from "./service";

// Preserve cookies/origin while validating and documenting the write key.

export async function transactionRoutes(
  instance: FastifyInstance,
  { db, config, auth }: { db: Database; config: Config; auth: Auth },
) {
  const app = instance.withTypeProvider<ZodTypeProvider>();
  const actor = createActor(auth);
  app.get(
    "/api/v1/ledgers/:ledgerId/transactions",
    {
      schema: {
        summary: "List transactions",
        description:
          "Lists non-deleted entries by date descending, then UUID descending. Cursors contain the date and ID; retain the same filters for subsequent pages. Date bounds are inclusive. Text is a case-insensitive literal substring of payee or note. Pending entries do not affect posted balances. Split parents appear once; categoryId filters match any active allocation. Responses include ordered split lines.",
        tags: ["Transactions"],
        security,
        params: ledgerParamsSchema,
        querystring: transactionListQuerySchema,
        response: { 200: transactionListSchema, ...errors },
      },
    },
    async (request) =>
      listTransactions(
        db,
        await actor(request),
        request.params.ledgerId,
        request.query,
      ),
  );
  app.get(
    "/api/v1/ledgers/:ledgerId/transactions/totals",
    {
      schema: {
        summary: "Total the filtered transactions",
        description:
          "Read-only. Adds up the entries the list would show for the same filters (without a cursor or limit), one row per currency: the positive amounts, the negative amounts, their sum and how many entries. Pending entries and both legs of a transfer count, as the list shows them; a split entry counts whole. A currency with no entries has no row.",
        tags: ["Transactions"],
        security,
        params: ledgerParamsSchema,
        querystring: transactionTotalsQuerySchema,
        response: { 200: transactionTotalsSchema, ...errors },
      },
    },
    async (request) =>
      filteredTotals(
        db,
        await actor(request),
        request.params.ledgerId,
        request.query,
      ),
  );
  app.get(
    "/api/v1/ledgers/:ledgerId/transactions/:transactionId",
    {
      schema: {
        summary: "Get a transaction",
        tags: ["Transactions"],
        security,
        params: transactionParamsSchema,
        response: { 200: transactionSchema, ...errors },
      },
    },
    async (request) =>
      getTransaction(
        db,
        await actor(request),
        request.params.ledgerId,
        request.params.transactionId,
      ),
  );
  app.post(
    "/api/v1/ledgers/:ledgerId/transactions",
    {
      schema: {
        summary: "Create a transaction",
        description:
          "Optional splits contain 2–50 same-direction USD category lines totaling the parent exactly, with categoryId null. New lines omit IDs. Parent and lines commit atomically. Expense amounts are negative; income amounts are positive. Zero is rejected. USD-only: fxRate is 1 and baseAmount equals amount. Requires active same-ledger account/category references, an owner/editor session and a trusted browser Origin. A balance correction (kind 'adjustment', ADR 0059) moves one account's balance and nothing else: its amount may be negative or positive but not zero, and it has categoryId null, no splits, tags, payee or time, and is always cleared. It is refused on an archived account and on a client's balance account, and no income, spending, budget or report figure counts it.",
        tags: ["Transactions"],
        security,
        params: ledgerParamsSchema,
        headers: writeHeaders,
        body: createTransactionSchema,
        response: { 201: transactionSchema, ...errors },
      },
    },
    async (request, reply) =>
      sendFinancialWrite(
        reply,
        await createTransaction(
          db,
          await financialWriteIdentity(auth, config, request),
          request.body,
        ),
      ),
  );
  app.patch(
    "/api/v1/ledgers/:ledgerId/transactions/:transactionId",
    {
      schema: {
        summary: "Edit a transaction",
        description:
          "Supplied splits replace the complete allocation; retained IDs must belong to current lines. Omitted splits preserve allocations; null removes them and requires an ordinary categoryId. All live lines share the parent version. Partial correction requires expectedVersion. Existing archived account/category assignments may be retained; new assignments must be active. The complete resulting entry must have the correct sign and category kind. Transfer legs cannot be edited here. A balance correction keeps its kind: changing it into another kind, or another entry into one, returns 409.",
        tags: ["Transactions"],
        security,
        params: transactionParamsSchema,
        headers: writeHeaders,
        body: updateTransactionSchema,
        response: { 200: transactionSchema, ...errors },
      },
    },
    async (request, reply) =>
      sendFinancialWrite(
        reply,
        await updateTransaction(
          db,
          await financialWriteIdentity(auth, config, request),
          request.params.transactionId,
          request.body,
        ),
      ),
  );
  app.delete(
    "/api/v1/ledgers/:ledgerId/transactions/:transactionId",
    {
      schema: {
        summary: "Delete a transaction",
        description:
          "Atomically soft-deletes the parent and its current split lines. Soft-deletes the transaction and removes its posted balance effect. Requires expectedVersion. Same-key retries replay 204; new actions on deleted targets return 404. Transfer legs cannot be deleted here.",
        tags: ["Transactions"],
        security,
        params: transactionParamsSchema,
        headers: writeHeaders,
        body: deleteTransactionSchema,
        response: { 204: z.null(), ...errors },
      },
    },
    async (request, reply) =>
      sendFinancialWrite(
        reply,
        await deleteTransaction(
          db,
          await financialWriteIdentity(auth, config, request),
          request.params.transactionId,
          request.body,
        ),
      ),
  );
  app.post(
    "/api/v1/ledgers/:ledgerId/transactions/:transactionId/restore",
    {
      schema: {
        summary: "Restore a deleted transaction",
        description:
          "Restores the same transaction with its historical references and a new version. Requires the deleted version, owner/editor access, a trusted Origin and an idempotency key. Archived references may be retained; tombstoned references and independent transfer legs cannot be restored. Posted balance overflow rolls back restoration.",
        tags: ["Transactions"],
        security,
        params: transactionParamsSchema,
        headers: writeHeaders,
        body: restoreTransactionSchema,
        response: { 200: transactionSchema, ...errors },
      },
    },
    async (request, reply) =>
      sendFinancialWrite(
        reply,
        await restoreTransaction(
          db,
          await financialWriteIdentity(auth, config, request),
          request.params.transactionId,
          request.body,
        ),
      ),
  );
}
