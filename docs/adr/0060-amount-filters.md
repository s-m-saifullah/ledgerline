# ADR 0060: Transactions can be filtered by amount

Date: 2026-12-29. Status: accepted by the owner in chat: phone first, then the web, comparing each entry's own currency.

## Context

The Transactions filters narrow by account, category, tag, dates, status, type and words, not by how large an entry is.

## Decision

- **Min amount and Max amount** join the filter sheet, on the phone first and then on the web with the server's list, totals and export.
- **Size, not direction.** Money in and money out are both compared by their size.
- **The entry's own currency.** The number is compared with the amount the row shows, so 100 finds 100 dollars and 100 yen. No rate is involved, and each currency's own number of decimals is used.
- **Both ends included**, either box may be empty, and a bound finer than a currency's decimals is not rounded. A maximum below the minimum shows a message and no entries, as dates in the wrong order do.
- **Like the other filters:** it takes effect as typed (after the pause the search also waits for), the two count as one filter, Reset clears them, and they are kept for as long as the other filters are.
- **What is judged:** a split entry by its total, each leg of a transfer by its own amount, a balance correction by its size, and changes not yet sent as the phone shows them.
- **On the phone they are matched in code**, as the search is: the database does not know how many decimals a currency has.

## Not chosen

Comparing every entry by its base-currency (dollar) value would suit "over 100 dollars" across currencies. An entry not yet sent has no such value on the phone, and the number would not be the one on the row.
