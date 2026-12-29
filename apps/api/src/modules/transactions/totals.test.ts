import {
  newId,
  transactionListSchema,
  transactionTotalsSchema,
} from "@ledgerline/shared";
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
  ledgerMembers,
  ledgers,
  session,
  tags,
  transactionSplits,
  transactions,
  transactionTags,
  user,
  writeReceipts,
} from "../../db/schema";
import {
  requireTestDatabase,
  seedUser,
  signInCookie,
  testConfig,
} from "../../test-support/harness";
import { countQueries } from "../../test-support/query-count";

// The total of the filtered list: the same filters as the list, added up per currency. The strongest test is the
// last block: for many filters, the totals equal the sum of every page of the list itself.
const url = requireTestDatabase("Filtered totals tests");
const config = testConfig(url, "filtered-totals");
const { db, pool } = createDatabase(url);
const app = await buildApp(db, config);
const ledgerId = newId(),
  otherLedgerId = newId(),
  hugeLedgerId = newId(),
  ids = [ledgerId, otherLedgerId, hugeLedgerId],
  userId = newId();
const email = `totals-${userId}@example.com`;
let cookie = "";
const [checking, card, euro, otherAccount, pound, yen] = [
  newId(),
  newId(),
  newId(),
  newId(),
  newId(),
  newId(),
];
const [food, coffee, fun, pay, otherFood] = [
  newId(),
  newId(),
  newId(),
  newId(),
  newId(),
];
const [weekly, bill] = [newId(), newId()];
const get = (ledger: string, path: string) =>
  app.inject({
    url: `/api/v1/ledgers/${ledger}${path}`,
    headers: { cookie, origin: config.APP_URL },
  });
const totals = async (query = "") => {
  const r = await get(ledgerId, `/transactions/totals${query}`);
  expect(r.statusCode, r.body).toBe(200);
  return transactionTotalsSchema.parse(r.json()).totals;
};
/** One currency's row as plain numbers: [in, out, net, count]. */
const row = (
  rows: Awaited<ReturnType<typeof totals>>,
  currency: string,
): number[] | undefined => {
  const found = rows.find((entry) => entry.currency === currency);
  return (
    found && [
      found.moneyIn.amount,
      found.moneyOut.amount,
      found.net.amount,
      found.count,
    ]
  );
};
const entry = (
  fields: Partial<typeof transactions.$inferInsert> &
    Pick<typeof transactions.$inferInsert, "accountId" | "amount" | "date">,
) => {
  const id = newId();
  const kind = fields.amount < 0 ? "expense" : "income";
  return {
    id,
    ledgerId,
    kind,
    currency: "USD",
    baseAmount: fields.amount,
    categoryId: kind === "expense" ? food : pay,
    ...fields,
  } as typeof transactions.$inferInsert;
};
const market = entry({
  accountId: checking,
  amount: -1000,
  date: "2025-03-01",
  payee: "Market",
});
const latte = entry({
  accountId: checking,
  amount: -300,
  date: "2025-03-02",
  categoryId: coffee,
  note: "latte",
});
const salary = entry({ accountId: checking, amount: 5000, date: "2025-03-03" });
const waiting = entry({
  accountId: checking,
  amount: -700,
  date: "2025-03-04",
  status: "pending",
});
const euroSpend = entry({
  accountId: euro,
  amount: -250,
  date: "2025-03-05",
  currency: "EUR",
  baseAmount: -275,
});
const euroPay = entry({
  accountId: euro,
  amount: 400,
  date: "2025-03-06",
  currency: "EUR",
  baseAmount: 440,
});
const poundPay = entry({
  accountId: pound,
  amount: 70,
  date: "2025-03-06",
  currency: "GBP",
  baseAmount: 90,
});
const yenSpend = entry({
  accountId: yen,
  amount: -900,
  date: "2025-03-06",
  currency: "JPY",
  baseAmount: -6,
});
const gone = entry({
  accountId: checking,
  amount: -999,
  date: "2025-03-03",
  deletedAt: new Date(),
});
const transferId = newId();
const leg = (accountId: string, amount: number) => ({
  id: newId(),
  ledgerId,
  accountId,
  kind: "transfer" as const,
  categoryId: null,
  transferId,
  date: "2025-03-07",
  amount,
  currency: "USD",
  baseAmount: amount,
});
const billOut = leg(checking, -2000);
const billIn = leg(card, 2000);
const other = {
  ...entry({ accountId: otherAccount, amount: -123456, date: "2025-03-01" }),
  ledgerId: otherLedgerId,
  categoryId: otherFood,
};

