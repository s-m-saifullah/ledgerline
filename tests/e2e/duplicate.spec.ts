import { expect, test } from "@playwright/test";
import { newId } from "../../packages/shared/src/index";
import {
  connectLocalDatabase,
  createOwnerLedger,
  prepareBrowser,
} from "./ledger-setup";
import { signIn } from "./sign-in";

const { env, pool } = connectLocalDatabase("Duplicate browser tests");
let ledgerId = "",
  bankId = "",
  cashId = "",
  foodId = "",
  feesId = "",
  rowId = "";
const fixtures: string[] = [];
test.beforeEach(async ({ page }, testInfo) => {
  ledgerId = newId();
  bankId = newId();
  cashId = newId();
  foodId = newId();
  feesId = newId();
  rowId = newId();
  fixtures.push(ledgerId);
  await createOwnerLedger(
    pool,
    env,
    ledgerId,
    `E2E duplicate ledger ${testInfo.project.name}`,
  );
  for (const [id, name] of [
    [bankId, "Checking"],
    [cashId, "Cash"],
  ] as const)
    await pool.query(
      "INSERT INTO accounts (id,ledger_id,name,type,opening_balance) VALUES ($1,$2,$3,'bank',100000)",
      [id, ledgerId, name],
    );
  for (const [id, name] of [
    [foodId, "Food"],
    [feesId, "Bank fees"],
  ] as const)
    await pool.query(
      "INSERT INTO categories (id,ledger_id,name,kind) VALUES ($1,$2,$3,'expense')",
      [id, ledgerId, name],
    );
  await pool.query(
    "INSERT INTO transactions (id,ledger_id,account_id,category_id,kind,date,time,amount,base_amount,payee,note,status) VALUES ($1,$2,$3,$4,'expense','2026-10-07','14:30',-1234,-1234,'Corner Shop','weekly shop','pending')",
    [rowId, ledgerId, bankId, foodId],
  );
  await prepareBrowser(page, testInfo, {
    ledgerId,
    name: "Synthetic duplicate ledger",
    forwarded: [40, 160],
  });
});
test.afterEach(async () => {
  for (const id of fixtures) {
    for (const table of ["transactions", "accounts", "categories"])
      await pool.query(
        `UPDATE ${table} SET deleted_at=now(), updated_at=now() WHERE ledger_id=$1`,
        [id],
      );
    await pool.query(
      "UPDATE ledger_members SET deleted_at=now(), updated_at=now() WHERE ledger_id=$1",
      [id],
    );
    await pool.query(
      "UPDATE ledgers SET deleted_at=now(), updated_at=now() WHERE id=$1 AND name LIKE 'E2E duplicate ledger %'",
      [id],
    );
  }
  fixtures.length = 0;
});
test.afterAll(async () => {
  await pool.end();
});
const live = async () =>
  (
    await pool.query(
      "SELECT * FROM transactions WHERE ledger_id=$1 AND deleted_at IS NULL ORDER BY id",
      [ledgerId],
    )
  ).rows;

test("Duplicate on a transaction opens Add filled in and saves a new one, leaving the original", async ({
  page,
}) => {
  await signIn(page);
  await page.goto("/transactions");
  await page.locator(`#transaction-${rowId}`).click();
  await page.getByRole("button", { name: "Duplicate transaction" }).click();
  const sheet = page.getByRole("dialog", { name: "Duplicate transaction" });
  await expect(sheet).toBeVisible();
  await expect(page.getByRole("dialog")).toHaveCount(1);
  await expect(sheet.getByLabel("Payee", { exact: true })).toHaveValue(
    "Corner Shop",
  );
  await expect(sheet.getByLabel("Category", { exact: true })).toHaveValue(
    "Food",
  );
  await expect(sheet.getByLabel("Note", { exact: true })).toHaveValue("");
  await expect(sheet.getByLabel("Amount (USD)", { exact: true })).toHaveValue(
    "",
  );
  await expect(sheet.getByLabel("Amount (USD)", { exact: true })).toBeFocused();
  await sheet.getByLabel("Amount (USD)", { exact: true }).fill("7.25");
  await sheet.getByRole("button", { name: "Save transaction" }).click();
  await expect(page.getByText("Transaction saved.")).toBeVisible();
  const rows = await live();
  expect(rows).toHaveLength(2);
  const original = rows.find((row) => row.id === rowId);
  const copy = rows.find((row) => row.id !== rowId);
  expect(original).toMatchObject({
    amount: "-1234",
    note: "weekly shop",
    status: "pending",
    time: "14:30",
  });
  expect(copy).toMatchObject({
    account_id: bankId,
    category_id: foodId,
    payee: "Corner Shop",
    amount: "-725",
    note: null,
    time: null,
    status: "cleared",
  });
  expect(String(copy.date)).not.toContain("2026-10-07");
  // Undo removes only the copy.
  await page.getByRole("button", { name: "Undo" }).click();
  await expect.poll(async () => (await live()).length).toBe(1);
  expect((await live())[0]?.id).toBe(rowId);
});

