import {
  type Account,
  type Category,
  currencyDigits,
  type TagRef,
  type Transaction,
  type Transfer,
} from "@ledgerline/shared";
import { categoryOptions } from "../../lib/category-tree";
import { decimalFromCents } from "../../lib/money";
import { localToday } from "../../lib/time";
import type { TransactionFormValues } from "./form";
import type { Values as TransferValues } from "./transfer/schema";

/**
 * What Duplicate hands to the Add sheet (ADR 0058): the values of a new transaction or transfer, worked out
 * from the saved one. `sourceId` is the saved row's id, so the sheet can give focus back to its row.
 */
export type DuplicateTemplate =
  | { kind: "transaction"; sourceId: string; values: TransactionFormValues }
  | { kind: "transfer"; sourceId: string; values: TransferValues };

const activeAccountId = (id: string, accounts: readonly Account[]) =>
  accounts.find((row) => row.id === id && !row.archivedAt)?.id ?? "";

/** A category the Add sheet would offer for this kind; anything else (archived, deleted) is left empty. */
const activeCategoryId = (
  id: string | null,
  kind: Category["kind"],
  categories: readonly Category[],
) =>
  categoryOptions(categories, kind, "").find(
    (option) => option.category.id === id,
  )?.category.id ?? "";

const activeTagIds = (tags: readonly TagRef[]) =>
  tags.filter((tag) => !tag.archived).map((tag) => tag.id);

/**
 * A new transaction from a saved one: its kind, account, category (a split keeps each line's category with
 * no amount), tags and payee. The amount, date, time, status and note are the Add sheet's own starting values.
 */
export function duplicateTransactionValues(
  row: Transaction,
  accounts: readonly Account[],
  categories: readonly Category[],
): TransactionFormValues {
  const kind = row.kind === "income" ? "income" : "expense";
  const accountId = activeAccountId(row.accountId, accounts);
  return {
    amount: "",
    // A transaction is in its account's currency, so the copy starts in it even when the account is left empty.
    currency: row.amount.currency,
    fxRate: "",
    accountId,
    // A split has no category of its own (the server keeps it null): its lines carry them.
    categoryId: activeCategoryId(row.categoryId, kind, categories),
    splitEnabled: row.isSplit,
    splits: row.splits.map((line) => ({
      categoryId: activeCategoryId(line.categoryId, kind, categories),
      amount: "",
      note: "",
    })),
    kind,
    date: localToday(),
    time: "",
    status: "cleared",
    payee: row.payee ?? "",
    note: "",
    tagIds: activeTagIds(row.tags),
  };
}

/**
 * A new transfer from a saved one: both accounts, the tags, and the fee (amount and category) and the bonus
 * (switch, amount and category) it still has. The amounts, date, time and note start empty.
 */
export function duplicateTransferValues(
  row: Transfer,
  accounts: readonly Account[],
  categories: readonly Category[],
): TransferValues {
  const fee = row.fee && !row.fee.deletedAt ? row.fee : null;
  const bonus = row.bonus && !row.bonus.deletedAt ? row.bonus : null;
  const text = (money: { amount: number; currency: string }) =>
    decimalFromCents(Math.abs(money.amount), currencyDigits(money.currency));
  return {
    amount: "",
    receivedAmount: "",
    fxRate: "",
    fromAccountId: activeAccountId(row.fromAccountId, accounts),
    toAccountId: activeAccountId(row.toAccountId, accounts),
    date: localToday(),
    time: "",
    note: "",
    bonusOn: !!bonus,
    bonusAmount: bonus ? text(bonus.amount) : "",
    bonusCategoryId: bonus
      ? activeCategoryId(bonus.categoryId, "income", categories)
      : "",
    feeText: fee ? text(fee.amount) : "",
    feeCategoryId: fee
      ? activeCategoryId(fee.categoryId, "expense", categories)
      : "",
    tagIds: activeTagIds(row.tags),
  };
}

/** Duplicate on an edit sheet: the template Add opens with, from the row as it is saved. */
export const transactionTemplate = (
  row: Transaction,
  accounts: readonly Account[],
  categories: readonly Category[],
): DuplicateTemplate => ({
  kind: "transaction",
  sourceId: row.id,
  values: duplicateTransactionValues(row, accounts, categories),
});

/** `sourceId` is the transaction row that was opened (a transfer's leg), so focus can return to it. */
export const transferTemplate = (
  row: Transfer,
  sourceId: string,
  accounts: readonly Account[],
  categories: readonly Category[],
): DuplicateTemplate => ({
  kind: "transfer",
  sourceId,
  values: duplicateTransferValues(row, accounts, categories),
});
