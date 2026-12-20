import { type JsonValue, newId } from "@ledgerline/shared";
import { sql } from "drizzle-orm";
import {
  type AnyPgColumn,
  bigint,
  boolean,
  check,
  date,
  foreignKey,
  index,
  integer,
  jsonb,
  numeric,
  pgTable,
  text,
  timestamp,
  uniqueIndex,
  uuid,
} from "drizzle-orm/pg-core";

const audit = () => ({
  createdAt: timestamp("created_at", { withTimezone: true })
    .defaultNow()
    .notNull(),
  updatedAt: timestamp("updated_at", { withTimezone: true })
    .defaultNow()
    .notNull()
    .$onUpdate(() => new Date()),
  deletedAt: timestamp("deleted_at", { withTimezone: true }),
});
const primaryId = () => uuid("id").primaryKey().$defaultFn(newId);

export const user = pgTable("users", {
  id: primaryId(),
  name: text("name").notNull(),
  email: text("email").notNull().unique(),
  emailVerified: boolean("email_verified").notNull().default(false),
  image: text("image"),
  locale: text("locale").notNull().default("en-US"),
  baseCurrency: text("base_currency").notNull().default("USD"),
  twoFactorEnabled: boolean("two_factor_enabled").notNull().default(false),
  // ADR 0048: the account the server was set up with, a person still on a temporary password, and a stopped sign-in.
  isAdmin: boolean("is_admin").notNull().default(false),
  mustChangePassword: boolean("must_change_password").notNull().default(false),
  disabledAt: timestamp("disabled_at", { withTimezone: true }),
  ...audit(),
});
/** Better Auth's two-factor plugin (ADR 0038): the secret and backup codes are stored encrypted. */
export const twoFactor = pgTable(
  "two_factor",
  {
    id: primaryId(),
    userId: uuid("user_id")
      .notNull()
      .references(() => user.id),
    secret: text("secret").notNull(),
    backupCodes: text("backup_codes").notNull(),
    verified: boolean("verified").notNull().default(true),
    failedVerificationCount: integer("failed_verification_count")
      .notNull()
      .default(0),
    lockedUntil: timestamp("locked_until", { withTimezone: true }),
    ...audit(),
  },
  (table) => [
    uniqueIndex("two_factor_user_live_idx")
      .on(table.userId)
      .where(sql`${table.deletedAt} IS NULL`),
  ],
);
export const session = pgTable(
  "auth_sessions",
  {
    id: primaryId(),
    userId: uuid("user_id")
      .notNull()
      .references(() => user.id),
    token: text("token").notNull().unique(),
    expiresAt: timestamp("expires_at", { withTimezone: true }).notNull(),
    ipAddress: text("ip_address"),
    userAgent: text("user_agent"),
    ...audit(),
  },
  (table) => [index("auth_sessions_user_idx").on(table.userId)],
);
export const account = pgTable(
  "auth_accounts",
  {
    id: primaryId(),
    userId: uuid("user_id")
      .notNull()
      .references(() => user.id),
    accountId: text("account_id").notNull(),
    providerId: text("provider_id").notNull(),
    accessToken: text("access_token"),
    refreshToken: text("refresh_token"),
    idToken: text("id_token"),
    accessTokenExpiresAt: timestamp("access_token_expires_at", {
      withTimezone: true,
    }),
    refreshTokenExpiresAt: timestamp("refresh_token_expires_at", {
      withTimezone: true,
    }),
    scope: text("scope"),
    password: text("password"),
    ...audit(),
  },
  (table) => [
    uniqueIndex("auth_accounts_provider_idx").on(
      table.providerId,
      table.accountId,
    ),
    index("auth_accounts_user_idx").on(table.userId),
  ],
);
export const verification = pgTable(
  "auth_verifications",
  {
    id: primaryId(),
    identifier: text("identifier").notNull(),
    value: text("value").notNull(),
    expiresAt: timestamp("expires_at", { withTimezone: true }).notNull(),
    ...audit(),
  },
  (table) => [index("auth_verifications_identifier_idx").on(table.identifier)],
);
export const ledgers = pgTable(
  "ledgers",
  {
    id: primaryId(),
    name: text("name").notNull(),
    baseCurrency: text("base_currency").notNull().default("USD"),
    timeZone: text("time_zone"),
    version: integer("version").notNull().default(1),
    // When the ledger was cleared (ADR 0049): the rows that clear soft-deleted carry this exact `deleted_at`, and
    // restoring or the hourly removal finds them by it. Null until someone clears the ledger, and again after a
    // restore or the removal.
    clearedAt: timestamp("cleared_at", { withTimezone: true }),
    ...audit(),
  },
  (table) => [check("ledgers_version_check", sql`${table.version} >= 1`)],
);
export const ledgerMembers = pgTable(
  "ledger_members",
  {
    id: primaryId(),
    ledgerId: uuid("ledger_id")
      .notNull()
      .references(() => ledgers.id),
    userId: uuid("user_id")
      .notNull()
      .references(() => user.id),
    role: text("role", { enum: ["owner", "editor", "viewer"] }).notNull(),
    ...audit(),
  },
  (table) => [
    uniqueIndex("ledger_members_pair_idx").on(table.ledgerId, table.userId),
    index("ledger_members_user_idx").on(table.userId),
  ],
);

