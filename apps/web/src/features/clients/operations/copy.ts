import type { Account, Category } from "@ledgerline/shared";
import type { ClientOperation, Fields } from "./types";

/** Whether the operation is a new record being filled in from a saved one (Duplicate, ADR 0058). */
export const isCopy = (op: ClientOperation | null): boolean =>
  (op?.kind === "service" ||
    op?.kind === "payment" ||
    op?.kind === "receipt") &&
  !!op.from;

/**
 * What a copy of a payment or a receipt may keep of its account and categories once the latest ones are read:
 * an archived account, and a category that is gone, archived or not an income one, are left empty.
 */
export function settleCopy(
  values: Fields,
  accounts: readonly Account[],
  categories: readonly Category[],
): Fields {
  const usable = (id: string) =>
    categories.some((c) => c.id === id && c.kind === "income" && !c.archivedAt)
      ? id
      : "";
  return {
    ...values,
    accountId: accounts.some((a) => a.id === values.accountId && !a.archivedAt)
      ? values.accountId
      : "",
    categoryId: usable(values.categoryId),
    tipCategoryId: usable(values.tipCategoryId),
  };
}

/**
 * The copy the footer of a payment or receipt correction offers, or null: a payment only while its service
 * still has something outstanding (as Record payment is), a receipt only while the client owes something.
 */
export function duplicateOf(
  op: ClientOperation | null,
): ClientOperation | null {
  if (op?.kind === "payment" && op.payment)
    return op.service.outstanding.amount > 0 &&
      op.service.status !== "writtenOff"
      ? {
          kind: "payment",
          service: op.service,
          ...(op.client ? { client: op.client } : {}),
          from: op.payment,
        }
      : null;
  if (op?.kind === "receipt" && op.receipt)
    return op.client.openBalances.length > 0
      ? { kind: "receipt", client: op.client, from: op.receipt }
      : null;
  return null;
}
