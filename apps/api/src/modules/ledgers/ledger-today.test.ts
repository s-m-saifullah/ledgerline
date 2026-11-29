import { netWorthReportSchema, newId } from "@ledgerline/shared";
import { eq, inArray } from "drizzle-orm";
import { afterAll, beforeAll, describe, expect, it } from "vitest";
import { buildApp } from "../../app";
import { createDatabase } from "../../db/client";
import { applyMigrations } from "../../db/migrate";
import {
  accounts,
  categories,
  account as credentials,
  currencies,
  exchangeRates,
  ledgerMembers,
  ledgers,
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

// "Today" is the ledger's own day, never the server's UTC day (API-C7). Three ledgers read the same clock: one ahead of
// UTC (Auckland), one behind (Los Angeles) and one with no zone set, which stays on UTC.
const url = requireTestDatabase("Ledger today tests");
const config = testConfig(url, "ledger-today");
const { db, pool } = createDatabase(url);
/**
 * 2025-01-28 20:00 UTC is already the 29th in Auckland; 2025-01-29 03:00 UTC is still the 28th in Los Angeles. The days
 * are long past, so a route that forgot the injected clock and read the real one gives a different answer on any day.
 */
const AHEAD = new Date("2025-01-28T20:00:00Z");
const BEHIND = new Date("2025-01-29T03:00:00Z");
let clock = AHEAD;
const app = await buildApp(db, config, {
  now: () => clock,
  fetchRate: async () => ({ date: "2025-01-30", rate: "1.1" }),
});
const auckland = newId(),
  losAngeles = newId(),
  plain = newId(),
  ids = [auckland, losAngeles, plain],
  userId = newId();
const email = `today-${userId}@example.com`;
let cookie = "";
const call = (
  ledger: string,
  path: string,
  method: "GET" | "POST" | "PUT" = "GET",
  payload?: unknown,
) =>
  app.inject({
    url: `/api/v1/ledgers/${ledger}${path}`,
    method,
    headers: {
      cookie,
      origin: config.APP_URL,
      "idempotency-key": newId(),
      "content-type": "application/json",
    },
    ...(payload === undefined ? {} : { payload: JSON.stringify(payload) }),
  });

beforeAll(async () => {
  await applyMigrations(url);
  await db.insert(ledgers).values([
    { id: auckland, name: "Auckland" },
    { id: losAngeles, name: "Los Angeles" },
    { id: plain, name: "No zone" },
  ]);
  await db
    .update(ledgers)
    .set({ timeZone: "Pacific/Auckland" })
    .where(eq(ledgers.id, auckland));
  await db
    .update(ledgers)
    .set({ timeZone: "America/Los_Angeles" })
    .where(eq(ledgers.id, losAngeles));
  await seedUser(db, config, {
    id: userId,
    email,
    name: "owner",
    ledgerId: auckland,
    role: "owner",
  });
  await db.insert(ledgerMembers).values(
    [losAngeles, plain].map((ledgerId) => ({
      userId,
      ledgerId,
      role: "owner" as const,
    })),
  );
  // 1000 in the bank, and 500 more dated the 29th: money that counts only once the 29th has begun.
  for (const ledgerId of ids) {
    const accountId = newId(),
      categoryId = newId();
    await db.insert(accounts).values({
      id: accountId,
      ledgerId,
      name: "Checking",
      type: "bank",
      openingBalance: 1000,
      createdAt: new Date("2020-01-01T00:00:00Z"),
    });
    await db
      .insert(categories)
      .values({ id: categoryId, ledgerId, name: "Pay", kind: "income" });
    await db.insert(transactions).values({
      id: newId(),
      ledgerId,
      accountId,
      categoryId,
      kind: "income",
      date: "2025-01-29",
      amount: 500,
      currency: "USD",
      baseAmount: 500,
    });
  }
  await app.ready();
  cookie = await signInCookie(app, config, email);
  for (const ledgerId of ids) {
    const added = await call(ledgerId, "/currencies", "POST", { code: "EUR" });
    expect(added.statusCode, added.body).toBe(201);
  }
});
afterAll(async () => {
  await app.close();
  await db.delete(transactions).where(inArray(transactions.ledgerId, ids));
  await db.delete(categories).where(inArray(categories.ledgerId, ids));
  await db.delete(accounts).where(inArray(accounts.ledgerId, ids));
  await db.delete(exchangeRates).where(inArray(exchangeRates.ledgerId, ids));
  await db.delete(currencies).where(inArray(currencies.ledgerId, ids));
  await db.delete(writeReceipts).where(inArray(writeReceipts.ledgerId, ids));
  await db.delete(ledgerMembers).where(inArray(ledgerMembers.ledgerId, ids));
  await db.delete(ledgers).where(inArray(ledgers.id, ids));
  await db.delete(session).where(eq(session.userId, userId));
  await db.delete(credentials).where(eq(credentials.userId, userId));
  await db.delete(user).where(eq(user.id, userId));
  await pool.end();
});

async function netWorthNow(ledger: string) {
  const r = await call(ledger, "/reports/net-worth?to=2025-01&months=1");
  expect(r.statusCode, r.body).toBe(200);
  return netWorthReportSchema.parse(r.json()).months.at(-1)?.netWorth.amount;
}
const setRate = (ledger: string, date: string) =>
  call(ledger, "/exchange-rates", "PUT", { code: "EUR", date, rate: "1.1" });
const refresh = async (ledger: string) =>
  (await call(ledger, "/exchange-rates/refresh", "POST", {})).json() as {
    updated: number;
    failed: string[];
  };
const exportName = async (ledger: string) => {
  const r = await call(ledger, "/exports/accounts.csv");
  expect(r.statusCode, r.body).toBe(200);
  return /filename="([^"]+)"/.exec(
    String(r.headers["content-disposition"]),
  )?.[1];
};