export const accounts = pgTable(
  "accounts",
  {
    id: primaryId(),
    ledgerId: uuid("ledger_id")
      .notNull()
      .references(() => ledgers.id),
    name: text("name").notNull(),
    type: text("type", {
      enum: ["bank", "cash", "card", "wallet", "loan", "savings"],
    }).notNull(),
    currency: text("currency").notNull().default("USD"),
    openingBalance: bigint("opening_balance", { mode: "number" }).notNull(),
    // Optional bonus added to transfers into this account, in whole basis points (ADR 0023).
    inboundBonusBps: integer("inbound_bonus_bps"),
    bonusCategoryId: uuid("bonus_category_id"),
    // Optional fee on transfers out of this account (ADR 0025): the expense category, and a default
    // fee that is either a fixed amount in this account's currency or whole basis points.
    feeCategoryId: uuid("fee_category_id"),
    defaultFeeAmount: bigint("default_fee_amount", { mode: "number" }),
    defaultFeeBps: integer("default_fee_bps"),
    // Set on the balance account that tracks money lent to or borrowed from one client (ADR 0030).
    contactId: uuid("contact_id"),
    archivedAt: timestamp("archived_at", { withTimezone: true }),
    version: integer("version").notNull().default(1),
    ...audit(),
  },
  (table) => [
    uniqueIndex("accounts_ledger_id_id_idx").on(table.ledgerId, table.id),
    // Lets each entry's currency be tied to its account's currency.
    uniqueIndex("accounts_ledger_id_currency_idx").on(
      table.ledgerId,
      table.id,
      table.currency,
    ),
    check(
      "accounts_name_check",
      sql`char_length(btrim(${table.name})) BETWEEN 1 AND 100`,
    ),
    check(
      "accounts_type_check",
      sql`${table.type} IN ('bank', 'cash', 'card', 'wallet', 'loan', 'savings')`,
    ),
    foreignKey({
      name: "accounts_scoped_bonus_category_fk",
      columns: [table.ledgerId, table.bonusCategoryId],
      foreignColumns: [categories.ledgerId, categories.id],
    }),
    check(
      "accounts_bonus_rate_check",
      sql`${table.inboundBonusBps} IS NULL OR ${table.inboundBonusBps} BETWEEN 1 AND 10000`,
    ),
    foreignKey({
      name: "accounts_scoped_fee_category_fk",
      columns: [table.ledgerId, table.feeCategoryId],
      foreignColumns: [categories.ledgerId, categories.id],
    }),
    // A default fee is a positive fixed amount or whole basis points, never both.
    check(
      "accounts_default_fee_check",
      sql`(${table.defaultFeeAmount} IS NULL OR ${table.defaultFeeAmount} > 0) AND (${table.defaultFeeBps} IS NULL OR ${table.defaultFeeBps} BETWEEN 1 AND 10000) AND (${table.defaultFeeAmount} IS NULL OR ${table.defaultFeeBps} IS NULL)`,
    ),
    foreignKey({
      name: "accounts_scoped_contact_fk",
      columns: [table.ledgerId, table.contactId],
      foreignColumns: [contacts.ledgerId, contacts.id],
    }),
    // One balance account per client and currency; only loan-type accounts carry a client.
    uniqueIndex("accounts_client_currency_idx")
      .on(table.ledgerId, table.contactId, table.currency)
      .where(
        sql`${table.contactId} IS NOT NULL AND ${table.deletedAt} IS NULL`,
      ),
    check(
      "accounts_contact_check",
      sql`${table.contactId} IS NULL OR ${table.type} = 'loan'`,
    ),
    check("accounts_currency_check", sql`${table.currency} ~ '^[A-Z]{3}$'`),
    check(
      "accounts_opening_balance_check",
      sql`${table.openingBalance} BETWEEN -9007199254740991 AND 9007199254740991`,
    ),
    check("accounts_version_check", sql`${table.version} >= 1`),
  ],
);

export const writeReceipts = pgTable(
  "write_receipts",
  {
    id: primaryId(),
    ledgerId: uuid("ledger_id")
      .notNull()
      .references(() => ledgers.id),
    actorId: uuid("actor_id")
      .notNull()
      .references(() => user.id),
    key: text("key").notNull(),
    requestHash: text("request_hash").notNull(),
    responseStatus: integer("response_status").notNull(),
    responseBody: jsonb("response_body").$type<JsonValue>(),
    ...audit(),
  },
  (table) => [
    uniqueIndex("write_receipts_scope_key_idx").on(
      table.actorId,
      table.ledgerId,
      table.key,
    ),
    check(
      "write_receipts_key_check",
      sql`${table.key} ~ '^[A-Za-z0-9._:-]{8,128}$'`,
    ),
    check(
      "write_receipts_hash_check",
      sql`${table.requestHash} ~ '^[a-f0-9]{64}$'`,
    ),
    check(
      "write_receipts_status_check",
      sql`${table.responseStatus} BETWEEN 200 AND 299`,
    ),
  ],
);

export const categories = pgTable(
  "categories",
  {
    id: primaryId(),
    ledgerId: uuid("ledger_id")
      .notNull()
      .references(() => ledgers.id),
    parentId: uuid("parent_id").references((): AnyPgColumn => categories.id),
    name: text("name").notNull(),
    kind: text("kind").$type<"income" | "expense">().notNull(),
    icon: text("icon"),
    color: text("color"),
    sortOrder: integer("sort_order").notNull().default(0),
    archivedAt: timestamp("archived_at", { withTimezone: true }),
    version: integer("version").notNull().default(1),
    ...audit(),
  },
  (table) => [
    uniqueIndex("categories_ledger_id_id_idx").on(table.ledgerId, table.id),
    uniqueIndex("categories_scope_kind_id_idx").on(
      table.ledgerId,
      table.kind,
      table.id,
    ),
    foreignKey({
      name: "categories_scoped_parent_fk",
      columns: [table.ledgerId, table.kind, table.parentId],
      foreignColumns: [table.ledgerId, table.kind, table.id],
    }),
    uniqueIndex("categories_root_name_idx")
      .on(table.ledgerId, table.kind, sql`lower(btrim(${table.name}))`)
      .where(sql`${table.parentId} IS NULL AND ${table.deletedAt} IS NULL`),
    uniqueIndex("categories_child_name_idx")
      .on(
        table.ledgerId,
        table.kind,
        table.parentId,
        sql`lower(btrim(${table.name}))`,
      )
      .where(sql`${table.parentId} IS NOT NULL AND ${table.deletedAt} IS NULL`),
    check(
      "categories_name_check",
      sql`char_length(btrim(${table.name})) BETWEEN 1 AND 100`,
    ),
    check("categories_kind_check", sql`${table.kind} IN ('income', 'expense')`),
    check(
      "categories_parent_check",
      sql`${table.parentId} IS NULL OR ${table.parentId} <> ${table.id}`,
    ),
    check(
      "categories_icon_check",
      sql`${table.icon} IS NULL OR ${table.icon} ~ '^[a-z][a-z0-9-]{0,49}$'`,
    ),
    check(
      "categories_color_check",
      sql`${table.color} IS NULL OR ${table.color} ~ '^#[0-9a-fA-F]{6}$'`,
    ),
    check("categories_order_check", sql`${table.sortOrder} >= 0`),
    check("categories_version_check", sql`${table.version} >= 1`),
  ],
);

