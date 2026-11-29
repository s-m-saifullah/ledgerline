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
const send = (
  path: string,
  body: unknown,
  method: "POST" | "PUT" | "DELETE" = "POST",
) =>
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

describe("a page gives each row its own figures", () => {
  it("services: what each has received, without a deleted payment or another service's", async () => {
    const who = await client();
    const [paid, undone, untouched] = [
      await service(who),
      await service(who),
      await service(who),
    ];
    const pay = async (s: Receivable, amount: number) => {
      const r = await send(`/receivables/${s.id}/payments`, {
        amount: money(amount),
        accountId,
        categoryId,
        date: "2026-10-07",
        time: null,
        note: null,
        expectedReceivableVersion: s.version,
      });
      expect(r.statusCode, r.body).toBe(201);
      return r.json() as {
        id: string;
        version: number;
        receivable: Receivable;
      };
    };
    await pay(paid, 4000);
    const gone = await pay(undone, 2500);
    const removed = await send(
      `/receivables/${undone.id}/payments/${gone.id}`,
      {
        expectedVersion: gone.version,
        expectedReceivableVersion: gone.receivable.version,
      },
      "DELETE",
    );
    expect(removed.statusCode, removed.body).toBe(204);
    const listed = (await read("/receivables?limit=100")).json()
      .items as Receivable[];
    const received = (id: string) =>
      listed.find((s) => s.id === id)?.received.amount;
    expect(received(paid.id)).toBe(4000);
    expect(received(undone.id)).toBe(0);
    expect(received(untouched.id)).toBe(0);
  });

  it("people with loans: each person's accounts by currency, each with its own balance", async () => {
    const who = await client("loan");
    for (const [amount, currency] of [
      [500, "USD"],
      [700, "EUR"],
    ] as const) {
      const r = await send(`/contacts/${who.id}/loans/opening`, {
        amount: money(amount, currency),
      });
      expect(r.statusCode, r.body).toBe(200);
    }
    const people = (await read("/loans?limit=100")).json().items as {
      id: string;
      balances: { currency: string; balance: { amount: number } }[];
    }[];
    const mine = people.find((p) => p.id === who.id);
    expect(mine?.balances.map((b) => [b.currency, b.balance.amount])).toEqual([
      ["EUR", 700],
      ["USD", 500],
    ]);
  });

  it("an import: each line is priced at the rate of its own date", async () => {
    expect(
      (
        await send(
          "/exchange-rates",
          { code: "EUR", date: "2026-10-05", rate: "2" },
          "PUT",
        )
      ).statusCode,
    ).toBe(201);
    const lines = [
      ["2026-10-02", "Early rate"],
      ["2026-10-06", "Later rate"],
    ] as const;
    const r = await send("/imports", {
      accountId: euroId,
      sourceName: "rates.csv",
      rows: lines.map(([date, payee], i) => ({
        ...importRow(i),
        date,
        amount: 1000,
        payee,
      })),
    });
    expect(r.statusCode, r.body).toBe(201);
    const saved = await db
      .select()
      .from(transactions)
      .where(
        inArray(
          transactions.payee,
          lines.map(([, payee]) => payee),
        ),
      );
    const byPayee = new Map(saved.map((row) => [row.payee, row]));
    expect(byPayee.get("Early rate")?.baseAmount).toBe(-1100);
    expect(byPayee.get("Later rate")?.baseAmount).toBe(-2000);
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
