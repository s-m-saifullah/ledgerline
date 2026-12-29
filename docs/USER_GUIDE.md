# Ledgerline user guide

This guide walks through a first session and the everyday money flows. USD is the base currency; accounts and entries can also use other currencies (see Other currencies). Money owed to you (Clients) can also use other currencies. All examples use made-up names.

## First run

1. Sign in with the owner email and password from your installation.
2. Open **More, Categories**. Choose **Add starter categories**, read the list (nothing is created yet), untick groups you do not want, tick any optional add-on that fits you (students, shared household, gig and hourly work, sending money abroad) and confirm. Or build your own categories by hand. You can rename, recolor, reorder, merge, archive and delete categories later.
3. Open **More, Accounts** and create your accounts yourself. Ledgerline never creates accounts for you.
4. Add your first transaction with the **Add** button.

## Accounts and balances

| Account type | Opening balance | Notes |
| --- | --- | --- |
| Bank, savings, cash, wallet | what it holds today | Counts toward the **In hand** total on Home. |
| Card | minus what you owe today | Purchases are expenses on the card; paying it is a transfer. |
| Loan | minus what is left to pay | One account per loan if you want them apart. |

**A negative balance means you owe money.** The opening balance is the balance before the entries you record in Ledgerline, so do not mix today's balance with older history.

On the phone, **More, Accounts** lists your accounts in two groups, money to hand and cards and loans, with the archived ones folded away; each row shows its type, its currency and its balance (**Overdrawn**, **Owed** or **Credit** where that applies). Tap **+** to add an account, or **Add account** on Home when you have none: give it a name, a type, an opening balance and which way it goes (**Money available** or **Overdrawn**, **Credit** or **Money owed** for a card or loan), and a currency if your ledger has more than one. Tap a row for **Update balance**, **Edit**, **Archive** (or **Unarchive**) and **Delete**; each of the last three asks first. An account that transactions use cannot be deleted, and the phone says how many do and offers to archive it instead; a recurring rule that uses it also stops a delete. A shut **Transfer settings** card holds the account's **Bonus rate (%)**, **Usual fee** (type `2` for a fixed amount or `2%` for a percentage), **Fee category** and, once a rate is typed, **Bonus category**; leave them empty for none, and clear a box to turn a setting off. A new transfer fills them in: the sending account's usual fee and the receiving account's bonus. An account's currency cannot be changed after it is made. These changes need a connection. A client's own balance accounts are managed from Clients and are not listed here.

**When an account's balance in Ledgerline is not what the account really holds** (an entry was forgotten), open the account on the web (**Accounts**, then the account) and tap **Update balance**. Type the balance the account really has, choosing **Money available** or **Overdrawn** (for a card or loan, **Credit** or **Money owed**); the sheet shows the difference and Save adds one **Balance correction** for it, dated today unless you change the date, with an optional note. It moves that account's balance, Home's totals and net worth, and nothing else: it is not income or spending, has no category and is not in any budget or Insights figure. It appears in **Transactions** as **Balance correction**, where you can open it to change its amount, date or note, or delete it (with Undo). It is not offered for an archived account or a client's balance. Typing a balance that already matches changes nothing. Pending entries are not in the balance you compare with, as everywhere.