/** One CSV import: its entries point back at it so the whole batch can be undone (ADR 0034). */
export const importBatches = pgTable(
  "import_batches",
  {
    id: primaryId(),
    ledgerId: uuid("ledger_id")
      .notNull()
      .references(() => ledgers.id),
    createdBy: uuid("created_by")
      .notNull()
      .references(() => user.id),
    accountId: uuid("account_id").notNull(),
    // The file's name only; the file's contents are never kept.
    sourceName: text("source_name"),
    rowCount: integer("row_count").notNull(),
    version: integer("version").notNull().default(1),
    ...audit(),
  },
  (table) => [
    uniqueIndex("import_batches_scope_idx").on(table.ledgerId, table.id),
    foreignKey({
      name: "import_batches_scoped_account_fk",
      columns: [table.ledgerId, table.accountId],
      foreignColumns: [accounts.ledgerId, accounts.id],
    }),
    index("import_batches_ledger_created_idx").on(
      table.ledgerId,
      table.createdAt,
    ),
    check(
      "import_batches_fields_check",
      sql`${table.rowCount} BETWEEN 1 AND 5000 AND (${table.sourceName} IS NULL OR char_length(${table.sourceName}) BETWEEN 1 AND 200)`,
    ),
    check("import_batches_version_check", sql`${table.version} >= 1`),
  ],
);
export const transactions = pgTable(
  "transactions",
  {
    id: primaryId(),
    ledgerId: uuid("ledger_id")
      .notNull()
      .references(() => ledgers.id),
    accountId: uuid("account_id").notNull(),
    categoryId: uuid("category_id"),
    kind: text("kind")
      .$type<"expense" | "income" | "transfer" | "adjustment">()
      .notNull(),
    isSplit: boolean("is_split").notNull().default(false),
    date: date("date", { mode: "string" }).notNull(),
    time: text("time"),
    amount: bigint("amount", { mode: "number" }).notNull(),
    currency: text("currency").notNull().default("USD"),
    payee: text("payee"),
    note: text("note"),
    transferId: uuid("transfer_id"),
    // The income entry a transfer's bonus created points back at that transfer (ADR 0023).
    relatedTransferId: uuid("related_transfer_id"),
    // The expense entry a transfer's fee created points back at that transfer (ADR 0025).
    feeTransferId: uuid("fee_transfer_id"),
    // The income entry a payment's tip created points back at that payment (ADR 0027).
    tipPaymentId: uuid("tip_payment_id"),
    // The CSV import that created this entry, if any (ADR 0034).
    importBatchId: uuid("import_batch_id"),
    receivablePaymentId: uuid("receivable_payment_id"),
    receivableId: uuid("receivable_id"),
    status: text("status")
      .$type<"cleared" | "pending">()
      .notNull()
      .default("cleared"),
    // Exact decimal text (ADR 0020): base-currency value of one unit of `currency`.
    fxRate: numeric("fx_rate", { precision: 20, scale: 10 })
      .notNull()
      .default("1"),
    baseAmount: bigint("base_amount", { mode: "number" }).notNull(),
    version: integer("version").notNull().default(1),
    ...audit(),
  },
  (table) => [
    foreignKey({
      name: "transactions_scoped_account_fk",
      columns: [table.ledgerId, table.accountId],
      foreignColumns: [accounts.ledgerId, accounts.id],
    }),
    // An entry is always in its account's currency.
    foreignKey({
      name: "transactions_account_currency_fk",
      columns: [table.ledgerId, table.accountId, table.currency],
      foreignColumns: [accounts.ledgerId, accounts.id, accounts.currency],
    }),
    foreignKey({
      name: "transactions_scoped_payment_fk",
      columns: [table.ledgerId, table.receivablePaymentId],
      foreignColumns: paymentKey(),
    }),
    foreignKey({
      name: "transactions_scoped_receivable_fk",
      columns: [table.ledgerId, table.receivableId],
      foreignColumns: receivableKey(),
    }),
    uniqueIndex("transactions_payment_idx").on(
      table.ledgerId,
      table.receivablePaymentId,
    ),
    check(
      "transactions_payment_check",
      sql`(${table.receivablePaymentId} IS NULL AND ${table.receivableId} IS NULL) OR (${table.receivablePaymentId} IS NOT NULL AND ${table.receivableId} IS NOT NULL AND ${table.kind}='income' AND ${table.status}='cleared' AND NOT ${table.isSplit} AND ${table.transferId} IS NULL)`,
    ),
    foreignKey({
      name: "transactions_scoped_category_fk",
      columns: [table.ledgerId, table.kind, table.categoryId],
      foreignColumns: [categories.ledgerId, categories.kind, categories.id],
    }),
    uniqueIndex("transactions_scope_id_idx").on(table.ledgerId, table.id),
    // A transfer has at most one bonus entry, and only an income entry can be one.
    uniqueIndex("transactions_related_transfer_idx")
      .on(table.ledgerId, table.relatedTransferId)
      .where(sql`${table.relatedTransferId} IS NOT NULL`),
    check(
      "transactions_related_transfer_check",
      sql`${table.relatedTransferId} IS NULL OR (${table.kind} = 'income' AND ${table.transferId} IS NULL AND NOT ${table.isSplit} AND ${table.receivablePaymentId} IS NULL)`,
    ),
    // A transfer has at most one fee entry, and only an expense entry can be one.
    uniqueIndex("transactions_fee_transfer_idx")
      .on(table.ledgerId, table.feeTransferId)
      .where(sql`${table.feeTransferId} IS NOT NULL`),
    check(
      "transactions_fee_transfer_check",
      sql`${table.feeTransferId} IS NULL OR (${table.kind} = 'expense' AND ${table.transferId} IS NULL AND NOT ${table.isSplit} AND ${table.receivablePaymentId} IS NULL AND ${table.relatedTransferId} IS NULL)`,
    ),
    // A payment has at most one tip entry, and only a plain income entry can be one.
    foreignKey({
      name: "transactions_scoped_tip_payment_fk",
      columns: [table.ledgerId, table.tipPaymentId],
      foreignColumns: paymentKey(),
    }),
    uniqueIndex("transactions_tip_payment_idx")
      .on(table.ledgerId, table.tipPaymentId)
      .where(sql`${table.tipPaymentId} IS NOT NULL`),
    check(
      "transactions_tip_payment_check",
      sql`${table.tipPaymentId} IS NULL OR (${table.kind} = 'income' AND ${table.transferId} IS NULL AND NOT ${table.isSplit} AND ${table.receivablePaymentId} IS NULL AND ${table.relatedTransferId} IS NULL AND ${table.feeTransferId} IS NULL)`,
    ),
    foreignKey({
      name: "transactions_scoped_import_batch_fk",
      columns: [table.ledgerId, table.importBatchId],
      foreignColumns: [importBatches.ledgerId, importBatches.id],
    }),
    index("transactions_ledger_import_batch_idx")
      .on(table.ledgerId, table.importBatchId)
      .where(sql`${table.importBatchId} IS NOT NULL`),
    // An imported entry is a plain income or expense entry.
    check(
      "transactions_import_batch_check",
      sql`${table.importBatchId} IS NULL OR (${table.kind} IN ('income', 'expense') AND ${table.transferId} IS NULL AND NOT ${table.isSplit} AND ${table.receivablePaymentId} IS NULL AND ${table.relatedTransferId} IS NULL AND ${table.feeTransferId} IS NULL AND ${table.tipPaymentId} IS NULL)`,
    ),
    index("transactions_ledger_date_id_idx").on(
      table.ledgerId,
      table.date,
      table.id,
    ),
    index("transactions_ledger_account_idx").on(
      table.ledgerId,
      table.accountId,
    ),
    index("transactions_ledger_category_idx").on(
      table.ledgerId,
      table.categoryId,
    ),
    // Home counts the pending entries on every load: a few rows, never the whole history.
    index("transactions_ledger_pending_idx")
      .on(table.ledgerId)
      .where(sql`${table.status} = 'pending' AND ${table.deletedAt} IS NULL`),
    // The phone's sync reads a ledger's rows in this order, a page at a time (ADR 0042).
    index("transactions_ledger_updated_idx").on(
      table.ledgerId,
      table.updatedAt,
      table.id,
    ),
    check(
      "transactions_sign_check",
      sql`(${table.kind} = 'expense' AND ${table.amount} < 0) OR (${table.kind} = 'income' AND ${table.amount} > 0) OR (${table.kind} IN ('transfer', 'adjustment') AND ${table.amount} <> 0)`,
    ),
    check(
      "transactions_transfer_check",
      sql`(${table.kind} = 'transfer' AND ${table.transferId} IS NOT NULL AND ${table.categoryId} IS NULL AND ${table.status} = 'cleared' AND ${table.payee} IS NULL AND NOT ${table.isSplit}) OR (${table.kind} IN ('expense', 'income') AND ${table.transferId} IS NULL AND ((${table.isSplit} AND ${table.categoryId} IS NULL) OR (NOT ${table.isSplit} AND ${table.categoryId} IS NOT NULL))) OR (${table.kind} = 'adjustment' AND ${table.transferId} IS NULL AND ${table.categoryId} IS NULL AND ${table.status} = 'cleared' AND ${table.payee} IS NULL AND ${table.time} IS NULL AND NOT ${table.isSplit})`,
    ),
    uniqueIndex("transactions_transfer_direction_idx")
      .on(table.ledgerId, table.transferId, sql`(${table.amount} > 0)`)
      .where(sql`${table.transferId} IS NOT NULL`),
    check(
      "transactions_amount_check",
      sql`${table.amount} BETWEEN -9007199254740991 AND 9007199254740991`,
    ),
    // Base-currency (USD) entries are worth exactly themselves; every entry has a positive rate.
    check(
      "transactions_currency_check",
      sql`${table.currency} ~ '^[A-Z]{3}$' AND ${table.fxRate} > 0 AND (${table.currency} <> 'USD' OR (${table.fxRate} = 1 AND ${table.baseAmount} = ${table.amount}))`,
    ),
    check(
      "transactions_status_check",
      sql`${table.status} IN ('cleared', 'pending')`,
    ),
    check(
      "transactions_payee_check",
      sql`${table.payee} IS NULL OR char_length(${table.payee}) <= 200`,
    ),
    check(
      "transactions_note_check",
      sql`${table.note} IS NULL OR char_length(${table.note}) <= 2000`,
    ),
    check(
      "transactions_date_check",
      sql`${table.date} BETWEEN DATE '0001-01-01' AND DATE '9999-12-31'`,
    ),
    check(
      "transactions_time_check",
      sql`${table.time} IS NULL OR ${table.time} ~ '^([01][0-9]|2[0-3]):[0-5][0-9]$'`,
    ),
    check("transactions_version_check", sql`${table.version} >= 1`),
  ],
);

