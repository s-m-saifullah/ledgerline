import { readdirSync, readFileSync, statSync } from "node:fs";
import { dirname, join, normalize, relative } from "node:path";
import { describe, expect, it } from "vitest";

// A module calls another module's service, never its repository or tables (CONTRIBUTING.md, ADR 0057). This reads the
// sources, like `route-helpers-contract.test.ts`, and the web has the same kind of test. Every allowance list below can
// only shrink: an entry that no longer matches anything fails the test, so it has to be deleted, and a new one needs a reason.
const root = import.meta.dirname;
function files(folder: string): string[] {
  return readdirSync(folder).flatMap((name) => {
    const path = join(folder, name);
    return statSync(path).isDirectory() ? files(path) : [path];
  });
}
const slash = (path: string) => path.split("\\").join("/");
const sources = files(root)
  .map((path) => slash(relative(root, path)))
  .filter(
    (path) =>
      path.endsWith(".ts") &&
      !path.endsWith(".test.ts") &&
      !path.startsWith("test-support/") &&
      /^(modules|jobs|lib)\//.test(path),
  );
const text = (path: string) => readFileSync(join(root, path), "utf8");
const moduleOf = (path: string) =>
  path.startsWith("modules/") ? (path.split("/")[1] as string) : undefined;

/** Each local import of a source file, as the path of the file it points at under `src`, without its extension. */
function importsOf(path: string) {
  return [...text(path).matchAll(/(?:from|import)\s*\(?\s*"(\.[^"]+)"/g)].map(
    (match) => slash(normalize(join(dirname(path), match[1] as string))),
  );
}

/** The shared idempotent-write infrastructure every module's routes and services build on. */
const writeInfrastructure = ["modules/writes/http", "modules/writes/version"];

/** What a module offers the others: its service files, its change-marker hook and the write infrastructure. */
const isPublic = (target: string) =>
  /(^|-|\/)service$/.test(target) ||
  target.endsWith("/stamp") ||
  writeInfrastructure.includes(target);

/** "importer -> target" for every import of another module's file that is not one of its public files. */
const crossModule = new Set<string>();
for (const path of sources) {
  for (const target of importsOf(path)) {
    const owner = moduleOf(target);
    if (!owner || owner === moduleOf(path) || isPublic(target)) continue;
    crossModule.add(`${path.replace(/\.ts$/, "")} -> ${target}`);
  }
}

const allowedImports: Record<string, string[]> = {
  "TEMPORARY, each removed by a later commit of WP-24": [
    "modules/ledgers/clear -> modules/users/lifecycle",
    "modules/home/service -> modules/transactions/pricing",
    "modules/reports/service -> modules/transactions/pricing",
    "modules/receivables/balance-service -> modules/transactions/pricing",
    "modules/tags/service -> modules/recurring/references",
    "modules/transactions/reference-service -> modules/recurring/references",
  ],
  "the sign-in and password code is the one place that wraps the Better Auth tables, and the people pages and Profile call it":
    [
      "modules/me/service -> modules/auth/password",
      "modules/users/service -> modules/auth/accounts",
      "modules/users/service -> modules/auth/password",
      "modules/users/service -> modules/auth/reset-two-factor",
      "lib/route-helpers -> modules/auth/request-session",
    ],
  "deleting, restoring, purging and clearing are one flow across the people and ledger modules (ADR 0049)":
    [
      "modules/users/service -> modules/ledgers/clear",
      "modules/users/service -> modules/ledgers/cleared-at",
      "modules/users/lifecycle -> modules/ledgers/cleared-at",
    ],
  "background jobs are composition roots: they run for every ledger, so they call the repositories and the hourly tick calls the purge":
    [
      "jobs/rates -> modules/currencies/provider",
      "jobs/rates -> modules/currencies/repo",
      "jobs/rates -> modules/ledgers/repo",
      "jobs/rates -> modules/writes/repo",
      "jobs/recurring -> modules/ledgers/repo",
      "jobs/recurring -> modules/recurring/repo",
      "jobs/tick -> modules/currencies/provider",
      "jobs/tick -> modules/ledgers/clear",
      "jobs/tick -> modules/users/lifecycle",
    ],
};
const allowedImportList = Object.values(allowedImports).flat();

