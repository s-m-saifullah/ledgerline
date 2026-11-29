DROP INDEX "categories_ledger_id_idx";--> statement-breakpoint
DROP INDEX "recurring_rules_ledger_idx";--> statement-breakpoint
CREATE INDEX "transactions_ledger_pending_idx" ON "transactions" USING btree ("ledger_id") WHERE "transactions"."status" = 'pending' AND "transactions"."deleted_at" IS NULL;--> statement-breakpoint
CREATE INDEX "transactions_ledger_updated_idx" ON "transactions" USING btree ("ledger_id","updated_at","id");