# ADR 0059: Balance correction

Date: 2026-12-20. Status: accepted by the owner in chat on 2026-12-20 (the approach, the date, offline use on the phone and the order of the work). Adds a kind of entry, one migration and an API contract change (0.1.59).

## Context

Every entry is typed by hand, so an entry is sometimes forgotten and an account's balance in Ledgerline no longer matches the real one. The owner wants to type the real balance and have Ledgerline close the gap.

Two things already exist and neither fits. Editing the **opening balance** moves every past balance and the net-worth history, and hides what happened. An ordinary **income or expense entry** needs a category and so counts as income or spending in Insights, the month totals and budgets, which are the figures a forgotten entry has already thrown off.

## Decision

- **A new kind of entry, `adjustment`, shown to the owner as a "Balance correction".** It is one plain, cleared entry on one account: a non-zero amount of either sign, a date, an optional note, and nothing else. It has no category, no splits, no tags, no payee, no time and no pending state. It is priced like any entry (the account's currency, `fxRate`, `baseAmount`).
- **No new endpoint.** `POST /transactions` accepts `kind: "adjustment"` with `categoryId: null`; `PATCH` and `DELETE` and the restore work as for any entry, and the sync push carries it as a `transaction.create`. An idempotency key, an expected version and the offline queue come with it. `createTransactionSchema` holds the rules; the database holds them too (migration 0031 widens `transactions_sign_check` and `transactions_transfer_check`).
- **It moves a balance and nothing else.** Account balances, Home's net worth and the net-worth report add up every cleared entry whatever its kind, so they count it. Spending, income, category, cash-flow, budget and Home money-in and money-out figures read only `income` and `expense` entries, so they do not. The Total row of the filtered Transactions list adds up what the list shows, so a correction in the list is in the Total.
- **A correction stays one.** Changing it into another kind of entry, or another entry into one, answers `409`. Editing its amount, date, note or account is allowed.
- **Where it is refused:** an archived account (`409`, as for any entry), a client's balance account (`409`: that balance comes from its services and payments), another ledger's account (`404`), a viewer (`403`). Imports and recurring rules never make one.
- **How the owner makes one (the next pull requests):** an **Update balance** action on an account. The owner types the balance the account really has, sees the difference, and one correction for that difference is saved, dated today unless the owner changes the date. The difference is worked out against the posted (cleared) balance; pending entries stay outside it, as everywhere. The web comes first, then the phone, which saves a correction offline through its outbox as Add does.

## Consequences

- **Migration 0031 changes two check constraints** on `transactions` (a drop and an add each, no rows rewritten). The deploy's backup is the way back.
- **Rolling back the server after a correction exists is not safe:** an older server does not know the kind and would fail to read the list that holds one. Take the deploy's backup, and do not roll the image back without the database.
- **The phone before it learns the kind** (up to `android-v0.4.8`) shows a correction as an ordinary entry by its sign and counts it in its own month figures. The phone part of this work follows the web closely for that reason.
- **The adjustment is a delta.** If another entry arrives between typing the real balance and the correction being saved (on the phone, offline), the balance ends up off by that entry. The sheet shows the balance after saving, so the owner can correct again.
- Not done: a reminder to check balances, a "last matched on" hint on the account, and a history of corrections per account (they are entries, so Transactions with the kind filter lists them).

## Amendment 2026-12-20: the web (part 2)

The rules above stand; this records what the web does.

- **Where it is.** **Update balance** is the first row in the action card of the Edit account sheet, above Archive and Delete (an `ActionRow`, as they are). It is not offered for an archived account, a client's balance account, a viewer, or on Add account.
- **The sheet.** A static **In Ledgerline** row with the posted balance, the real balance typed as the big amount (the direction control the account form uses: **Money available** or **Overdrawn**, **Credit** or **Money owed** for a card or loan, starting where the balance is), a date that starts on today, a note, and a **Difference** row that reads `+$42.50`, `-$12.00` or "Already matches". Save is disabled until the difference is real; it sends one `POST /transactions` of kind `adjustment` for the difference with its own Idempotency-Key, kept for a retry when the answer never arrived.
- **A saved correction** is a row titled **Balance correction** (a `Scale` icon, a plus sign only when it adds, never the money-in color) in Transactions and on Home. It opens its own sheet: its account, the amount as **Money added** or **Money taken off**, date and note, **Delete** (a question first, then the usual Undo toast) and Save changes. There is no Duplicate: the copy of a correction is an Update balance. The ordinary entry editor never opens one.
- **A day's net** in the Transactions list adds up income and expenses; a correction is left out, as a transfer is.
- **No Corrections chip** was added to the kind chips (few words; the list shows them by date and the `kind=adjustment` filter is in the API).

## Amendment 2026-12-20: the phone (part 3)

The rules above stand; this records what the phone does.

- **Where it is.** **Update balance** is the first action in an account's actions sheet in **More, Accounts** (before Edit, Archive and Delete). It is not offered for an archived account or a client's balance. It opens as a full screen, as the account form does, hosted by the Accounts screen so that closing it with a save says **Balance updated.** under the toolbar; Cancel and the system Back close it without a notice.
- **The screen.** A static **In Ledgerline** row, the real balance typed as the big amount with the account form's direction control (**Money available** or **Overdrawn**; **Credit** or **Money owed** for a card or loan, starting where the balance is), a **Date** that starts on today, a **Note** and a live **Difference** row (`+$42.50`, `-$12.00`, **Already matches**, or a dash until an amount is typed). **Save** is off until there is a real difference. A typed zero is a fine balance. The phone's balance is the cleared one with the changes not yet sent laid over it, which is what the server computes once they arrive, and it follows changes that land while the screen is open. A second correction made offline is worked out against the first.
- **Offline.** Saving writes one `transaction.create` into the outbox and asks the sync to send it, as Add does: `kind: "adjustment"`, `accountId`, the signed difference in the account's currency, `date` and `note`, with `categoryId: null` and nothing else. The outbox's mutation id is its idempotency key, so no retry key is kept. What was typed is kept through Android ending the app, for the same opening on the same ledger.
- **A saved correction** is a row titled **Balance correction** with a scale icon in Transactions (the account is its one hint; a plus sign only when it adds, never the money-in color; read aloud as "Balance correction"). A day's net leaves it out, as it leaves out a transfer; the Total card adds up what the list shows and so includes it. It opens its own screen, not the ordinary editor: its account, the amount as **Money added** or **Money taken off**, date, note, and a trash icon (it asks first). There is no Duplicate, and the ordinary editor refuses to open one. A correction not yet sent is changed in place or removed from the outbox. Saving or deleting closes the screen without a notice, as the ordinary editor does.
- **Needs your attention.** A rejected correction is labelled **New balance correction**, **Edit balance correction** or **Delete balance correction**, and **Edit** opens the correction screen: a rejected new one comes back as its difference, and saving replaces the rejected change. The phone tells an edit or delete is about a correction from the body, the server's row or its own mirror's kind.
- **Left out on purpose.** The phone has no role concept (a read-only role's write comes back from the server and lands in Needs your attention like any other). A correction on an archived account is not refused before it is tried; the server decides, as for any transaction. The kind chips have no Corrections chip, as on the web.

## Checked

Tests written first and seen failing: the shared schema's rules, the API (create of either sign, every refusal, reports and Home unchanged, balances and net worth moved, list, filter and totals, edit, the kind staying fixed, delete and restore with the same key replayed, archived, client and foreign accounts, viewer, ledger isolation, account deletion held back, sync pull and push, the CSV export) and PostgreSQL's own checks.

29 deliberate mutations of the rules, the guards and the migration's checks: 26 caught. Three stand on purpose and are equivalent: dropping the category, split or transfer-leg term from the migration's check changes nothing, because the foreign key that matches an entry's kind to its category's kind (no category has the kind `adjustment`), the split-parent trigger and the transfer-pair trigger already refuse those rows. The terms stay as a second, explicit guard.

The web part: 46 deliberate mutations of the rules, the two sheets, the rows, Home, the list and the account's action row; the first run caught 37, the nine left gave five new tests (the saved currency of an edit, a loan counted as owed, a 500 answer taken for an unconfirmed save in both sheets, the account page locked while a balance save is unconfirmed, and no Update balance row for a client's balance) and three equivalent mutants that stand on purpose: an edit of zero (the shared schema refuses it anyway), a decimal point typed into a currency with none (`typedMinor` throws), and a plus sign on every correction (`Amount` only draws one above zero). A browser spec runs the real flow on desktop and mobile and scans both sheets with axe at 390 and 1280 px in both themes.

The phone part: tests written first and seen failing (the rules, the view model against the real Room mirror and outbox, the screen's content, the Accounts screen over its real view models, the list rows and day net, Needs your attention, the push, and the list with an unsent correction).

139 deliberate mutations of the rules, the view model, the screen, the list and the Accounts wiring: the first run caught 109, and the 29 that survived gave new tests (a save awaited before the outbox is read, a failed write that is not a done save, a draft never laid over a refused account or another ledger's, only a rejected change opened for fixing, a typed zero as a balance but never as a correction, which direction is selected, the system Back closing without a notice, and the plus sign and the money-in color as two small rules). Four stand on purpose and are equivalent: the follow job's guard against another opening (the earlier job is cancelled when a new screen opens), the balance's fallback to zero (an account that passes the refusal check is always in the balances), and a rejected delete or a rejected transfer being opened for fixing (the later check that the entry is a correction already refuses both).

Not covered by a test of its own: `SignedInScreen`'s choice between the correction screen and the editor (a pure function decides which, and is tested), and the scale icon (checked in the screenshots).