beforeAll(async () => {
  await applyMigrations(url);
  await db.insert(ledgers).values([
    { id: ledgerId, name: "Totals" },
    { id: otherLedgerId, name: "Someone else" },
  ]);
  await seedUser(db, config, {
    id: userId,
    email,
    name: "owner",
    ledgerId,
    role: "owner",
  });
  // A ledger of two entries of the largest amount a row may hold: their sum is past the exact range.
  const [hugeAccount, hugeCategory] = [newId(), newId()];
  await db.insert(ledgers).values({ id: hugeLedgerId, name: "Huge" });
  await db
    .insert(ledgerMembers)
    .values({ userId, ledgerId: hugeLedgerId, role: "owner" });
  await db.insert(accounts).values({
    id: hugeAccount,
    ledgerId: hugeLedgerId,
    name: "Huge",
    type: "bank",
    openingBalance: 0,
    createdAt: new Date("2020-01-01T00:00:00Z"),
  });
  await db.insert(categories).values({
    id: hugeCategory,
    ledgerId: hugeLedgerId,
    name: "Pay",
    kind: "income",
  });
  const hugeSpend = newId();
  await db.insert(categories).values({
    id: hugeSpend,
    ledgerId: hugeLedgerId,
    name: "Spend",
    kind: "expense",
  });
  await db.insert(transactions).values(
    ["2025-04-01", "2025-04-02"].map((date) => ({
      ...entry({
        accountId: hugeAccount,
        amount: -Number.MAX_SAFE_INTEGER,
        date,
      }),
      ledgerId: hugeLedgerId,
      categoryId: hugeSpend,
    })),
  );
  await db.insert(transactions).values(
    ["2025-03-01", "2025-03-02"].map((date) => ({
      ...entry({
        accountId: hugeAccount,
        amount: Number.MAX_SAFE_INTEGER,
        date,
      }),
      ledgerId: hugeLedgerId,
      categoryId: hugeCategory,
    })),
  );
  await db
    .insert(currencies)
    .values(["EUR", "GBP", "JPY"].map((code) => ({ ledgerId, code })));
  await db.insert(accounts).values([
    ...[
      [checking, "Checking", "bank", "USD"],
      [card, "Card", "bank", "USD"],
      [euro, "Euro", "bank", "EUR"],
      [pound, "Pound", "bank", "GBP"],
      [yen, "Yen", "bank", "JPY"],
    ].map(([id, name, type, currency]) => ({
      id: id as string,
      ledgerId,
      name: name as string,
      type: type as "bank",
      currency: currency as string,
      openingBalance: 0,
      createdAt: new Date("2020-01-01T00:00:00Z"),
    })),
    {
      id: otherAccount,
      ledgerId: otherLedgerId,
      name: "Other",
      type: "bank" as const,
      openingBalance: 0,
      createdAt: new Date("2020-01-01T00:00:00Z"),
    },
  ]);
  await db.insert(categories).values([
    { id: food, ledgerId, name: "Food", kind: "expense" },
    { id: fun, ledgerId, name: "Fun", kind: "expense" },
    { id: pay, ledgerId, name: "Pay", kind: "income" },
    {
      id: otherFood,
      ledgerId: otherLedgerId,
      name: "Food",
      kind: "expense",
    },
  ]);
  await db.insert(categories).values({
    id: coffee,
    ledgerId,
    name: "Coffee",
    kind: "expense",
    parentId: food,
  });
  await db
    .insert(transactions)
    .values([
      market,
      latte,
      salary,
      waiting,
      euroSpend,
      euroPay,
      poundPay,
      yenSpend,
      gone,
      other,
    ]);
  await db.transaction(async (tx) => {
    await tx.insert(transactions).values([billOut, billIn]);
  });
  await db.insert(tags).values([
    { id: weekly, ledgerId, name: "weekly" },
    { id: bill, ledgerId, name: "bill" },
  ]);
  // A tag taken off an entry leaves a removed row behind; it must not count.
  await db.insert(transactionTags).values({
    id: newId(),
    ledgerId,
    transactionId: latte.id as string,
    tagId: weekly,
    deletedAt: new Date(),
  });
  await db.insert(transactionTags).values(
    [
      [market.id, weekly],
      [billOut.id, bill],
      [billIn.id, bill],
    ].map(([transactionId, tagId]) => ({
      id: newId(),
      ledgerId,
      transactionId: transactionId as string,
      tagId: tagId as string,
    })),
  );
  await app.ready();
  cookie = await signInCookie(app, config, email);
  // A split entry, made through the API so its own rules (the lines add up, one parent) hold.
  const made = await app.inject({
    url: `/api/v1/ledgers/${ledgerId}/transactions`,
    method: "POST",
    headers: {
      cookie,
      origin: config.APP_URL,
      "idempotency-key": newId(),
      "content-type": "application/json",
    },
    payload: JSON.stringify({
      accountId: checking,
      categoryId: null,
      kind: "expense",
      date: "2025-03-08",
      amount: { amount: -600, currency: "USD" },
      splits: [
        { categoryId: food, amount: { amount: -400, currency: "USD" } },
        { categoryId: fun, amount: { amount: -200, currency: "USD" } },
      ],
    }),
  });
  expect(made.statusCode, made.body).toBe(201);
});
afterAll(async () => {
  await app.close();
  await db
    .delete(transactionTags)
    .where(inArray(transactionTags.ledgerId, ids));
  await db.delete(tags).where(inArray(tags.ledgerId, ids));
  await db.transaction(async (tx) => {
    await tx
      .delete(transactionSplits)
      .where(inArray(transactionSplits.ledgerId, ids));
    await tx.delete(transactions).where(inArray(transactions.ledgerId, ids));
  });
  await db.delete(categories).where(inArray(categories.ledgerId, ids));
  await db.delete(accounts).where(inArray(accounts.ledgerId, ids));
  await db.delete(currencies).where(inArray(currencies.ledgerId, ids));
  await db.delete(writeReceipts).where(inArray(writeReceipts.ledgerId, ids));
  await db.delete(ledgerMembers).where(inArray(ledgerMembers.ledgerId, ids));
  await db.delete(ledgers).where(inArray(ledgers.id, ids));
  await db.delete(session).where(eq(session.userId, userId));
  await db.delete(credentials).where(eq(credentials.userId, userId));
  await db.delete(user).where(eq(user.id, userId));
  await pool.end();
});