On the phone, tap an account in **More, Accounts** and choose **Update balance** (first in the list; an archived account and a client's balance do not have it). The screen shows what Ledgerline holds under **In Ledgerline**, a big amount for the balance the account really has, with the same choice of direction, a **Date** that starts on today, a **Note** and the **Difference** (`+$10.00`, `-$10.00` or **Already matches**); **Save** stays off until there is a difference. It works without a connection like Add does: the new balance shows at once and the correction is sent when the phone can. A correction shows in **Transactions** as **Balance correction** with a scale icon, a plus sign only when it adds, and is left out of a day's net; tap it to change its amount (**Money added** or **Money taken off**), date or note, or delete it with the trash icon (it asks first). A correction the server refuses appears under **Needs your attention** as **New balance correction**, where **Edit** opens it to correct. An older version of the phone app shows a correction as an ordinary transaction by its sign, so update the phone with the server.

Home shows **In hand**: the positive balances of your active bank, cash, wallet and savings accounts. Cards and loans stay on the Accounts screen, where **Net worth** and the amount owed on cards and loans are shown at the top. Money you hold for someone else inside your bank balance is counted as in hand until you pay it on.

## Budgets

Open **Budgets** to plan spending month by month.

1. Pick a month, then choose an expense category and enter how much to spend on it that month. Budgets are set on top-level categories; spending in their subcategories counts toward them.
2. Each category shows how much is left, with a bar. It turns red only when you have overspent. At the top, **Left this month** sums every budget.
3. **Spent** adds up cleared expenses and split lines in that month, in your base currency. Transfers and pending entries are not counted.
4. Turn on **carry over** for a category and what is left (or overspent, as a negative) moves into the next month. It is worked out from your entries each time, so editing an old entry or budget updates later months by itself.
5. **Copy from last month** fills in a new month from the previous one. On the phone a month with no budgets has a **Copy from** button (for example **Copy from October**) in its first card; it copies each budget, with its carry-over switch, for the categories that have none yet, and needs a connection. Amounts are hidden in privacy mode like everywhere else.

## Insights

Open **Insights** to see where a month's money went.

1. Pick a month with the arrows. The top shows what you **spent**, then the money in and the net for that month.
2. **Spending by category** lists the categories largest first, each with its share of the month's spending. A category with subcategories has an arrow: tap it to see the subcategories and anything spent in the category itself. Tap a category without subcategories, or a subcategory, to open its entries for that month in Transactions.
3. **Money in and out** shows the 12 months up to the chosen month as bars (teal for money in, grey for spending). **Show the figures** lists the same numbers as a table.
4. **Net worth** shows up to 12 month ends up to the chosen month, one bar each (the current month is as of today). It starts at your first account or oldest entry, so a new ledger shows only the months since then, with a note saying where history starts; importing older entries brings the older months back. Each month is worked out from your opening balances and cleared entries up to that day, with every foreign balance valued at the newest stored rate on or before that day, so it shows what you were worth then. If a currency had no stored rate yet, its accounts are left out of that month; the bar is hatched and a note names the currency (add an earlier rate in **Currencies** to fill it in). The latest figure matches Home's net worth. **Show the figures** lists the numbers.
5. Money in and spending count only cleared entries, in your base currency, split entries by line, with transfers left out; the month's money in and spending match Home's. Amounts are hidden in privacy mode like everywhere else.

## Other currencies

1. Open **More, Currencies** and choose **Add a currency**. Ledgerline fetches today's rate; you can set a rate yourself (it counts for today) and it is kept, never replaced by a refresh. Rates read base-currency first: *1 USD = 0.89 EUR*.
2. When you create an account, pick its currency. It cannot change afterwards, and the opening balance is entered in it.
3. An entry in a euro account is entered in euros. The form shows what it is worth in dollars (*About $112.17*) and the rate it will use: the newest stored rate on or before the entry's date, or a rate you set by hand. If no rate is stored yet, you are asked to set one before saving. The rate is saved with the entry, so later rate changes do not rewrite your history; editing the entry keeps its rate unless you change it.
4. A **transfer between currencies** asks for the amount sent and the amount received. If one account is in USD the two amounts fix the rate; between two other currencies the sent currency's stored rate sets the dollar value. Either way the two legs net to zero in dollars.
5. **Home** and **Net worth** show totals in dollars. Foreign balances are valued at the newest stored rate and shown beside their own amount. A currency with no rate yet is left out of the totals, and Home says so (on the phone the note is a button that opens **More, Currencies**, where a rate is added). Spending, income and budgets use each entry's saved dollar value.
6. On the phone, **More, Currencies** lists the base currency first (marked **Base**) and then each currency you have added, with its newest rate as *1 USD = 0.89 EUR* and where it came from (**fetched**, or **set by you**), or **No rate yet**. The list is kept on the phone, so it also opens without a connection. Tap **+** and choose a currency from the list (type part of its name to find it), then **Add**: Ledgerline adds it and fetches today's rate. **Refresh rates** fetches the newest rate of every added currency and says what it did (*Updated 2 rates. Kept 1 you set yourself.*; a currency that could not be fetched is named, and you can set it by hand on the web). Tap a currency for its sheet: the stored rate, where it came from and its day, a box to **set the rate yourself** (type what one dollar is worth, such as `122.5`; it counts for today, replaces today's rate if there is one, and is kept, never replaced by a refresh) and **Delete currency** (it asks first; the stored rates and the transactions in that currency are kept). Adding, refreshing, setting a rate and deleting need a connection.

