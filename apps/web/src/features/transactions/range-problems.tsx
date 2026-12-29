import { amountsInOrder } from "@ledgerline/shared";

export const rangeMessage = "Choose an end date on or after the start date.";
export const amountsMessage = "Max amount can't be less than min amount.";

type Ranges = {
  from?: string | undefined;
  to?: string | undefined;
  minAmount?: string | undefined;
  maxAmount?: string | undefined;
};
export const isBackwards = (filters: Ranges) =>
  !!filters.from && !!filters.to && filters.from > filters.to;
/** Whether both ranges, of dates and of amounts, end no earlier than they start. */
export const rangesInOrder = (filters: Ranges) =>
  !isBackwards(filters) && amountsInOrder(filters);

/** What is wrong with the ranges the address asks for; nothing is read until it is corrected. */
export function RangeProblems({ filters }: { filters: Ranges }) {
  return (
    <>
      {isBackwards(filters) && (
        <p role="alert" className="field-error">
          {rangeMessage}
        </p>
      )}
      {!amountsInOrder(filters) && (
        <p role="alert" className="field-error">
          {amountsMessage}
        </p>
      )}
    </>
  );
}