describe("totals of the whole list", () => {
  it("adds up each currency on its own, in, out and net, and counts both legs of a transfer", async () => {
    const all = await totals();
    expect(all.map((entry) => entry.currency)).toEqual([
      "EUR",
      "GBP",
      "JPY",
      "USD",
    ]);
    expect(row(all, "GBP")).toEqual([70, 0, 70, 1]);
    expect(row(all, "JPY")).toEqual([0, -900, -900, 1]);
    expect(row(all, "USD")).toEqual([7000, -4600, 2400, 7]);
    expect(row(all, "EUR")).toEqual([400, -250, 150, 2]);
    expect(all[0]?.moneyIn.currency).toBe("EUR");
  });

  it("leaves out deleted entries and answers an empty list for no match", async () => {
    expect(await totals("?text=no-such-payee")).toEqual([]);
  });
});

describe("each filter narrows the figures as it narrows the list", () => {
  it("by account: a card's filter finds what was paid into it", async () => {
    expect(row(await totals(`?accountId=${card}`), "USD")).toEqual([
      2000, 0, 2000, 1,
    ]);
    expect(
      row(await totals(`?accountId=${card}&kind=transfer`), "USD"),
    ).toEqual([2000, 0, 2000, 1]);
  });

  it("by kind", async () => {
    expect(row(await totals("?kind=transfer"), "USD")).toEqual([
      2000, -2000, 0, 2,
    ]);
    expect(row(await totals("?kind=income"), "USD")).toEqual([
      5000, 0, 5000, 1,
    ]);
  });

  it("by category, a split entry counting whole as the list shows it, and by subcategories", async () => {
    const plain = await totals(`?categoryId=${food}`);
    expect(row(plain, "USD")).toEqual([0, -2300, -2300, 3]);
    expect(row(plain, "EUR")).toEqual([0, -250, -250, 1]);
    expect(
      row(await totals(`?categoryId=${food}&includeSubcategories=true`), "USD"),
    ).toEqual([0, -2600, -2600, 4]);
    expect(row(await totals(`?categoryId=${fun}`), "USD")).toEqual([
      0, -600, -600, 1,
    ]);
  });

  it("by status, dates, text and tag", async () => {
    expect(row(await totals("?status=pending"), "USD")).toEqual([
      0, -700, -700, 1,
    ]);
    expect(row(await totals("?from=2025-03-03&to=2025-03-04"), "USD")).toEqual([
      5000, -700, 4300, 2,
    ]);
    expect(row(await totals("?text=LATTE"), "USD")).toEqual([0, -300, -300, 1]);
    expect(row(await totals("?text=market"), "USD")).toEqual([
      0, -1000, -1000, 1,
    ]);
    expect(row(await totals(`?tagId=${bill}`), "USD")).toEqual([
      2000, -2000, 0, 2,
    ]);
    expect(row(await totals(`?tagId=${weekly}`), "USD")).toEqual([
      0, -1000, -1000, 1,
    ]);
  });

  it("filters combine", async () => {
    expect(
      row(
        await totals(`?accountId=${checking}&status=cleared&kind=expense`),
        "USD",
      ),
    ).toEqual([0, -1900, -1900, 3]);
  });

  it("refuses an end date before the start date, as the list does", async () => {
    const r = await get(
      ledgerId,
      "/transactions/totals?from=2025-03-05&to=2025-03-01",
    );
    expect(r.statusCode).toBe(400);
  });
});