## Everyday flows

- **Spend money:** Add, enter the amount, choose a category, Save. The last used account and today's date are pre-filled, and an Undo appears. Time is optional.
- **Get paid:** an *income* entry into the account that receives it, with an income category.
- **Move money between your accounts:** switch Add to *Transfer*. A transfer is two linked entries and is not income or spending. On the phone, the **To** list offers every other account; choosing one in another currency adds **Amount received** in that currency under the accounts, and the rate the two amounts make is shown under it ("1 USD = 0.89 EUR"). Between two currencies that are not USD the form shows the stored rate for the sent currency on that date, and **Set the rate yourself** lets you type one ("1 USD is worth" 122.5); if there is no stored rate for the date, set one to save. **Swap** exchanges the accounts and their amounts. The transfer is kept and sent like any other, also without a connection; if the server refuses it, it appears under **Needs your attention** to be corrected. Tap a transfer to edit it in the same form, also one between two currencies and one with a fee or a bonus: the fee and the bonus are separate entries, so the form says "Its fee is a separate expense: edit it from the list." (or the bonus) and an edit leaves them alone. An edit keeps the rate the transfer was saved with unless you set one or choose a sending account in another currency; the rate line shows the stored rate for the date, or the saved one when there is none. **Delete** asks about the transfer's bonus and fee, both switched on (**Also delete its bonus transaction**, **Also delete its fee transaction**); switch one off to keep that entry. A transfer made for a client or a loan is edited where it was made.
- **A fee or a bonus on a transfer:** on the phone, **Add, Transfer** has the same **Fee (optional)** box and, under it, an **Add a bonus** switch with its amount in the receiving currency (it starts on, with the amount worked out, when the receiving account has a bonus rate); **More fee and bonus categories** holds the two categories and opens by itself when one is missing. Both go with the transfer, also without a connection, and show as two entries of their own until it is sent. Editing a transfer has neither box. The rest of this item describes the web.
- **A fee for sending money:** on the transfer form, type it in the **Fee** box. A plain number such as `2` is a fixed fee in the sending account's currency; a number with a percent sign such as `1.5%` is a percentage of the amount sent. The fee is charged to the sending account only, so sending 100 with a fee of 2 takes 102 from it and the other account still receives 100. It is saved as its own expense, in a category you choose under **More** on the form. An account can remember its usual fee and category (edit the account), so the box starts filled in. Deleting the transfer asks whether to delete its fee too.
- **Do it again (Duplicate):** open a transaction or a transfer and tap **Duplicate** (the copy icon on a phone) next to **Delete**. The Add form opens, titled **Duplicate transaction** or **Duplicate transfer**, already filled in with the same account or accounts, category (a split keeps each line's category), tags and payee, and for a transfer the same fee and bonus, so you only type the amount. The amount, the date (today), the time, the status and the note start empty, as in a new one. Save adds a new transaction with an Undo; the one you copied is not changed. Duplicate is not offered on a read-only ledger, on a transfer's fee or bonus, or on a tip. If the copied account is archived or its category is gone, choose another before saving. On the phone it is the copy icon at the top of the editor, beside the trash, and it works offline like Add does. The web and the phone have it for clients too (below).
- **Pay a credit card:** a transfer from your bank account to the card account. It is not an expense.
- **Card interest or fees:** an expense on the card account (it increases what you owe). **Cashback:** income on the card account (it reduces what you owe). Compare the card balance with the statement each month; a difference means a missing entry.
- **Split a purchase:** use the split editor to allocate one payment across several categories. The account changes once; each category gets its share. On the phone, **Add** and **Edit** have a **Split across categories** switch under the account (for an expense or an income, not a transfer): turn it on and fill in two or more lines, each with a category, an amount and a note if you like. **Left to assign** above **Save** shows how much of the amount is still to give a line (**All assigned** when it adds up, **Over by** when the lines come to more), and **Fill the rest** on a line puts what is left in it. The lines must add up to the amount exactly, and an entry can have up to 50. A split made on the web opens the same way and can be changed, turned back into one category (switch **Split across categories** off) or deleted. An entry that belongs to a client payment, a loan, a tip, a transfer fee or a bonus cannot be split.
- **Shared bills:** record only your share as the expense. If you paid for others, move the rest with a transfer to an account you keep for what they owe you (a loan-type account); settle by transferring until it reads zero.
- **Money held for someone else:** record a transfer into and out of a dedicated pass-through account so neither step counts as income or spending.
- **Money sent abroad:** an expense in a family-support category, and the service fee as its own expense.

## Recurring entries

For rent, salary, subscriptions and regular transfers, open **More, Recurring** and choose **Add a recurring entry**. First set your **time zone** under **More, Settings** (the Ledger card), so Ledgerline knows what today is for you.

1. Pick a name, the type (expense, income or transfer), the account, the amount and the category, then how often it repeats (every N days, weeks, months or years) and the date it starts. An end date is optional. The form shows the next dates before you save.
2. On each date Ledgerline creates the entry for you, already counted, dated on that day. If the server was off or the start date is in the past, the missed ones are created too, one per date, and the form tells you how many are due before you save. Nothing is ever created twice, and an entry you delete is not created again.
3. A month that is too short uses its last day: a rule on the 31st runs on Feb 28 and goes back to the 31st afterwards.
4. A **transfer** rule can send between currencies: it uses a fixed amount that arrives each time. It can also carry a **bonus**, saved as income in the receiving account each time. A bonus is only added when you switch it on for that rule. It can also carry a **fee** charged to the sending account (type `2` for a fixed fee or `2%` for a percentage of the amount sent; a percentage is worked out again each time). The sending account's usual fee starts the box off, and you confirm it when you save the rule.
   A rule can also carry **tags** (the Tags box at the bottom of the form): every entry it creates gets them, and a transfer rule tags both sides (not its fee or bonus). Deleting a tag removes it from the rules that have it.
5. An entry that cannot be created, for example because the account is archived or a currency has no rate yet, waits under **Needs attention** with the reason and is tried again automatically. Fix the cause, or choose **Skip this one**.
6. **Pause** stops a rule; when you resume it, what came due in between is skipped, not caught up. Editing a rule changes only entries not created yet, and **Delete rule** keeps the entries it already made. An account or category used by a rule cannot be deleted while the rule exists; archive it instead.

On the phone, **More, Recurring** lists your rules: a name, one line ("Expense · Every month · Next Nov 1"), the amount and the account it runs on, or how many occurrences need attention. Tap a rule for **Pause** (or **Resume**), **Delete rule** (it asks first and keeps the transactions it made) and **What it has done**, where an occurrence that needs attention has **Skip this one**. **+** at the top (or **Add your first rule**) makes a rule: **Expense**, **Income** or **Transfer**, the amount, a **Name**, the **Account** and **Category** (a name nobody has can be made from the category list), **Every** a number of **Days**, **Weeks**, **Months** or **Years** from **Starts**, with the next dates and how many are already due (they are made when you save) shown under them. **More** holds an end date, a payee, a note and tags. A **Transfer** rule has **From** and **To** accounts instead of a category, and between two currencies an **Amount received** that is the same every time; a **Fee** box (type `2` for a fixed fee or `2%` for a percentage, worked out again each time; a new rule starts from the sending account's usual fee), an **Add a bonus** switch that is always off until you turn it on, and, in **More**, the **Fee category** and **Bonus category** (the fold opens by itself when one is needed). **Edit** in a rule's sheet opens the same form, with an **Active** switch that pauses or resumes it; edits change only what is not made yet. If the ledger has no time zone yet the screen says so and makes no rule; set it on the web. These need a connection.

## Money owed to you (Clients)

Open **More, Clients** to add a client, log a service you provided (what, date, amount, optional due date) and record full or partial payments as they arrive. Logging a service does not count as income; a payment creates the income in the account that received it. Write off an amount that will never be paid: it leaves the open total but stays in history. Archiving a client keeps their balances and history. For work paid by the hour, open **Work paid by the hour?** on the Log service form, enter the hours and your hourly rate, and choose **Use this total**: it fills the amount (and a blank description such as "3.5 h at $40.00/h"). Only the total is stored.

On the phone, **+** on the Clients list adds a client (a name, and if you like an email, a phone and a note) and opens it, so **Log service** is one tap away. The **···** button on a client's screen opens **Edit client**, **Archive client** (or **Unarchive client**) and **Delete client**; archive and delete each ask first. A client with services or a loan record cannot be deleted, and the phone shows the server's sentence; archive them instead. An **Archived** chip shows while someone is archived. These changes need a connection.

**Do it again (Duplicate), on the web:** open a service and tap **Duplicate service** to log another one for the same client with the same description and currency; you type the amount (the date starts as today and there is no due date). To record another payment like one you made, open **Edit payment** (or **Edit receipt**) and tap **Duplicate**, the copy icon next to **Delete**: the Record payment sheet opens with the same account and category (and the category of the tip, if it had one) and no amount, so you only type what arrived. The amount, date, time and note start empty, the original is not changed, and Duplicate is not offered on a read-only ledger, when the service is already paid or written off, or when the client owes nothing. If the copied account is archived or its category is gone, choose another before saving.

**Do it again (Duplicate), on the phone:** open a service so its payments show. The **Duplicate service** button under **Edit service** and **Delete service** opens Log service for the same client with the same description and currency; you type the amount (the date starts as today and there is no due date). The service can be of any status, but not a client you archived. Each payment under it that can be copied has a copy icon at the right: it opens **Duplicate payment** with the same account and category (and the category of the tip, if it had one) and no amount, so you only type what arrived. A payment that was part of a receipt opens **Duplicate receipt** instead, in the currency it was in while the client still owes in it. The amount, date (today), time and note start empty, the original is not changed, and the icon is not shown when the service is already paid or written off, or, for a receipt, when the client owes nothing. If the copied account is archived or its category is gone, choose another before saving. Saving needs a connection, as every client write on the phone does.

If a client pays more than they owe, type what you received: Ledgerline settles what was owed and saves the extra as a **tip**, a separate income entry in the same account (choose a category for the tip; an income category named Tips is picked for you when it exists). A tip never changes what a client owes. When the account is in another currency, enter the tip in its own box. Deleting or undoing a payment removes its tip too; you can edit or delete a tip on its own from Transactions.

## Lending and borrowing

Open **More, Loans** to track money you lent to or borrowed from friends and family. It is separate from Clients, and these people do not appear there. The list shows each person with what they owe you or what you owe them, one balance per currency.

Choose **Add loan**, pick the person (or add a new one), and say what happened: you lent money, you borrowed money, or it is a loan you already had. Open a person to act on their balance:

- **Lend money** takes the amount out of one of your accounts and adds it to what they owe you. **Borrow money** does the opposite: the money arrives in one of your accounts and you owe them.
- **Record repayment** follows the balance. When they owe you, the money comes back into an account you choose; when you owe them, it leaves one. You cannot repay more than what is open (lend or borrow instead).
- **Waive what is left** writes the open balance off. If they owed you, it is an expense in a category you choose; if you owed them, it is income in one. You can undo it from Transactions.
- **Rename** and **Archive** keep a person tidy; their balances and history are kept.

A loan you already had before using Ledgerline goes in through **Add loan**: choose **A loan I already had**. It sets the balance you start from and moves no money in any of your accounts. If you made a mistake, open the person and press **Change** next to **Before Ledgerline**: you can fix the amount or who owes whom (the currency stays as it is). To get rid of a loan altogether, for example one added in the wrong currency, press **Delete** on its balance. A loan can only be removed while nothing but its starting balance is left: if you lent, borrowed, repaid or waived, the dialog lists the dates of those entries, and you delete them in Transactions first. Removing a loan changes nothing in your own accounts.

On the phone, **More, Loans** does the same. Tap **+** for **Add loan**: choose **I lent**, **I borrowed** or **Already had**, then who (a person from the list, or **New person** and a name). The **+** shows once the whole list has loaded. On a person's screen the **···** button beside the main button has **Borrow money**, **Waive what is left** (you can make the category there), **Rename**, **Archive** (or **Unarchive**), **Change starting balance** for each loan that has one (tapping **Opening balance** under History does the same) and **Delete the … loan** for each currency. An archived person keeps Rename, Unarchive and their balances' own actions. Lending, borrowing, repaying and waiving ask before they are saved; a starting balance moves no money and is saved at once. A loan that transactions still use lists their dates instead of deleting. All of these need a connection.

Lending, borrowing and repaying are transfers, so they never count as income, spending or budgets. Home shows **Lent out** and **You owe** when they are not zero, and **Net worth** (on Accounts) includes them. The balance account kept for each person does not appear in your account lists, but every move shows under Transactions.

## Finding and fixing entries

The Transactions screen groups entries by day, with filters that stay in the address bar. Edit or delete an entry from its details; a deleted entry can be restored with Undo. Deleting an account or category first requires deleting its connected transactions. Merging two categories moves everything from one to the other.

The filters also take **Min amount** and **Max amount**, on the web and on the phone. They compare the size of an entry, whether money came in or went out, with the number in that entry's own currency, and include both ends. A split entry is judged by its total, and each side of a transfer by its own amount.

## Tags

A tag is a free-form label for an entry, such as `holiday` or `reimbursable`. An entry can have up to ten. Tags never change a balance, a budget or any total.

- **Adding tags:** in **Add**, open **More details**, and type in the **Tags** box. Tap one of your most used tags, or type a new name and choose **Create**. Press Enter to pick or create without saving the entry. The entry editor and the transfer form have the same box, and so do Add and Edit on the phone, transfers included. On the phone, tap **+ Tag**, type a name and tap **Create tag**: the tag is made (this needs a connection) and chosen for the entry; the row shows even before you have any tag. A transfer's tags sit on both of its sides; its fee and bonus are separate entries and are tagged on their own.
- **Names:** up to 40 characters, no commas or semicolons.
- **Finding entries by category:** on **Transactions**, open **Filter entries** and choose a **Category**. A main category also finds the entries filed under its subcategories. (From Insights, **Directly in** a main category shows only its own entries.) **Clear filters** appears only while a filter is applied.
- **Finding entries:** on **Transactions**, open **Filter entries** and choose a **Tag**. Tags show as small labels under each entry.
- **Managing tags:** **More, Tags** lists every tag with how many entries use it. On the phone, **More, Tags** lists the tags with their counts (a search, and the archived ones folded away); tap a tag to open its actions (see its transactions, rename it, archive or unarchive it, or delete it) and tap **+** to add one. A tag that transactions still carry cannot be deleted; the phone says so and offers to archive it instead. You can rename a tag (entries show the new name at once), archive it (it leaves the lists you pick from but stays on its entries) or delete it. Only a tag no entry uses can be deleted; archive the others.

## Exporting your data

Your ledger can be downloaded as CSV files that open in Excel, Numbers or Google Sheets.

1. **Transactions:** open **Import and export** under the filters (it stays closed until you need it) and use **Export as CSV** to save exactly the entries the screen is showing. Or open **More, Settings, Your data**, optionally choose a date range, and download every entry. **Download accounts** and **Download categories** save those lists.
2. Amounts are plain numbers in each currency's own decimals, and the **type** column (income, expense, transfer) gives the direction. A transfer is one row; a split entry is one row per line. Fees and bonuses are ordinary rows.
   The last column, **tags**, holds an entry's tags separated by `; `.
3. A file is made at the moment you download it and is never kept on the server. It holds your financial data, so store it somewhere private.

## Importing a statement

Use **Import from CSV** (on Transactions under **Import and export**, in Settings under Your data, or More, Import) to add entries from a bank statement or a spreadsheet saved as CSV.

1. **Template:** unsure how to lay a file out? **Download CSV template** sits next to the Import button and the file chooser. Fill it in and import it.
2. **Choose a file and the account** to import into. The file is read in your browser; it is never sent to the server or stored. Only the entries you approve are saved.
3. **Match your columns.** We guess from the column names and remember your choices for files with the same headers on this device. Say how dates are written, whether amounts are one signed column, an amount plus a type column, or separate money in and money out columns, and how numbers look (`1,234.56` or `1.234,56`). Files separated by semicolons or tabs work too.
4. **Choose categories.** Every entry needs one of your categories. Names in the file that match yours are used automatically; for the rest, pick a category or a default for expenses and one for income. Categories are never created for you.
5. **Review.** Rows that look like entries you already have (same account, date and amount, or the same entry id from an export) are listed as possible duplicates and left out unless you tick them. Rows that can't be read are listed with the reason. Transfers and split entries in an exported file can't be imported yet.
   **Tags:** an optional tags column (names separated by `;` or `,`) is matched to your tags ignoring capitals; names you don't have yet are created when you import, and the review lists them. Undoing an import leaves those tags in place.
6. **Import.** All the entries are saved together or not at all. **Undo this import** removes whatever is left of that import; it is also available later under Recent imports.

## Privacy

The eye icon blurs every amount on screen. Ledgerline sends nothing to analytics or tracking services, and its logs never contain amounts, payees or notes.

## Two-factor sign-in

In **More, Settings, Two-factor sign-in** you can add a second step to signing in: a 6-digit code from an authenticator app on your phone (Google Authenticator, Authy, 1Password and others). It is optional and is turned on for your own account only.

1. **Set up two-factor** asks for your password.
2. Scan the QR code with your app (or tap **Open in my authenticator app**, or type the key by hand), then type the 6-digit code it shows. Two-factor switches on only once that code is right, so a mistake cannot lock you out.
3. You are shown **ten backup codes**, once. Each one signs you in a single time if you lose your phone. Copy them somewhere safe, such as a password manager, tick **I saved these codes** and press **Done**.

After that, signing in asks for the password and then a code. Choose **Use a backup code instead** if you do not have your phone. Too many wrong codes pause code checks for about 15 minutes. Under **Manage** you can make new backup codes (the old ones stop working) or turn two-factor off; both ask for your password again.

If you lose both your phone and your backup codes, the server's operator can turn two-factor off for the owner account; see the [self-hosting guide](SELF_HOSTING.md). Keep your current session open until a fresh sign-in with a code has worked.

## Installing the app and using it offline

Your browser can install Ledgerline like an app (the install option in the address bar or the share menu). The installed app opens quickly and, with no connection, still opens from its saved shell. Your ledger itself is not kept in the browser: your figures live on your server, so without a connection you see "Couldn't reach your ledger" and **Try again** works once you are back online. This is on purpose, so nothing private sits in a browser cache. Working with your data offline is what the Android app is for.

## Changes from your phone

An open page follows changes made elsewhere, such as an entry saved in the Android app or in another browser: within about 15 seconds the page updates itself, without a reload. It waits while you have a dialog open and updates when you close it. A tab in the background checks again when you come back to it.

## When the phone app locks

The Android app locks after a minute in the background. Unlocking brings you back to the screen you were on, with whatever you had open and typed, such as a half-filled transaction, service or payment. Nothing is sent until you save it, and a form you return to later still has the date it started with. Closing a form, going Back or switching tabs discards it, as before. It is also lost if you swipe the app away, restart the phone or update the app, and it is cleared if the lock ends in a sign-out (**Sign in again**, or a session that has expired). If you chose **Not now** to staying signed in, the lock signs you out and nothing is kept.

## Signed-in devices

In **More, Settings, Signed-in devices** you can see where you are signed in: each browser or phone with a readable name (such as "Chrome on macOS" or "Ledgerline Android app (Pixel 8)"), a **Current device** mark on the one you are using, and when each was last used (about once a day). Press **Sign out** beside a device you no longer use, or lose, and it is signed out at once: it must sign in again, with a code if two-factor is on. **Sign out all other devices** asks once and signs out everything except the one you are using. The ten most recently used show first; older ones sit under **Show older devices**. Nothing here lists a password, a token or an address.

## Typing amounts from the cents

In **More, Settings**, switch on **Type amounts from the cents** to type amounts the way many banking apps do: type digits only and the decimal point stays in place, so 1, 2, 3 reads 1.23. Backspace removes the last digit, and typing into a box that already has an amount adds digits to the end of it. A pasted amount is read as usual. The setting is saved on the device you are using, so turn it on for each phone or computer. It applies to every box where you type money, but not to exchange rates, percentages or hours. With the setting off, money boxes accept only digits and one decimal point, with as many decimals as the currency has.

## Keyboard

Press Cmd or Ctrl plus K to open the command palette for jumping to pages and actions.

## Backups

Your server's operator should schedule backups and run the restore drill regularly. See the [self-hosting guide](SELF_HOSTING.md).
