import {
  type Contact,
  newId,
  type Receivable,
  type ReceivablePayment,
} from "@ledgerline/shared";
import { inArray } from "drizzle-orm";
import { afterAll, beforeAll, describe, expect, it } from "vitest";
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
  receivableEvents,
  receivablePayments,
  receivables,
  session,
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

// A stale version answers 409 on every contact and service write, never 404 (API-C6). Written before the tidy that
// moved the check into the repositories, so it passes both before and after: it pins what a person sees.
const url = requireTestDatabase("Stale version tests");
const config = testConfig(url, "stale-versions");
const { db, pool } = createDatabase(url),
  app = await buildApp(db, config);
const ledgerId = newId(),
  userId = newId();
let cookie = "",
  accountId = "",
  categoryId = "",
  client: Contact;
const email = `stale-${userId}@example.com`;
const money = (amount: number) => ({ amount, currency: "USD" });
const send = (
  path: string,
  body: unknown,
  method: "POST" | "PATCH" | "DELETE" = "POST",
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
async function service(): Promise<Receivable> {
  const r = await send("/receivables", {
    contactId: client.id,
    description: "Website work",
    serviceDate: "2026-10-07",
    dueDate: "2026-10-20",
    amount: money(10000),
  });
  expect(r.statusCode, r.body).toBe(201);
  return r.json();
}
async function pay(s: Receivable): Promise<ReceivablePayment> {
  const r = await send(`/receivables/${s.id}/payments`, {
    amount: money(4000),
    accountId,
    categoryId,
    date: "2026-10-07",
    time: null,
    note: null,
    expectedReceivableVersion: s.version,
  });
  expect(r.statusCode, r.body).toBe(201);
  return r.json();
}
const STALE = 99;
const person = { phone: null, email: null, note: null };
const isConflict = (r: { statusCode: number; json: () => unknown }) => {
  expect(r.statusCode).toBe(409);
  expect(r.json()).toMatchObject({
    detail: "This record changed. Reload it before trying again.",
  });
};

beforeAll(async () => {
  await applyMigrations(url);
  await db.insert(ledgers).values({ id: ledgerId, name: "Stale versions" });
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
    name: "Receiving",
    type: "bank",
    openingBalance: 1000,
  });
  await db
    .insert(categories)
    .values({ id: categoryId, ledgerId, name: "Services", kind: "income" });
  const r = await send("/contacts", { name: "Sam" });
  expect(r.statusCode, r.body).toBe(201);
  client = r.json();
});
afterAll(async () => {
  await app.close();
  await db.transaction(async (tx) => {
    await tx
      .delete(receivableEvents)
      .where(inArray(receivableEvents.ledgerId, [ledgerId]));
    await tx
      .delete(receivablePayments)
      .where(inArray(receivablePayments.ledgerId, [ledgerId]));
    await tx
      .delete(transactions)
      .where(inArray(transactions.ledgerId, [ledgerId]));
    await tx
      .delete(receivables)
      .where(inArray(receivables.ledgerId, [ledgerId]));
    await tx.delete(contacts).where(inArray(contacts.ledgerId, [ledgerId]));
  });
  await db.delete(categories).where(inArray(categories.ledgerId, [ledgerId]));
  await db.delete(accounts).where(inArray(accounts.ledgerId, [ledgerId]));
  await db
    .delete(writeReceipts)
    .where(inArray(writeReceipts.ledgerId, [ledgerId]));
  await db
    .delete(ledgerMembers)
    .where(inArray(ledgerMembers.ledgerId, [ledgerId]));
  await db.delete(ledgers).where(inArray(ledgers.id, [ledgerId]));
  await db.delete(session).where(inArray(session.userId, [userId]));
  await db.delete(credentials).where(inArray(credentials.userId, [userId]));
  await db.delete(user).where(inArray(user.id, [userId]));
  await pool.end();
});

describe("a stale version answers 409", () => {
  it("on a client: edit, archive, unarchive and delete", async () => {
    isConflict(
      await send(
        `/contacts/${client.id}`,
        { ...person, name: "Sam B", expectedVersion: STALE },
        "PATCH",
      ),
    );
    isConflict(
      await send(`/contacts/${client.id}/archive`, { expectedVersion: STALE }),
    );
    isConflict(
      await send(`/contacts/${client.id}/unarchive`, {
        expectedVersion: STALE,
      }),
    );
    isConflict(
      await send(
        `/contacts/${client.id}`,
        { expectedVersion: STALE },
        "DELETE",
      ),
    );
  });

  it("on a service: edit, write off, reopen, delete and restore", async () => {
    const s = await service();
    isConflict(
      await send(
        `/receivables/${s.id}`,
        {
          contactId: client.id,
          description: s.description,
          serviceDate: s.serviceDate,
          dueDate: s.dueDate,
          amount: s.amount,
          expectedVersion: STALE,
        },
        "PATCH",
      ),
    );
    isConflict(
      await send(`/receivables/${s.id}/write-off`, { expectedVersion: STALE }),
    );
    isConflict(
      await send(`/receivables/${s.id}/reopen`, { expectedVersion: STALE }),
    );
    isConflict(
      await send(`/receivables/${s.id}`, { expectedVersion: STALE }, "DELETE"),
    );
    isConflict(
      await send(`/receivables/${s.id}/restore`, { expectedVersion: STALE }),
    );
  });

  it("on a payment: add, edit, delete and restore, for the payment's and the service's version", async () => {
    const s = await service();
    isConflict(
      await send(`/receivables/${s.id}/payments`, {
        amount: money(1000),
        accountId,
        categoryId,
        date: "2026-10-07",
        time: null,
        note: null,
        expectedReceivableVersion: STALE,
      }),
    );
    const p = await pay(s);
    const path = `/receivables/${p.receivableId}/payments/${p.id}`;
    const fields = {
      amount: money(2000),
      accountId,
      categoryId,
      date: "2026-10-07",
      time: null,
      note: null,
    };
    isConflict(
      await send(
        path,
        {
          ...fields,
          expectedVersion: STALE,
          expectedReceivableVersion: p.receivable.version,
        },
        "PATCH",
      ),
    );
    isConflict(
      await send(
        path,
        {
          ...fields,
          expectedVersion: p.version,
          expectedReceivableVersion: STALE,
        },
        "PATCH",
      ),
    );
    isConflict(
      await send(
        path,
        {
          expectedVersion: STALE,
          expectedReceivableVersion: p.receivable.version,
        },
        "DELETE",
      ),
    );
    isConflict(
      await send(`${path}/restore`, {
        expectedVersion: STALE,
        expectedReceivableVersion: p.receivable.version,
      }),
    );
  });

  it("and a record that does not exist still answers 404", async () => {
    expect(
      (
        await send(
          `/contacts/${newId()}`,
          { ...person, name: "Nobody", expectedVersion: 1 },
          "PATCH",
        )
      ).statusCode,
    ).toBe(404);
    expect(
      (await send(`/receivables/${newId()}/write-off`, { expectedVersion: 1 }))
        .statusCode,
    ).toBe(404);
  });
});
