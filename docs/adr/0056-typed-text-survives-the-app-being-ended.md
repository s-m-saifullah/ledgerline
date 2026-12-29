# ADR 0056: What is typed on the phone survives Android ending the app

Date: 2026-11-21. Status: accepted by the owner in chat for the scope and the retry key; the privacy handling below was stated to him with them and he did not object. Finishes WP-18 of the review's fixes (WP-18b); the first half, a rotation keeps an open sheet, is in the pull request before it.

## Context

Android may end the app in the background to free memory, and the person finds it open again where they left it. The phone's sheets lived only in view models, so a half-typed payment, service, loan or entry was gone, and so was the retry key of a payment whose answer had been lost: sent again after the restart, the same payment would get a new key and could be recorded twice. [ADR 0050](0050-money-writes-on-the-phone.md) says the sheet keeps what was typed; that held for a rotation (WP-18) but not for this.

## Decision

- **The money sheets and the editor keep a draft.** Record payment (service and client), Log or edit service, Lend, Borrow and Repay, and Add or edit a transaction (including correcting a rejected change) write their form, and what the sheet can choose from, into the activity's saved state on every change, and read it back when the view model is created again. The client or person being looked at is kept too, so a sheet has a screen to show on.
- **The retry key is kept with the form.** `WriteKeys` can keep its keys in the same place, under a hash of the change, never its text. The same change sent again after a restart carries the key it had, so the server does it once.
- **A draft is only shown to its owner.** Each draft records the ledger it belongs to and is dropped, with its keys, if the phone's ledger is another one. The editor's draft also belongs to one opening of the editor (its session), so a new Add starts empty.
- **A draft ends when the work does.** Closing a sheet, a payment going through, a saved entry, and leaving the screen (Back, a tab change, the session ending) all forget it. A rotation, a dark-mode switch or a font-size change do not.
- **A test keeps it that way.** `DraftsAreKeptTest` reads the sources: every sheet keeps its draft and keys and checks the ledger, no write key is made without a place to keep it, and the editor and the two list screens keep theirs.

## What is kept, and where

Saved state is text the system holds for this one activity, so Android can bring it back. The app writes nothing to the phone's storage for it, it is not part of a backup (`allowBackup` is off), and it holds the same things the open sheet shows: typed amounts, a note, names of accounts and categories. It is never logged. The last answer of a rate look-up is not kept (it may be out of date); a restored sheet asks again.

## Not covered

The Budgets limit sheet, the category sheets, Filters and the delete questions keep nothing across a restart. A question has no typed text; the Budgets and category sheets can follow with the same pieces when the owner asks.

## Consequences

- A new money sheet must take a `SavedStateHandle`, use `keepDraft` and `keysDraft`, and drop another ledger's draft; the scan test says so when it does not.
- A change to a form's fields is a change to what an older saved draft holds: an unreadable draft is dropped, never crashed on.
- No server change and no API change; it ships with the next `android-v*` tag.

## Amendment (2026-12-29): a lock is not leaving

**What was wrong.** The lock takes the signed-in screens off the display, and each screen read that as the person leaving it: after a minute away, unlocking showed Home, with the form closed and its draft forgotten. So the drafts survived Android ending the app, but not the lock in front of it.

**Decision** (accepted by the owner, with no time limit on a kept form):

- **While locked, nothing closes and nothing is drawn.** The screens are still not composed, so no sheet (a window of its own) can sit over the lock screen. `OnLeaving` does nothing while the session is locked; the forms stay in their view models, and `KeptPlace` keeps where the person was for the unlock.
- **A sign-out still clears everything.** Each screen with typed work registers its clearing (`OnSignOut`, which `OnLeaving` uses too); `KeptWork` runs them when the session ends, whether or not the screen is shown: Sign in again, an expired session, a lost key, or a lock with no session kept on the phone. The kept place is forgotten with it.
- **No time limit.** A form comes back however long the app was away. It keeps the date it started with; the server still refuses an edit of something that changed meanwhile.
- **The screens with no draft are kept too** (accounts, categories, tags, currencies, recurring rules, the Budgets limit), for as long as the app's process lives. Only the sheets with a draft also survive Android ending it.
- **A form opened from Home's Add account is opened once.** It was opened afresh whenever the screen was rebuilt, on a rotation too, blanking what was typed.

**Not covered.** Swiping the app away, a restart of the phone and an update lose what was typed. Keeping drafts in the phone's storage would cover that and would need its own rules for expiry and wiping; not done. A screen that keeps typed work in a new view model must say what a sign-out clears.

