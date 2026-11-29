import { describe, expect, it } from "vitest";
import { z } from "zod";
import { accountListQuerySchema } from "./accounts";
import { categoryListQuerySchema } from "./categories";
import { pageFields, pageLimitSchema, pageOf, pageOfCursor } from "./contracts";
import { loanPeopleQuerySchema } from "./loans";
import {
  clientListQuerySchema,
  pageQuerySchema,
  receivableListQuerySchema,
} from "./receivables";
import { tagListQuerySchema } from "./tags";
import { transactionListQuerySchema } from "./transactions";

const id = "0190a7b0-0000-7000-8000-000000000001";

describe("page fields", () => {
  it("start after a cursor, take 1 to 100 rows and default to 50", () => {
    const query = z.object(pageFields());
    expect(query.parse({})).toEqual({ limit: 50 });
    expect(query.parse({ cursor: id, limit: "20" })).toEqual({
      cursor: id,
      limit: 20,
    });
    for (const limit of ["0", "101", "1.5", "x"])
      expect(query.safeParse({ limit }).success).toBe(false);
    expect(query.safeParse({ cursor: "not-an-id" }).success).toBe(false);
  });

  it("let a list choose its own default, and keep the same bounds", () => {
    expect(z.object(pageFields(100)).parse({}).limit).toBe(100);
    expect(pageLimitSchema(25).parse(undefined)).toBe(25);
    expect(pageLimitSchema(100).safeParse(101).success).toBe(false);
  });
});

describe("a page of rows", () => {
  it("holds the rows and the next cursor, or null on the last page", () => {
    const page = pageOf(z.string());
    expect(page.parse({ items: ["a"], nextCursor: id })).toEqual({
      items: ["a"],
      nextCursor: id,
    });
    expect(page.parse({ items: [], nextCursor: null }).nextCursor).toBeNull();
    expect(page.safeParse({ items: [], nextCursor: "x" }).success).toBe(false);
    expect(page.safeParse({ items: [] }).success).toBe(false);
  });

  it("takes another kind of cursor where a list needs one", () => {
    const page = pageOfCursor(z.string(), z.string().regex(/^\d+$/));
    expect(page.parse({ items: [], nextCursor: "42" }).nextCursor).toBe("42");
    expect(page.safeParse({ items: [], nextCursor: id }).success).toBe(false);
  });
});

describe("every paged list keeps the default it had", () => {
  it("is 50 rows, and 100 for tags", () => {
    for (const [name, schema] of [
      ["accounts", accountListQuerySchema],
      ["categories", categoryListQuerySchema],
      ["people with loans", loanPeopleQuerySchema],
      ["clients", clientListQuerySchema],
      ["services", receivableListQuerySchema],
      ["payments and events", pageQuerySchema],
      ["transactions", transactionListQuerySchema],
    ] as const)
      expect(schema.parse({}).limit, name).toBe(50);
    expect(tagListQuerySchema.parse({}).limit).toBe(100);
  });
});
