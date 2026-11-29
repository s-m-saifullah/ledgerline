import {
  type ClearLedger,
  localDate,
  type UpdateLedger,
} from "@ledgerline/shared";
import type {
  Database,
  DatabaseConnection,
  DatabaseTransaction,
} from "../../db/client";
import { ApiProblem } from "../../lib/problem";
import { runFinancialWrite, type WriteIdentity } from "../writes/service";
import { nextVersion, requireVersionUpdate } from "../writes/version";
import { clearLedgerRows, restoreClearedRows } from "./clear";
import {
  findTimeZone,
  insertOwnLedger,
  ledgerRepository,
  lockForOwner,
} from "./repo";

export const ledgerService = (db: DatabaseConnection, userId: string) =>
  ledgerRepository(db, userId);

export async function requireLedgerRead(
  db: DatabaseConnection,
  actorId: string,
  ledgerId: string,
) {
  const ledger = await ledgerRepository(db, actorId).find(ledgerId);
  if (!ledger) throw new ApiProblem(404, "Not found", "Ledger not found.");
  return ledger;
}

export async function requireLedgerWrite(
  tx: DatabaseTransaction,
  actorId: string,
  ledgerId: string,
) {
  const ledger = await ledgerRepository(tx, actorId).findAndLock(ledgerId);
  if (!ledger) throw new ApiProblem(404, "Not found", "Ledger not found.");
  if (ledger.role !== "owner" && ledger.role !== "editor")
    throw new ApiProblem(403, "Forbidden", "This ledger is read-only.");
  return ledger;
}

/** The ledger's base currency, for services that price entries. */
export async function ledgerBaseCurrency(
  db: DatabaseConnection,
  actorId: string,
  ledgerId: string,
) {
  return (await requireLedgerRead(db, actorId, ledgerId)).baseCurrency;
}

/** The ledger's time zone, or null when none is set (callers then use UTC). The caller has already checked access. */
export const ledgerTimeZone = findTimeZone;
/** The ledger's calendar date at `now`, in its own time zone (UTC when none is set; API-C7). */
export async function ledgerToday(
  db: DatabaseConnection,
  ledgerId: string,
  now: Date,
) {
  return localDate(now, await findTimeZone(db, ledgerId));
}
/** The day after `ledgerToday`: the latest date a rate may carry. Counted on the calendar, so a 23 or 25 hour day cannot skip one. */
export async function ledgerTomorrow(
  db: DatabaseConnection,
  ledgerId: string,
  now: Date,
) {
  const next = new Date(`${await ledgerToday(db, ledgerId, now)}T00:00:00Z`);
  next.setUTCDate(next.getUTCDate() + 1);
  return next.toISOString().slice(0, 10);
}

/** A new ledger in USD with the person as its only owner; for the one way to make an account (ADR 0048). */
export const createOwnLedger = insertOwnLedger;

/** Takes the ledger's row lock when the actor owns it, for the writes that must not run beside another one (clear, restore). */
export const lockLedgerForOwner = lockForOwner;

/** Only the owner changes ledger settings; the new version is returned like any editable record. */
export function updateLedger(
  db: Database,
  identity: WriteIdentity,
  body: UpdateLedger,
) {
  return runFinancialWrite(
    db,
    {
      ...identity,
      operation: `PATCH ledgers/${identity.ledgerId.toLowerCase()}`,
      request: body,
    },
    async ({ tx, actorId, ledgerId }) => {
      const ledger = await requireLedgerWrite(tx, actorId, ledgerId);
      if (ledger.role !== "owner")
        throw new ApiProblem(
          403,
          "Forbidden",
          "Only the owner can change ledger settings.",
        );
      const version = nextVersion(ledger.version, body.expectedVersion);
      requireVersionUpdate(
        await ledgerRepository(tx, actorId).setTimeZone(
          ledgerId,
          body.expectedVersion,
          body.timeZone,
          version,
        ),
      );
      const { role: _role, ...rest } = ledger;
      return {
        status: 200,
        body: { ...rest, timeZone: body.timeZone, version, role: ledger.role },
      };
    },
  );
}

/** The ledger as the person sees it now, after a clear or a restore. */
async function ledgerNow(
  tx: DatabaseTransaction,
  actorId: string,
  ledgerId: string,
) {
  const ledger = await ledgerRepository(tx, actorId).find(ledgerId);
  if (!ledger) throw new ApiProblem(404, "Not found", "Ledger not found.");
  return ledger;
}

/** Only the owner empties or restores a ledger; the one who runs it holds the ledger alone while it runs. */
function ownerOnly(role: string, what: string) {
  if (role !== "owner")
    throw new ApiProblem(403, "Forbidden", `Only the owner can ${what}.`);
}

/** Clears the ledger so the person can start fresh; it can be restored for 30 days (ADR 0049). */
export function clearLedger(
  db: Database,
  identity: WriteIdentity,
  body: ClearLedger,
) {
  return runFinancialWrite(
    db,
    {
      ...identity,
      operation: `POST ledgers/${identity.ledgerId.toLowerCase()}/clear`,
      request: body,
      exclusive: true,
    },
    async ({ tx, actorId, ledgerId }) => {
      ownerOnly(
        (await requireLedgerWrite(tx, actorId, ledgerId)).role,
        "clear the ledger",
      );
      await clearLedgerRows(tx, ledgerId);
      return { status: 200, body: await ledgerNow(tx, actorId, ledgerId) };
    },
  );
}

/** Brings back what the last clear removed (ADR 0049). */
export function restoreLedger(db: Database, identity: WriteIdentity) {
  return runFinancialWrite(
    db,
    {
      ...identity,
      operation: `POST ledgers/${identity.ledgerId.toLowerCase()}/restore`,
      request: {},
      exclusive: true,
    },
    async ({ tx, actorId, ledgerId }) => {
      ownerOnly(
        (await requireLedgerWrite(tx, actorId, ledgerId)).role,
        "restore the ledger",
      );
      await restoreClearedRows(tx, ledgerId);
      return { status: 200, body: await ledgerNow(tx, actorId, ledgerId) };
    },
  );
}
