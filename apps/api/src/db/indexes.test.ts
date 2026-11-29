import { is, sql } from "drizzle-orm";
import { getTableConfig, PgTable } from "drizzle-orm/pg-core";
import { afterAll, beforeAll, describe, expect, it } from "vitest";
import { requireTestDatabase } from "../test-support/harness";
import { createDatabase } from "./client";
import { applyMigrations } from "./migrate";
import * as schema from "./schema";

// The indexes the migrations leave in the database are the ones `schema.ts` names, and the few that the speed work
// of WP-26 added or removed (each measured with EXPLAIN on a seeded database; see the pull request).
const url = requireTestDatabase("Index tests");
const { db, pool } = createDatabase(url);

type Row = Record<string, unknown> & { indexname: string; indexdef: string };
let found: Row[] = [];

beforeAll(async () => {
  await applyMigrations(url);
  // Indexes that only back a primary key or a unique constraint are not listed in the schema as indexes.
  found = (
    await db.execute<Row>(sql`
      select i.indexname, i.indexdef
      from pg_indexes i
      where i.schemaname = 'public'
        and not exists (
          select 1 from pg_constraint c
          join pg_class k on k.oid = c.conindid
          where k.relname = i.indexname and c.contype in ('p', 'u')
        )`)
  ).rows;
});
afterAll(async () => {
  await pool.end();
});

const schemaIndexes = Object.values(schema).flatMap((value) =>
  is(value, PgTable)
    ? getTableConfig(value).indexes.map((index) => index.config.name)
    : [],
);
const definition = (name: string) =>
  found.find((row) => row.indexname === name)?.indexdef;

describe("indexes", () => {
  it("are the ones the schema names, no more and no fewer", () => {
    expect(found.map((row) => row.indexname).sort()).toEqual(
      [...schemaIndexes].sort(),
    );
  });

  it("include the pending count and the phone's sync order on transactions", () => {
    expect(definition("transactions_ledger_pending_idx")).toContain(
      "(ledger_id) WHERE ((status = 'pending'::text) AND (deleted_at IS NULL))",
    );
    expect(definition("transactions_ledger_updated_idx")).toContain(
      "(ledger_id, updated_at, id)",
    );
  });

  it("leave out the two that repeated another", () => {
    expect(definition("categories_ledger_id_idx")).toBeUndefined();
    expect(definition("recurring_rules_ledger_idx")).toBeUndefined();
    // What they repeated is still there.
    expect(definition("categories_ledger_id_id_idx")).toBeDefined();
    expect(definition("recurring_rules_scope_id_idx")).toBeDefined();
  });
});
