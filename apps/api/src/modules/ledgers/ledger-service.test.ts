import { newId } from "@ledgerline/shared";
import { eq, inArray, sql } from "drizzle-orm";
import { afterAll, beforeAll, describe, expect, it } from "vitest";
import { createDatabase } from "../../db/client";
import { applyMigrations } from "../../db/migrate";
import { ledgerMembers, ledgers, user } from "../../db/schema";
import { requireTestDatabase } from "../../test-support/harness";
import { createOwnLedger, ledgerTimeZone, lockLedgerForOwner } from "./service";

// The three small functions other modules call instead of reading or writing the ledger tables themselves (ADR 0057).
const url = requireTestDatabase("Ledger service tests");
const { db, pool } = createDatabase(url);
const [ownerId, editorId, strangerId] = [newId(), newId(), newId()];
const zonedLedger = newId();
const plainLedger = newId();
const deletedLedger = newId();
const leftLedger = newId();
const createdLedgers: string[] = [];

/** Whether another connection can take the ledger's row lock right now (it cannot while a transaction holds it). */
async function canLock(ledgerId: string) {
  try {
    await db.transaction(async (tx) => {
      await tx.execute(
        sql`SELECT id FROM ledgers WHERE id = ${ledgerId} FOR UPDATE NOWAIT`,
      );
    });
    return true;
  } catch {
    return false;
  }
}

beforeAll(async () => {
  await applyMigrations(url);
  await db.insert(user).values(
    [ownerId, editorId, strangerId].map((id) => ({
      id,
      email: `${id}@ledger-service.example.com`,
      name: "Test person",
      emailVerified: true,
    })),
  );
  await db.insert(ledgers).values([
    { id: zonedLedger, name: "Zoned", baseCurrency: "USD" },
    { id: plainLedger, name: "Plain", baseCurrency: "USD" },
    {
      id: deletedLedger,
      name: "Deleted",
      baseCurrency: "USD",
      deletedAt: new Date(),
    },
    { id: leftLedger, name: "Left", baseCurrency: "USD" },
  ]);
  await db
    .update(ledgers)
    .set({ timeZone: "Pacific/Auckland" })
    .where(eq(ledgers.id, zonedLedger));
  await db.insert(ledgerMembers).values([
    { ledgerId: plainLedger, userId: ownerId, role: "owner" },
    { ledgerId: plainLedger, userId: editorId, role: "editor" },
    { ledgerId: deletedLedger, userId: ownerId, role: "owner" },
    {
      ledgerId: leftLedger,
      userId: ownerId,
      role: "owner",
      deletedAt: new Date(),
    },
  ]);
});

afterAll(async () => {
  const all = [
    zonedLedger,
    plainLedger,
    deletedLedger,
    leftLedger,
    ...createdLedgers,
  ];
  await db.delete(ledgerMembers).where(inArray(ledgerMembers.ledgerId, all));
  await db.delete(ledgers).where(inArray(ledgers.id, all));
  await db
    .delete(user)
    .where(inArray(user.id, [ownerId, editorId, strangerId]));
  await pool.end();
});

describe("ledgerTimeZone", () => {
  it("gives the ledger's own time zone", async () => {
    expect(await ledgerTimeZone(db, zonedLedger)).toBe("Pacific/Auckland");
  });

  it("gives null for a ledger with no zone set and for one that does not exist", async () => {
    expect(await ledgerTimeZone(db, plainLedger)).toBeNull();
    expect(await ledgerTimeZone(db, newId())).toBeNull();
  });
});

describe("createOwnLedger", () => {
  it("makes a ledger named for the person, in USD, with them as its only owner", async () => {
    const ledgerId = await db.transaction(async (tx) => {
      const id = await createOwnLedger(tx, strangerId);
      createdLedgers.push(id);
      return id;
    });
    const [row] = await db
      .select()
      .from(ledgers)
      .where(eq(ledgers.id, ledgerId));
    expect(row?.name).toBe("Personal ledger");
    expect(row?.baseCurrency).toBe("USD");
    const members = await db
      .select()
      .from(ledgerMembers)
      .where(eq(ledgerMembers.ledgerId, ledgerId));
    expect(members.map((m) => [m.userId, m.role])).toEqual([
      [strangerId, "owner"],
    ]);
  });

  it("leaves nothing behind when the transaction is rolled back", async () => {
    let made = "";
    await db
      .transaction(async (tx) => {
        made = await createOwnLedger(tx, strangerId);
        throw new Error("roll back");
      })
      .catch(() => undefined);
    const found = await db.select().from(ledgers).where(eq(ledgers.id, made));
    expect(found).toEqual([]);
  });
});

describe("lockLedgerForOwner", () => {
  it("holds the ledger's row lock for the owner until the transaction ends", async () => {
    await db.transaction(async (tx) => {
      expect(await lockLedgerForOwner(tx, ownerId, plainLedger)).toBe(true);
      expect(await canLock(plainLedger)).toBe(false);
    });
    expect(await canLock(plainLedger)).toBe(true);
  });

  it("takes no lock for an editor, a stranger, an owner whose membership was removed, a deleted ledger or one that does not exist", async () => {
    await db.transaction(async (tx) => {
      expect(await lockLedgerForOwner(tx, editorId, plainLedger)).toBe(false);
      expect(await lockLedgerForOwner(tx, strangerId, plainLedger)).toBe(false);
      expect(await lockLedgerForOwner(tx, ownerId, leftLedger)).toBe(false);
      expect(await lockLedgerForOwner(tx, ownerId, deletedLedger)).toBe(false);
      expect(await lockLedgerForOwner(tx, ownerId, newId())).toBe(false);
      expect(await canLock(plainLedger)).toBe(true);
    });
  });
});