export const transactionSplits = pgTable(
  "transaction_splits",
  {
    id: primaryId(),
    ledgerId: uuid("ledger_id")
      .notNull()
      .references(() => ledgers.id),
    transactionId: uuid("transaction_id").notNull(),
    categoryId: uuid("category_id").notNull(),
    kind: text("kind").$type<"expense" | "income">().notNull(),
    amount: bigint("amount", { mode: "number" }).notNull(),
    // This line's share of the parent's base_amount; the lines sum exactly to it.
    baseAmount: bigint("base_amount", { mode: "number" }).notNull(),
    note: text("note"),
    position: integer("position").notNull(),
    version: integer("version").notNull().default(1),
    ...audit(),
  },
  (table) => [
    foreignKey({
      name: "splits_scoped_transaction_fk",
      columns: [table.ledgerId, table.transactionId],
      foreignColumns: [transactions.ledgerId, transactions.id],
    }),
    foreignKey({
      name: "splits_scoped_category_fk",
      columns: [table.ledgerId, table.kind, table.categoryId],
      foreignColumns: [categories.ledgerId, categories.kind, categories.id],
    }),
    index("splits_ledger_transaction_idx").on(
      table.ledgerId,
      table.transactionId,
    ),
    index("splits_ledger_category_idx").on(table.ledgerId, table.categoryId),
    check(
      "splits_sign_check",
      sql`(${table.kind} = 'expense' AND ${table.amount} < 0) OR (${table.kind} = 'income' AND ${table.amount} > 0)`,
    ),
    check(
      "splits_amount_check",
      sql`${table.amount} BETWEEN -9007199254740991 AND 9007199254740991`,
    ),
    check(
      "splits_note_check",
      sql`${table.note} IS NULL OR char_length(${table.note}) <= 2000`,
    ),
    check(
      "splits_base_amount_check",
      sql`${table.baseAmount} BETWEEN -9007199254740991 AND 9007199254740991`,
    ),
    check("splits_position_check", sql`${table.position} BETWEEN 0 AND 49`),
    check("splits_version_check", sql`${table.version} >= 1`),
  ],
);

