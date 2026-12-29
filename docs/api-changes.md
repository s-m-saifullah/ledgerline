# API version notes

Versions 0.1.19 to 0.1.28 (budgets, currencies and recurring entries, migrations 0011 to 0018) shipped together in release `v0.1.0` on 2026-10-11.

## 0.1.60 — Filtering transactions by amount

Not yet released. Two optional query parameters are added; no route, field or migration.

- **`minAmount` and `maxAmount`** on `GET /api/v1/ledgers/{ledgerId}/transactions`, on its `/totals` and on `GET .../exports/transactions.csv` ([ADR 0060](adr/0060-amount-filters.md)). Each is a plain decimal without a sign (`12.50`, not minor units): up to 15 digits, then up to 10 decimals. It is compared with the size of an entry's amount, money in or out, in that entry's own currency and with that currency's decimals; both ends are included and nothing is rounded.
- A maximum below the minimum, or a value that is not such a decimal, answers `400`.
- An export writes a transfer once, by its sending leg, and keeps it when either leg is within the amounts; with `accountId`, one leg has to satisfy both.
- A server older than this one ignores the two parameters and lists everything.

## 0.1.59 — Balance corrections

Not yet released. One entry kind is added, with migration 0031; no route, field or status was added.

- **`kind: "adjustment"`** is a balance correction ([ADR 0059](adr/0059-balance-correction.md)): `POST /api/v1/ledgers/{ledgerId}/transactions` and the sync push's `transaction.create` accept it. It moves one account's balance and nothing else. The body has `categoryId: null`, a non-zero `amount` of either sign, a `date` and an optional `note`; a category, `splits`, `tagIds`, a `payee`, a `time` or a `pending` status answer `400`. It is refused on an archived account (`409`) and on a client's balance account (`409`).
- **`PATCH`** may change its amount, date, note and account; changing it into another kind, or another entry into one, answers `409`. `DELETE` and the restore work as for any entry.
- **`kind`** on an entry, on the list and totals filter, and in the sync pull may now be `adjustment`. Account balances, Home's net worth and the net-worth report count a correction; spending, income, category, cash-flow and budget figures and Home's money in and out do not; the Total row adds up what the list shows.
- **Migration 0031** widens two check constraints on `transactions` (`transactions_sign_check`, `transactions_transfer_check`). No rows change. A server older than this one cannot read a list that holds a correction.

## 0.1.58 — The total of the filtered transactions

Not yet released. One read-only route is added; nothing that exists changed.

- **`GET /api/v1/ledgers/{ledgerId}/transactions/totals`** adds up the entries the list would show for the same filters (`accountId`, `categoryId`, `includeSubcategories`, `from`, `to`, `text`, `status`, `kind`, `tagId`; no `cursor` or `limit`). The answer is `{ totals: [{ currency, moneyIn, moneyOut, net, count }] }`, one row per currency in code order, each amount `{ amount, currency }` in minor units: `moneyIn` the positive amounts, `moneyOut` the negative ones, `net` their sum, `count` the entries. A currency with no entries has no row, so no match is `{ totals: [] }`.
- It counts what the list shows: pending entries and both legs of a transfer count, and a split entry counts whole (its category filter matches any line, as on the list). An end date before the start date answers `400` like the list. A sum past the exact money range answers `409`. It answers `401`, `403`, `404` and `500` like every ledger read.
- The list's query schema now shares its filter fields with this one; the list itself is unchanged.

## 0.1.57 — Bodies take only their own fields, and "today" is the ledger's day

Not yet released.

- **Extra fields are refused.** These write bodies were plain objects that dropped an unknown field without a word; they are now strict like every other write body, so an extra field answers `400` with `Check this field.`: `PATCH /ledgers/{ledgerId}`, `PATCH /me`, `POST /me/password`, `POST /users`, `PATCH /users/{id}`, `POST /users/{id}/password`, and the undo of an import (`POST .../imports/{batchId}/undo`, which takes only `expectedVersion`). The web sends exactly these fields and the Android app calls none of these routes, so nothing that exists today is affected. The OpenAPI schemas now say `additionalProperties: false`.
- **Loans.** `POST .../contacts/{contactId}/loans/{action}` answers a body that fits another action (a lend sent to `waive`, say) with the same fixed field messages as every other route (`Check this field.`) instead of the validator's own words. The status (`400`) and the field names are unchanged.
- **"Today" is the ledger's own day** (its time zone, UTC when none is set), as it already was for recurring entries and the paid-this-month figure. Before, three places used the server's UTC day: the "as of today" cap of `GET .../reports/net-worth` (a ledger ahead of UTC counted the new day up to half a day late, one behind it up to half a day early), the latest date a rate may carry (`PUT .../exchange-rates` and the rates `POST .../exchange-rates/refresh` fetches: the ledger's tomorrow, not UTC's), and the date in the file name of `GET .../exports/*.csv`.
- Internal, with no effect on the document: every paged list builds its `cursor`, `limit` and `{ items, nextCursor }` from the same two helpers (`pageFields`, `pageOf`); the regenerated `docs/openapi.json` shows no change from them, and every default limit is as it was (50, tags 100).
- No route, field or status was added. A stale `expectedVersion` still answers `409` everywhere; contacts and services now check it the way the other modules do, which changes nothing a caller sees.

## 0.1.56 — One description of who may call, and what the shared guards answer

Not yet released. No route, field, status or behavior changes; the document now says what the server already does.

- Every signed-in operation lists both security schemes, `sessionCookie` and `bearerAuth`. Before, 105 operations (every ledger-scoped route, the exports, home and reports) listed only the cookie although the Android app has always called them with its token, which the server treats exactly like the cookie.
- `GET /api/v1/ledgers` and `GET /api/v1/ledgers/{ledgerId}` now have the `Ledgers` tag, a summary and a description. The list answers `401`, `403` and `500` (it no longer lists a `404` it cannot give); one ledger answers `400` for an id that is not a UUID, `401`, `403`, `404` and `500`.
- `GET .../home`, `GET .../reports/*` and `GET .../exports/*` now list `403`, which the account guard can answer on any route (a person still on a temporary password). The four Home and reports reads no longer list `409`: a read cannot conflict.
- Internal, with no effect on answers: the routes share one error list, one security constant and one session lookup, so `GET .../reports/*` reads the session once like every other route (it read it twice).

## 0.1.55 — Clear a ledger and restore it

Released in `v0.7.0` (2026-11-04).

Migration 0029 (ADR 0049, slice C): `ledgers.cleared_at`, a nullable date; nobody has a value until someone clears a ledger. New routes, and two additive fields; no existing field changes.

- `POST /api/v1/ledgers/{ledgerId}/clear` with the body `{ "confirm": "CLEAR" }` (anything else is `400`): the owner empties the ledger so they can start fresh. Every live row of every table of the ledger (entries, accounts, categories, tags, budgets, clients and the rest, and the saved answers to retried writes) is soft-deleted with one moment; the ledger, its name, its currency and its members stay. `Idempotency-Key` and `Origin` like every ledger write. Owner only (editor and viewer `403`, not a member `404`). Answers `200` with the ledger, whose `clearedAt` is that moment. An empty ledger is left as it is and any undo is kept. Keys used before the clear no longer replay (`409`).
- `POST /api/v1/ledgers/{ledgerId}/restore` (no body): brings back what the last clear removed, as it was, for 30 days after the clear (to the millisecond) and only while the ledger has nothing live in it. `409` "There is nothing to restore." or "Clear what is there now first." Same rules for the key, the origin and the owner. One undo slot: clearing again removes the older batch at once.
- `POST /api/v1/users/{userId}/ledger/clear` and `/ledger/restore`: the same for a person's own ledger, **admin only**, no key (like the other user routes), the admin's own id `409`, a deleted person `404`. They answer with the person and never anything from the ledger.
- **New fields:** `clearedAt` (a date or `null`) on every ledger answer, and `ledgerClearedAt` (a date or `null`) on every `ManagedUser`.
- **For the phone's sync:** a clear and a restore raise every row's `version` by one (and `updatedAt`), so a pull after a clear shows the rows as tombstones and a pull after a restore shows them live again, each newer than the copy the phone holds.
- **The hourly job** also removes a cleared batch for good 30 days after the clear (every row of that ledger deleted at or before the clear, so a row deleted earlier that points at the batch goes too), one transaction per ledger, counts only in the log.

## 0.1.54 — Deleted people: list, restore, delete now and the 30-day purge

Released in `v0.7.0` (2026-11-04).

