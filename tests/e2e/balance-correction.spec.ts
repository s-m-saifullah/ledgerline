import AxeBuilder from "@axe-core/playwright";
import { expect, type Page, test } from "@playwright/test";
import { newId } from "../../packages/shared/src/index";
import {
  connectLocalDatabase,
  createOwnerLedger,
  prepareBrowser,
} from "./ledger-setup";
import { signIn } from "./sign-in";
import { setTheme } from "./theme";

// ADR 0059: Update balance on an account, and the sheet of a saved balance correction.
const { env, pool } = connectLocalDatabase("Balance correction browser tests");
let ledgerId = "",
  accountId = "";
const root = () => `/api/v1/ledgers/${ledgerId}`;
const month = () => new Date().toISOString().slice(0, 7);
const home = async (page: Page) => {
  const response = await page.request.get(`${root()}/home?month=${month()}`);
  expect(response.status()).toBe(200);
  return response.json();
};
test.beforeEach(async ({ page }, info) => {
  ledgerId = newId();
  accountId = newId();
  await createOwnerLedger(
    pool,
    env,
    ledgerId,
    `E2E balance correction ledger ${info.project.name}`,
  );
  await pool.query(
    "insert into accounts(id,ledger_id,name,type,opening_balance) values($1,$2,'Checking','bank',100000)",
    [accountId, ledgerId],
  );
  await prepareBrowser(page, info, {
    ledgerId,
    name: "Synthetic balance correction ledger",
    forwarded: [80, 90],
  });
});
test.afterEach(async () => {
  const c = await pool.connect();
  try {
    await c.query("begin");
    for (const table of ["transactions", "accounts", "ledger_members"])
      await c.query(`update ${table} set deleted_at=now() where ledger_id=$1`, [
        ledgerId,
      ]);
    await c.query(
      "update ledgers set deleted_at=now() where id=$1 and name like 'E2E balance correction ledger %'",
      [ledgerId],
    );
    await c.query("commit");
  } catch (e) {
    await c.query("rollback");
    throw e;
  } finally {
    c.release();
  }
});
test.afterAll(async () => pool.end());

async function balance(page: Page) {
  const response = await page.request.get(`${root()}/accounts/${accountId}`);
  expect(response.status()).toBe(200);
  return (await response.json()).balance.amount as number;
}
async function openUpdateBalance(page: Page) {
  await page.goto("/accounts");
  await page.getByRole("button", { name: /Checking/ }).click();
  await page.getByRole("button", { name: "Update balance" }).click();
  const sheet = page.getByRole("dialog", { name: "Update balance" });
  await expect(sheet).toBeVisible();
  return sheet;
}

test("Update balance saves one correction for the difference and nothing else moves", async ({
  page,
}) => {
  await signIn(page);
  const before = (await home(page)).moneyIn.amount;
  const sheet = await openUpdateBalance(page);
  await expect(sheet.getByText("$1,000.00")).toBeVisible();
  await expect(sheet.getByRole("button", { name: "Save" })).toBeDisabled();
  await sheet.getByLabel("Balance now (USD)").fill("1042.50");
  await expect(sheet.getByText("+$42.50")).toBeVisible();
  await sheet.getByLabel("Note").fill("Counted the till");
  await sheet.getByRole("button", { name: "Save" }).click();
  await expect(page.getByText("Balance updated.")).toBeVisible();
  expect(await balance(page)).toBe(104250);
  const after = await home(page);
  expect(after.moneyIn.amount).toBe(before);
  expect(after.netWorth.amount).toBe(104250);
  await page.goto("/transactions");
  const row = page.locator("[id^=transaction-]").filter({
    hasText: "Balance correction",
  });
  await expect(row).toHaveCount(1);
  await expect(row).toContainText("+$42.50");
});

test("typing the balance Ledgerline already holds saves nothing", async ({
  page,
}) => {
  await signIn(page);
  const sheet = await openUpdateBalance(page);
  await sheet.getByLabel("Balance now (USD)").fill("1000");
  await expect(sheet.getByText("Already matches")).toBeVisible();
  await expect(sheet.getByRole("button", { name: "Save" })).toBeDisabled();
});

test("a saved correction opens its own sheet, can be changed, deleted and undone", async ({
  page,
}) => {
  await signIn(page);
  const sheet = await openUpdateBalance(page);
  await sheet.getByLabel("Balance now (USD)").fill("1100");
  await sheet.getByRole("button", { name: "Save" }).click();
  await expect(page.getByText("Balance updated.")).toBeVisible();
  await page.goto("/transactions");
  const row = page
    .locator("[id^=transaction-]")
    .filter({ hasText: "Balance correction" });
  await row.click();
  const edit = page.getByRole("dialog", { name: "Balance correction" });
  await expect(edit.getByLabel("Amount (USD)")).toHaveValue("100.00");
  await expect(page.getByRole("button", { name: /Duplicate/ })).toHaveCount(0);
  await edit.getByLabel("Amount (USD)").fill("25");
  await edit.getByRole("radio", { name: "Money taken off" }).click();
  await edit.getByRole("button", { name: "Save changes" }).click();
  await expect(page.getByText("Balance correction updated.")).toBeVisible();
  expect(await balance(page)).toBe(97500);
  await row.click();
  await page.getByRole("button", { name: "Delete balance correction" }).click();
  await page
    .getByRole("dialog", { name: "Delete this balance correction?" })
    .getByRole("button", { name: "Delete" })
    .click();
  await expect(page.getByText("Balance correction deleted.")).toBeVisible();
  expect(await balance(page)).toBe(100000);
  await page.getByRole("button", { name: "Undo" }).first().click();
  await expect(page.getByText("Deletion undone.")).toBeVisible();
  expect(await balance(page)).toBe(97500);
});

test("both sheets have no accessibility violations on a phone and a desktop, light and dark", async ({
  page,
}, info) => {
  test.skip(info.project.name !== "desktop");
  test.setTimeout(120000);
  await signIn(page);
  const found: string[] = [];
  const scan = async (scene: string) => {
    await page.waitForTimeout(300);
    const result = await new AxeBuilder({ page })
      .withTags([
        "wcag2a",
        "wcag2aa",
        "wcag21a",
        "wcag21aa",
        "wcag22aa",
        "best-practice",
      ])
      .analyze();
    for (const violation of result.violations)
      found.push(`${scene}: ${violation.id} (${violation.nodes.length})`);
  };
  let round = 0;
  for (const [width, theme] of [
    [390, "light"],
    [390, "dark"],
    [1280, "light"],
    [1280, "dark"],
  ] as const) {
    round += 1;
    await page.setViewportSize({ width, height: width < 600 ? 800 : 900 });
    await setTheme(page, theme);
    const sheet = await openUpdateBalance(page);
    // A different balance each round, so there is always a difference to save.
    await sheet
      .getByLabel("Balance now (USD)")
      .fill(String(1000 + round * 100));
    await scan(`update balance ${width} ${theme}`);
    await sheet.getByRole("button", { name: "Save" }).click();
    await expect(page.getByText("Balance updated.")).toBeVisible();
    await page.goto("/transactions");
    await page
      .locator("[id^=transaction-]")
      .filter({ hasText: "Balance correction" })
      .first()
      .click();
    await expect(
      page.getByRole("dialog", { name: "Balance correction" }),
    ).toBeVisible();
    await scan(`balance correction ${width} ${theme}`);
    await page.keyboard.press("Escape");
  }
  expect(found).toEqual([]);
});
