import { type Contact, newId, type Receivable } from "@ledgerline/shared";
import { inArray } from "drizzle-orm";
import { afterAll, beforeAll, describe, expect, it } from "vitest";
import { buildApp } from "./app";
import { createDatabase } from "./db/client";
import { applyMigrations } from "./db/migrate";
import {
  accounts,
  categories,
  contacts,
  account as credentials,
  currencies,
  exchangeRates,
  importBatches,
  ledgerMembers,
  ledgers,
  receivableEvents,
  receivablePayments,
  receivables,
  session,
  transactions,
  user,
  writeReceipts,
} from "./db/schema";
import { checkOwedLimits } from "./modules/receivables/balance-service";
import {
  requireTestDatabase,
  seedUser,
  signInCookie,
  testConfig,
} from "./test-support/harness";
import { countQueries } from "./test-support/query-count";

// A list answers with the same number of statements for a few rows as for many: nothing is read once per row (WP-26).
const url = requireTestDatabase("Query count tests");
const config = testConfig(url, "query-count");
const { db, pool } = createDatabase(url),
  app = await buildApp(db, config);
const ledgerId = newId(),
  userId = newId();
const email = `count-${userId}@example.com`;
let cookie = "",
  accountId = "",
  euroId = "",
  categoryId = "",
  expenseId = "";
const money = (amount: number, currency = "USD") => ({ amount, currency });
const send = (path: string, body: unknown, method: "POST" | "PUT" = "POST") =>
  app.inject({
    url: `/api/v1/ledgers/${ledgerId}${path}`,
    method,
    headers: {
      cookie,
      origin: config.APP_URL,
      "idempotency-key": newId(),
      "content-type": "application/json",
    },
    payload: JSON.stringify(body),
  });
const read = (path: string) =>
  app.inject({
    url: `/api/v1/ledgers/${ledgerId}${path}`,
    headers: { cookie },
  });
async function client(origin?: "loan"): Promise<Contact> {
  const r = await send("/contacts", {
    name: `Person ${newId().slice(0, 8)}`,
    ...(origin ? { origin } : {}),
  });
  expect(r.statusCode, r.body).toBe(201);
  return r.json();
}
async function service(who: Contact, currency = "USD"): Promise<Receivable> {
  const r = await send("/receivables", {
    contactId: who.id,
    description: "Work",
    serviceDate: "2026-10-07",
    dueDate: null,
    amount: money(10000, currency),
  });
  expect(r.statusCode, r.body).toBe(201);
  return r.json();
}
/** Statements for one read, after one throwaway read so lazily loaded modules do not count. */
async function cost(path: string) {
  await read(path);
  return countQueries(async () => {
    const r = await read(path);
    expect(r.statusCode, r.body).toBe(200);
  });
}

beforeAll(async () => {
  await applyMigrations(url);
  await db.insert(ledgers).values({ id: ledgerId, name: "Query count" });
  await seedUser(db, config, {
    id: userId,
    email,
    name: "owner",
    ledgerId,
    role: "owner",
  });
  await app.ready();
  cookie = await signInCookie(app, config, email);
  accountId = newId();
  categoryId = newId();
  await db.insert(accounts).values({
    id: accountId,
    ledgerId,
    name: "Checking",
    type: "bank",
    openingBalance: 1000,
  });
  euroId = newId();
  expenseId = newId();
  await db.insert(accounts).values({
    id: euroId,
    ledgerId,
    name: "Euros",
    type: "bank",
    currency: "EUR",
    openingBalance: 0,
  });
  await db.insert(categories).values([
    { id: categoryId, ledgerId, name: "Services", kind: "income" },
    { id: expenseId, ledgerId, name: "Shops", kind: "expense" },
  ]);
  for (const code of ["EUR", "GBP", "JPY", "CAD"]) {
    expect((await send("/currencies", { code })).statusCode).toBe(201);
    expect(
      (
        await send(
          "/exchange-rates",
          { code, date: "2026-10-01", rate: "1.1" },
          "PUT",
        )
      ).statusCode,
    ).toBe(201);
  }
});
afterAll(async () => {
  await app.close();
  const ids = [ledgerId];
  await db.transaction(async (tx) => {
    await tx
      .delete(receivableEvents)
      .where(inArray(receivableEvents.ledgerId, ids));
    await tx
      .delete(receivablePayments)
      .where(inArray(receivablePayments.ledgerId, ids));
    await tx.delete(transactions).where(inArray(transactions.ledgerId, ids));
    await tx.delete(receivables).where(inArray(receivables.ledgerId, ids));
    await tx.delete(importBatches).where(inArray(importBatches.ledgerId, ids));
    await tx.delete(accounts).where(inArray(accounts.ledgerId, ids));
    await tx.delete(contacts).where(inArray(contacts.ledgerId, ids));
  });
  await db.delete(exchangeRates).where(inArray(exchangeRates.ledgerId, ids));
  await db.delete(currencies).where(inArray(currencies.ledgerId, ids));
  await db.delete(categories).where(inArray(categories.ledgerId, ids));
  await db.delete(writeReceipts).where(inArray(writeReceipts.ledgerId, ids));
  await db.delete(ledgerMembers).where(inArray(ledgerMembers.ledgerId, ids));
  await db.delete(ledgers).where(inArray(ledgers.id, ids));
  await db.delete(session).where(inArray(session.userId, [userId]));
  await db.delete(credentials).where(inArray(credentials.userId, [userId]));
  await db.delete(user).where(inArray(user.id, [userId]));
  await pool.end();
});

