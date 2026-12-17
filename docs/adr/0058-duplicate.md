# ADR 0058: Duplicate

Date: 2026-12-17. Status: accepted by the owner in chat on 2026-12-17 (the design, the four pull requests and the placement). Adds a way to start a new record from a saved one; changes no stored data, API or contract.

## Context

The same money moves happen again and again: the same shop, the same transfer with the same fee, the same service for the same client. Each one is typed from scratch, although only the amount and the date change. The owner asked for a **Duplicate** button that opens the form he already knows, filled in from the record he is looking at.

## Decision

- **A Duplicate button on an existing record opens the existing add form as a new record, filled in from it.** Nothing new is built: a transaction opens Add transaction, a transfer opens the transfer form of Add, and (in the next pull requests) a service opens Log service, a payment and a receipt open Record payment. Save creates a new record with its own Idempotency-Key and the same Undo toast as any add. The original is never touched. No server change: the web and the phone use the endpoints they use for an add.
- **What is copied:**
  - transaction: kind, account, category, tags and **payee**; a split keeps each line's category with empty amounts and no line note;
  - transfer: the from and to accounts, tags, and the **fee** (amount and category) and the **bonus** (switch on, amount, category) it still has. A removed fee or bonus is not copied. They are copied as fixed amounts (a stored fee has no percentage). When the receiving account has a bonus rate, the bonus is worked out again from the new received amount as soon as one is typed, as on any new transfer; without a rate it keeps the copied amount. A copy that had no fee does not pick up the account's usual fee, and one that had no bonus keeps the switch off.
  - service: the description and the currency, for the same client; the amount, the service date (today), the time and the due date start empty;
  - payment and receipt: the account and the category (a receipt's come from its first payment) and the category of a tip that is still there, never a tip amount; a receipt keeps its currency while the client still owes in it, otherwise it starts on the currency they owe (USD first). A new payment does not start with what is outstanding: a copy has no amount.
  - Tags that were archived since are left out.
- **What is not copied:** the amount (and the received amount and the rate), the date (today), the time, the status (cleared) and the **note** (the owner left it out "for now"). An archived account or a deleted or archived category is left empty, and the form's existing check asks for one.
- **Where the button is (web):** in the footer of the edit sheet, between the trash and Save, as an outlined button with a copy icon, the icon only under 700 px and the word "Duplicate" from 700 px, like the trash beside it, which now says just "Delete" on those two sheets so that the three buttons fit the drawer's footer (their names, for the tooltip and screen readers, stay "Delete transaction", "Duplicate transaction" and the transfer ones). The sheet it opens is titled **Duplicate transaction** or **Duplicate transfer**. It is not shown to a viewer, for a transfer's fee or bonus or a payment's tip (they belong to their transfer or payment), for a transaction made by a client payment, or while a save needs a retry or the details need a reload.
- **Where the buttons are (clients):** a **Duplicate service** row in a service's sheet, after Edit service (any status; not for an archived client); a **Duplicate** button in the footer of the Edit payment and Edit receipt sheets, between Delete (which also says just "Delete" there) and Save, shown only while Record payment would be: a payment while its service still has something outstanding and is not written off, a receipt while the client owes something. The sheet is the one that is already open: it swaps in place to the ordinary Log service or Record payment sheet, titled **Duplicate service**, **Duplicate payment** or **Duplicate receipt**. It is a new record, never an edit: the operation carries the saved record as `from` and has no `service`, `payment` or `receipt`, so every create path (a POST with its own Idempotency-Key and the same Undo) applies. The record is read again first, so the copy is made from the latest saved version; an archived account, or a category that is archived, deleted or not an income one, is left empty.
- **The copy is of the saved record, not of what was typed in the edit form.** Edits not yet saved are dropped, as with Cancel.
- **How it plugs in (web):** the transaction workspace holds the copy (`duplicate`); `QuickAdd`, which already lives inside it, counts as open while there is one and closes it with itself. The two forms take an optional `template` of ready form values. The values are worked out by two pure functions in `features/transactions/duplicate.ts`, tested on their own.

## Consequences

- One tap gives a ready form, so repeating a shop visit or a fixed transfer takes the amount only.
- The web ships this in two pull requests (transactions and transfers #446, then service, payment and receipt) and the phone in two more, with the same rules. The phone copies offline too, as Add does.
- A copy of a transfer with a bonus rate shows the copied bonus amount until the new amount is typed, then the worked-out one. Accepted: it is the same rule as a new transfer.
- Not done: copying the note, copying a recurring rule, and a "copy again" shortcut after saving.

## Checked

A deliberate-mutation run over the web pieces (97 changes to the copy rules, the button's conditions, the form fills and resets, and the workspace wiring): the first run left 41 standing, which became tests or deleted code that could never matter (the account-currency lookup, a split's empty category, two redundant guards, a never-read fee flag); all are caught in the end except five that stand on purpose: the copy as the form's first values (the form is also filled by an effect, so only a one-frame blank flash depends on it, which a jsdom test cannot see; two changes), an income copy's remembered kind (the form's own values already carry it), the categories read for a copy (the edit sheet has just read them under the same key) and the categories check before a copy of a transfer opens (the compiler requires it). The edit sheet's selected row cleared by Duplicate also stands: a closed sheet remounts when the row is opened again.