describe("net worth 'as of today'", () => {
  it("counts the 29th in Auckland once the 29th has begun there", async () => {
    clock = AHEAD;
    expect(await netWorthNow(auckland)).toBe(1500);
    expect(await netWorthNow(plain)).toBe(1000);
  });

  it("leaves the 29th out in Los Angeles while it is still the 28th there", async () => {
    clock = BEHIND;
    expect(await netWorthNow(losAngeles)).toBe(1000);
    expect(await netWorthNow(plain)).toBe(1500);
  });
});

describe("the latest date a rate may have is the ledger's tomorrow", () => {
  it("allows the 30th in Auckland (its tomorrow) but not the 1st", async () => {
    clock = AHEAD;
    expect((await setRate(auckland, "2025-01-30")).statusCode).toBe(201);
    expect((await setRate(auckland, "2025-02-01")).statusCode).toBe(409);
    expect((await setRate(plain, "2025-01-29")).statusCode).toBe(201);
    expect((await setRate(plain, "2025-01-30")).statusCode).toBe(409);
  });

  it("refuses the 30th in Los Angeles (its tomorrow is the 29th)", async () => {
    clock = BEHIND;
    expect((await setRate(losAngeles, "2025-01-29")).statusCode).toBe(201);
    expect((await setRate(losAngeles, "2025-01-30")).statusCode).toBe(409);
    expect((await setRate(plain, "2025-01-30")).statusCode).toBe(201);
  });

  it("applies the same limit to a fetched rate", async () => {
    await db.delete(exchangeRates).where(inArray(exchangeRates.ledgerId, ids));
    clock = AHEAD;
    expect((await refresh(auckland)).updated).toBe(1);
    clock = BEHIND;
    expect((await refresh(losAngeles)).failed).toEqual(["EUR"]);
  });
});

describe("the export file name", () => {
  it("carries the ledger's date", async () => {
    clock = AHEAD;
    expect(await exportName(auckland)).toBe(
      "ledgerline-accounts-2025-01-29.csv",
    );
    expect(await exportName(plain)).toBe("ledgerline-accounts-2025-01-28.csv");
    clock = BEHIND;
    expect(await exportName(losAngeles)).toBe(
      "ledgerline-accounts-2025-01-28.csv",
    );
    expect(await exportName(plain)).toBe("ledgerline-accounts-2025-01-29.csv");
  });
});