/** Free-form labels for entries (ADR 0035). A tag never changes a balance, a budget or a total. */
export const tags = pgTable(
  "tags",
  {
    id: primaryId(),
    ledgerId: uuid("ledger_id")
      .notNull()
      .references(() => ledgers.id),
    name: text("name").notNull(),
    archivedAt: timestamp("archived_at", { withTimezone: true }),
    version: integer("version").notNull().default(1),
    ...audit(),
  },
  (table) => [
    uniqueIndex("tags_ledger_id_id_idx").on(table.ledgerId, table.id),
    uniqueIndex("tags_ledger_name_idx")
      .on(table.ledgerId, sql`lower(btrim(${table.name}))`)
      .where(sql`${table.deletedAt} IS NULL`),
    check(
      "tags_name_check",
      sql`char_length(btrim(${table.name})) BETWEEN 1 AND 40 AND strpos(${table.name}, ',') = 0 AND strpos(${table.name}, chr(59)) = 0 AND ${table.name} !~ '[[:cntrl:]]'`,
    ),
    check("tags_version_check", sql`${table.version} >= 1`),
  ],
);

/** One tag on one entry. A transfer's two legs carry the same tags (ADR 0035). */
export const transactionTags = pgTable(
  "transaction_tags",
  {
    id: primaryId(),
    ledgerId: uuid("ledger_id")
      .notNull()
      .references(() => ledgers.id),
    transactionId: uuid("transaction_id").notNull(),
    tagId: uuid("tag_id").notNull(),
    ...audit(),
  },
  (table) => [
    foreignKey({
      name: "transaction_tags_scoped_transaction_fk",
      columns: [table.ledgerId, table.transactionId],
      foreignColumns: [transactions.ledgerId, transactions.id],
    }),
    foreignKey({
      name: "transaction_tags_scoped_tag_fk",
      columns: [table.ledgerId, table.tagId],
      foreignColumns: [tags.ledgerId, tags.id],
    }),
    uniqueIndex("transaction_tags_live_idx")
      .on(table.ledgerId, table.transactionId, table.tagId)
      .where(sql`${table.deletedAt} IS NULL`),
    index("transaction_tags_tag_idx")
      .on(table.ledgerId, table.tagId)
      .where(sql`${table.deletedAt} IS NULL`),
  ],
);

function paymentKey(): [AnyPgColumn, AnyPgColumn] {
  return [receivablePayments.ledgerId, receivablePayments.id];
}
function receivableKey(): [AnyPgColumn, AnyPgColumn] {
  return [receivables.ledgerId, receivables.id];
}
/** One budget per expense category per month, in the ledger's base currency (ADR 0019). */
export const budgets = pgTable(
  "budgets",
  {
    id: primaryId(),
    ledgerId: uuid("ledger_id")
      .notNull()
      .references(() => ledgers.id),
    categoryId: uuid("category_id").notNull(),
    // Fixed to expense so the scoped category key below only matches expense categories.
    kind: text("kind").$type<"expense">().notNull().default("expense"),
    month: date("month", { mode: "string" }).notNull(),
    amount: bigint("amount", { mode: "number" }).notNull(),
    rollover: boolean("rollover").notNull().default(false),
    version: integer("version").notNull().default(1),
    ...audit(),
  },
  (table) => [
    foreignKey({
      name: "budgets_scoped_category_fk",
      columns: [table.ledgerId, table.kind, table.categoryId],
      foreignColumns: [categories.ledgerId, categories.kind, categories.id],
    }),
    uniqueIndex("budgets_category_month_idx")
      .on(table.ledgerId, table.categoryId, table.month)
      .where(sql`${table.deletedAt} IS NULL`),
    index("budgets_ledger_month_idx").on(table.ledgerId, table.month),
    check("budgets_kind_check", sql`${table.kind} = 'expense'`),
    check("budgets_month_check", sql`extract(day from ${table.month}) = 1`),
    check(
      "budgets_amount_check",
      sql`${table.amount} between 0 and 9007199254740991`,
    ),
    check("budgets_version_check", sql`${table.version} >= 1`),
  ],
);

