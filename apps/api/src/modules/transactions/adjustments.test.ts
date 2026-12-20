import { newId, type Transaction, transactionSchema } from "@ledgerline/shared";
import { and, eq, inArray } from "drizzle-orm";
import { afterAll, beforeAll, beforeEach, describe, expect, it } from "vitest";
import { buildApp } from "../../app";
import { createDatabase } from "../../db/client";
import { applyMigrations } from "../../db/migrate";
import {
  accounts,
  categories,
  contacts,
  account as credentials,
  ledgerMembers,
  ledgers,
  session,
  tags,
  transactions,
  user,
  writeReceipts,
} from "../../db/schema";
import {
  requireTestDatabase,
  seedUser,
  signInCookie,
  testConfig,
} from "../../test-support/harness";

// ADR 0059: a balance correction is an entry of its own kind. It moves an account's balance and nothing else:
// no income, spending, category, budget or report figure counts it.
const url = requireTestDatabase("Balance correction tests");
const config = testConfig(url, "adjustments");
const { db, pool } = createDatabase(url);
const app = await buildApp(db, config);
const ledgerId = newId();
const otherLedger = newId();
const ledgerIds = [ledgerId, otherLedger];
const people = {
  owner: { id: newId(), email: "adjustments-owner@example.com" },
  viewer: { id: newId(), email: "adjustments-viewer@example.com" },
};
let ownerCookie = "";
let viewerCookie = "";
let accountId = "";
let foreignAccountId = "";
let categoryId = "";
let incomeCategoryId = "";
const base = (ledger = ledgerId) => `/api/v1/ledgers/${ledger}`;
const money = (amount: number) => ({ amount, currency: "USD" });
const headers = (cookie = ownerCookie) => ({
  "content-type": "application/json",
  cookie,
  origin: config.APP_URL,
  "idempotency-key": newId(),
});
const correction = (over: Record<string, unknown> = {}) => ({
  accountId,
  categoryId: null,
  kind: "adjustment",
  date: "2026-10-07",
  amount: money(4250),
  ...over,
});
const send = (
  method: "POST" | "PATCH" | "DELETE",
  path: string,
  payload: unknown,
  cookie = ownerCookie,
) =>
  app.inject({
    method,
    url: path,
    headers: headers(cookie),
    payload: JSON.stringify(payload),
  });
const create = (payload: unknown = correction(), ledger = ledgerId) =>
  send("POST", `${base(ledger)}/transactions`, payload);
const read = (path: string, cookie = ownerCookie) =>
  app.inject({ url: `${base()}${path}`, headers: { cookie } });
async function saved(payload: unknown = correction()): Promise<Transaction> {
  const response = await create(payload);
  expect(response.statusCode, response.body).toBe(201);
  return transactionSchema.parse(response.json());
}
async function balance(id = accountId) {
  const response = await read(`/accounts/${id}`);
  expect(response.statusCode).toBe(200);
  return response.json().balance.amount as number;
}
async function ordinary(kind: "expense" | "income", amount: number) {
  const response = await create({
    accountId,
    categoryId: kind === "expense" ? categoryId : incomeCategoryId,
    kind,
    date: "2026-10-07",
    amount: money(amount),
  });
  expect(response.statusCode, response.body).toBe(201);
}