test("Duplicate on a transfer copies both accounts and the fee, not the amount or note", async ({
  page,
}) => {
  await signIn(page);
  const origin = new URL(page.url()).origin;
  const made = await page.request.post(
    `/api/v1/ledgers/${ledgerId}/transfers`,
    {
      headers: { origin, "idempotency-key": newId() },
      data: {
        fromAccountId: bankId,
        toAccountId: cashId,
        amount: { amount: 5000, currency: "USD" },
        receivedAmount: { amount: 5000, currency: "USD" },
        date: "2026-10-08",
        note: "cash top-up",
        fee: { amount: { amount: 250, currency: "USD" }, categoryId: feesId },
      },
    },
  );
  expect(made.status()).toBe(201);
  await page.goto("/transactions");
  await page
    .locator("[id^=transaction-]")
    .filter({ hasText: "Checking → Cash" })
    .first()
    .click();
  await page.getByRole("button", { name: "Duplicate transfer" }).click();
  const sheet = page.getByRole("dialog", { name: "Duplicate transfer" });
  await expect(sheet).toBeVisible();
  await expect(page.getByRole("dialog")).toHaveCount(1);
  await expect(sheet.getByLabel("From account", { exact: true })).toHaveValue(
    bankId,
  );
  await expect(sheet.getByLabel("To account", { exact: true })).toHaveValue(
    cashId,
  );
  await expect(sheet.getByLabel("Fee (optional)", { exact: true })).toHaveValue(
    "2.50",
  );
  await expect(sheet.getByLabel("Note", { exact: true })).toHaveValue("");
  await expect(sheet.getByLabel("Amount (USD)", { exact: true })).toHaveValue(
    "",
  );
  await sheet.getByLabel("Amount (USD)", { exact: true }).fill("40");
  await sheet.getByRole("button", { name: "Save transfer" }).click();
  await expect(page.getByText("Transfer saved.")).toBeVisible();
  const rows = await live();
  // Two transfers of two legs each, and a fee expense for each.
  expect(rows.filter((row) => row.transfer_id)).toHaveLength(4);
  expect(rows.filter((row) => row.fee_transfer_id)).toHaveLength(2);
  const fees = rows
    .filter((row) => row.fee_transfer_id)
    .map((row) => [row.amount, row.category_id]);
  expect(fees).toEqual([
    ["-250", feesId],
    ["-250", feesId],
  ]);
  const amounts = rows
    .filter((row) => row.transfer_id && row.account_id === bankId)
    .map((row) => row.amount)
    .sort();
  expect(amounts).toEqual(["-4000", "-5000"]);
  expect(
    rows.filter((row) => row.transfer_id && row.note === "cash top-up"),
  ).toHaveLength(2);
});

test("a transfer's fee has no Duplicate", async ({ page }) => {
  await signIn(page);
  const origin = new URL(page.url()).origin;
  await page.request.post(`/api/v1/ledgers/${ledgerId}/transfers`, {
    headers: { origin, "idempotency-key": newId() },
    data: {
      fromAccountId: bankId,
      toAccountId: cashId,
      amount: { amount: 5000, currency: "USD" },
      receivedAmount: { amount: 5000, currency: "USD" },
      date: "2026-10-08",
      fee: { amount: { amount: 250, currency: "USD" }, categoryId: feesId },
    },
  });
  await page.goto("/transactions");
  await page
    .locator("[id^=transaction-]")
    .filter({ hasText: "Transfer fee" })
    .first()
    .click();
  await expect(
    page.getByRole("dialog", { name: "Edit transaction" }),
  ).toBeVisible();
  await expect(
    page.getByRole("button", { name: "Delete transaction" }),
  ).toBeVisible();
  await expect(
    page.getByRole("button", { name: "Duplicate transaction" }),
  ).toHaveCount(0);
});
