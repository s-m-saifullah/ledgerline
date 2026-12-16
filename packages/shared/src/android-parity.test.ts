import { readFileSync, writeFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import {
  convertMinor,
  deriveRate,
  invertRate,
  rateFromInverse,
} from "./currency";
import { datePresets, presetOf, presetRange } from "./date-ranges";
import { hourlyTotal, hoursToHundredths } from "./receivables";
import {
  firstOccurrenceOnOrAfter,
  occurrence,
  occurrencesBetween,
  type RecurringFrequency,
} from "./recurring";
import { hoursFromTyped, rateFromTyped } from "./typed";

/**
 * The phone's money maths is a Kotlin port of this package. The Android unit tests read two JSON files of cases, and this
 * test builds the same files from the code in this package and fails when they differ, so a change here cannot leave
 * the phone behind without a failing run (the unit job runs it; the Android job runs the files).
 *
 * The files are synthetic numbers only. A deliberate change is made visible with `pnpm parity:update`, which rewrites
 * them (the Android suite then runs against the new answers). Each file's inputs are fixed here or, for the two lists
 * the phone checks one by one (`derive` and `invert`), kept in the file itself while the answers are worked out again.
 */
const resources = "../../../apps/android/app/src/test/resources/";
const update = process.env.UPDATE_PARITY === "1";

function readFixture(name: string): Record<string, unknown> {
  return JSON.parse(
    readFileSync(new URL(resources + name, import.meta.url), "utf8"),
  );
}

/** Compares the committed file with what the code gives now; with UPDATE_PARITY=1 it writes the file instead. */
function expectFixture(name: string, built: Record<string, unknown>) {
  if (update) {
    writeFileSync(
      new URL(resources + name, import.meta.url),
      `${JSON.stringify(built, null, 1)}\n`,
    );
    return;
  }
  expect(
    built,
    `${name} is out of date with packages/shared. If the change is meant, run \`pnpm parity:update\` and review the diff.`,
  ).toEqual(readFixture(name));
}

/** A small deterministic generator, so a fixture is the same every run. */
function sequence(start: number) {
  let seed = start;
  const next = () => {
    seed = (seed * 1664525 + 1013904223) % 4294967296;
    return seed / 4294967296;
  };
  const digits = (n: number) =>
    Array.from({ length: n }, () => Math.floor(next() * 10)).join("");
  const pick = <T>(xs: T[]): T => xs[Math.floor(next() * xs.length)] as T;
  return { next, digits, pick };
}

function convertCase(amount: number, rate: string, from: string, to: string) {
  let result: number | string;
  try {
    result = convertMinor(amount, rate, from, to);
  } catch {
    result = "error";
  }
  return { amount, rate, from, to, result };
}

function rateParity(committed: Record<string, unknown>) {
  const { next, digits, pick } = sequence(20261111);
  const typed: string[] = [
    "122.5",
    "1",
    "0.5",
    "16300",
    "1.0869565217",
    "abc",
    "",
    " ",
    "0",
    "0.0",
    "0.00",
    "-1",
    "1e3",
    "12,5",
    " 122.5 ",
    "0.0000000001",
    "0.00000001",
    "0.000001",
    "1.12345678901",
    "00122.5",
    "122.",
    ".5",
    "100000",
    "0.001",
    "7.123456789",
    "9999999999",
    "99999999999",
    "10000000000",
    "152.1",
    "0.92",
    "1.086957",
    "3.14159265358979",
    "50000000",
    "0.00000000001",
  ];
  for (let i = 0; i < 60; i++) {
    const whole = digits(1 + Math.floor(next() * 10)).replace(/^0+(?=\d)/, "");
    const decimals = Math.floor(next() * 11);
    typed.push(decimals ? `${whole}.${digits(decimals)}` : whole);
  }
  const fromInverse = typed.map((text) => ({
    text,
    rate: rateFromInverse(text),
  }));

  // What a person types in the rate box (WP-15): ".8" and "8." are read as meant; everything else as before.
  const typedExtras = [
    ".8",
    "8.",
    " .05 ",
    ".",
    "0.",
    ".0",
    " 0. ",
    "..5",
    "5..",
    "1.2.3",
    "-.8",
    "+.8",
    ".8.",
    "8 .",
    "0.8",
    "08.",
    ".00000000001",
    ".5000000000",
    "12345678901.",
    "99999999999.",
    "122.5",
    "",
  ];
  const fromTyped = [...typed, ...typedExtras].map((text) => ({
    text,
    rate: rateFromTyped(text),
  }));

  const currencies = ["USD", "EUR", "GBP", "JPY", "BHD", "BDT"];
  const rates = [
    "1",
    "0.92",
    "1.0869565217",
    "0.0065746219",
    "122.5",
    "0.0000000001",
    "9999999999.9999999999",
    "0.5",
    "2",
    "1.2658227848",
  ];
  const amounts = [
    1, 2, 99, 100, 101, 12345, 99999, 1_000_000, 123_456_789,
    9_007_199_254_740_991, -1, -250, -123456,
  ];
  const convert: object[] = [];
  for (const amount of amounts)
    for (const rate of rates)
      convert.push(
        convertCase(amount, rate, pick(currencies), pick(currencies)),
      );
  for (let i = 0; i < 80; i++) {
    const amount =
      Math.floor(next() * 10 ** (1 + Math.floor(next() * 11))) *
      (next() < 0.1 ? -1 : 1);
    const rate =
      `${Math.floor(next() * 1000)}.${digits(Math.floor(next() * 11) % 11)}`.replace(
        /\.$/,
        "",
      );
    convert.push(convertCase(amount, rate, pick(currencies), pick(currencies)));
  }

  // The two lists the phone checks one case at a time: their inputs stay in the file, the answers are worked out again.
  const derive = (
    committed.derive as { base: number; amount: number; code: string }[]
  ).map(({ base, amount, code }) => ({
    base,
    amount,
    code,
    rate: deriveRate(base, amount, code, "USD"),
  }));
  const invert = (committed.invert as { rate: string }[]).map(({ rate }) => ({
    rate,
    inverted: invertRate(rate),
  }));

  return {
    note: "Generated from packages/shared/src/currency.ts (deriveRate with base USD, invertRate, rateFromInverse, convertMinor) and typed.ts (rateFromTyped) by android-parity.test.ts; synthetic numbers.",
    derive,
    invert,
    fromInverse,
    convert,
    fromTyped,
  };
}

function hourlyParity() {
  const { next, digits } = sequence(20261112);
  const typed: string[] = [
    "3.5",
    "0.25",
    "1",
    "0",
    "0.0",
    "0.00",
    "0.01",
    "00.5",
    "9999.99",
    "10000",
    "10000.5",
    "1.234",
    "-1",
    "abc",
    "",
    " ",
    " 2.5 ",
    "2.",
    ".5",
    "1,5",
    "1e2",
    "12345",
    "0.1",
    "7.05",
    "100",
    "99.9",
    "1.50",
    "01",
    "0001.5",
  ];
  for (let i = 0; i < 60; i++) {
    const whole = digits(1 + Math.floor(next() * 5));
    const decimals = Math.floor(next() * 4);
    typed.push(decimals ? `${whole}.${digits(decimals)}` : whole);
  }
  const hours = typed.map((text) => ({
    text,
    hundredths: hoursToHundredths(text),
  }));

  // What a person types in the hours box (WP-15): ".5" and "3." are read as meant. A comma as the point ("1,5") is read
  // on the phone only, so it is left out of what the two are compared on.
  const typedExtras = [
    ".5",
    ".25",
    "3.",
    "3.5",
    " .5 ",
    ".",
    "",
    "0.",
    ".0",
    ".00",
    ".001",
    ".999",
    "9999.",
    "10000.",
    "1.2.3",
    "..5",
    "-.5",
  ];
  const hoursTyped = [
    ...typed.filter((text) => !text.includes(",")),
    ...typedExtras,
  ].map((text) => ({
    text,
    hundredths: hoursFromTyped(text),
  }));

  const rates = [
    1, 2, 99, 100, 4000, 4050, 12345, 999999, 1_000_000_000,
    9_007_199_254_740_991, 1234567890123,
  ];
  const counts = [1, 2, 25, 50, 100, 350, 999999, 1_000_000];
  const total: object[] = [];
  for (const rate of rates)
    for (const hundredths of counts)
      total.push({ rate, hundredths, total: hourlyTotal(rate, hundredths) });
  for (let i = 0; i < 80; i++) {
    const rate = Math.floor(next() * 10 ** (1 + Math.floor(next() * 14))) + 1;
    const hundredths =
      Math.floor(next() * 10 ** (1 + Math.floor(next() * 6))) + 1;
    total.push({ rate, hundredths, total: hourlyTotal(rate, hundredths) });
  }
  return {
    note: "Generated from packages/shared/src/receivables.ts (hoursToHundredths, hourlyTotal) and typed.ts (hoursFromTyped) by android-parity.test.ts; synthetic numbers.",
    hours,
    hoursTyped,
    total,
  };
}

/**
 * The Transactions Date range (date-ranges.ts): what each named range is on a day, in both modes (counting back from
 * today, or whole calendar months), and which named range a pair of dates is. Days are fixed ones that matter (a month's
 * first and last day, leap days, the century years, the turn of the year) and a seeded spread of the rest.
 */
function dateRangeParity() {
  const { next } = sequence(20261129);
  const today = new Set<string>([
    "2026-11-29",
    "2026-01-15",
    "2026-12-31",
    "2026-12-01",
    "2027-02-10",
    "2028-02-10",
    "2028-02-29",
    "2028-03-31",
    "2026-05-31",
    "2026-03-31",
    "2026-01-31",
    "2026-10-31",
    "2025-08-31",
    "2100-02-10",
    "2000-02-10",
    "2024-02-29",
    "2027-12-31",
  ]);
  const fixed = new Set(today);
  while (today.size < 40) {
    const year = 2015 + Math.floor(next() * 25);
    const month = 1 + Math.floor(next() * 12);
    const day = 1 + Math.floor(next() * 31);
    const date = new Date(Date.UTC(year, month - 1, day));
    if (date.getUTCMonth() === month - 1)
      today.add(date.toISOString().slice(0, 10));
  }
  const days = [...today].sort();
  const ranges = days.flatMap((day) =>
    datePresets.flatMap((preset) =>
      [true, false].map((rolling) => ({
        today: day,
        rolling,
        preset,
        ...presetRange(preset, day, rolling),
      })),
    ),
  );
  const names = days.flatMap((day) =>
    datePresets.flatMap((preset) =>
      [true, false].flatMap((rolling) => {
        const own = presetRange(preset, day, rolling);
        const other = presetRange(preset, day, !rolling);
        const ask = (from: string | null, to: string | null) => ({
          today: day,
          rolling,
          from,
          to,
          preset: presetOf(from ?? undefined, to ?? undefined, day, rolling),
        });
        // The range itself, the other mode's range, a range with one end, and a backwards one on the fixed days.
        return [
          ask(own.from, own.to),
          ask(other.from, other.to),
          ask(own.from, null),
          ...(fixed.has(day) ? [ask(own.to, own.from), ask(null, own.to)] : []),
        ];
      }),
    ),
  );
  return {
    note: "Generated from packages/shared/src/date-ranges.ts (presetRange, presetOf) by android-parity.test.ts; synthetic days.",
    ranges,
    names,
  };
}

/**
 * The recurring schedule's calendar arithmetic (`recurring.ts`): the nth occurrence of a schedule, the first one on or after a
 * date, and the occurrences between two dates. Starts on the 29th to 31st, a leap day and the end of a year are in on purpose
 * (a day a month lacks clamps to its last day and the schedule never drifts); the ends of the range (year 9999) give `null`.
 */
function scheduleParity() {
  const frequencies: RecurringFrequency[] = ["day", "week", "month", "year"];
  const starts = [
    "2026-01-01",
    "2026-01-29",
    "2026-01-30",
    "2026-01-31",
    "2024-02-29",
    "2026-12-31",
    "2026-10-11",
    "9998-12-31",
  ];
  const intervals = [1, 2, 12, 365];
  const indexes = [0, 1, 2, 11, 12, 13, 100];
  const occurrences: {
    frequency: string;
    interval: number;
    startDate: string;
    n: number;
    date: string | null;
  }[] = [];
  const first: {
    frequency: string;
    interval: number;
    startDate: string;
    from: string;
    result: { index: number; date: string } | null;
  }[] = [];
  const between: {
    frequency: string;
    interval: number;
    startDate: string;
    from: string;
    to: string;
    limit: number;
    dates: string[];
  }[] = [];
  const probes = [
    "2026-01-01",
    "2026-02-01",
    "2026-10-11",
    "2027-02-28",
    "2028-02-29",
    "2030-06-15",
    "9999-12-31",
  ];
  for (const frequency of frequencies) {
    for (const interval of intervals) {
      for (const startDate of starts) {
        const schedule = { frequency, interval, startDate };
        for (const n of indexes)
          occurrences.push({
            frequency,
            interval,
            startDate,
            n,
            date: occurrence(schedule, n),
          });
        for (const from of probes) {
          first.push({
            frequency,
            interval,
            startDate,
            from,
            result: firstOccurrenceOnOrAfter(schedule, from),
          });
          between.push({
            frequency,
            interval,
            startDate,
            from,
            to: "2027-12-31",
            limit: 5,
            dates: occurrencesBetween(schedule, from, "2027-12-31", 5),
          });
        }
      }
    }
  }
  return { occurrences, first, between };
}

describe("the phone's fixtures follow the shared code", () => {
  it("schedule-parity.json holds what recurring.ts gives", () => {
    expectFixture("schedule-parity.json", scheduleParity());
  });

  it("the schedule cases include dates that clamp, run past year 9999 and have none on or after", () => {
    const schedule = scheduleParity();
    expect(schedule.occurrences.some((c) => c.date === null)).toBe(true);
    expect(schedule.occurrences.some((c) => c.date?.endsWith("-28"))).toBe(
      true,
    );
    expect(schedule.occurrences.some((c) => c.date?.endsWith("-29"))).toBe(
      true,
    );
    expect(schedule.first.some((c) => c.result === null)).toBe(true);
    expect(schedule.first.some((c) => c.result !== null)).toBe(true);
    expect(schedule.between.some((c) => c.dates.length === 0)).toBe(true);
    expect(schedule.between.some((c) => c.dates.length === 5)).toBe(true);
  });

  it("rate-parity.json holds what currency.ts and typed.ts give", () => {
    expectFixture(
      "rate-parity.json",
      rateParity(readFixture("rate-parity.json")),
    );
  });

  it("hourly-parity.json holds what receivables.ts and typed.ts give", () => {
    expectFixture("hourly-parity.json", hourlyParity());
  });

  it("date-range-parity.json holds what date-ranges.ts gives", () => {
    expectFixture("date-range-parity.json", dateRangeParity());
  });

  it("the date range cases include every named range, both modes, and names and refusals", () => {
    const dates = dateRangeParity();
    expect(new Set(dates.ranges.map((c) => c.preset)).size).toBe(5);
    expect(dates.ranges.some((c) => c.rolling)).toBe(true);
    expect(dates.ranges.some((c) => !c.rolling)).toBe(true);
    expect(dates.names.some((c) => c.preset === null)).toBe(true);
    expect(dates.names.some((c) => c.preset !== null)).toBe(true);
    expect(new Set(dates.names.map((c) => c.preset)).size).toBe(6);
  });

  it("the cases include answers and refusals, so neither side can pass by returning one kind", () => {
    const rates = rateParity(readFixture("rate-parity.json"));
    expect(rates.fromInverse.some((c) => c.rate === null)).toBe(true);
    expect(rates.fromInverse.some((c) => c.rate !== null)).toBe(true);
    expect(rates.fromTyped.some((c) => c.rate === null)).toBe(true);
    expect(
      rates.convert.some((c) => (c as { result: unknown }).result === "error"),
    ).toBe(true);
    const hourly = hourlyParity();
    expect(hourly.hours.some((c) => c.hundredths === null)).toBe(true);
    expect(hourly.hoursTyped.some((c) => c.hundredths !== null)).toBe(true);
    expect(
      hourly.total.some((c) => (c as { total: unknown }).total === null),
    ).toBe(true);
  });
});
