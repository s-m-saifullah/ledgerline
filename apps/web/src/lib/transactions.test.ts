import { beforeEach, describe, expect, it, vi } from "vitest";
import { api } from "./api";
import { getTransactions, getTransactionTotals } from "./transactions";

vi.mock("./api", () => ({ api: vi.fn() }));

beforeEach(() => vi.mocked(api).mockReset());

describe("getTransactions", () => {
  it("sends the filters that are set, the page size and the cursor", async () => {
    vi.mocked(api).mockResolvedValue({ items: [], nextCursor: null });
    await getTransactions(
      "l1",
      { kind: "expense", text: "", includeSubcategories: true },
      "2026-10-05_x",
    );
    const url = String(vi.mocked(api).mock.calls[0]?.[0]);
    expect(url.startsWith("/ledgers/l1/transactions?")).toBe(true);
    const query = new URLSearchParams(url.split("?")[1]);
    expect(Object.fromEntries(query)).toEqual({
      limit: "50",
      kind: "expense",
      includeSubcategories: "true",
      cursor: "2026-10-05_x",
    });
  });
});

describe("getTransactionTotals", () => {
  const row = {
    currency: "USD",
    moneyIn: { amount: 100, currency: "USD" },
    moneyOut: { amount: -40, currency: "USD" },
    net: { amount: 60, currency: "USD" },
    count: 2,
  };

  it("asks the totals route with the same filters, and neither a page size nor a cursor", async () => {
    vi.mocked(api).mockResolvedValue({ totals: [row] });
    await getTransactionTotals(
      "l1",
      { accountId: "a1", kind: "transfer", text: undefined, status: "" },
      new AbortController().signal,
    );
    const [url, options] = vi.mocked(api).mock.calls[0] as [string, object];
    expect(url.startsWith("/ledgers/l1/transactions/totals?")).toBe(true);
    expect(Object.fromEntries(new URLSearchParams(url.split("?")[1]))).toEqual({
      accountId: "a1",
      kind: "transfer",
    });
    expect(options).toHaveProperty("signal");
  });

  it("returns one row per currency, and refuses an answer that is not the contract", async () => {
    vi.mocked(api).mockResolvedValueOnce({ totals: [row] });
    expect(await getTransactionTotals("l1", {})).toEqual([row]);
    vi.mocked(api).mockResolvedValueOnce({ totals: [{ currency: "USD" }] });
    await expect(getTransactionTotals("l1", {})).rejects.toThrow();
  });
});
