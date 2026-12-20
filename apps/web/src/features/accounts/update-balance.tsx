import { zodResolver } from "@hookform/resolvers/zod";
import type { Account, Transaction } from "@ledgerline/shared";
import { SegmentedControl } from "@ledgerline/ui";
import { useEffect, useRef, useState } from "react";
import { useForm } from "react-hook-form";
import { Amount } from "../../components/amount-text";
import { DateTimeInput } from "../../components/date-time-input";
import { EntryAmount } from "../../components/entry-amount";
import { Overlay } from "../../components/overlay";
import { ApiError } from "../../lib/api";
import {
  type CorrectionFormValues,
  correctionFormSchema,
  difference,
  updateBalanceBody,
  updateBalanceDefaults,
} from "../../lib/correction";
import { prepareBalanceCorrection } from "./api";
import "./accounts.css";

/**
 * Update balance (ADR 0059): the owner types the balance an account really has, the sheet shows how far that is from
 * the one Ledgerline holds, and Save adds one balance correction for the difference. It is an ordinary new entry
 * (its own Idempotency-Key, kept for a retry), so a confirmation that never arrived is retried as the same request.
 */
export function UpdateBalanceSheet({
  ledgerId,
  account,
  open,
  onDismiss,
  onUnconfirmed,
  onSaved,
}: {
  ledgerId: string;
  account: Account;
  open: boolean;
  onDismiss: () => void;
  onUnconfirmed: (value: boolean) => void;
  onSaved: (row: Transaction) => void;
}) {
  const {
    register,
    watch,
    setValue,
    handleSubmit,
    formState: { errors },
  } = useForm<CorrectionFormValues>({
    resolver: zodResolver(correctionFormSchema),
    defaultValues: updateBalanceDefaults(account),
  });
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);
  const [uncertain, setUncertain] = useState(false);
  const attempt = useRef<(() => Promise<Transaction>) | null>(null);
  const inFlight = useRef(false);
  const values = watch();
  const gap = difference(values, account.balance.amount);
  const submit = handleSubmit(async (typed) => {
    if (inFlight.current) return;
    if (!attempt.current) {
      const body = updateBalanceBody(account, typed);
      if (!body) {
        setError("The balance already matches.");
        return;
      }
      attempt.current = prepareBalanceCorrection(ledgerId, body);
    }
    inFlight.current = true;
    setBusy(true);
    setError("");
    try {
      const saved = await attempt.current();
      attempt.current = null;
      setUncertain(false);
      onUnconfirmed(false);
      onSaved(saved);
    } catch (failure) {
      if (!(failure instanceof ApiError) || failure.status >= 500) {
        setUncertain(true);
        onUnconfirmed(true);
        setError(
          "We couldn't confirm the save. Retry to confirm the same action.",
        );
      } else {
        attempt.current = null;
        setUncertain(false);
        onUnconfirmed(false);
        setError(failure.message);
      }
    } finally {
      inFlight.current = false;
      setBusy(false);
    }
  });
  useEffect(() => {
    if (open && uncertain) document.getElementById("retry-balance")?.focus();
  }, [open, uncertain]);
  const owed = account.type === "card" || account.type === "loan";
  return (
    <Overlay
      open={open}
      title="Update balance"
      description="Type the balance this account really has."
      busy={busy}
      onDismiss={onDismiss}
      cancelLabel={uncertain ? "Close" : "Cancel"}
      returnFocusId={`edit-account-${account.id}`}
      fallbackFocusId="accounts-title"
      initialFocusId="balance-amount"
      footer={
        <button
          id="retry-balance"
          type="submit"
          form="update-balance-form"
          className="ui-btn ui-btn-primary"
          disabled={busy || (!uncertain && (gap === null || gap === 0))}
        >
          {busy ? "Saving…" : uncertain ? "Retry save" : "Save"}
        </button>
      }
    >
      <form
        id="update-balance-form"
        noValidate
        className="ac-form"
        onSubmit={submit}
      >
        <fieldset className="ac-fields" disabled={busy || uncertain}>
          <div className="ac-card">
            <div className="ui-row ui-row-static">
              <span className="ui-row-main">
                <span className="ui-row-title">In Ledgerline</span>
              </span>
              <span className="ui-row-end">
                <Amount
                  cents={account.balance.amount}
                  currency={account.balance.currency}
                />
              </span>
            </div>
          </div>
          <div className="ac-field">
            <span className="form-help" aria-hidden="true">
              Balance now
            </span>
            <EntryAmount
              id="balance-amount"
              label={`Balance now (${account.currency})`}
              currency={account.currency}
              invalid={!!errors.amount}
              describedBy={errors.amount ? "balance-amount-error" : undefined}
              inputProps={register("amount")}
            />
            {errors.amount && (
              <p id="balance-amount-error" className="field-error">
                {errors.amount.message}
              </p>
            )}
          </div>
          <SegmentedControl
            label="Balance direction"
            value={values.direction}
            onChange={(value) =>
              setValue("direction", value, { shouldDirty: true })
            }
            options={[
              { value: "positive", label: owed ? "Credit" : "Money available" },
              { value: "negative", label: owed ? "Money owed" : "Overdrawn" },
            ]}
          />
          <div className="ac-card">
            <div className="ac-field">
              <label htmlFor="balance-date">Date</label>
              <DateTimeInput
                label="Date"
                required
                id="balance-date"
                type="date"
                min="0001-01-01"
                max="9999-12-31"
                aria-invalid={!!errors.date}
                {...register("date")}
              />
              {errors.date && (
                <p className="field-error">Choose a valid date.</p>
              )}
            </div>
            <div className="ac-field">
              <label htmlFor="balance-note">Note</label>
              <textarea
                id="balance-note"
                maxLength={2000}
                rows={2}
                {...register("note")}
              />
            </div>
          </div>
          <div className="ac-card">
            <div className="ui-row ui-row-static">
              <span className="ui-row-main">
                <span className="ui-row-title">Difference</span>
              </span>
              <span className="ui-row-end" aria-live="polite">
                {gap === null ? (
                  "—"
                ) : gap === 0 ? (
                  "Already matches"
                ) : (
                  <Amount cents={gap} currency={account.currency} plus />
                )}
              </span>
            </div>
          </div>
        </fieldset>
        {error && (
          <p role="alert" className="field-error">
            {error}
          </p>
        )}
      </form>
    </Overlay>
  );
}