No migration (ADR 0049, slice B). New routes only, in the `Users` group; no existing response changes. All of them are **admin only** (no session `401`, anyone else `403`) and the writes need the app's `Origin` and take no `Idempotency-Key`, like the routes above.

- `GET /api/v1/users/deleted`: `{ items }`, newest deleted first, each `{ id, name, email, deletedAt, purgeAt }` where `purgeAt` is 30 days after `deletedAt`. Only people deleted less than 30 days ago are listed. Account facts only.
- `POST /api/v1/users/{userId}/restore`: brings back a person deleted less than 30 days ago exactly as they were (account, sign-in, ledger and memberships that the delete removed, never something deleted earlier or separately), with the same password, two-factor and stopped or allowed sign-in. Their sessions stay ended. Answers `200` with the person. A person who is not in Recently deleted, or whose 30 days are over, is `404`.
- `DELETE /api/v1/users/{userId}/purge`: removes a person in the deleted stage, their ledger and everything in it, for good and at once. `204`. A person who is not deleted is `404`. Their email can be used again.
- **The admin's own account** is `409` for both. Restore and delete now lock the person first, so one at the same moment as the other leaves one winner.
- **The hourly job** removes everyone whose 30 days are over, one transaction each (a person it cannot remove is left whole and the others still go), and never the admin. It logs counts only.
- **`POST /api/v1/users` and a deleted person's email:** the answer is still `409`; its `detail` now says the person was deleted and how many days are left to restore them (or that they are being removed). It was "Someone already has that email" for every taken email.

## 0.1.53 — The admin's routes for the people on this server

Released in `v0.7.0` (2026-11-04).

No migration (ADR 0048, slice 3). New routes only, in a `Users` group; no existing response changes. All of them are **admin only**: no session is `401`, a person who is not the admin is `403` (whether or not the id they name exists), and every write needs `Origin` like the other writes. They take no `Idempotency-Key`. No response carries a password, a hash, a token or anything from a ledger, and the admin is not a member of anyone else's ledger, so the admin never sees anyone's money.

- `GET /api/v1/users`: `{ items }`, oldest first, each `{ id, name, email, isAdmin, mustChangePassword, disabled, twoFactorEnabled, createdAt }`. Deleted people are not listed.
- `POST /api/v1/users`: `{ name, email, temporaryPassword }` (12 to 128 characters, sent once, stored hashed, never returned or logged) makes a person with their own account and their own "Personal ledger" in USD, flagged `mustChangePassword`. Answers `201` with the list item. An email that exists, in any letter case and including a deleted person's, is `409`; two requests for the same email at once make one person. Unknown fields are ignored, so no one is made an admin here.
- `PATCH /api/v1/users/{userId}`: `{ disabled }` stops or allows a person's sign-in. Stopping ends their sessions and app tokens; their ledger is untouched. Safe to repeat.
- `POST /api/v1/users/{userId}/password`: `{ temporaryPassword }` replaces the password, flags the person and ends their sessions. `204`.
- `DELETE /api/v1/users/{userId}/sessions`: ends all their sessions and app tokens. `204`, safe to repeat.
- `DELETE /api/v1/users/{userId}/two-factor`: removes their authenticator secret and backup codes and ends their sessions. `204`, safe to repeat. The server command `reset-two-factor` shares the code.
- `DELETE /api/v1/users/{userId}`: soft-deletes the person, their sign-in, their ledger and memberships, and ends their sessions. `204`. Their email stays taken. A person already deleted is `404`.
- **The admin's own account** is `409` for every action above (stop, delete, reset, sign out, two-factor): its own password, devices and two-factor stay in Profile and Settings. An unknown or deleted id is `404`, a bad id or body `400`.
- Two tests prove the separation: every documented ledger route, read and write, is called by each person against each other person's ledger with that ledger's own ids and answers `404` while the ledger stays byte-for-byte the same, and no person's reads hold anything of anyone else's.

## 0.1.52 — My account, and a first-sign-in password change

Released in `v0.7.0` (2026-11-04).

Migration 0028 (ADR 0048): three columns on `users`, `is_admin`, `must_change_password` and `disabled_at`, all safe defaults, so an account that exists today reads "not temporary, not stopped"; the migration marks the earliest live account (the one the server was set up with) as the admin, and starting the API does the same for the configured owner. Only new routes, no existing response changes.