describe("modules", () => {
  it("finds the sources", () => {
    expect(sources.length).toBeGreaterThan(120);
    expect(crossModule.size).toBeGreaterThan(5);
  });

  it("call each other's service files, never their other files", () => {
    const unexpected = [...crossModule].filter(
      (entry) => !allowedImportList.includes(entry),
    );
    expect(unexpected.sort()).toEqual([]);
  });

  it("keep no import allowance that is no longer needed, so the list only shrinks", () => {
    const stale = allowedImportList.filter((entry) => !crossModule.has(entry));
    expect(stale).toEqual([]);
  });
});

/** The module that owns each table: only its own repository reads and writes it with the query builder. */
const owner: Record<string, string> = {
  user: "auth",
  twoFactor: "auth",
  session: "auth",
  account: "auth",
  verification: "auth",
  ledgers: "ledgers",
  ledgerMembers: "ledgers",
  accounts: "accounts",
  writeReceipts: "writes",
  categories: "categories",
  importBatches: "imports",
  transactions: "transactions",
  transactionSplits: "transactions",
  transactionTags: "transactions",
  tags: "tags",
  budgets: "budgets",
  recurringRules: "recurring",
  recurringRuns: "recurring",
  currencies: "currencies",
  exchangeRates: "currencies",
  contacts: "contacts",
  receivables: "receivables",
  receivablePayments: "receivables",
  receivableEvents: "receivables",
};

/** "importer -> table" for every table of another module that a source file imports from the schema. */
const foreignTables = new Set<string>();
for (const path of sources) {
  const module = moduleOf(path);
  if (!module) continue;
  for (const match of text(path).matchAll(
    /import\s*(?:type\s*)?\{([^}]*)\}\s*from\s*"(?:\.\.\/)+db\/schema"/g,
  )) {
    for (const part of (match[1] as string).split(",")) {
      const table = part.trim().replace(/\s+as\s+.*/, "");
      if (owner[table] && owner[table] !== module)
        foreignTables.add(`${path.replace(/\.ts$/, "")} -> ${table}`);
    }
  }
}

const authTables = ["user", "twoFactor", "session", "account", "verification"];
const allowedTables: Record<string, string[]> = {
  "TEMPORARY, each removed by a later commit of WP-24": [
    "modules/auth/accounts -> ledgers",
    "modules/auth/accounts -> ledgerMembers",
    "modules/receivables/repo -> ledgers",
  ],
  "the Better Auth tables: the sign-in, Profile and people code may use them directly (ADR 0057)":
    [
      "modules/me/service -> account",
      "modules/me/service -> session",
      "modules/me/service -> user",
      "modules/users/service -> account",
      "modules/users/service -> session",
      "modules/users/service -> user",
    ],
  "deleting a person soft-deletes the ledgers they alone own and their memberships (ADR 0049)":
    [
      "modules/users/service -> ledgerMembers",
      "modules/users/service -> ledgers",
    ],
  "the background job that runs recurring rules reads across ledgers on purpose, with each ledger's time zone":
    ["modules/recurring/repo -> ledgers"],
};
const allowedTableList = Object.values(allowedTables).flat();
/** The purge removes rows from every table, so it may name them all (ADR 0049). */
const purgeFiles = ["modules/users/lifecycle"];

describe("tables", () => {
  it("are read and written by their own module, apart from the written exceptions", () => {
    const unexpected = [...foreignTables].filter(
      (entry) =>
        !allowedTableList.includes(entry) &&
        !purgeFiles.includes(entry.split(" -> ")[0] as string),
    );
    expect(unexpected.sort()).toEqual([]);
  });

  it("keep no table allowance that is no longer needed, so the list only shrinks", () => {
    const stale = allowedTableList.filter((entry) => !foreignTables.has(entry));
    expect(stale).toEqual([]);
    const idle = purgeFiles.filter(
      (file) =>
        ![...foreignTables].some((entry) => entry.startsWith(`${file} -> `)),
    );
    expect(idle).toEqual([]);
  });

  it("know every table of the schema", () => {
    const names = [
      ...readFileSync(join(root, "db/schema.ts"), "utf8").matchAll(
        /^export const (\w+) = pgTable\(/gm,
      ),
    ].map((match) => match[1]);
    expect(names.sort()).toEqual(Object.keys(owner).sort());
    expect(authTables.every((table) => owner[table] === "auth")).toBe(true);
  });
});