/** A rule that creates entries or transfers on a schedule (ADR 0021 and 0024). */
export const recurringRules = pgTable(
  "recurring_rules",
  {
    id: primaryId(),
    ledgerId: uuid("ledger_id")
      .notNull()
      .references(() => ledgers.id),
    // The member the runner acts as; access is checked again on every run.
    createdBy: uuid("created_by")
      .notNull()
      .references(() => user.id),
    title: text("title").notNull(),
    kind: text("kind", { enum: ["expense", "income", "transfer"] }).notNull(),
    accountId: uuid("account_id").notNull(),
    toAccountId: uuid("to_account_id"),
    categoryId: uuid("category_id"),
    // Signed like an entry; a transfer's amount is positive and leaves `accountId`.
    amount: bigint("amount", { mode: "number" }).notNull(),
    currency: text("currency").notNull(),
    receivedAmount: bigint("received_amount", { mode: "number" }),
    receivedCurrency: text("received_currency"),
    bonusAmount: bigint("bonus_amount", { mode: "number" }),
    bonusCurrency: text("bonus_currency"),
    bonusCategoryId: uuid("bonus_category_id"),
    // Transfers only: an explicit fee on the sending account (ADR 0025), fixed or basis points.
    feeAmount: bigint("fee_amount", { mode: "number" }),
    feeBps: integer("fee_bps"),
    feeCategoryId: uuid("fee_category_id"),
    payee: text("payee"),
    note: text("note"),
    // Tags each created entry gets (ADR 0035). Deleting a tag removes it from here; archived tags stay.
    tagIds: uuid("tag_ids").array().notNull().default(sql`'{}'::uuid[]`),
    frequency: text("frequency", {
      enum: ["day", "week", "month", "year"],
    }).notNull(),
    interval: integer("interval").notNull(),
    startDate: date("start_date", { mode: "string" }).notNull(),
    endDate: date("end_date", { mode: "string" }),
    // The next occurrence still to be created; null once the rule has ended.
    nextDate: date("next_date", { mode: "string" }),
    pausedAt: timestamp("paused_at", { withTimezone: true }),
    pausedReason: text("paused_reason", { enum: ["manual", "access"] }),
    version: integer("version").notNull().default(1),
    ...audit(),
  },
  (table) => [
    uniqueIndex("recurring_rules_scope_id_idx").on(table.ledgerId, table.id),
    foreignKey({
      name: "recurring_rules_scoped_account_fk",
      columns: [table.ledgerId, table.accountId],
      foreignColumns: [accounts.ledgerId, accounts.id],
    }),
    foreignKey({
      name: "recurring_rules_scoped_to_account_fk",
      columns: [table.ledgerId, table.toAccountId],
      foreignColumns: [accounts.ledgerId, accounts.id],
    }),
    foreignKey({
      name: "recurring_rules_scoped_category_fk",
      columns: [table.ledgerId, table.categoryId],
      foreignColumns: [categories.ledgerId, categories.id],
    }),
    foreignKey({
      name: "recurring_rules_scoped_bonus_category_fk",
      columns: [table.ledgerId, table.bonusCategoryId],
      foreignColumns: [categories.ledgerId, categories.id],
    }),
    foreignKey({
      name: "recurring_rules_scoped_fee_category_fk",
      columns: [table.ledgerId, table.feeCategoryId],
      foreignColumns: [categories.ledgerId, categories.id],
    }),
    // A fee is a positive fixed amount or whole basis points (never both), has a category, and only
    // transfers carry one.
    check(
      "recurring_rules_fee_check",
      sql`(${table.feeAmount} IS NULL OR ${table.feeAmount} > 0) AND (${table.feeBps} IS NULL OR ${table.feeBps} BETWEEN 1 AND 10000) AND (${table.feeAmount} IS NULL OR ${table.feeBps} IS NULL) AND ((${table.feeAmount} IS NULL AND ${table.feeBps} IS NULL) = (${table.feeCategoryId} IS NULL)) AND (${table.kind} = 'transfer' OR ${table.feeCategoryId} IS NULL)`,
    ),
    check(
      "recurring_rules_title_check",
      sql`char_length(${table.title}) BETWEEN 1 AND 80`,
    ),
    check(
      "recurring_rules_amount_check",
      sql`abs(${table.amount}) BETWEEN 1 AND 9007199254740991 AND ((${table.kind} = 'expense' AND ${table.amount} < 0) OR (${table.kind} <> 'expense' AND ${table.amount} > 0))`,
    ),
    check(
      "recurring_rules_currency_check",
      sql`${table.currency} ~ '^[A-Z]{3}$' AND (${table.receivedCurrency} IS NULL OR ${table.receivedCurrency} ~ '^[A-Z]{3}$') AND (${table.bonusCurrency} IS NULL OR ${table.bonusCurrency} ~ '^[A-Z]{3}$')`,
    ),
    check(
      "recurring_rules_transfer_check",
      sql`(${table.kind} = 'transfer') = (${table.toAccountId} IS NOT NULL) AND (${table.kind} <> 'transfer' OR (${table.categoryId} IS NULL AND ${table.payee} IS NULL AND ${table.toAccountId} <> ${table.accountId})) AND (${table.kind} = 'transfer' OR (${table.receivedAmount} IS NULL AND ${table.bonusAmount} IS NULL))`,
    ),
    check(
      "recurring_rules_extras_check",
      sql`((${table.receivedAmount} IS NULL) = (${table.receivedCurrency} IS NULL)) AND (${table.receivedAmount} IS NULL OR ${table.receivedAmount} > 0) AND ((${table.bonusAmount} IS NULL) = (${table.bonusCurrency} IS NULL) AND (${table.bonusAmount} IS NULL) = (${table.bonusCategoryId} IS NULL)) AND (${table.bonusAmount} IS NULL OR ${table.bonusAmount} > 0)`,
    ),
    check(
      "recurring_rules_schedule_check",
      sql`${table.interval} BETWEEN 1 AND 365 AND (${table.endDate} IS NULL OR ${table.endDate} >= ${table.startDate}) AND (${table.nextDate} IS NULL OR ${table.nextDate} >= ${table.startDate})`,
    ),
    check(
      "recurring_rules_pause_check",
      sql`(${table.pausedAt} IS NULL) = (${table.pausedReason} IS NULL)`,
    ),
    check("recurring_rules_version_check", sql`${table.version} >= 1`),
    check(
      "recurring_rules_tags_check",
      sql`cardinality(${table.tagIds}) <= 10`,
    ),
  ],
);