- `GET /api/v1/me`: my `id`, `name`, `email`, `isAdmin`, `mustChangePassword` and `twoFactorEnabled`. Never a password, a hash or a token.
- `PATCH /api/v1/me`: changes only `name` (1 to 100 characters, trimmed). The email and the admin flag cannot be changed; other fields are ignored.
- `POST /api/v1/me/password`: `{ currentPassword, newPassword, signOutOtherDevices }`, answers `204`. The new password has 12 to 128 characters and must differ from the current one. A wrong current password is `400` with a `currentPassword` field error; five wrong ones in fifteen minutes are `429` until the window passes. It clears a temporary password's flag and, unless `signOutOtherDevices` is false (default true), ends my other sessions, so an Android token ends with its session.
- **A person flagged `mustChangePassword`** (a temporary password, set by the admin or by the server's `reset-password` command) is refused on every `/api/v1` route except `GET /me` and `POST /me/password`, with `403` and a problem whose `type` is `urn:ledgerline:problem:password-change-required`. The sign-in routes under `/api/v1/auth` still work for them (sign-in, session, sign-out, two-factor steps). Nobody has this flag until the admin routes of the next version exist, so nothing changes for an account that exists today.
- **A person whose sign-in was stopped** (`disabled_at` set) gets `401` on every `/api/v1` route and cannot sign in: the sign-in answer is the same as for a wrong password.
- The account routes take no `Idempotency-Key` (they are not about a ledger, and the stored replies need one): a rename is safe to repeat, and a lost answer to a password change is retried with the new password as the current one.

## 0.1.51 — Paid this month on a client

Released in `v0.6.0` (2026-11-03). No migration. Every client in `GET /api/v1/ledgers/{ledgerId}/contacts` and `GET .../contacts/{contactId}` (and in the responses that return a client) has a new `paidThisMonth`: `{ base, amounts }`. `amounts` is what its payments settled in the month, one `{ amount, currency }` per service currency (sorted by currency code); `base` is the same money in the base currency (USD), the sum of the base values saved on the payment entries when they were made, so a later rate change never moves an old month and no currency is left out. A payment counts in the month of its entry's date; deleted payments and tips (separate income entries) do not count. A client with no payments in the month has `base` of zero and no `amounts`.

Both reads take an optional `month` (`YYYY-MM`, the format Home uses); an invalid value is a 400. Without it the figure covers the current month in the ledger's time zone (UTC when none is set). The Android `Contact` type carries the field and its contract test checks it; the phone does not show it yet.

## 0.1.50 — Change marker for live updates

No migration (ADR 0044). `GET /api/v1/ledgers/{ledgerId}/changes` in the `Sync` group returns `{ marker }`, an opaque string that moves whenever any row of the ledger changes (an insert, an update, a soft delete or a hard delete in any ledger table, and the ledger's own settings and members), whoever made the change. It says nothing about what changed: compare it with the last one and reload when it differs. Read in one read-only snapshot from per-table row counts and newest updates; sent with `Cache-Control: no-store`. Works with the session cookie or a bearer token; viewers can read; a ledger the caller is not a member of is `404`. The web app polls it every 15 seconds while a page is visible.

## 0.1.49 — Signed-in devices

No migration (ADR 0042). Three routes in the new `Sessions` group, for the caller's own sessions (cookie or bearer token): `GET /api/v1/sessions` lists the active, unexpired ones, newest use first (at most 100, and always the one making the request), each with `id`, `current` (the session making the request), `device` (a readable name from the User-Agent, such as "Chrome on macOS" or "Ledgerline Android app (Pixel 8)", or "Unknown device"), `createdAt`, `lastUsedAt` (about once a day) and `expiresAt`; it never returns tokens or addresses. `DELETE /api/v1/sessions/{sessionId}` signs one other device out (its token stops working at once; `204`); the session making the request is `409`, and an id that is not one of the caller's active sessions is `404`. `DELETE /api/v1/sessions` signs every other device out (`204`, safe to repeat). The two `DELETE` routes need `Origin` equal to the app address like every write; no idempotency key is used. The Android app should send `User-Agent: Ledgerline-Android/<version> (<model>)` so its device is named.

## 0.1.48 — Sync push for the Android app

No migration (ADR 0042). `POST /api/v1/ledgers/{ledgerId}/sync` in the `Sync` group applies up to 50 offline mutations in order, each as its own idempotent write: the mutation `id` (a UUIDv7 made on the phone) is the idempotency key, so a batch that is cut off and sent again changes nothing twice. Types: `transaction.create`, `transaction.update`, `transaction.delete`, `transfer.create`, `transfer.update`, `transfer.delete`. A create sends the fields of `POST /transactions` or `POST /transfers` as `body`, and its `id` becomes the entry's id (a transfer's `transferId`; the two legs get server ids and arrive in the pull); an update or delete names `targetId` and `baseVersion`. An entry update sends only the changed fields; a transfer update sends every field (the transfer is replaced, as `PATCH /transfers/{id}` does). The response is `{ results: [{ id, status, rows, problem? }] }` in request order, with `status` one of `applied`, `replayed`, `superseded` or `rejected`. Last write wins per row: a change made against the version the server still has applies; if the row has changed since, the later edit wins, comparing `editedAt` (counted as no later than the moment the server received it) with the row's last update, and a tie goes to the server. A change that loses is `superseded` and `rows` holds the server's version; editing a deleted row is `superseded`; deleting a deleted row is `applied`. A mutation that is not valid or not allowed is `rejected` with a `problem` (an id already in use or a mutation id reused with different content is a 409, a missing or other-ledger target is a 404) and the rest still run. Viewers get `403`, a ledger the caller is not a member of `404`, a missing or foreign `Origin` `403`, and an invalid request (an empty or longer than 50 list, a repeated mutation id, an unknown type or field, a bad id or time) `400`. Works with the session cookie or a bearer token.

## 0.1.47 — Sync pull for the Android app

No migration (ADR 0042). One read-only endpoint in the new `Sync` group: `GET /api/v1/ledgers/{ledgerId}/sync?cursor=&limit=` (`limit` 1 to 1000, default 500 per table). It returns `changes` with the rows of eight tables changed after the cursor (all of them when no cursor is sent): `accounts`, `categories`, `tags`, `currencies`, `exchangeRates`, `transactions`, `transactionSplits` and `transactionTags`, deleted rows included as tombstones (`deletedAt` set), plus `cursor`, `hasMore` and `serverTime`. Rows are the stored rows, not the joined web shapes: money is `{ amount, currency }` (split lines in their entry's currency), an entry carries `accountId` and `categoryId` and no tag names, and the phone joins names itself. Everything is read in one repeatable-read snapshot. While `hasMore` is true, call again with the returned `cursor`; keep the last cursor for the next pull. The cursor is opaque and deliberately runs two minutes behind the newest row of each finished table, so a change that commits late is sent again: apply rows by `id` and ignore a row whose `version` (entry tags have none: `updatedAt`) is not newer than the copy held. Works with the session cookie or a bearer token; viewers can read; a ledger the caller is not a member of is `404`; a cursor the server did not make, a `limit` outside 1 to 1000 or an unknown query field is `400`.

## 0.1.46 — Bearer tokens for the Android app

No migration (ADR 0042). The OpenAPI document gains a `bearerAuth` security scheme (HTTP bearer). The app signs in with the existing `POST /auth/sign-in/email` (and, with two-factor on, `POST /auth/two-factor/verify-totp` or `verify-backup-code`) sending the header `X-Ledgerline-Client: android`; the `set-auth-token` response header then carries its session token, which is an ordinary 7-day session extended on use. A two-factor user's password step returns no token; the token arrives with the successful code check. Every route that accepts the session cookie accepts `Authorization: Bearer <token>` instead. The `Origin` rule is unchanged: writes and the auth POST routes still need `Origin` equal to the app address, so the app sends it on every request. Browsers never receive `set-auth-token` (it is removed unless the request carries the app's header and is a sign-in, a code check or a bearer request). The browser auth routes are unchanged and no new auth route is opened.

## 0.1.45 — Net worth history starts at the ledger's first data

No migration (ADR 0036 amendment). `GET /reports/net-worth` gains `historyStart`, the `YYYY-MM` month of the ledger's first account (by creation) or oldest live entry of any status, whichever is earlier, or `null` when the ledger has neither. `months` now leaves out every month before `historyStart`, so it can hold fewer than the requested `months` points, or none when `to` is before the history starts; with `historyStart` null it holds only the `to` month. The points that remain are unchanged. Before this a new ledger showed up to 24 identical months of opening balances.

## 0.1.44 — Two-factor sign-in (TOTP)

Migration 0027 (ADR 0038): `users.two_factor_enabled` (default false) and a `two_factor` table; additive, so older code ignores both. Five more browser-session routes are reachable under `/api/v1/auth/` (they are hidden from the OpenAPI document, like the other auth routes): `POST two-factor/enable` (password; returns the setup link and ten backup codes, and does not turn two-factor on), `POST two-factor/verify-totp` (a code: finishes enrolment, or completes a sign-in), `POST two-factor/verify-backup-code`, `POST two-factor/generate-backup-codes` (password) and `POST two-factor/disable` (password). Every other auth route stays disabled. For a user who has turned two-factor on, `POST sign-in/email` answers `200 { "twoFactorRedirect": true }` with no session until a code or backup code is verified; users without it sign in exactly as before. The server never sets a trusted-device cookie. Repeated wrong codes lock code checks for the account for 15 minutes (`429`). A last-resort `reset-two-factor` command for the server's administrator is documented in `docs/SELF_HOSTING.md`.

## 0.1.43 — Category filter can include subcategories

No migration. `GET /transactions` and `GET /exports/transactions.csv` accept `includeSubcategories=true` (the only accepted value) next to `categoryId`: the filter then also matches entries, and split lines, filed under that category's subcategories. Without it `categoryId` matches only that category, as before (Insights links to "directly in" a parent rely on this). A subcategory has no children, so the flag changes nothing for it; another ledger's categories never match.

## 0.1.42 — Net worth over time

No migration (ADR 0036). One read-only endpoint in the `Reports` group: `GET /api/v1/ledgers/{ledgerId}/reports/net-worth?to=YYYY-MM&months=N` (`months` 1 to 24, default 12), oldest first. Each point has `month`, `asOf` (the month's last day, or today for the current month; a later month repeats today), `netWorth` (base currency) and `unconvertedCurrencies`. A point is every account's opening balance plus its cleared, live entries dated on or before `asOf` (transfers count on each account; pending and deleted entries do not), each account valued at the newest stored rate on or before `asOf`. A currency with no such rate leaves its accounts out of that point and is named (a zero balance never makes a point incomplete); a later rate is never borrowed. The accounts are Home's (archived and client loan accounts included), so the latest point equals Home's `netWorth` unless an entry or rate is dated after today. Viewers can read; a ledger the caller is not a member of is `404`; an invalid month or `months` is `400`; a total beyond the exact integer range is `409`.

## 0.1.41 — Tags on recurring rules

Migration 0026 (ADR 0035): `recurring_rules.tag_ids`, a list of at most 10 tag ids (default empty). Recurring rules gain `tagIds` on create, edit and in responses (omitted means none). Every entry a rule creates gets those tags, and a transfer rule puts them on both legs (its fee and bonus do not get them). Unknown or other-ledger tags return 404; archived tags are allowed. Deleting a tag takes it off every rule that carries it and moves those rules' versions on. Backup and restore gain a `rule_tags` invariant.

## 0.1.40 — Tags in CSV export and import

No migration (ADR 0035, amending ADR 0033 and 0034). The transactions CSV gains a last column, `tags`: the entry's tag names joined with `; `, empty when it has none, repeated on every line of a split entry and read from a transfer's sending leg (text that could run as a formula gets the usual leading apostrophe). The list filter `tagId` also applies to `GET /exports/transactions.csv`. Import rows (`POST /imports/preview` and `POST /imports`) gain an optional `tags` array of names (at most 50 sent, at most 10 used per row after trimming and dropping repeats ignoring case); a name that is not a valid tag name or a row with more than 10 tags is a `problem` row in the preview and a 409 naming the line on confirm. Confirming finds each tag by name ignoring case (archived tags included) or creates it, and puts the tags on the new entries. `POST /imports/preview` returns `newTags` (names no tag has yet, first spelling) and `POST /imports` returns `tagsCreated`. Undoing an import leaves the tags it created.

## 0.1.39 — Tags

Migration 0025 (ADR 0035): `tags` and `transaction_tags`. Seven endpoints under a new `Tags` tag, each under `/api/v1/ledgers/{ledgerId}`: `GET /tags` (optional `status=all|active|archived`, cursor and `limit`, each tag with `usageCount`), `POST /tags` (`{ name }`, 1 to 40 characters, no commas or semicolons, unique ignoring case), `GET /tags/{tagId}`, `PATCH /tags/{tagId}` (rename, with `expectedVersion`), `POST /tags/{tagId}/archive` and `/unarchive`, and `DELETE /tags/{tagId}` (only when no live entry carries the tag, otherwise 409). Writes need `Idempotency-Key`; viewers can read only; another ledger's tags return 404. Transactions and transfers gain `tagIds` (up to 10, no repeats) on create and edit (omitted keeps the tags, `[]` clears them) and `tags: [{ id, name, archived }]` in responses (`[]` when none); a transfer's two legs carry the same tags. `GET /transactions` and `GET /exports/transactions.csv` accept `tagId`. Tags never change balances, budgets or reports.

## 0.1.38 — CSV import

Migration 0024 (ADR 0034): `import_batches` and a nullable `transactions.import_batch_id`. Four endpoints under a new `Imports` tag. The web app reads the CSV file itself, so these take mapped rows as JSON (at most 5,000 rows, bodies up to 4 MB) and no file is ever uploaded or kept: `POST /api/v1/ledgers/{ledgerId}/imports/preview` checks rows and saves nothing (each row is `ready`, `duplicate` or `problem` with a reason); `POST .../imports` (`Idempotency-Key`, owner/editor) saves them all as plain income or expense entries of one batch, all or nothing, with the failing line named in the error, and returns the batch and `duplicatesIncluded`; `GET .../imports` lists the 20 newest batches that were not undone with how many entries each still has; `POST .../imports/{batchId}/undo` (`expectedVersion`, `Idempotency-Key`) deletes whatever is left of the batch and retires it (`404` for a batch already undone, another ledger's batch or a non-member). Viewers can preview and list but not import or undo. An archived or client-balance account is `409`; another ledger's account or category is `404` (a `problem` row in the preview).

## 0.1.37 — CSV export

No migration (ADR 0033). Three read-only downloads under a new `Exports` tag, each `200 text/csv` (UTF-8 with a byte-order mark): `GET /api/v1/ledgers/{ledgerId}/exports/transactions.csv` with the Transactions list filters (`accountId`, `categoryId`, `from`, `to`, `text`, `status`, `kind`; no paging), `.../exports/accounts.csv` and `.../exports/categories.csv`. The file is built while it is sent from one consistent snapshot and is never stored on the server; responses are `Cache-Control: no-store` attachments. Transactions are listed oldest first with positive decimal amounts in each currency's own digits and a `type` column for the direction; a transfer is one row, a split entry one row per line. Viewers can export; a ledger the caller is not a member of is `404`; an invalid filter is `400`.

## 0.1.36 — Reports

No migration (ADR 0032). Two read-only endpoints under a new `Reports` tag. `GET /api/v1/ledgers/{ledgerId}/reports/spending?month=YYYY-MM` returns the month's cleared spending in the base currency (frozen base amounts), top-level categories largest first with subcategories rolled up into the parent, each with its amount and a rounded share in basis points, plus the total. `GET /api/v1/ledgers/{ledgerId}/reports/cash-flow?to=YYYY-MM&months=N` (`months` 1 to 24, default 12) returns income, spending and net for each month ending at `to`, oldest first, with empty months as zeros. Both use the same rows as Home's money in and out (cleared income and expense entries; split entries by line; no transfers, pending or deleted entries). Viewers can read; a ledger the caller is not a member of is `404`; an invalid month or range is `400`; a total beyond the exact integer range is `409`.

## 0.1.35 — Remove a loan

No migration (ADR 0030). New `DELETE /api/v1/ledgers/{ledgerId}/contacts/{contactId}/loans/{accountId}` with body `{ expectedVersion }` and an `Idempotency-Key` (same-key retries replay `204`): soft-deletes one currency's balance account of a client, with its starting balance. It is refused with `409` while any active entry (lend, borrow, repayment, waiver, including pending ones) or recurring rule still uses the account, so a removal never changes the balance of any of your own accounts; delete those entries first. A stale version is `409`; a loan that is not this client's, or a client from another ledger, is `404`. The client stays, and the same currency can be added again afterwards.

## 0.1.34 — People you lend to or borrow from

Migration 0023 (ADR 0030). Contacts gain `origin` (`client` or `loan`): `POST /contacts` accepts an optional `origin` (omitted means `client`) and every contact reads back its `origin`. `GET /contacts` gains `kind=all|clients` (default `all`): `clients` leaves out people who were added for loans and have no services. New `GET /ledgers/{ledgerId}/loans` lists everyone added for loans or holding a loan balance account, each with a balance per currency, with the usual `status`, `text`, `cursor` and `limit` filters.

## 0.1.33 — Lent and borrowed money on Home

`GET /ledgers/{ledgerId}/home` gains `loans: { lent, borrowed }` (USD, valued at the newest stored rates like account balances; `borrowed` is a non-negative amount): the sum of positive and of negative client balances (ADR 0030). Client balance accounts no longer count toward `liabilitiesOwed`, which stays about cards and loans you owe elsewhere. Net worth already included them. Older saved responses read as zero.

## 0.1.32 — Lending and borrowing (ADR 0030)

Add `GET /api/v1/ledgers/{ledgerId}/contacts/{contactId}/loans` (one running balance per currency: positive means the client owes you, negative means you owe the client) and `POST /api/v1/ledgers/{ledgerId}/contacts/{contactId}/loans/{action}` with action `lend`, `borrow`, `repay`, `waive` or `opening`. Lend, borrow and repay take `{ accountId, amount, date, time?, note? }` and save an ordinary transfer between one of your accounts and the client's balance account (the amount's currency must be the account's); repay follows the balance's sign and cannot exceed what is open. `waive` takes `{ currency, categoryId, date, note? }` and writes off the whole open balance as an expense (they owed you) or income (you owed them) entry. `opening` takes `{ amount, expectedVersion? }` and sets the balance before Ledgerline without moving money in any account; changing an existing one needs `expectedVersion`. Every write needs an `Idempotency-Key` and returns `{ balance, transferId, transactionId }`.

Accounts gain a nullable `contactId`: the balance account of a client's loan (type `loan`, named after the client, one per client and currency, created on first use). Such an account cannot be edited, archived or deleted through the accounts endpoints (409), and a client that has one cannot be deleted (archive it instead). Migration 0022 adds `accounts.contact_id`.

## 0.1.31 — Tips on payments

Not released yet. Migration 0021 (ADR 0027). `POST /ledgers/{ledgerId}/receivables/{receivableId}/payments` and `POST /ledgers/{ledgerId}/contacts/{contactId}/receipts` accept an optional `tip`, `{ amount, categoryId }`: extra money received on top of what the payment settles. The payment itself is still capped at what is owed (409 otherwise). The tip is saved in the same write and under the same `Idempotency-Key` as its own income entry in the payment's account, in that account's currency (409 with field `tip.amount.currency` otherwise), dated like the payment, in an active income category of the ledger. A receipt makes one tip, saved with its first payment. The tip never reduces what is owed. Responses gain `tip` on payments (`{ transactionId, amount, categoryId, deletedAt }` or `null`, also in history snapshots) and `tipPaymentId` on transactions (default `null`). Editing a payment or receipt leaves its tip alone. Deleting a payment or receipt deletes its tip at the same moment, and restoring brings back only a tip deleted then. The OpenAPI tag "People" is now "Clients" and problem texts say client instead of person (no field or path changes; Home keeps `owed.personCount`). The tip is an ordinary income entry otherwise: it can be edited or deleted on its own, but not turned into another kind or split.

## 0.1.30 — Fee on recurring transfer rules

Not released yet. Migration 0020 (ADR 0025). A transfer rule (`POST` and `PATCH /ledgers/{ledgerId}/recurring-rules`) accepts an optional `fee`, `{ amount, categoryId }` (a fixed positive amount in the sending account's currency) or `{ basisPoints, categoryId }` (1 to 10000), confirmed when the rule is saved; the category is required and must be an active expense category. Expense and income rules refuse it (400). A percentage that comes to less than one smallest unit of the rule's amount is refused (409, field `fee`). A missing `fee` reads as `null`, so older clients keep working. Each occurrence creates its fee entry together with its transfer under the same stable key, working a percentage out again from the amount sent; if the fee cannot be saved (for example its category was archived) the occurrence needs attention like any other failure. A category used as a rule's fee category cannot be deleted while the rule exists.

## 0.1.29 — Transfer fee

Not released yet. Migration 0019 (ADR 0025). `POST /ledgers/{ledgerId}/transfers` accepts an optional `fee` charged to the sending account only: either `{ amount, categoryId? }` (a fixed positive amount in the sending account's currency) or `{ basisPoints, categoryId? }` (1 to 10000, whole basis points of the amount sent, so 1.5% is 150). The server works out a percentage and rounds half away from zero to the sender currency's smallest unit; a fee that comes to less than one unit is refused (409). Without a `categoryId` the sending account's `feeCategoryId` is used; with neither, 409 with the field `fee.categoryId`. The fee is saved in the same atomic write and under the same `Idempotency-Key` as the transfer, as one expense entry in the sending account (priced like any entry at the transfer's date; a missing rate blocks the save). The received amount is unaffected. A transfer has at most one fee, and may also have a bonus.

A transfer response has `fee` (`null`, or `{ transactionId, amount, categoryId, deletedAt }` with the amount shown positive). An entry created by a fee has `feeTransferId` set. Editing a transfer leaves its fee alone; the fee is an ordinary expense that can be edited or deleted on its own (it keeps its kind and cannot be split: 409). `DELETE .../transfers/{transferId}` takes an optional `deleteFee` that deletes the fee with the transfer; a restore brings back a fee that was deleted at the same moment, never one deleted on its own.

Accounts gain `feeCategoryId` (an active expense category) and `defaultFee` (`null`, `{ amount }` in the account's currency, or `{ basisPoints }`), settable on create and update; `null` clears them. The default fee only prefills clients; the API never adds a fee that the request did not ask for.

## 0.1.28 — Recurring rules

New under `/ledgers/{ledgerId}`: `GET` and `POST /recurring-rules`, `GET`, `PATCH` and `DELETE /recurring-rules/{ruleId}`, `POST /recurring-rules/{ruleId}/pause` and `/resume`, `GET /recurring-rules/{ruleId}/runs` and `POST /recurring-runs/{runId}/skip`. A rule (`kind` expense, income or transfer) carries a template (accounts, signed `amount`, category, payee, note; a transfer may have a fixed `receivedAmount` and an explicit `bonus` of `{ amount, categoryId }`) and a schedule (`frequency` day, week, month or year, `interval`, `startDate`, optional `endDate`). Creating a rule needs the ledger time zone (409 on `timeZone` otherwise).

Occurrences are calculated from the start date (a day a month lacks clamps to its last day) and created as cleared entries or transfers dated on the occurrence, up to today in the ledger's time zone, at most 100 per rule per run; a start in the past is caught up right away by the create call and then by an hourly job. Each occurrence uses a stable key, so a retry never duplicates and an entry you delete is never recreated. One that cannot be created (for example an archived account or a missing rate) becomes a run with `status: "attention"` and a fixed `reason`, is retried every run, and can be skipped. `PATCH` changes only occurrences not yet created and uses `expectedVersion`; a schedule change starts again from the start date when nothing was created yet, otherwise from today. `pause` and `resume` skip what came due in between. `DELETE` keeps the entries a rule made. Accounts and categories used by a rule cannot be deleted (409), only archived. If the person a rule runs as loses write access, the rule is paused (`pausedReason: "access"`). Migration 0018 adds `recurring_rules` and `recurring_runs`.

## 0.1.27 — Ledger time zone

Ledgers gain `timeZone` (an IANA name such as `America/Chicago`, `null` until the owner sets it) and `version`. New `PATCH /ledgers/{ledgerId}` takes `{ timeZone, expectedVersion }` and an `Idempotency-Key`, is owner only (403 for editors and viewers), refuses a stale version (409) and a name that is not an IANA time zone (400), and returns the updated ledger. The time zone decides what "today" means for scheduled work such as recurring entries, which arrive in later versions. Migration 0017 adds both columns; existing ledgers get no time zone and version 1.

## 0.1.26 — Client-level receipts in other currencies

`GET /contacts/{id}/receipt-preview` takes `currency` (default USD) and previews the client's open services in that currency only; its amounts are in that currency. `POST /contacts/{id}/receipts` settles the services of `amount.currency`. When the receiving account uses another currency, `receivedAmount` (the total that arrived, in the account's currency) is required and is shared across the receipt's payments in proportion to what each settles, so the shares add up exactly (409 when it is too small to give every payment something); `fxRate` is accepted only when neither the services nor the account use USD. `PATCH /receipts/{id}` accepts the same `receivedAmount` and `fxRate` when the account's currency changes. Receipt `amount` is in the receipt's currency. No migration.

## 0.1.25 — Money owed in other currencies

A service (money owed) has a currency: `amount` is now `{ amount, currency }` for any currency the ledger has added (USD by default), and `received`, `remaining`, `outstanding`, `writtenOffAmount` and payment `amount` are in that currency. The currency can change on `PATCH` until a payment exists, then it is fixed (409 on `amount.currency`). A currency the ledger has not added is refused (409 on `amount.currency`).

Payments settle the service in its own currency. When the receiving account uses another currency, `receivedAmount` (in the account's currency) is required (409 on `receivedAmount` otherwise), and the income entry lands in the account's currency. Whichever of the service and the account uses USD fixes the entry's base value exactly; with neither, the account currency's stored rate does, or `fxRate` set by hand (409 when USD is one of the two). In one currency `receivedAmount` must be left out or equal.

Clients gain `openBalances` (the open balance in each currency, none when nothing is open) and `unconvertedCurrencies`; `openBalance` is the USD value of the open balances at the newest stored rates, leaving out currencies with no rate. Home `owed` gains `otherCurrencies` and `unconvertedCurrencies`, and `owed.total` is valued the same way. Client-level receipts still settle USD services only (they take a currency in the next version). Migration 0016 drops the USD-only checks, ties a payment's currency to its service, and relaxes the linked-income check for cross-currency payments.

## 0.1.24 — Transfer bonus

Accounts gain two optional settings for a bonus on incoming transfers: `inboundBonusBps` (whole basis points, 1 to 10000, so 2.5% is 250) and `bonusCategoryId` (an active income category of the same ledger). `POST` and `PATCH /accounts` accept both (`null` clears), and account responses return both (`null` when unset).

`POST /transfers` accepts an optional `bonus: { amount, categoryId? }`. The amount is positive and in the receiving account's currency; without `categoryId` the receiving account's default is used (409 on `bonus.categoryId` when there is none). The transfer and one income entry in the receiving account are saved in the same atomic write, dated like the transfer and priced like any entry, so a retry with the same `Idempotency-Key` cannot create a second bonus. Transfer responses gain `bonus` (`{ transactionId, amount, categoryId, deletedAt }` or `null`). Entries gain `relatedTransferId`, set only on that income entry.

`DELETE /transfers/{id}` accepts `deleteBonus: true` to delete the bonus entry with the transfer; restoring the transfer brings back a bonus that was deleted with it, never one deleted on its own. Editing a transfer leaves its bonus untouched. Migration 0015.

## 0.1.23 — Rate preview for entries

New `GET /ledgers/{ledgerId}/exchange-rates/lookup?code=&date=` returns the rate an entry in a currency on a date would be saved with: the newest stored rate on or before the date (`rateDate` says which day it came from), exactly 1 for the base currency (`source: "base"`), or `rate: null` when none exists yet. It uses the same lookup as saving and fails nowhere; it lets screens show the base-currency value before an entry is saved. Read-only and ledger-scoped; nothing else changes.

## 0.1.22 — Accounts and entries in other currencies

Accounts, entries and transfers can now use any currency the ledger has added; USD stays the base currency. Request and response changes:

- `POST /accounts`: the opening balance's currency is the account's currency. It must be USD or a currency added under Currencies (otherwise 409). An account's currency cannot change.
- Entries (`POST` and `PATCH /transactions`): `amount` must be in the account's currency (409 otherwise). The new optional `fxRate` sets the rate by hand: exact decimal text, the base-currency value of one unit of the entry's currency. Without it the newest stored rate on or before the entry's date is used, and with none the request returns 409 asking for a rate. USD entries always have rate 1. The response `fxRate` is now exact decimal text (it was the number 1), `baseAmount` is the frozen USD value, and split lines are in the entry's currency. An edit keeps the saved rate unless `fxRate` is set or the currency changes.
- Transfers: `amount` is what leaves the sending account. `receivedAmount` (the receiving account's currency) is required when the currencies differ. `fxRate` is only accepted when neither account uses USD. Responses gain `receivedAmount` and `baseAmount`. Whichever account uses USD fixes the transfer's value; otherwise the sent currency's rate does, and the two legs always net to zero in USD.
- Home: `accounts[].balance` is in the account's own currency and `baseBalance` is its USD value at the newest stored rate (null when there is none). `inHand`, `netWorth` and `liabilitiesOwed` are USD totals that leave out currencies with no rate, listed in the new `unconvertedCurrencies`.
- Payments from money owed can only be received into USD accounts for now (409 otherwise).

Migration 0014 drops the USD-only checks, ties each entry's currency to its account's currency, and updates the transfer-pair rule to opposite base amounts (and opposite amounts within one currency). The restore drill's transfer check uses the same rule.

## 0.1.21 — Totals use each entry's frozen base-currency amount

No request or response shape changes. Home money in and money out, category totals and budget spending now add up each entry's saved `baseAmount` (and, for split entries, each line's share of it) instead of its raw `amount`, so totals stay correct once entries in several currencies exist. While every entry is USD at rate 1 the results are identical to before. Split lines now store their own base amount, shared across the lines so they add up exactly to the parent's `baseAmount` (largest remainder); the database rejects a split whose base amounts do not add up. Migration 0013 converts `fx_rate` to an exact decimal (existing rows stay 1) and backfills each split line's base amount from its amount. Account balances still use the entry `amount` in the account's own currency.

## 0.1.20 — Currencies and exchange rates

New `Currencies` endpoints, all additive; nothing existing changes and entry is still USD-only. `GET /ledgers/{ledgerId}/currencies` lists the currencies a ledger has added besides its base currency, each with its newest stored rate. `POST /ledgers/{ledgerId}/currencies` adds one and `DELETE /ledgers/{ledgerId}/currencies/{currencyId}` removes it (requires `expectedVersion`; stored rates are kept). `GET /ledgers/{ledgerId}/exchange-rates?code=` lists stored rates newest first. `PUT /ledgers/{ledgerId}/exchange-rates` sets a rate by hand (201 to create, 200 with `expectedVersion` to edit) and marks it manual. `DELETE /ledgers/{ledgerId}/exchange-rates/{rateId}` removes a stored rate. `POST /ledgers/{ledgerId}/exchange-rates/refresh` fetches the newest rate for each added currency (or one) from the public rate source with a fallback source; currencies that could not be fetched come back in `failed`, and manual rates are kept (`keptManual`).

A rate is exact decimal text (up to 10 digits after the point): the base-currency value of one unit of the currency. Only currency codes and a date leave the server when fetching. Writes require a trusted Origin, owner/editor permission and `Idempotency-Key`. Migration 0012 adds the `currencies` and `exchange_rates` tables.

## 0.1.19 — Monthly budgets

New `Budgets` endpoints, all additive; nothing existing changes. `GET /ledgers/{ledgerId}/budgets?month=YYYY-MM` returns one line per top-level expense category with its budget, the leftover carried in from earlier months, cleared spending this month (subcategories and split lines included) and the amount left, plus totals and spending in unbudgeted categories. `PUT /ledgers/{ledgerId}/budgets` creates a category's budget for a month (201) or, with `expectedVersion`, edits it (200). `POST /ledgers/{ledgerId}/budgets/copy` copies one month's budgets into another, skipping categories that already have one. `DELETE /ledgers/{ledgerId}/budgets/{budgetId}` removes a budget and requires `expectedVersion`.

Amounts are USD integer cents in the ledger's base currency. Rollover is computed from earlier months, never stored (ADR 0019): a month with rollover on carries in the previous month's leftover, overspending as a negative, only when the previous month has a budget. Writes require a trusted Origin, owner/editor permission and `Idempotency-Key`. Migration 0011 adds the `budgets` table.

## 0.1.18 — Default starter categories and optional add-ons

`POST /ledgers/{ledgerId}/categories/starter-set` accepts `starterSet: "basic" | "default" | "personal"`. `default` creates 37 neutral categories in two levels (18 groups) and replaces the earlier personal set; `personal` is now only the original name of `default` and behaves identically, so replayed requests keep working. `groups` lists the groups to create: the default group keys (`salary`, `business`, `investments`, `gifts-received`, `refunds`, `other-income`, `housing`, `food`, `transport`, `utilities`, `subscriptions`, `health`, `shopping`, `entertainment`, `education`, `family-gifts`, `fees-interest`, `other-expenses`) and the optional add-on keys (`student-income`, `gig-income`, `students`, `shared-household`, `gig-costs`, `support-abroad`). Omitting `groups` creates every default group and no add-on; add-ons are created only when named. The earlier personal group keys (`wages`, `university`, `rides`, `cashback`, `social`, `interest`, `family`, `personal`) are no longer accepted, and `groups` is still refused with `basic`. Still categories only, never accounts; the list must be empty; no migration. Clients preview the shared `defaultCategoryStarterSet` and `categoryStarterAddOns`.

## 0.1.17 — Home shows money in hand

`GET /ledgers/{ledgerId}/home` gains `inHand` (positive balances of active bank, cash, wallet and savings accounts) and `liabilitiesOwed` (negative card and loan balances, archived included, as a non-negative amount). `netWorth` is unchanged and still returned. `accounts`, `otherActive` and `archived` now describe bank, cash, wallet and savings accounts only: cards and loans no longer appear in them. See ADR 0016. No migration.

## 0.1.16 — Personal starter categories

`POST /ledgers/{ledgerId}/categories/starter-set` now accepts `{ "starterSet": "basic" | "personal", "groups"?: [...] }`. `personal` creates 38 categories in two levels (16 groups; income: Wages, University, Ride service, Cashback & rewards, Gifts received, Other income; expenses: Housing, Food, Gifts & social, Transport, Subscriptions & phone, Interest & fees, Family, University fees & supplies, Personal, Other expenses). `groups` (personal only, 1-16 unique keys, default all) limits which groups are created; children follow their group. The empty-category-list rule, atomic creation, idempotent replay and role guards are unchanged, and the `basic` set still works. Categories only: no starter ever creates accounts. No migration.

## 0.1.15 — Account unarchive

Add `POST /ledgers/{ledgerId}/accounts/{accountId}/unarchive` (owner/editor, trusted Origin, Idempotency-Key, strict `{ expectedVersion }`). It clears `archivedAt` and advances the version; identity, opening balance, computed balance and history are unchanged, and the account returns to active lists and new-entry pickers. An account that is not archived, or a stale version, returns 409; same-key retries replay the original response; absent, foreign and deleted accounts are indistinguishable 404s. No migration.

## 0.1.14 — Optional service time

Services gain an optional local `serviceTime` (`HH:mm`, nullable, no timezone conversion), like transaction and payment times (migration 0010: nullable `receivables.service_time` with a format check; existing services read back `null`). Create may omit it (kept out of the write fingerprint, so pre-upgrade retries replay); PATCH omitted keeps the saved time and `null` clears it. Service DTOs and history snapshots add `serviceTime` (default null for history written earlier). Oldest-first receipt allocation still orders by service date then ID, not time.

## 0.1.13 — Client-level receipts

Add `GET /contacts/{contactId}/receipt-preview?amount=` (read-only exact serial allocation over open services, oldest service date first then ID, with each service version, open total and over-balance/too-many flags), `POST /contacts/{contactId}/receipts` (one payment applied across services; sends back the previewed allocation and versions, 409 if anything changed, overpayment or more than 100 services), `GET|PATCH|DELETE /receipts/{receiptId}` and `POST /receipts/{receiptId}/restore`. Each touched service gets its own ordinary payment and cleared income entry, grouped by a new nullable `receiptId` (migration 0009); everything commits in one transaction under one idempotency receipt. PATCH corrects account, income category, date, time and note for every member, never amounts. Delete/restore/edit require every member's expected payment and service versions. Ordinary per-payment edit, delete and restore return 409 for receipt members. Payment DTOs add `receiptId` (default null).

## 0.1.12 — Home summary (Phase 1 step 12)

Add read-only `GET /ledgers/{ledgerId}/home?month=YYYY-MM` (any ledger member; non-members 404, anonymous 401, bad month 400). One repeatable-read snapshot returns signed USD net worth over every non-deleted account (archived included; pending entries and owed money excluded), up to eight itemized active accounts with "other active" and "archived" subtotals, cleared income and spending for the calendar month (transfers, split lines, pending and deleted rows excluded; linked service payments count as income), the open owed total and number of people owing, the pending count, up to five latest rows in Transactions-list order with each transfer shown once (outgoing leg plus destination account name), and setup flags. Totals beyond the safe integer range return a 409 problem instead of an inexact number. No migration and no write endpoints.

## 0.1.11 — Category merge (Phase 1 step 11)

Add ledger-scoped category `GET /categories/{categoryId}/merge-preview?destinationCategoryId=<UUID>` and `POST /categories/{categoryId}/merge`. Preview returns eligibility, blockers, affected/excluded counts, children, expected category versions and an actor-bound state fingerprint. Confirmation requires the strict destination/version/token body, trusted Origin and Idempotency-Key. Relevant financial or hierarchy changes invalidate the preview even when category versions are unchanged; same-key replay returns the committed response after current access checks.

Merge compatible root/root or child/child pairs into an active destination. Reparent all non-deleted children, including archived children, in stable appended order; case/whitespace child-name collisions block atomically. Preserve destination identity and archive the source. Deleted history and prior receipts/events stay unchanged. Source unarchive remains available but does not reverse a merge; there is no bulk Undo.

Only category references, versions and audit timestamps change. Split parents advance once and all live sibling lines share their resulting version/timestamp. Linked income/payment pairs advance together, with one parent version and immutable paymentEdited event per affected payment. ADR 0010 permits this narrow category-only maintenance on written-off services without reopening; ordinary edits still require reopening. Exact amounts, dates, balances, waivers and owed totals stay unchanged. No migration or deployment is included.

## 0.1.10 — Money owed to you (Phase 1 step 10a)

Add ledger-scoped contacts (list/create/detail/full PATCH/delete/archive/unarchive/history), receivables (list/create/detail/full PATCH/delete/restore/write-off/reopen), and nested payments (list/create/detail/full PATCH/delete/restore). Writes use strict shared schemas, session/owner/editor/Origin guards, required Idempotency-Key and expected versions. Inaccessible/foreign/deleted references return 404; stale versions and lifecycle conflicts return safe 409s.

Unpaid services create no transaction. Exact positive USD payments create one linked cleared unsplit income and atomically advance parent/version/history/receipt. Payments reject pending/status, splits and client linkage. Edit requires expectedVersion plus expectedReceivableVersion and replaces all editable payment fields on the same transaction. Paired delete returns replayable 204; Undo uses both supplied versions plus one and restores the same IDs after validating current parent/remainder/references/balances. A write-off waives only the current remainder without posting; reopen restores collectibility. Written-off services must reopen before service/payment changes. Derived status and computed balances are read-only.

Transaction DTOs add nullable receivablePaymentId and receivableId, defaulting null for historical receipts; public transaction create cannot set them. Ordinary transaction PATCH/delete/restore return 409 for linked rows including tombstones; use the payment endpoint. Archived original references stay correctable/restorable, while deleted references block Undo. Services category defaults/creation remain explicit client choices; the API always requires a valid income category ID.

Lists use UUID cursor/limit contracts and literal search; services support contact/state/inclusive service dates. Client totals cover all live open services independent of visible paging/filtering, including archives; history retains before/after snapshots and actor/version. Old fingerprints/receipts remain compatible. Migration 0008_neat_molten_man.sql adds four tables and deferred reciprocal/link/allocation checks (ADR 0009). Backup manifests verify twelve tables when present. Deploy API/web together; linked data requires forward recovery or the verified backup rather than an unsafe application rollback. No release/deployment is included. Home and payment-aware Category merge follow in steps 12 and 11.

## 0.1.9 — Category splits (Phase 1 step 10)

Transaction create optionally accepts 2–50 ordered splits with categoryId null. Each line has categoryId, signed USD amount and optional note; new lines omit IDs. Lines must match parent kind/ledger and total its amount exactly. Reads add isSplit and ordered splits (IDs, amounts, notes, shared version and audit timestamps), defaulting false/empty for historical receipts.

PATCH splits replaces the full allocation: current IDs retain identity, omitted IDs create lines, removed lines are tombstoned. Omission preserves splits; null converts to an ordinary transaction with categoryId. Delete/restore change parent and current lines atomically. Account balance counts the parent once; category totals count lines once. Category filters return matching split parents once. Pending entries do not post; transfers cannot split.

Existing write guards/locks/receipts/version conflicts apply. Archived current references remain correctable/restorable; new archive assignments fail. Live split references block category deletion; Undo fails atomically after deleting a required reference. Ordinary omitted fields retain previous request fingerprints. Migration 0007_overconfident_siren.sql and ADR 0007 document integrity and coordinated-client deployment/rollback limits. No deployment in this PR.

## 0.1.8 — Account/category deletion

Add `DELETE /api/v1/ledgers/{ledgerId}/accounts/{accountId}` and the corresponding `/categories/{categoryId}` endpoint. Strict `{ expectedVersion }` bodies, session/owner/editor/Origin guards, required Idempotency-Key, atomic replayable 204 and safe RFC 9457 errors reuse the existing write foundation. Both active and archived targets are eligible.

Any non-deleted cleared/pending transaction or transfer leg blocks deletion with 409; delete those entries first. Parent categories also require deleting or moving all non-deleted children, including archives. Stale versions conflict; foreign/missing/deleted targets return 404. Assignment locks serialize deletion with new entries and restoration. Deleted transactions retain reference IDs, but Undo fails atomically if a required reference was deleted. No account/category restoration is added. Deleting an account removes its opening balance from ledger totals. No migration is needed (ADR 0006).

## 0.1.7 — Transfers (Phase 1 step 9)

- Add ledger-scoped `POST /transfers`, `GET/PATCH/DELETE /transfers/{transferId}`, and `POST /transfers/{transferId}/restore`. Writes reuse session/role/Origin guards, required Idempotency-Key receipts and RFC 9457 errors.
- Transfer amount is positive exact USD cents; source/destination accounts must differ and belong to the ledger. Responses include both stable leg IDs and one shared version. Both opposite cleared legs have `fxRate = 1`, signed `baseAmount = amount`, no category/payee, and matching date/optional local HH:mm time/note.
- PATCH supplies all editable fields plus expectedVersion. Delete advances both tombstone versions and returns replayable 204; restore uses the deleted version, retains identities/history and advances both versions. Stale/active restores, deleted references and unsafe posted balances fail atomically with no receipt.
- New archived-account assignments fail; unchanged archived references permit historical reads/corrections and Undo. Independent transaction-leg edit/delete/restore fail with 409.
- Transaction read DTOs now permit `kind = transfer` and nullable categoryId. `kind=transfer` lists both legs; ordinary income/expense and category filters exclude them. Every account balance includes cleared transfer legs. Transfer IDs are discovered through transaction history.
- Existing ordinary write contracts and saved receipt fingerprints are unchanged. This read-contract extension requires updated clients before creating transfers; v0.0.5 serializers cannot read transfer rows after an application rollback (ADR 0005). No deployment is performed by this PR.

## 0.1.6 — Transaction deletion Undo

Add `POST /api/v1/ledgers/{ledgerId}/transactions/{transactionId}/restore` with `{ expectedVersion }` and a transaction DTO response. Restore the same tombstoned row and historical fields; increment its version, clear deletedAt and recompute the posted balance. DELETE increments the version once, so a client with its successful deletion request uses that expectedVersion + 1 for Undo. Same-key retries replay the committed restore response. Already-active or stale targets conflict; missing/cross-ledger targets or tombstoned references return 404. Archived references may be retained. Independent transfer legs cannot be restored here.

Uses the existing owner/editor, Origin, ledger and atomic idempotency guards; category mutation and sorted account locks serialize changes. Balance overflow rolls back restoration and its receipt. Pending restoration does not post. No migration is required. Transaction list ordering and filter contracts remain unchanged.

## 0.1.5 — Optional transaction time

Add nullable `time` to transaction responses and optional `time` to create/PATCH bodies. It is the local clock time on the selected date, canonical `HH:mm` (00:00–23:59), with no timezone/UTC conversion. Omission on create leaves it null; omission on PATCH preserves it; explicit null clears it. Invalid times, seconds, offsets and timestamps are rejected. Existing rows remain null; no time is inferred from audit timestamps. See ADR 0004.

Migration `0005_remarkable_shatterstar.sql` adds a nullable text column with a matching clock-time check. Balances, date filters, cursor ordering and write guards are unchanged. Omitted fields retain the pre-upgrade request fingerprint, and old saved responses replay with `time: null`.

## 0.1.4 — 2026-10-07

Add ledger-scoped Transactions endpoints: `GET/POST /api/v1/ledgers/{ledgerId}/transactions` and `GET/PATCH/DELETE /api/v1/ledgers/{ledgerId}/transactions/{transactionId}`. The additive transaction migration stores UUIDv7 IDs, ledger/account/category references, kind, calendar date, signed bigint cents, USD currency, payee/note, status, frozen FX/base amount, nullable transfer ID, bounded version and audit/tombstone timestamps. Composite foreign keys enforce account ledger and category ledger/kind; constraints back signs, exact cents, USD/FX/base equality, date range, text lengths, status and versions.

Create accepts `{ accountId, categoryId, kind, date, amount: { amount, currency: "USD" }, status?, payee?, note? }`. Expenses are negative; income is positive; zero is rejected. Status defaults to `cleared`; optional nullable payee/note default to null and are trimmed/bounded to 200/2000 characters. Dates are real calendar dates from 0001–9999. Saved `fxRate` is 1 and `baseAmount` is the same signed USD money object as `amount`; clients cannot set either field or a transfer ID.

PATCH accepts a partial change plus `expectedVersion` and validates the complete resulting entry. DELETE accepts `{ expectedVersion }`, soft-deletes and returns an empty 204. A same-key delete retry replays 204; a fresh action on a deleted target returns 404. Transfer legs cannot be independently edited/deleted here. All writes require a trusted Origin, owner/editor permission and actor/ledger-scoped transactional idempotency. Stale versions and invalid assignments return safe field-level RFC 9457 errors. Cross-ledger/missing/tombstoned references return 404; wrong-kind categories or new assignments to archived accounts/categories conflict. Existing archived references can be retained for historical corrections and remain readable.

Lists exclude tombstones and sort by date descending, then UUID descending. `limit` is 1–100 (default 50); `nextCursor` is a nullable `YYYY-MM-DD_UUIDv7` boundary that does not require the source row to remain present. Keep the same filters between pages. Optional exact `accountId`/`categoryId`, inclusive `from`/`to` dates, `kind`, `status` and `text` apply before pagination. Text is a case-insensitive literal substring of payee or note, so `%` and `_` are ordinary characters. Stable datasets page without duplicates or omissions; edits to sort fields during traversal can move rows between pages.

Account list/detail/edit/archive responses now compute opening balance plus cleared, non-deleted transaction totals, including archived accounts. Pending entries never affect posted balances. Totals use PostgreSQL exact sums and BigInt before converting to safe integer JSON cents; account reads use a repeatable-read snapshot. Writes lock referenced accounts in sorted order and share the category mutation lock to prevent archive races. Transaction creates/edits/deletes and opening-balance corrections that would exceed the supported safe integer balance range conflict and roll back both mutation and receipt. No cached balance is stored.

Production remains `v0.0.4`. Quick-add follows in step 7; the next deployment checkpoint follows step 8.

## 0.1.3 — 2026-10-07

Add `POST /api/v1/ledgers/{ledgerId}/categories/{categoryId}/unarchive` with `{ expectedVersion }` and the existing category response. Requires a trusted Origin, owner/editor permission and an `Idempotency-Key`; inaccessible or tombstoned rows return 404, stale versions and already-active targets return safe field-level 409 conflicts. Successful retries replay the original result without advancing the version again.

Unarchive restores the same category ID, name, kind, parent, icon/color and historical identity. It clears `archivedAt`, appends the category to its sibling group, and advances its version/audit timestamp atomically under the category ledger lock. Restore an archived parent before its children; children are never restored automatically. A deleted/inaccessible parent cannot be restored through its child. Reserved sibling names continue to apply. No migration is needed; production remains `v0.0.3` pending the step 5 release checkpoint.

## 0.1.2 — 2026-10-07

Add ledger-scoped Categories endpoints: `GET/POST /api/v1/ledgers/{ledgerId}/categories`, `GET/PATCH /api/v1/ledgers/{ledgerId}/categories/{categoryId}`, and `POST` actions at `/{categoryId}/archive`, `/reorder` and `/starter-set`.

Categories have immutable `kind` (`income|expense`), nullable `parentId`, trimmed names (1–100 characters), nullable Lucide icon names (lowercase letters/digits/hyphens, up to 50 characters), nullable six-digit hex colors, `sortOrder`, versions and UTC audit/archive timestamps. Roots may have children of the same kind and ledger, with at most two levels. Parent changes reject cycles, third levels and archived/tombstoned parents; a root with children cannot become a child. Sibling names are unique ignoring case and surrounding spaces, including archived siblings. Database composite parent references and unique indexes back the ledger/kind and name checks.

List pagination uses ascending UUIDv7 IDs (`cursor`, `limit` 1–100/default 50); optional `kind` and `status=all|active|archived` filters apply before pagination. Load all relevant pages, then display sibling groups by `sortOrder` with ID as the tie-breaker. New and reparented categories append to their group. Archives remain readable with labels, IDs and hierarchy; archive active children before their parent. Metadata corrections preserve archive state. No hard-delete or merge endpoint is exposed.

`POST /reorder` takes `{ kind, parentId, items: [{ id, expectedVersion }] }`, with `parentId` defaulting to null and 1–1000 unique items in the desired order. Supply every active sibling in that group. Incomplete, mixed-group, archived or stale groups fail without changes; inaccessible/tombstoned targets return 404. All positions and versions advance together in one transaction. Archived positions are retained.

`POST /starter-set` requires `{ starterSet: "basic" }` and an empty non-deleted category list, including archives. It atomically creates seven roots: Salary, Other income, Food, Housing, Transport, Health and Other expenses. Clients can preview the shared `basicCategoryStarterSet`. No bootstrap, read or migration silently seeds categories.

All five mutations reuse the trusted-Origin and owner/editor guards, actor/ledger-scoped transactional idempotency, and RFC 9457 errors. Edits, archives and every reorder item require `expectedVersion`. Category writes serialize under one ledger-scoped transaction lock, preventing concurrent tree changes or name checks from racing. Successful retries replay the committed response; conflicts return safe field-level 409 details. Production remains `v0.0.3`; category screens and the first Phase 1 deployment checkpoint follow in step 5.

## 0.1.1 — 2026-10-06

Add ledger-scoped Accounts endpoints: `GET/POST /api/v1/ledgers/{ledgerId}/accounts`, `GET/PATCH /api/v1/ledgers/{ledgerId}/accounts/{accountId}`, and `POST /api/v1/ledgers/{ledgerId}/accounts/{accountId}/archive`. Support bank, cash, card, wallet, loan and savings accounts. Opening balances are signed USD integer cents; liability debt is negative. Account DTOs include money objects, UUIDv7 IDs, UTC audit/archive timestamps and a version.

Lists default to all non-deleted accounts, including archived ones; `status=active|archived|all`, `limit` (1–100, default 50) and UUIDv7 `cursor` control pagination in ascending ID order. Responses contain `items` and nullable `nextCursor`. Archived accounts stay readable with their balance and are excluded from active lists. Editing their metadata preserves the archive state. No hard-delete endpoint is exposed.

All three mutations require a trusted browser Origin, owner/editor permission and `Idempotency-Key`; edits/archives also require `expectedVersion`. Conflicts return 409, invalid input returns safe field-level 400 details, and inaccessible resources return 404. Currency is fixed to USD throughout Phase 1. Balance currently equals opening balance because transaction resources arrive in step 6; that step extends the computation with cleared, non-deleted entries. No balance cache column is stored.

## 0.1.0 — 2026-10-06

Add reusable USD integer-cent money, calendar-date and expected-version schemas, plus the required financial-write `Idempotency-Key` header contract. Keys are scoped to the signed-in actor and ledger; retries return the committed response, while changed requests conflict with 409. Owner/editor permission checks apply before writes and replay. Stale edits return field-level 409 problem details; invalid requests return safe field-level 400 details.

This step adds the shared write machinery and client retry helper. Accounts and other financial resource endpoints arrive in subsequent Phase 1 steps. Existing authentication and ledger-read endpoints retain their behavior; native authentication remains deferred.

## 0.0.1 — 2026-10-06

Initial OpenAPI 3.1 contract: database readiness, ledger list, and ledger detail. Ledger routes require an owner session and exclude other users' and soft-deleted ledgers. Authentication uses Better Auth browser endpoints under `/api/v1/auth` (sign-in/email, get-session, sign-out); public registration is disabled. Native bearer-token login is deferred to the Android phase.
