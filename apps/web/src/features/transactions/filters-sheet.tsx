import {
  amountsInOrder,
  type DatePreset,
  datePresets,
  presetOf,
  presetRange,
} from "@ledgerline/shared";
import { SegmentedControl } from "@ledgerline/ui";
import { useContext, useEffect, useRef, useState } from "react";
import { AmountInput } from "../../components/amount-input";
import {
  type ComboCreate,
  ComboField,
  type ComboOption,
} from "../../components/combo-field";
import { DateTimeInput } from "../../components/date-time-input";
import { NativeSelect } from "../../components/native-select";
import { Overlay } from "../../components/overlay";
import { typedBound } from "../../lib/amount-input";
import { DateRangeContext } from "../../lib/preferences";
import { localToday } from "../../lib/time";
import type { TransactionFilters } from "./filters";
import { type SheetFilters, sheetFilters } from "./list-model";
import { amountsMessage, isBackwards, rangeMessage } from "./range-problems";

/** How long a typed amount waits after the last key before it applies, as the search does. */
const AMOUNT_PAUSE_MS = 400;

type StatusChoice = "all" | "cleared" | "pending";
type RangeChoice = "any" | DatePreset | "custom";

const presetLabels: Record<DatePreset, string> = {
  thisMonth: "This month",
  previousMonth: "Previous month",
  last3Months: "Last 3 months",
  last6Months: "Last 6 months",
  lastYear: "Last year",
};
const rangeOptions: { value: RangeChoice; label: string }[] = [
  { value: "any", label: "Any date" },
  ...datePresets.map((preset) => ({
    value: preset,
    label: presetLabels[preset],
  })),
  { value: "custom", label: "Custom" },
];

/**
 * The filters that do not apply as you type in the search: account, category, tag, amounts, dates and status. Each
 * change applies at once (a typed amount after a pause; there is no Apply button), so the list behind the sheet
 * follows; Done closes it.
 */