/** What happened to each occurrence of a rule: created, skipped, or waiting for attention. */
export const recurringRuns = pgTable(
  "recurring_runs",
  {
    id: primaryId(),
    ledgerId: uuid("ledger_id")
      .notNull()
      .references(() => ledgers.id),
    ruleId: uuid("rule_id").notNull(),
    occurrenceDate: date("occurrence_date", { mode: "string" }).notNull(),
    status: text("status", {
      enum: ["created", "skipped", "attention"],
    }).notNull(),
    // A fixed, non-sensitive sentence for an occurrence that needs attention.
    reason: text("reason"),
    transactionId: uuid("transaction_id"),
    transferId: uuid("transfer_id"),
    version: integer("version").notNull().default(1),
    ...audit(),
  },
  (table) => [
    foreignKey({
      name: "recurring_runs_scoped_rule_fk",
      columns: [table.ledgerId, table.ruleId],
      foreignColumns: [recurringRules.ledgerId, recurringRules.id],
    }),
    uniqueIndex("recurring_runs_occurrence_idx").on(
      table.ledgerId,
      table.ruleId,
      table.occurrenceDate,
    ),
    index("recurring_runs_status_idx").on(table.ledgerId, table.status),
    check(
      "recurring_runs_state_check",
      sql`(${table.status} = 'created' AND (${table.transactionId} IS NOT NULL)) OR (${table.status} <> 'created' AND ${table.transactionId} IS NULL AND ${table.transferId} IS NULL)`,
    ),
    check(
      "recurring_runs_reason_check",
      sql`(${table.status} = 'attention') = (${table.reason} IS NOT NULL)`,
    ),
    check("recurring_runs_version_check", sql`${table.version} >= 1`),
  ],
);

/** Currencies a ledger has pinned besides its base currency (ADR 0022). */
export const currencies = pgTable(
  "currencies",
  {
    id: primaryId(),
    ledgerId: uuid("ledger_id")
      .notNull()
      .references(() => ledgers.id),
    code: text("code").notNull(),
    version: integer("version").notNull().default(1),
    ...audit(),
  },
  (table) => [
    uniqueIndex("currencies_ledger_code_idx")
      .on(table.ledgerId, table.code)
      .where(sql`${table.deletedAt} IS NULL`),
    check("currencies_code_check", sql`${table.code} ~ '^[A-Z]{3}$'`),
    check("currencies_version_check", sql`${table.version} >= 1`),
  ],
);

/** Base-currency value of one unit of `code` on a date. Manual rates are never overwritten. */
export const exchangeRates = pgTable(
  "exchange_rates",
  {
    id: primaryId(),
    ledgerId: uuid("ledger_id")
      .notNull()
      .references(() => ledgers.id),
    code: text("code").notNull(),
    date: date("date", { mode: "string" }).notNull(),
    rate: numeric("rate", { precision: 20, scale: 10 }).notNull(),
    source: text("source").$type<"api" | "manual">().notNull(),
    version: integer("version").notNull().default(1),
    ...audit(),
  },
  (table) => [
    uniqueIndex("exchange_rates_ledger_code_date_idx")
      .on(table.ledgerId, table.code, table.date)
      .where(sql`${table.deletedAt} IS NULL`),
    check("exchange_rates_code_check", sql`${table.code} ~ '^[A-Z]{3}$'`),
    check("exchange_rates_rate_check", sql`${table.rate} > 0`),
    check(
      "exchange_rates_source_check",
      sql`${table.source} IN ('api', 'manual')`,
    ),
    check("exchange_rates_version_check", sql`${table.version} >= 1`),
  ],
);