async function clear() {
  await db
    .delete(transactions)
    .where(inArray(transactions.ledgerId, ledgerIds));
  await db.delete(tags).where(inArray(tags.ledgerId, ledgerIds));
  await db.delete(categories).where(inArray(categories.ledgerId, ledgerIds));
  await db.delete(accounts).where(inArray(accounts.ledgerId, ledgerIds));
  await db.delete(contacts).where(inArray(contacts.ledgerId, ledgerIds));
  await db
    .delete(writeReceipts)
    .where(inArray(writeReceipts.ledgerId, ledgerIds));
}
beforeAll(async () => {
  await applyMigrations(url);
  await db
    .insert(ledgers)
    .values(
      ledgerIds.map((id) => ({ id, name: "Synthetic correction suite" })),
    );
  await seedUser(db, config, {
    ...people.owner,
    name: "owner",
    ledgerId,
    role: "owner",
  });
  await seedUser(db, config, {
    ...people.viewer,
    name: "viewer",
    ledgerId,
    role: "viewer",
  });
  await app.ready();
  ownerCookie = await signInCookie(app, config, people.owner.email);
  viewerCookie = await signInCookie(app, config, people.viewer.email);
});
beforeEach(async () => {
  await clear();
  accountId = newId();
  foreignAccountId = newId();
  categoryId = newId();
  incomeCategoryId = newId();
  await db.insert(accounts).values([
    {
      id: accountId,
      ledgerId,
      name: "Checking",
      type: "bank",
      openingBalance: 10000,
    },
    {
      id: foreignAccountId,
      ledgerId: otherLedger,
      name: "Foreign",
      type: "bank",
      openingBalance: 500,
    },
  ]);
  await db.insert(categories).values([
    { id: categoryId, ledgerId, name: "Food", kind: "expense" },
    { id: incomeCategoryId, ledgerId, name: "Salary", kind: "income" },
  ]);
});
afterAll(async () => {
  await app.close();
  await clear();
  const peopleIds = Object.values(people).map((person) => person.id);
  await db.delete(session).where(inArray(session.userId, peopleIds));
  await db.delete(credentials).where(inArray(credentials.userId, peopleIds));
  await db
    .delete(ledgerMembers)
    .where(inArray(ledgerMembers.ledgerId, ledgerIds));
  await db.delete(ledgers).where(inArray(ledgers.id, ledgerIds));
  await db.delete(user).where(inArray(user.id, peopleIds));
  await pool.end();
});