export function FiltersSheet({
  open,
  applied,
  accounts,
  categories,
  tags,
  categoryHasChildren,
  createCategories,
  createTags,
  onChange,
  onDismiss,
}: {
  open: boolean;
  applied: TransactionFilters;
  accounts: ComboOption[];
  categories: ComboOption[];
  tags: ComboOption[];
  categoryHasChildren: (id: string) => boolean;
  /** Ways to make a category or a tag from what was typed; empty for someone who cannot add them. */
  createCategories: ComboCreate[];
  createTags: ComboCreate[];
  onChange: (next: SheetFilters) => void;
  onDismiss: () => void;
}) {
  const current = sheetFilters(applied);
  // A date is typed or picked in its own box; it applies once it is a whole date (or emptied) and the range
  // is not backwards. The boxes follow the address when something else changes the filters.
  const [dates, setDates] = useState({
    from: current.from ?? "",
    to: current.to ?? "",
  });
  const [seen, setSeen] = useState({
    from: current.from ?? "",
    to: current.to ?? "",
  });
  if (seen.from !== (current.from ?? "") || seen.to !== (current.to ?? "")) {
    const next = { from: current.from ?? "", to: current.to ?? "" };
    setSeen(next);
    setDates(next);
  }
  // The amount boxes keep what was typed ("8." stays "8.") and apply after a pause. The sheet stays mounted when it
  // is shut, so closing it at once loses nothing.
  const [amounts, setAmounts] = useState({
    min: current.minAmount ?? "",
    max: current.maxAmount ?? "",
  });
  const [seenAmounts, setSeenAmounts] = useState({
    min: current.minAmount,
    max: current.maxAmount,
  });
  if (
    seenAmounts.min !== current.minAmount ||
    seenAmounts.max !== current.maxAmount
  ) {
    setSeenAmounts({ min: current.minAmount, max: current.maxAmount });
    // Only a box whose own amount is not what the address now holds is rewritten.
    const follow = (typed: string, held: string | undefined) =>
      typedBound(typed) === held ? typed : (held ?? "");
    setAmounts({
      min: follow(amounts.min, current.minAmount),
      max: follow(amounts.max, current.maxAmount),
    });
  }
  const minAmount = typedBound(amounts.min);
  const maxAmount = typedBound(amounts.max);
  const amountsOk = amountsInOrder({ minAmount, maxAmount });
  const amountsWaiting =
    minAmount !== current.minAmount || maxAmount !== current.maxAmount;
  // Read when the pause ends, so a filter chosen meanwhile is kept and a redraw does not restart the pause.
  const applyAmounts = useRef(() => {});
  applyAmounts.current = () => {
    const next: SheetFilters = { ...current };
    delete next.minAmount;
    delete next.maxAmount;
    if (minAmount !== undefined) next.minAmount = minAmount;
    if (maxAmount !== undefined) next.maxAmount = maxAmount;
    onChange(next);
  };
  // biome-ignore lint/correctness/useExhaustiveDependencies: each new amount restarts the pause.
  useEffect(() => {
    if (!amountsWaiting || !amountsOk) return;
    const timer = setTimeout(() => applyAmounts.current(), AMOUNT_PAUSE_MS);
    return () => clearTimeout(timer);
  }, [minAmount, maxAmount, amountsWaiting, amountsOk]);
  const change = (key: keyof SheetFilters, value: string) => {
    const next = { ...current };
    if (value) Object.assign(next, { [key]: value });
    else delete next[key];
    onChange(next);
  };
  const setDate = (key: "from" | "to", value: string) => {
    const nextDates = { ...dates, [key]: value };
    setDates(nextDates);
    const next: SheetFilters = { ...current };
    if (nextDates.from) next.from = nextDates.from;
    else delete next.from;
    if (nextDates.to) next.to = nextDates.to;
    else delete next.to;
    if (!isBackwards(next)) onChange(next);
  };
  const backwards = !!dates.from && !!dates.to && dates.from > dates.to;
  // The choice shown is worked out from the dates themselves (so a range in the address, or one set elsewhere, is named
  // too), except that Custom stays while it was chosen: its boxes are for typing, whatever the dates come to.
  const { rolling } = useContext(DateRangeContext);
  const [customChosen, setCustomChosen] = useState(false);
  const range: RangeChoice = customChosen
    ? "custom"
    : (presetOf(current.from, current.to, localToday(), rolling) ??
      (current.from || current.to ? "custom" : "any"));
  const chooseRange = (choice: RangeChoice) => {
    setCustomChosen(choice === "custom");
    if (choice === "custom") return;
    const next: SheetFilters = { ...current };
    delete next.from;
    delete next.to;
    if (choice !== "any")
      Object.assign(next, presetRange(choice, localToday(), rolling));
    onChange(next);
  };
  return (
    <Overlay
      open={open}
      title="Filters"
      cancelLabel="Close"
      busy={false}
      onDismiss={onDismiss}
      returnFocusId="open-filters"
      fallbackFocusId="main-content"
      action={
        <button
          type="button"
          className="ui-btn ui-btn-text"
          onClick={() => {
            setDates({ from: "", to: "" });
            setAmounts({ min: "", max: "" });
            setCustomChosen(false);
            onChange({});
          }}
        >
          Reset all
        </button>
      }
    >
      <div className="tx-sheet">
        <ComboField
          label="Account"
          allLabel="All accounts"
          emptyText="No matching accounts."
          options={accounts}
          value={current.accountId ?? null}
          onChange={(id) => change("accountId", id ?? "")}
        />
        <div>
          <ComboField
            label="Category"
            allLabel="All categories"
            emptyText="No matching categories."
            options={categories}
            value={current.categoryId ?? null}
            onChange={(id) => change("categoryId", id ?? "")}
            creates={createCategories}
          />
          {!!current.categoryId && categoryHasChildren(current.categoryId) && (
            <p className="muted">Includes its subcategories.</p>
          )}
        </div>
        <ComboField
          label="Tag"
          allLabel="All tags"
          emptyText="No matching tags."
          options={tags}
          value={current.tagId ?? null}
          onChange={(id) => change("tagId", id ?? "")}
          creates={createTags}
        />
        <div>
          <div className="tx-sheet-amounts">
            <div>
              <label htmlFor="filter-min-amount">Min amount</label>
              <AmountInput
                id="filter-min-amount"
                inputMode="decimal"
                autoComplete="off"
                value={amounts.min}
                onChange={(event) => {
                  const min = event.target.value;
                  setAmounts((typed) => ({ ...typed, min }));
                }}
              />
            </div>
            <div>
              <label htmlFor="filter-max-amount">Max amount</label>
              <AmountInput
                id="filter-max-amount"
                inputMode="decimal"
                autoComplete="off"
                value={amounts.max}
                aria-invalid={!amountsOk}
                onChange={(event) => {
                  const max = event.target.value;
                  setAmounts((typed) => ({ ...typed, max }));
                }}
              />
            </div>
          </div>
          {!amountsOk && (
            <p role="alert" className="field-error">
              {amountsMessage}
            </p>
          )}
        </div>
        <div>
          <label htmlFor="filter-range">Date range</label>
          <NativeSelect
            id="filter-range"
            value={range}
            onChange={(event) => chooseRange(event.target.value as RangeChoice)}
          >
            {rangeOptions.map((option) => (
              <option key={option.value} value={option.value}>
                {option.label}
              </option>
            ))}
          </NativeSelect>
        </div>
        {range === "custom" && (
          <>
            <div className="tx-sheet-dates">
              <div>
                <label htmlFor="filter-from">From date</label>
                <DateTimeInput
                  label="From date"
                  id="filter-from"
                  type="date"
                  min="0001-01-01"
                  max="9999-12-31"
                  value={dates.from}
                  onChange={(event) => setDate("from", event.target.value)}
                />
              </div>
              <div>
                <label htmlFor="filter-to">To date</label>
                <DateTimeInput
                  label="To date"
                  id="filter-to"
                  type="date"
                  min="0001-01-01"
                  max="9999-12-31"
                  value={dates.to}
                  onChange={(event) => setDate("to", event.target.value)}
                />
              </div>
            </div>
            {backwards && (
              <p role="alert" className="field-error">
                {rangeMessage}
              </p>
            )}
          </>
        )}
        <SegmentedControl<StatusChoice>
          label="Status"
          options={[
            { value: "all", label: "All" },
            { value: "cleared", label: "Cleared" },
            { value: "pending", label: "Pending" },
          ]}
          value={current.status ?? "all"}
          onChange={(value) => change("status", value === "all" ? "" : value)}
        />
      </div>
    </Overlay>
  );
}
