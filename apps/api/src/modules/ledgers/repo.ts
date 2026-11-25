import { newId } from "@ledgerline/shared";
import { and, asc, eq, isNull, sql } from "drizzle-orm";
import type { DatabaseConnection, DatabaseTransaction } from "../../db/client";
import { ledgerMembers, ledgers } from "../../db/schema";

export function ledgerRepository(db: DatabaseConnection, userId: string) {
  const scope = and(
    eq(ledgerMembers.userId, userId),
    isNull(ledgerMembers.deletedAt),
    isNull(ledgers.deletedAt),
  );
  const select = () =>
    db
      .select({
        id: ledgers.id,
        name: ledgers.name,
        baseCurrency: ledgers.baseCurrency,
        timeZone: ledgers.timeZone,
        version: ledgers.version,
        role: ledgerMembers.role,
        // Always an ISO date or null, so the row can be sent as it is.
        clearedAt: sql<
          string | null
        >`to_char(${ledgers.clearedAt} at time zone 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.MS"Z"')`,
      })
      .from(ledgers)
      .innerJoin(ledgerMembers, eq(ledgers.id, ledgerMembers.ledgerId));
  return {
    list: () => select().where(scope),
    find: async (ledgerId: string) =>
      (await select().where(and(scope, eq(ledgers.id, ledgerId))))[0],
    setTimeZone: async (
      ledgerId: string,
      expectedVersion: number,
      timeZone: string,
      version: number,
    ) =>
      db
        .update(ledgers)
        .set({ timeZone, version })
        .where(
          and(
            eq(ledgers.id, ledgerId),
            isNull(ledgers.deletedAt),
            eq(ledgers.version, expectedVersion),
          ),
        )
        .returning({ id: ledgers.id }),
    findAndLock: async (ledgerId: string) =>
      (
        await select()
          .where(and(scope, eq(ledgers.id, ledgerId)))
          .for("share", { of: [ledgers, ledgerMembers] })
      )[0],
  };
}

/** Background jobs act as a ledger's owner; this lists each live ledger with its earliest owner. */
export async function listLedgerOwners(db: DatabaseConnection) {
  const rows = await db
    .select({
      id: ledgers.id,
      timeZone: ledgers.timeZone,
      ownerId: ledgerMembers.userId,
    })
    .from(ledgers)
    .innerJoin(ledgerMembers, eq(ledgers.id, ledgerMembers.ledgerId))
    .where(
      and(
        isNull(ledgers.deletedAt),
        isNull(ledgerMembers.deletedAt),
        eq(ledgerMembers.role, "owner"),
      ),
    )
    .orderBy(asc(ledgerMembers.createdAt));
  return [...new Map(rows.map((row) => [row.id, row])).values()];
}

/** A ledger's time zone: null when none is set or the ledger does not exist. */
export async function findTimeZone(db: DatabaseConnection, ledgerId: string) {
  const [row] = await db
    .select({ timeZone: ledgers.timeZone })
    .from(ledgers)
    .where(eq(ledgers.id, ledgerId));
  return row?.timeZone ?? null;
}

/** A new ledger in USD with the person as its only owner (ADR 0048); returns its id. Call it inside a transaction. */
export async function insertOwnLedger(tx: DatabaseTransaction, userId: string) {
  const ledgerId = newId();
  await tx
    .insert(ledgers)
    .values({ id: ledgerId, name: "Personal ledger", baseCurrency: "USD" });
  await tx.insert(ledgerMembers).values({ ledgerId, userId, role: "owner" });
  return ledgerId;
}

/** Takes the row lock of a live ledger the person owns; false (and no lock) for anyone else or a deleted ledger. */
export async function lockForOwner(
  tx: DatabaseTransaction,
  actorId: string,
  ledgerId: string,
) {
  const found = await tx.execute(
    sql`SELECT ledgers.id FROM ledgers INNER JOIN ledger_members ON ledger_members.ledger_id = ledgers.id WHERE ledgers.id = ${ledgerId} AND ledgers.deleted_at IS NULL AND ledger_members.user_id = ${actorId} AND ledger_members.role = 'owner' AND ledger_members.deleted_at IS NULL FOR UPDATE OF ledgers`,
  );
  return found.rows.length > 0;
}