describe("Balance corrections (ADR 0059)", () => {
  it("saves a correction of either sign with no category and moves the balance", async () => {
    const up = await saved(correction({ amount: money(4250) }));
    expect(up).toMatchObject({
      kind: "adjustment",
      categoryId: null,
      isSplit: false,
      status: "cleared",
      payee: null,
      time: null,
      amount: money(4250),
      baseAmount: money(4250),
      tags: [],
      splits: [],
    });
    expect(await balance()).toBe(14250);
    await saved(correction({ amount: money(-1250), note: "Cash in the jar" }));
    expect(await balance()).toBe(13000);
  });

  it("refuses a zero amount, a category, splits, tags, a payee, a time or a pending status", async () => {
    const bad: Record<string, unknown>[] = [
      { amount: money(0) },
      { categoryId },
      { categoryId: incomeCategoryId },
      {
        categoryId: null,
        splits: [
          { categoryId, amount: money(-100) },
          { categoryId, amount: money(-200) },
        ],
      },
      { tagIds: [newId()] },
      { payee: "Corner shop" },
      { time: "09:30" },
      { status: "pending" },
    ];
    for (const over of bad) {
      const response = await create(correction(over));
      expect(response.statusCode, JSON.stringify(over)).toBe(400);
    }
    expect(await balance()).toBe(10000);
  });

  it("does not count in income, spending, categories, cash flow or Home's money in and out", async () => {
    await ordinary("expense", -2000);
    await ordinary("income", 5000);
    const before = {
      home: (await read("/home?month=2026-10")).json(),
      spending: (await read("/reports/spending?month=2026-10")).json(),
      flow: (await read("/reports/cash-flow?to=2026-10&months=1")).json(),
    };
    await saved(correction({ amount: money(777) }));
    await saved(correction({ amount: money(-333) }));
    const after = {
      home: (await read("/home?month=2026-10")).json(),
      spending: (await read("/reports/spending?month=2026-10")).json(),
      flow: (await read("/reports/cash-flow?to=2026-10&months=1")).json(),
    };
    expect(after.spending).toEqual(before.spending);
    expect(after.flow).toEqual(before.flow);
    expect(after.home.moneyIn).toEqual(before.home.moneyIn);
    expect(after.home.moneyOut).toEqual(before.home.moneyOut);
  });

  it("counts in the account balance, Home's net worth and the net-worth report", async () => {
    const before = (await read("/home?month=2026-10")).json();
    await saved(correction({ amount: money(-1500) }));
    const after = (await read("/home?month=2026-10")).json();
    expect(after.netWorth.amount - before.netWorth.amount).toBe(-1500);
    expect(await balance()).toBe(8500);
    const worth = (await read("/reports/net-worth?to=2026-10&months=1")).json();
    expect(worth.months.at(-1).netWorth.amount).toBe(after.netWorth.amount);
  });

  it("lists, filters and totals it like any entry", async () => {
    await ordinary("expense", -2000);
    const entry = await saved(correction({ amount: money(900) }));
    const only = (await read("/transactions?kind=adjustment")).json();
    expect(only.items.map((item: Transaction) => item.id)).toEqual([entry.id]);
    const expensesOnly = (await read("/transactions?kind=expense")).json();
    expect(
      expensesOnly.items.every((item: Transaction) => item.kind === "expense"),
    ).toBe(true);
    const all = (await read("/transactions")).json();
    expect(all.items).toHaveLength(2);
    const totals = (await read("/transactions/totals?kind=adjustment")).json();
    expect(totals.totals).toEqual([
      {
        currency: "USD",
        moneyIn: money(900),
        moneyOut: money(0),
        net: money(900),
        count: 1,
      },
    ]);
    const fetched = await read(`/transactions/${entry.id}`);
    expect(fetched.json()).toMatchObject({ kind: "adjustment", id: entry.id });
  });

  it("edits the amount, date, account and note, and keeps it a correction", async () => {
    const entry = await saved(correction({ amount: money(4250) }));
    const response = await send("PATCH", `${base()}/transactions/${entry.id}`, {
      amount: money(-100),
      date: "2026-10-09",
      note: "Counted again",
      expectedVersion: entry.version,
    });
    expect(response.statusCode, response.body).toBe(200);
    expect(response.json()).toMatchObject({
      kind: "adjustment",
      categoryId: null,
      amount: money(-100),
      date: "2026-10-09",
      note: "Counted again",
      version: entry.version + 1,
    });
    expect(await balance()).toBe(9900);
  });

  it("never turns into an ordinary entry, and an ordinary entry never becomes a correction", async () => {
    const entry = await saved(correction());
    const toExpense = await send(
      "PATCH",
      `${base()}/transactions/${entry.id}`,
      {
        kind: "expense",
        categoryId,
        amount: money(-100),
        expectedVersion: entry.version,
      },
    );
    expect(toExpense.statusCode, toExpense.body).toBe(409);
    const withCategory = await send(
      "PATCH",
      `${base()}/transactions/${entry.id}`,
      { categoryId, expectedVersion: entry.version },
    );
    expect(withCategory.statusCode, withCategory.body).toBe(400);
    const plain = await create({
      accountId,
      categoryId,
      kind: "expense",
      date: "2026-10-07",
      amount: money(-100),
    });
    const plainEntry = transactionSchema.parse(plain.json());
    const toCorrection = await send(
      "PATCH",
      `${base()}/transactions/${plainEntry.id}`,
      { kind: "adjustment", categoryId: null, expectedVersion: 1 },
    );
    expect(toCorrection.statusCode, toCorrection.body).toBe(409);
    expect(await balance()).toBe(10000 + 4250 - 100);
  });

  it("deletes and restores with the balance following, and replays the same key", async () => {
    const key = newId();
    const request = {
      method: "POST" as const,
      url: `${base()}/transactions`,
      headers: { ...headers(), "idempotency-key": key },
      payload: JSON.stringify(correction({ amount: money(321) })),
    };
    const first = await app.inject(request);
    const again = await app.inject(request);
    expect(first.statusCode).toBe(201);
    expect(again.statusCode).toBe(201);
    expect(again.json().id).toBe(first.json().id);
    expect(await balance()).toBe(10321);
    const entry = transactionSchema.parse(first.json());
    const removed = await send("DELETE", `${base()}/transactions/${entry.id}`, {
      expectedVersion: entry.version,
    });
    expect(removed.statusCode).toBe(204);
    expect(await balance()).toBe(10000);
    const restored = await send(
      "POST",
      `${base()}/transactions/${entry.id}/restore`,
      { expectedVersion: entry.version + 1 },
    );
    expect(restored.statusCode, restored.body).toBe(200);
    expect(restored.json().kind).toBe("adjustment");
    expect(await balance()).toBe(10321);
  });

  it("is refused on an archived account, a client's balance account and another ledger's account", async () => {
    await db
      .update(accounts)
      .set({ archivedAt: new Date() })
      .where(eq(accounts.id, accountId));
    expect((await create(correction())).statusCode).toBe(409);
    await db
      .update(accounts)
      .set({ archivedAt: null })
      .where(eq(accounts.id, accountId));
    const contactId = newId();
    await db.insert(contacts).values({
      id: contactId,
      ledgerId,
      name: "Synthetic client",
    });
    await db
      .update(accounts)
      .set({ contactId, type: "loan" })
      .where(eq(accounts.id, accountId));
    expect((await create(correction())).statusCode).toBe(409);
    await db
      .update(accounts)
      .set({ contactId: null, type: "bank" })
      .where(eq(accounts.id, accountId));
    const foreign = await create(correction({ accountId: foreignAccountId }));
    expect(foreign.statusCode).toBe(404);
    expect(await balance()).toBe(10000);
  });

  it("keeps ledgers apart: nobody else reads, edits or deletes it, and a viewer cannot write", async () => {
    const entry = await saved();
    expect(
      (await create(correction(), otherLedger)).statusCode,
    ).toBeGreaterThanOrEqual(400);
    const elsewhere = await app.inject({
      url: `${base(otherLedger)}/transactions/${entry.id}`,
      headers: { cookie: ownerCookie },
    });
    expect(elsewhere.statusCode).toBeGreaterThanOrEqual(403);
    const viewerWrite = await send(
      "POST",
      `${base()}/transactions`,
      correction(),
      viewerCookie,
    );
    expect(viewerWrite.statusCode).toBe(403);
    const viewerEdit = await send(
      "PATCH",
      `${base()}/transactions/${entry.id}`,
      { note: "x", expectedVersion: entry.version },
      viewerCookie,
    );
    expect(viewerEdit.statusCode).toBe(403);
    const rows = await db
      .select()
      .from(transactions)
      .where(
        and(
          eq(transactions.ledgerId, otherLedger),
          eq(transactions.kind, "adjustment"),
        ),
      );
    expect(rows).toHaveLength(0);
  });

  it("holds an account's deletion back until its corrections are deleted", async () => {
    const entry = await saved();
    const account = (await read(`/accounts/${accountId}`)).json();
    const blocked = await send("DELETE", `${base()}/accounts/${accountId}`, {
      expectedVersion: account.version,
    });
    expect(blocked.statusCode).toBe(409);
    await send("DELETE", `${base()}/transactions/${entry.id}`, {
      expectedVersion: entry.version,
    });
    const allowed = await send("DELETE", `${base()}/accounts/${accountId}`, {
      expectedVersion: account.version,
    });
    expect(allowed.statusCode).toBe(204);
  });

  it("is held to the same rules by PostgreSQL itself (migration 0031)", async () => {
    const row = (over: Record<string, unknown> = {}) => ({
      id: newId(),
      ledgerId,
      accountId,
      kind: "adjustment" as const,
      date: "2026-10-07",
      amount: 500,
      currency: "USD",
      fxRate: "1",
      baseAmount: 500,
      ...over,
    });
    const insert = (over?: Record<string, unknown>) =>
      db.insert(transactions).values(row(over));
    await expect(insert()).resolves.toBeDefined();
    await expect(
      insert({ amount: -500, baseAmount: -500 }),
    ).resolves.toBeDefined();
    const refused: Record<string, unknown>[] = [
      { amount: 0, baseAmount: 0 },
      { categoryId },
      { status: "pending" },
      { payee: "Corner shop" },
      { time: "09:30" },
      { isSplit: true },
      { transferId: newId() },
    ];
    for (const over of refused)
      await expect(insert(over), JSON.stringify(over)).rejects.toThrow();
    // The old rules still hold for the old kinds.
    await expect(
      insert({ kind: "expense", categoryId, amount: 500, baseAmount: 500 }),
    ).rejects.toThrow();
    await expect(
      insert({ kind: "income", categoryId: null, amount: 500 }),
    ).rejects.toThrow();
  });

  it("goes out in the sync pull and the CSV export as a correction, and comes in through the sync push", async () => {
    const entry = await saved(correction({ note: "Counted" }));
    const pulled = await read("/sync");
    expect(pulled.statusCode, pulled.body).toBe(200);
    const row = pulled
      .json()
      .changes.transactions.find(
        (item: { id: string }) => item.id === entry.id,
      );
    expect(row).toMatchObject({ kind: "adjustment", categoryId: null });
    const csv = await read("/exports/transactions.csv");
    expect(csv.statusCode).toBe(200);
    expect(csv.body).toContain("adjustment");
    const id = newId();
    const pushed = await app.inject({
      method: "POST",
      url: `${base()}/sync`,
      headers: {
        "content-type": "application/json",
        cookie: ownerCookie,
        origin: config.APP_URL,
      },
      payload: JSON.stringify({
        mutations: [
          {
            id,
            type: "transaction.create",
            editedAt: new Date().toISOString(),
            body: correction({ amount: money(-60) }),
          },
        ],
      }),
    });
    expect(pushed.statusCode, pushed.body).toBe(200);
    expect(pushed.json().results[0].status).toBe("applied");
    expect(await balance()).toBe(10000 + 4250 - 60);
  });
});
