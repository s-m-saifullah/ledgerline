import { expect, type Page, test } from "@playwright/test";
import { newId } from "../../packages/shared/src/index";
import { clientLink, closeSheet, openService } from "./client-actions";
import {
  connectLocalDatabase,
  createOwnerLedger,
  prepareBrowser,
} from "./ledger-setup";
import { signIn } from "./sign-in";

const { env, pool } = connectLocalDatabase("Client duplicate browser tests");
let ledgerId = "",
  accountId = "",
  incomeId = "",
  contactId = "";
const root = () => `/api/v1/ledgers/${ledgerId}`;
const headers = (page: Page) => ({
  origin: new URL(page.url()).origin,
  "idempotency-key": newId(),
});
const usd = (amount: number) => ({ amount, currency: "USD" });
test.beforeEach(async ({ page }, info) => {
  ledgerId = newId();
  accountId = newId();
  incomeId = newId();
  await createOwnerLedger(
    pool,
    env,
    ledgerId,
    `E2E client duplicate ledger ${info.project.name}`,
  );
  await pool.query(
    "insert into accounts(id,ledger_id,name,type,opening_balance) values($1,$2,'Checking','bank',1000)",
    [accountId, ledgerId],
  );
  await pool.query(
    "insert into categories(id,ledger_id,name,kind) values($1,$2,'Services','income')",
    [incomeId, ledgerId],
  );
  await prepareBrowser(page, info, {
    ledgerId,
    name: "Synthetic client duplicate ledger",
    forwarded: [60, 70],
  });
});
test.afterEach(async () => {
  const c = await pool.connect();
  try {
    await c.query("begin");
    await c.query(
      "update receivable_payments set deleted_at=now(),version=version+1 where ledger_id=$1 and deleted_at is null",
      [ledgerId],
    );
    await c.query(
      "update transactions t set deleted_at=p.deleted_at,version=p.version from receivable_payments p where p.ledger_id=$1 and t.ledger_id=p.ledger_id and t.id=p.transaction_id",
      [ledgerId],
    );
    await c.query(
      "update receivables set deleted_at=now(),written_off_at=null,written_off_amount=null,write_off_reason=null where ledger_id=$1",
      [ledgerId],
    );
    for (const table of [
      "contacts",
      "accounts",
      "categories",
      "ledger_members",
    ])
      await c.query(`update ${table} set deleted_at=now() where ledger_id=$1`, [
        ledgerId,
      ]);
    await c.query(
      "update ledgers set deleted_at=now() where id=$1 and name like 'E2E client duplicate ledger %'",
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

async function seed(page: Page, services: [string, string, number][]) {
  await signIn(page);
  const contact = await page.request.post(`${root()}/contacts`, {
    headers: headers(page),
    data: { name: "Sam" },
  });
  expect(contact.status()).toBe(201);
  contactId = (await contact.json()).id;
  const made: { id: string; version: number }[] = [];
  for (const [date, description, amount] of services) {
    const r = await page.request.post(`${root()}/receivables`, {
      headers: headers(page),
      data: {
        contactId,
        description,
        serviceDate: date,
        dueDate: null,
        amount: usd(amount),
      },
    });
    expect(r.status()).toBe(201);
    made.push(await r.json());
  }
  return made;
}
async function pay(
  page: Page,
  service: { id: string; version: number },
  amount: number,
  note: string,
) {
  const r = await page.request.post(
    `${root()}/receivables/${service.id}/payments`,
    {
      headers: headers(page),
      data: {
        amount: usd(amount),
        accountId,
        categoryId: incomeId,
        date: "2026-10-08",
        time: "14:00",
        note,
        expectedReceivableVersion: service.version,
      },
    },
  );
  expect(r.status()).toBe(201);
  return r.json();
}
async function openClient(page: Page) {
  await page.goto("/clients");
  await clientLink(page, "Sam").click();
  await expect(
    page.getByRole("heading", { name: "Sam", exact: true }),
  ).toBeVisible();
}
const rows = async (sql: string) =>
  (await pool.query(sql, [ledgerId])).rows as Record<string, unknown>[];

test("Duplicate service opens Log service filled in and saves a second service, leaving the first", async ({
  page,
}) => {
  await seed(page, [["2026-10-01", "Website work", 30000]]);
  await openClient(page);
  const sheet = await openService(page, "Website work");
  await sheet.getByRole("button", { name: "Duplicate service" }).click();
  const dialog = page.getByRole("dialog", { name: "Duplicate service" });
  await expect(dialog).toBeVisible();
  await expect(page.getByRole("dialog")).toHaveCount(1);
  await expect(dialog.getByLabel("Description")).toHaveValue("Website work");
  await expect(dialog.getByLabel("Service amount (USD)")).toHaveValue("");
  await expect(
    dialog.getByRole("textbox", { name: "Due date (Optional)", exact: true }),
  ).toHaveValue("");
  await dialog.getByLabel("Service amount (USD)").fill("250");
  await dialog.getByRole("button", { name: "Save service" }).click();
  await expect(page.getByText("Service saved.")).toBeVisible();
  const services = await rows(
    "select description, amount, service_date::text as service_date from receivables where ledger_id=$1 and deleted_at is null order by amount desc",
  );
  expect(services).toHaveLength(2);
  expect(services.map((s) => String(s.amount))).toEqual(["30000", "25000"]);
  expect(services[0]?.service_date).toBe("2026-10-01");
  expect(services[1]?.description).toBe("Website work");
  expect(services[1]?.service_date).not.toBe("2026-10-01");
});

test("Duplicate payment opens Record payment with the same account and category, and saves a second payment", async ({
  page,
}) => {
  const [svc] = await seed(page, [["2026-10-01", "Website work", 30000]]);
  await pay(page, svc as { id: string; version: number }, 10000, "Deposit");
  await openClient(page);
  const sheet = await openService(page, "Website work");
  await sheet.getByRole("button", { name: "Edit payment" }).click();
  await page.getByRole("button", { name: "Duplicate payment" }).click();
  const dialog = page.getByRole("dialog", { name: "Duplicate payment" });
  await expect(dialog).toBeVisible();
  await expect(page.getByRole("dialog")).toHaveCount(1);
  await expect(dialog.getByLabel("Payment amount (USD)")).toHaveValue("");
  await expect(dialog.getByLabel("Receiving account")).toHaveValue(accountId);
  await expect(dialog.getByLabel("Category for the payment")).toHaveValue(
    "Services",
  );
  await expect(dialog.getByLabel("Payment note")).toHaveValue("");
  await dialog.getByLabel("Payment amount (USD)").fill("50");
  await dialog.getByRole("button", { name: "Save payment" }).click();
  await expect(page.getByText("Payment saved.")).toBeVisible();
  const payments = await rows(
    "select p.amount, t.account_id, t.category_id, t.note from receivable_payments p join transactions t on t.id=p.transaction_id where p.ledger_id=$1 and p.deleted_at is null order by p.amount desc",
  );
  expect(payments).toHaveLength(2);
  expect(payments.map((p) => String(p.amount))).toEqual(["10000", "5000"]);
  expect(payments.every((p) => p.account_id === accountId)).toBe(true);
  expect(payments.every((p) => p.category_id === incomeId)).toBe(true);
  expect(payments[0]?.note).toBe("Deposit");
  expect(payments[1]?.note).toBeNull();
});

test("Duplicate receipt opens Record payment from the client filled in and saves a second receipt", async ({
  page,
}) => {
  await seed(page, [
    ["2026-09-01", "Logo", 20000],
    ["2026-09-15", "Site", 20000],
  ]);
  const preview = await page.request.get(
    `${root()}/contacts/${contactId}/receipt-preview?amount=10000&currency=USD`,
  );
  const shown = await preview.json();
  const made = await page.request.post(
    `${root()}/contacts/${contactId}/receipts`,
    {
      headers: headers(page),
      data: {
        amount: usd(10000),
        accountId,
        categoryId: incomeId,
        date: "2026-10-08",
        time: null,
        note: "First",
        expectedAllocations: shown.allocations.map(
          (a: {
            receivableId: string;
            version: number;
            applied: { amount: number };
          }) => ({
            receivableId: a.receivableId,
            expectedVersion: a.version,
            applied: a.applied.amount,
          }),
        ),
      },
    },
  );
  expect(made.status()).toBe(201);
  await openClient(page);
  const sheet = await openService(page, "Logo");
  await sheet.getByRole("button", { name: "Edit receipt" }).click();
  await page.getByRole("button", { name: "Duplicate receipt" }).click();
  const dialog = page.getByRole("dialog", { name: "Duplicate receipt" });
  await expect(dialog).toBeVisible();
  await expect(page.getByRole("dialog")).toHaveCount(1);
  await expect(dialog.getByLabel("Payment amount (USD)")).toHaveValue("");
  await expect(dialog.getByLabel("Receiving account")).toHaveValue(accountId);
  await expect(dialog.getByLabel("Category for the payment")).toHaveValue(
    "Services",
  );
  await expect(dialog.getByLabel("Payment note")).toHaveValue("");
  await dialog.getByLabel("Payment amount (USD)").fill("100");
  await expect(
    dialog.getByRole("button", { name: "Save payment" }),
  ).toBeEnabled();
  await dialog.getByRole("button", { name: "Save payment" }).click();
  await expect(
    page.getByText("Payment applied to the client's services."),
  ).toBeVisible();
  const payments = await rows(
    "select p.amount, t.note from receivable_payments p join transactions t on t.id=p.transaction_id where p.ledger_id=$1 and p.deleted_at is null order by p.created_at",
  );
  expect(payments.map((p) => String(p.amount))).toEqual(["10000", "10000"]);
  expect(payments.map((p) => p.note)).toEqual(["First", null]);
});

test("a payment that settled its service has no Duplicate, since nothing is left to record", async ({
  page,
}) => {
  const [svc] = await seed(page, [["2026-10-01", "Website work", 30000]]);
  await pay(page, svc as { id: string; version: number }, 30000, "All of it");
  await openClient(page);
  const sheet = await openService(page, "Website work");
  await sheet.getByRole("button", { name: "Edit payment" }).click();
  await expect(
    page.getByRole("dialog", { name: "Edit payment" }),
  ).toBeVisible();
  await expect(
    page.getByRole("button", { name: "Delete payment" }),
  ).toBeVisible();
  await expect(
    page.getByRole("button", { name: "Duplicate payment" }),
  ).toHaveCount(0);
  await closeSheet(page.getByRole("dialog", { name: "Edit payment" }));
});
