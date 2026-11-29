import pg from "pg";
import { vi } from "vitest";

/**
 * How many statements `work` sent to the database (every connection, transaction control included). A list
 * must cost the same number of statements for 3 rows as for 30, so a test runs it at two sizes and compares.
 */
export async function countQueries(work: () => Promise<unknown>) {
  const spy = vi.spyOn(pg.Client.prototype, "query");
  try {
    await work();
    return spy.mock.calls.length;
  } finally {
    spy.mockRestore();
  }
}
