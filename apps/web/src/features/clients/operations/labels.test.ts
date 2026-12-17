import type {
  Contact,
  Receipt,
  Receivable,
  ReceivablePayment,
} from "@ledgerline/shared";
import { describe, expect, it } from "vitest";
import {
  dialogDescription,
  dialogInitialFocus,
  dialogTitle,
  submitLabel,
} from "./labels";
import type { ClientOperation } from "./types";

const sam = { id: "c", name: "Sam" } as unknown as Contact;
const s = { id: "s" } as unknown as Receivable;
const p = { id: "p" } as unknown as ReceivablePayment;
const r = { id: "r" } as unknown as Receipt;

describe("the sheet of a copy", () => {
  const ops: Record<string, ClientOperation> = {
    service: { kind: "service", client: sam, from: s },
    payment: { kind: "payment", service: s, from: p },
    receipt: { kind: "receipt", client: sam, from: r },
  };
  it("is titled Duplicate service, payment or receipt", () => {
    expect(dialogTitle(ops.service ?? null)).toBe("Duplicate service");
    expect(dialogTitle(ops.payment ?? null)).toBe("Duplicate payment");
    expect(dialogTitle(ops.receipt ?? null)).toBe("Duplicate receipt");
  });
  it("keeps the titles of the ordinary sheets", () => {
    expect(dialogTitle({ kind: "service", client: sam })).toBe("Log service");
    expect(dialogTitle({ kind: "service", client: sam, service: s })).toBe(
      "Edit service",
    );
    expect(dialogTitle({ kind: "payment", service: s })).toBe("Record payment");
    expect(dialogTitle({ kind: "payment", service: s, payment: p })).toBe(
      "Edit payment",
    );
    expect(dialogTitle({ kind: "receipt", client: sam })).toBe(
      "Record payment from Sam",
    );
    expect(dialogTitle({ kind: "receipt", client: sam, receipt: r })).toBe(
      "Edit receipt",
    );
  });
  it("says what the ordinary new record says and saves with the same word", () => {
    expect(dialogDescription(ops.payment ?? null)).toBe(
      "Record only money actually received. This creates one linked income transaction.",
    );
    expect(dialogDescription(ops.receipt ?? null)).toMatch(
      /^Record money received/,
    );
    expect(dialogDescription(ops.service ?? null)).toMatch(
      /^Logging a service/,
    );
    expect(submitLabel(ops.payment as ClientOperation)).toBe("Save payment");
    expect(submitLabel(ops.receipt as ClientOperation)).toBe("Save payment");
    expect(submitLabel(ops.service as ClientOperation)).toBe("Save service");
  });
  it("opens on the box to type in", () => {
    expect(dialogInitialFocus(ops.service ?? null, false)).toBe(
      "client-description",
    );
    expect(dialogInitialFocus(ops.payment ?? null, false)).toBe(
      "client-amount",
    );
    expect(dialogInitialFocus(ops.receipt ?? null, false)).toBe(
      "client-amount",
    );
  });
});