export const contacts = pgTable(
  "contacts",
  {
    id: primaryId(),
    ledgerId: uuid("ledger_id")
      .notNull()
      .references(() => ledgers.id),
    name: text("name").notNull(),
    phone: text("phone"),
    email: text("email"),
    note: text("note"),
    // Which screen created the person: Clients (services) or Loans (money lent or borrowed).
    origin: text("origin", { enum: ["client", "loan"] })
      .notNull()
      .default("client"),
    archivedAt: timestamp("archived_at", { withTimezone: true }),
    version: integer("version").notNull().default(1),
    ...audit(),
  },
  (t) => [
    uniqueIndex("contacts_scope_idx").on(t.ledgerId, t.id),
    check("contacts_origin_check", sql`${t.origin} IN ('client', 'loan')`),
    check(
      "contacts_fields_check",
      sql`char_length(btrim(${t.name})) between 1 and 100 AND char_length(${t.phone}) <= 100 AND char_length(${t.email}) <= 254 AND char_length(${t.note}) <= 2000`,
    ),
    check("contacts_version_check", sql`${t.version} >= 1`),
  ],
);
export const receivables = pgTable(
  "receivables",
  {
    id: primaryId(),
    ledgerId: uuid("ledger_id")
      .notNull()
      .references(() => ledgers.id),
    contactId: uuid("contact_id").notNull(),
    description: text("description").notNull(),
    serviceDate: date("service_date", { mode: "string" }).notNull(),
    serviceTime: text("service_time"),
    dueDate: date("due_date", { mode: "string" }),
    amount: bigint("amount", { mode: "number" }).notNull(),
    currency: text("currency").notNull().default("USD"),
    writtenOffAt: timestamp("written_off_at", { withTimezone: true }),
    writtenOffAmount: bigint("written_off_amount", { mode: "number" }),
    writeOffReason: text("write_off_reason"),
    version: integer("version").notNull().default(1),
    ...audit(),
  },
  (t) => [
    uniqueIndex("receivables_scope_idx").on(t.ledgerId, t.id),
    // Lets each payment's currency be tied to its item's currency.
    uniqueIndex("receivables_scope_currency_idx").on(
      t.ledgerId,
      t.id,
      t.currency,
    ),
    index("receivables_contact_idx").on(t.ledgerId, t.contactId, t.id),
    foreignKey({
      name: "receivables_contact_fk",
      columns: [t.ledgerId, t.contactId],
      foreignColumns: [contacts.ledgerId, contacts.id],
    }),
    check(
      "receivables_money_check",
      sql`${t.amount} between 1 and 9007199254740991 AND ${t.currency} ~ '^[A-Z]{3}$'`,
    ),
    check(
      "receivables_fields_check",
      sql`char_length(btrim(${t.description})) between 1 and 2000 AND char_length(${t.writeOffReason}) <= 2000 AND ${t.serviceDate} between date '0001-01-01' and date '9999-12-31' AND (${t.dueDate} IS NULL OR ${t.dueDate} between date '0001-01-01' and date '9999-12-31')`,
    ),
    check(
      "receivables_waiver_check",
      sql`(${t.writtenOffAt} IS NULL AND ${t.writtenOffAmount} IS NULL AND ${t.writeOffReason} IS NULL) OR (${t.writtenOffAt} IS NOT NULL AND ${t.writtenOffAmount} between 1 and ${t.amount})`,
    ),
    check(
      "receivables_time_check",
      sql`${t.serviceTime} IS NULL OR ${t.serviceTime} ~ '^([01][0-9]|2[0-3]):[0-5][0-9]$'`,
    ),
    check("receivables_version_check", sql`${t.version} >= 1`),
  ],
);
export const receivablePayments = pgTable(
  "receivable_payments",
  {
    id: primaryId(),
    ledgerId: uuid("ledger_id")
      .notNull()
      .references(() => ledgers.id),
    receivableId: uuid("receivable_id").notNull(),
    transactionId: uuid("transaction_id").notNull(),
    receiptId: uuid("receipt_id"),
    amount: bigint("amount", { mode: "number" }).notNull(),
    currency: text("currency").notNull().default("USD"),
    version: integer("version").notNull().default(1),
    ...audit(),
  },
  (t) => [
    index("payments_receipt_idx").on(t.ledgerId, t.receiptId),
    uniqueIndex("payments_scope_idx").on(t.ledgerId, t.id),
    uniqueIndex("payments_transaction_idx").on(t.ledgerId, t.transactionId),
    index("payments_receivable_idx").on(t.ledgerId, t.receivableId, t.id),
    foreignKey({
      name: "payments_receivable_fk",
      columns: [t.ledgerId, t.receivableId],
      foreignColumns: [receivables.ledgerId, receivables.id],
    }),
    // A payment is always in its item's currency.
    foreignKey({
      name: "payments_receivable_currency_fk",
      columns: [t.ledgerId, t.receivableId, t.currency],
      foreignColumns: [
        receivables.ledgerId,
        receivables.id,
        receivables.currency,
      ],
    }),
    foreignKey({
      name: "payments_transaction_fk",
      columns: [t.ledgerId, t.transactionId],
      foreignColumns: [transactions.ledgerId, transactions.id],
    }),
    check(
      "payments_money_check",
      sql`${t.amount} between 1 and 9007199254740991 AND ${t.currency} ~ '^[A-Z]{3}$'`,
    ),
    check("payments_version_check", sql`${t.version} >= 1`),
  ],
);
export const receivableEvents = pgTable(
  "receivable_events",
  {
    id: primaryId(),
    ledgerId: uuid("ledger_id")
      .notNull()
      .references(() => ledgers.id),
    contactId: uuid("contact_id").notNull(),
    receivableId: uuid("receivable_id").notNull(),
    paymentId: uuid("payment_id"),
    transactionId: uuid("transaction_id"),
    actorId: uuid("actor_id")
      .notNull()
      .references(() => user.id),
    action: text("action").notNull(),
    receivableVersion: integer("receivable_version").notNull(),
    before: jsonb("before").$type<JsonValue>(),
    after: jsonb("after").$type<JsonValue>().notNull(),
    ...audit(),
  },
  (t) => [
    index("events_contact_idx").on(t.ledgerId, t.contactId, t.id),
    foreignKey({
      name: "events_contact_fk",
      columns: [t.ledgerId, t.contactId],
      foreignColumns: [contacts.ledgerId, contacts.id],
    }),
    foreignKey({
      name: "events_receivable_fk",
      columns: [t.ledgerId, t.receivableId],
      foreignColumns: [receivables.ledgerId, receivables.id],
    }),
    foreignKey({
      name: "events_payment_fk",
      columns: [t.ledgerId, t.paymentId],
      foreignColumns: [receivablePayments.ledgerId, receivablePayments.id],
    }),
    foreignKey({
      name: "events_transaction_fk",
      columns: [t.ledgerId, t.transactionId],
      foreignColumns: [transactions.ledgerId, transactions.id],
    }),
    check(
      "events_action_check",
      sql`${t.action} IN ('created','edited','deleted','restored','writtenOff','reopened','paymentCreated','paymentEdited','paymentDeleted','paymentRestored')`,
    ),
    check("events_version_check", sql`${t.receivableVersion} >= 1`),
    check(
      "events_snapshot_check",
      sql`octet_length(${t.after}::text) <= 65536 AND (${t.before} IS NULL OR octet_length(${t.before}::text) <= 65536)`,
    ),
  ],
);