let importLine = 0;
const importRow = (i: number) => ({
  line: ++importLine,
  date: `2026-10-0${1 + (i % 9)}`,
  time: null,
  kind: "expense",
  amount: 100 + i,
  categoryId: expenseId,
  payee: `Shop ${i}`,
  note: null,
  status: "cleared",
  sourceId: null,
});
/** Statements for importing `rows` lines into an account. */
async function importCost(account: string, rows: number) {
  return countQueries(async () => {
    const r = await send("/imports", {
      accountId: account,
      sourceName: "file.csv",
      rows: Array.from({ length: rows }, (_, i) => importRow(i)),
    });
    expect(r.statusCode, r.body.slice(0, 300)).toBe(201);
  });
}

describe("an import does not read or write once per row", () => {
  it("in the base currency: 600 lines cost about what 100 do", async () => {
    const few = await importCost(accountId, 100);
    const many = await importCost(accountId, 600);
    expect(many - few).toBeLessThanOrEqual(6);
  });

  it("in another currency: the rate of each date is read once", async () => {
    const few = await importCost(euroId, 100);
    const many = await importCost(euroId, 600);
    expect(many - few).toBeLessThanOrEqual(6);
  });
});

describe("a list does not read once per row", () => {
  it("services: the received amounts come in one read", async () => {
    const who = await client();
    await service(who);
    const few = await cost("/receivables?limit=100");
    for (let i = 0; i < 8; i++) await service(who);
    expect(await cost("/receivables?limit=100")).toBe(few);
  });

  it("clients: the newest rates come in one read for every client", async () => {
    const first = await client();
    await service(first, "EUR");
    const few = await cost("/contacts?limit=100");
    for (const code of ["GBP", "JPY", "CAD", "EUR"]) {
      const who = await client();
      await service(who, code);
    }
    expect(await cost("/contacts?limit=100")).toBe(few);
  });

  it("people with loans: the accounts and balances come in one read each", async () => {
    const first = await client("loan");
    const opened = await send(`/contacts/${first.id}/loans/opening`, {
      amount: money(500),
    });
    expect(opened.statusCode, opened.body).toBe(200);
    const few = await cost("/loans?limit=100");
    for (let i = 0; i < 5; i++) {
      const who = await client("loan");
      const r = await send(`/contacts/${who.id}/loans/opening`, {
        amount: money(500 + i),
      });
      expect(r.statusCode, r.body).toBe(200);
    }
    expect(await cost("/loans?limit=100")).toBe(few);
  });

  it("what is owed: the limits are checked with one read of the open services", async () => {
    expect(await countQueries(() => checkOwedLimits(db, ledgerId))).toBe(1);
  });

  it("pinned currencies: the latest rates come in one read", async () => {
    const all = await cost("/currencies");
    expect(all).toBeGreaterThan(0);
    // Four currencies are pinned. One more must not add a statement.
    expect((await send("/currencies", { code: "CHF" })).statusCode).toBe(201);
    expect(await cost("/currencies")).toBe(all);
  });
});