describe("ledger scoping and cost", () => {
  it("never adds another ledger's rows and refuses a ledger the person is not in", async () => {
    // The other ledger's -123456 is in no figure above; asking for that ledger answers 404.
    expect((await totals()).flatMap((entry) => entry.net.amount)).not.toContain(
      -123456,
    );
    const r = await get(otherLedgerId, "/transactions/totals");
    expect(r.statusCode).toBe(404);
    expect((await get(otherLedgerId, "/transactions")).statusCode).toBe(404);
  });

  it("answers 409 when a sum passes the exact range, and still adds one entry alone", async () => {
    const both = await get(hugeLedgerId, "/transactions/totals");
    expect(both.statusCode, both.body).toBe(409);
    // The same on the negative side: money out alone passes the range, one expense does not.
    expect(
      (await get(hugeLedgerId, "/transactions/totals?kind=expense")).statusCode,
    ).toBe(409);
    expect(
      (await get(hugeLedgerId, "/transactions/totals?kind=income")).statusCode,
    ).toBe(409);
    const one = await get(hugeLedgerId, "/transactions/totals?to=2025-03-01");
    expect(one.statusCode, one.body).toBe(200);
    expect(
      transactionTotalsSchema.parse(one.json()).totals[0]?.net.amount,
    ).toBe(Number.MAX_SAFE_INTEGER);
  });

  it("answers 401 without a session", async () => {
    const r = await app.inject({
      url: `/api/v1/ledgers/${ledgerId}/transactions/totals`,
      headers: { origin: config.APP_URL },
    });
    expect(r.statusCode).toBe(401);
  });

  it("costs the same number of statements however many entries match", async () => {
    const some = await countQueries(() => totals(`?text=latte`));
    const many = await countQueries(() => totals());
    expect(many).toBe(some);
  });
});

