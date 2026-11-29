/**
 * The named date ranges of the Transactions filters (Date range: This month, Previous month, Last 3 months, Last 6 months,
 * Last year). Plain calendar-date text in and out ("YYYY-MM-DD", no time zone, so no clock can move a day), worked out
 * by integer arithmetic. `rolling` says how the "Last" ranges count: true (the default setting) is a window that ends
 * today, false is whole calendar months before this one. The phone has the same rules in Kotlin and is pinned to this
 * file's answers by a JSON file.
 */
export const datePresets = [
  "thisMonth",
  "previousMonth",
  "last3Months",
  "last6Months",
  "lastYear",
] as const;
export type DatePreset = (typeof datePresets)[number];
export type DateRange = { from: string; to: string };

const pad = (value: number, width: number) =>
  String(value).padStart(width, "0");
const format = (year: number, month: number, day: number) =>
  `${pad(year, 4)}-${pad(month, 2)}-${pad(day, 2)}`;
const parts = (date: string) => {
  const [year = 0, month = 1, day = 1] = date.split("-").map(Number);
  return { year, month, day };
};
const isLeap = (year: number) =>
  (year % 4 === 0 && year % 100 !== 0) || year % 400 === 0;
const daysIn = (year: number, month: number) =>
  month === 2
    ? isLeap(year)
      ? 29
      : 28
    : [4, 6, 9, 11].includes(month)
      ? 30
      : 31;
/** A month counted from year 0, so whole months can be added and taken away by integer math. */
const indexOf = (year: number, month: number) => year * 12 + (month - 1);
const monthOf = (index: number) => ({
  year: Math.floor(index / 12),
  month: (index % 12) + 1,
});
const wholeMonth = (index: number): DateRange => {
  const { year, month } = monthOf(index);
  return {
    from: format(year, month, 1),
    to: format(year, month, daysIn(year, month)),
  };
};
/** The date this many months earlier; a day the earlier month does not have falls on its last day. */
const monthsBack = (date: string, months: number) => {
  const { year, month, day } = parts(date);
  const earlier = monthOf(indexOf(year, month) - months);
  return format(
    earlier.year,
    earlier.month,
    Math.min(day, daysIn(earlier.year, earlier.month)),
  );
};
const nextDay = (date: string) => {
  const { year, month, day } = parts(date);
  if (day < daysIn(year, month)) return format(year, month, day + 1);
  return month === 12 ? format(year + 1, 1, 1) : format(year, month + 1, 1);
};

/** The dates a named range stands for on `today`. */
export function presetRange(
  preset: DatePreset,
  today: string,
  rolling: boolean,
): DateRange {
  const { year, month } = parts(today);
  const thisMonth = indexOf(year, month);
  if (preset === "thisMonth") return wholeMonth(thisMonth);
  if (preset === "previousMonth") return wholeMonth(thisMonth - 1);
  const months =
    preset === "last3Months" ? 3 : preset === "last6Months" ? 6 : 12;
  if (rolling) return { from: nextDay(monthsBack(today, months)), to: today };
  if (preset === "lastYear")
    return { from: format(year - 1, 1, 1), to: format(year - 1, 12, 31) };
  return {
    from: wholeMonth(thisMonth - months).from,
    to: wholeMonth(thisMonth - 1).to,
  };
}

/** The named range these two dates are exactly, or null (one end, no ends, a backwards range or any other range). */
export function presetOf(
  from: string | undefined,
  to: string | undefined,
  today: string,
  rolling: boolean,
): DatePreset | null {
  if (!from || !to) return null;
  return (
    datePresets.find((preset) => {
      const range = presetRange(preset, today, rolling);
      return range.from === from && range.to === to;
    }) ?? null
  );
}
