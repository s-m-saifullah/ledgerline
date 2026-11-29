import { describe, expect, it } from "vitest";
import { expectedVersionSchema, updateLedgerSchema } from "./contracts";
import { changePasswordSchema, updateMeSchema } from "./me";
import {
  createUserSchema,
  resetUserPasswordSchema,
  updateUserSchema,
} from "./users";

// A write body takes exactly the fields it names: an extra one is refused, never dropped without a word (API-C8).
const password = "a-long-enough-password";
const bodies = [
  [
    "updateLedgerSchema",
    updateLedgerSchema,
    { timeZone: "UTC", expectedVersion: 1 },
  ],
  ["updateMeSchema", updateMeSchema, { name: "Sam" }],
  [
    "changePasswordSchema",
    changePasswordSchema,
    {
      currentPassword: "old",
      newPassword: password,
      signOutOtherDevices: true,
    },
  ],
  [
    "createUserSchema",
    createUserSchema,
    { name: "Sam", email: "sam@example.com", temporaryPassword: password },
  ],
  ["updateUserSchema", updateUserSchema, { disabled: true }],
  [
    "resetUserPasswordSchema",
    resetUserPasswordSchema,
    { temporaryPassword: password },
  ],
  ["expectedVersionSchema", expectedVersionSchema, { expectedVersion: 1 }],
] as const;

describe("write bodies are strict", () => {
  for (const [name, schema, body] of bodies) {
    it(`${name} accepts its own fields and refuses an extra one`, () => {
      expect(schema.safeParse(body).success).toBe(true);
      expect(schema.safeParse({ ...body, isAdmin: true }).success).toBe(false);
    });
  }
});