describe("amount filters", () => {
  // A dinar has three decimals; its entry is here only while these run, so the figures above stay as they are.
  const [dinar, dinarSpend] = [newId(), newId()];
  beforeAll(async () => {
    await db.insert(currencies).values({ ledgerId, code: "KWD" });
    await db.insert(accounts).values({
      id: dinar,
      ledgerId,
      name: "Dinar",
      type: "bank",
      currency: "KWD",
      openingBalance: 0,
      createdAt: new Date("2020-01-01T00:00:00Z"),
    });
    await db.insert(transactions).values({
      ...entry({
        accountId: dinar,
        amount: -1234,
        date: "2025-03-08",
        currency: "KWD",
        baseAmount: -400,
      }),
      id: dinarSpend,
    });
  });
  afterAll(async () => {
    await db.delete(transactions).where(eq(transactions.id, dinarSpend));
    await db.delete(accounts).where(eq(accounts.id, dinar));
    await db.delete(currencies).where(eq(currencies.code, "KWD"));
  });

  async function listed(query = "") {
    const items = [];
    let cursor: string | null = null;
    do {
      const r = await get(
        ledgerId,
        `/transactions?limit=4${query ? `&${query}` : ""}${cursor ? `&cursor=${cursor}` : ""}`,
      );
      expect(r.statusCode, r.body).toBe(200);
      const page = transactionListSchema.parse(r.json());
      items.push(...page.items);
      cursor = page.nextCursor;
    } while (cursor);
    return items;
  }
  const ids = async (query: string) =>
    (await listed(query)).map((item) => item.id).sort();
  const decimals: Record<string, number> = { JPY: 0, KWD: 3 };

  it.each([
    [7, undefined],
    [undefined, 9.5],
    [7, 10],
    [20, 20],
    [50, 900],
  ])(
    "keeps the entries whose size is from %s to %s, money in and out, in their own currency",
    async (min, max) => {
      const all = await listed();
      const expected = all
        .filter((item) => {
          const size =
            Math.abs(item.amount.amount) /
            10 ** (decimals[item.amount.currency] ?? 2);
          return (
            (min === undefined || size >= min) &&
            (max === undefined || size <= max)
          );
        })
        .map((item) => item.id)
        .sort();
      expect(expected.length).toBeGreaterThan(0);
      expect(expected.length).toBeLessThan(all.length);
      const query = [
        min === undefined ? "" : `minAmount=${min}`,
        max === undefined ? "" : `maxAmount=${max}`,
      ]
        .filter(Boolean)
        .join("&");
      expect(await ids(query)).toEqual(expected);
    },
  );

  it("reads each currency's own decimals, both ends included", async () => {
    expect(await ids("minAmount=900&maxAmount=900")).toEqual([yenSpend.id]);
    expect(await ids("minAmount=1.234&maxAmount=1.234")).toEqual([dinarSpend]);
  });

  it("does not round a bound finer than the currency", async () => {
    expect(await ids("minAmount=2.501")).not.toContain(euroSpend.id);
    expect(await ids("maxAmount=2.509")).toContain(euroSpend.id);
    expect(await ids("maxAmount=2.499")).not.toContain(euroSpend.id);
    expect(await ids("minAmount=899.5")).toContain(yenSpend.id);
    expect(await ids("maxAmount=899.5")).not.toContain(yenSpend.id);
  });

  it("takes bounds past anything that can be stored", async () => {
    expect(await ids("minAmount=999999999999999")).toEqual([]);
    expect(await ids("maxAmount=999999999999999")).toEqual(await ids(""));
  });

  it.each([
    "minAmount=-1",
    "minAmount=abc",
    "maxAmount=1,000",
    "minAmount=",
    "minAmount=1e3",
    "maxAmount=.5",
    "minAmount=10&maxAmount=9",
    "minAmount=10.01&maxAmount=10.001",
  ])("refuses %s for the list and the totals", async (query) => {
    expect((await get(ledgerId, `/transactions?${query}`)).statusCode).toBe(
      400,
    );
    expect(
      (await get(ledgerId, `/transactions/totals?${query}`)).statusCode,
    ).toBe(400);
  });

  it("compares the two bounds as numbers", async () => {
    for (const query of [
      "minAmount=9&maxAmount=10",
      "minAmount=5&maxAmount=5.00",
    ])
      expect((await get(ledgerId, `/transactions?${query}`)).statusCode).toBe(
        200,
      );
  });

  it("finds nothing of another ledger", async () => {
    expect(await ids("minAmount=1234.56&maxAmount=1234.56")).toEqual([]);
    const r = await get(otherLedgerId, "/transactions?minAmount=1");
    expect(r.statusCode).toBe(404);
  });
});

