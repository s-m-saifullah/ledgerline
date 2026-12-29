import { describe, expect, it } from "vitest";
import { transactionSearchSchema } from "./filters";

describe("amounts in the address", () => {
  const parse = (search: Record<string, unknown>) =>
    transactionSearchSchema.parse(search);

  it("are kept as typed decimals", () => {
    expect(parse({ minAmount: "12.50", maxAmount: "90" })).toEqual({
      minAmount: "12.50",
      maxAmount: "90",
    });
  });
  it("are read from a number too, as the router reads a bare one", () => {
    expect(parse({ minAmount: 50, maxAmount: 0.5 })).toEqual({
      minAmount: "50",
      maxAmount: "0.5",
    });
  });
  it("are dropped when they are not amounts, and nothing else is", () => {
    for (const bad of [-1, "abc", "", "1,000", true, null])
      expect(parse({ minAmount: bad, status: "pending" }), String(bad)).toEqual(
        { status: "pending" },
      );
  });
});
