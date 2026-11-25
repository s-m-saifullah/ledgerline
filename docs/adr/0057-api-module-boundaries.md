# ADR 0057: API module boundaries and the accepted exceptions

Date: 2026-11-25. Status: accepted by the owner in chat on 2026-11-25 (option C: write down the exceptions, fix the rest, and add a test that keeps the list from growing). Finishes WP-24 of the review's fixes (findings API-C3 and API-C4). Restates a rule of [PLAN.md](../PLAN.md) that had no test and no written exceptions.

## Context

The rule was "a feature may call another feature's service, never its tables or internal files". The review found it broken in a few places and, more often, unclear: most cross-module imports were already `*-service.ts` files, a few were helpers with no service name (`transactions/pricing`, `recurring/references`), and two modules (`ledgers` and `users`) imported each other for the purge tables. Some code reaches across on purpose (the purge, the sign-in tables, the background jobs) and the rule text did not say so. The web had a test for the same rule; the API had none, so the list drifted.

## Decision

- **What a module offers the others:** its `service.ts` and `*-service.ts` files, its `stamp.ts` (its tables' change marker, ADR 0044) and the write infrastructure (`writes/http`, `writes/version`). Another module imports nothing else of it.
- **Tables:** a module reads and writes its own tables through its own repository. Another module's data comes through that module's service. A repository's raw SQL may read another feature's table in a subquery or join (the client list checks for services, the transaction list checks a category's children); it never writes one.
- **Accepted exceptions, each written in `apps/api/src/boundaries-contract.test.ts` with its reason:**
  - **The Better Auth tables** (`user`, `session`, `account`, `verification`, `two_factor`): `auth`, `me` and `users` use them directly, and `users` and `me` call `auth/password`, `auth/accounts` and `auth/reset-two-factor`. Better Auth owns their shape and there is no separate service in front of them.
  - **Deleting, restoring, purging and clearing** ([ADR 0049](0049-deleted-people-and-cleared-ledgers.md)): `users/lifecycle` names every table, `users/service` soft-deletes the ledgers a person alone owns and their memberships, and calls `ledgers/clear` and `ledgers/cleared-at`. It is one flow across the people and ledger modules.
  - **Background jobs** (`apps/api/src/jobs`) run for every ledger and are composition roots: they call repositories, and the hourly tick calls the purge. The recurring runner's join of `ledgers` for each ledger's time zone is the same case.
  - `lib/route-helpers` reads the session through `auth/request-session`.
- **Fixed in this decision:** `PURGE_ORDER`, `PURGED_TABLES` and `RETENTION_DAYS` moved to `db/ledger-tables.ts`, so `ledgers` and `users` no longer import each other; `ledgers/service` offers `ledgerTimeZone`, `createOwnLedger` and `lockLedgerForOwner` (the same queries, moved), so `receivables`, `auth` and `writes` no longer touch the ledger tables; `transactions/pricing` and `recurring/references` became `pricing-service` and `reference-service`.
- **A test keeps it so.** `boundaries-contract.test.ts` reads the sources and fails on an import of another module's non-public file and on a schema table imported from another module, unless it is in a list. The lists can only shrink: an entry that no longer matches fails the test, and a new one needs a reason.

## Consequences

- No behavior, API contract or migration changes. The moved queries are the same text and the existing tests (purge and clear, idempotent writes, the client month) pass unchanged.
- A new feature that needs another module's data adds a function to that module's service. A genuine exception is one line in the test with its reason, reviewed like any other change.
- Not done: module-level cycles other than the file-level one removed here (`accounts` and `transactions` call each other's services, for example). They are allowed by the rule; the test does not forbid them.