describe("the totals are the list's own figures", () => {
  /** Every page of the list for these filters, added up per currency the same way. */
  async function summed(query: string) {
    const sums = new Map<string, number[]>();
    let cursor: string | null = null;
    do {
      const r = await get(
        ledgerId,
        `/transactions?limit=2${query ? `&${query}` : ""}${cursor ? `&cursor=${cursor}` : ""}`,
      );
      expect(r.statusCode, r.body).toBe(200);
      const page = transactionListSchema.parse(r.json());
      for (const item of page.items) {
        const [moneyIn, moneyOut, net, count] = sums.get(
          item.amount.currency,
        ) ?? [0, 0, 0, 0];
        sums.set(item.amount.currency, [
          (moneyIn as number) +
            (item.amount.amount > 0 ? item.amount.amount : 0),
          (moneyOut as number) +
            (item.amount.amount < 0 ? item.amount.amount : 0),
          (net as number) + item.amount.amount,
          (count as number) + 1,
        ]);
      }
      cursor = page.nextCursor;
    } while (cursor);
    return sums;
  }
  const filters = [
    "",
    `accountId=${checking}`,
    `accountId=${card}`,
    `accountId=${euro}`,
    `categoryId=${food}`,
    `categoryId=${food}&includeSubcategories=true`,
    `categoryId=${fun}`,
    `categoryId=${pay}`,
    "kind=expense",
    "kind=income",
    "kind=transfer",
    "status=pending",
    "status=cleared",
    "from=2025-03-03",
    "to=2025-03-04",
    "from=2025-03-02&to=2025-03-07",
    "text=market",
    "text=a",
    `tagId=${bill}`,
    `tagId=${weekly}&kind=expense`,
    "text=nothing-matches-this",
    "minAmount=7",
    "maxAmount=9.5",
    "minAmount=5&maxAmount=20",
    "minAmount=3&kind=expense&status=cleared",
  ];
  it.each(filters)("filters %s", async (query) => {
    const expected = await summed(query);
    const found = await totals(query ? `?${query}` : "");
    expect(found.map((entry) => entry.currency)).toEqual(
      [...expected.keys()].sort(),
    );
    for (const entry of found)
      expect(row(found, entry.currency)).toEqual(expected.get(entry.currency));
  });
});
