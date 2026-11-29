import { describe, expect, it } from "vitest";
import {
  type DatePreset,
  datePresets,
  presetOf,
  presetRange,
} from "./date-ranges";

// The Date range choices of the Transactions filters. Each answer is worked out by hand from the calendar.
type Case = [DatePreset, string, boolean, string, string];
const cases: Case[] = [
  // Today is 2026-11-29. A = the window ends today; B = whole calendar months before this one.
  ["thisMonth", "2026-11-29", true, "2026-11-01", "2026-11-30"],
  ["thisMonth", "2026-11-29", false, "2026-11-01", "2026-11-30"],
  ["previousMonth", "2026-11-29", true, "2026-10-01", "2026-10-31"],
  ["previousMonth", "2026-11-29", false, "2026-10-01", "2026-10-31"],
  ["last3Months", "2026-11-29", true, "2026-08-30", "2026-11-29"],
  ["last3Months", "2026-11-29", false, "2026-08-01", "2026-10-31"],
  ["last6Months", "2026-11-29", true, "2026-05-30", "2026-11-29"],
  ["last6Months", "2026-11-29", false, "2026-05-01", "2026-10-31"],
  ["lastYear", "2026-11-29", true, "2025-11-30", "2026-11-29"],
  ["lastYear", "2026-11-29", false, "2025-01-01", "2025-12-31"],
  // January: the earlier months and the year step back over the new year.
  ["thisMonth", "2026-01-15", true, "2026-01-01", "2026-01-31"],
  ["previousMonth", "2026-01-15", true, "2025-12-01", "2025-12-31"],
  ["last3Months", "2026-01-15", true, "2025-10-16", "2026-01-15"],
  ["last3Months", "2026-01-15", false, "2025-10-01", "2025-12-31"],
  ["last6Months", "2026-01-15", true, "2025-07-16", "2026-01-15"],
  ["last6Months", "2026-01-15", false, "2025-07-01", "2025-12-31"],
  ["lastYear", "2026-01-15", true, "2025-01-16", "2026-01-15"],
  ["lastYear", "2026-01-15", false, "2025-01-01", "2025-12-31"],
  // The end of a short month, and a start date that does not exist falls on the month's last day.
  ["thisMonth", "2027-02-10", true, "2027-02-01", "2027-02-28"],
  ["thisMonth", "2028-02-10", true, "2028-02-01", "2028-02-29"],
  // A century year is a leap year only when 400 divides it.
  ["thisMonth", "2100-02-10", true, "2100-02-01", "2100-02-28"],
  ["thisMonth", "2000-02-10", true, "2000-02-01", "2000-02-29"],
  // A window that starts on the first of January because it began on the last day of December.
  ["lastYear", "2027-12-31", true, "2027-01-01", "2027-12-31"],
  ["last3Months", "2026-05-31", true, "2026-03-01", "2026-05-31"],
  ["last6Months", "2028-03-31", true, "2027-10-01", "2028-03-31"],
  ["lastYear", "2028-02-29", true, "2027-03-01", "2028-02-29"],
  ["previousMonth", "2028-03-31", true, "2028-02-01", "2028-02-29"],
  ["previousMonth", "2026-03-31", false, "2026-02-01", "2026-02-28"],
  // The first and the last day of a month.
  ["thisMonth", "2026-12-31", true, "2026-12-01", "2026-12-31"],
  ["previousMonth", "2026-12-01", true, "2026-11-01", "2026-11-30"],
  ["last3Months", "2026-12-01", false, "2026-09-01", "2026-11-30"],
];

describe("presetRange", () => {
  for (const [preset, today, rolling, from, to] of cases) {
    it(`${preset} on ${today} (${rolling ? "ending today" : "calendar months"}) is ${from} to ${to}`, () => {
      expect(presetRange(preset, today, rolling)).toEqual({ from, to });
    });
  }
  it("never gives a backwards range", () => {
    for (const today of [
      "2026-01-31",
      "2026-03-31",
      "2028-02-29",
      "2026-12-31",
    ])
      for (const preset of datePresets)
        for (const rolling of [true, false]) {
          const { from, to } = presetRange(preset, today, rolling);
          expect(from <= to, `${preset} ${today} ${rolling}`).toBe(true);
        }
  });
});

describe("presetOf", () => {
  it("names the preset a range is, in either mode", () => {
    for (const [preset, today, rolling, from, to] of cases)
      expect(presetOf(from, to, today, rolling), `${preset} ${today}`).toBe(
        preset,
      );
  });
  it("is the mode's own: a calendar range is no preset while counting back from today, and the other way round", () => {
    expect(presetOf("2026-08-01", "2026-10-31", "2026-11-29", false)).toBe(
      "last3Months",
    );
    expect(presetOf("2026-08-01", "2026-10-31", "2026-11-29", true)).toBeNull();
    expect(presetOf("2026-08-30", "2026-11-29", "2026-11-29", true)).toBe(
      "last3Months",
    );
    expect(
      presetOf("2026-08-30", "2026-11-29", "2026-11-29", false),
    ).toBeNull();
  });
  it("is null for a range that is not exactly one, one date, no date or a backwards range", () => {
    expect(presetOf("2026-11-01", "2026-11-29", "2026-11-29", true)).toBeNull();
    expect(presetOf("2026-11-02", "2026-11-30", "2026-11-29", true)).toBeNull();
    expect(presetOf("2026-11-01", undefined, "2026-11-29", true)).toBeNull();
    expect(presetOf(undefined, "2026-11-30", "2026-11-29", true)).toBeNull();
    expect(presetOf(undefined, undefined, "2026-11-29", true)).toBeNull();
    expect(presetOf("2026-11-30", "2026-11-01", "2026-11-29", true)).toBeNull();
  });
  it("follows the day: last month's calendar month is this month's previous month", () => {
    expect(presetOf("2026-11-01", "2026-11-30", "2026-12-05", true)).toBe(
      "previousMonth",
    );
    expect(presetOf("2026-11-01", "2026-11-30", "2026-11-05", true)).toBe(
      "thisMonth",
    );
  });
  it("lists the presets in the order the dropdown shows them", () => {
    expect(datePresets).toEqual([
      "thisMonth",
      "previousMonth",
      "last3Months",
      "last6Months",
      "lastYear",
    ]);
  });
});
