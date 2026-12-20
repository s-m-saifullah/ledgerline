import { zodResolver } from "@hookform/resolvers/zod";
import type { Account, Transaction } from "@ledgerline/shared";
import { SegmentedControl } from "@ledgerline/ui";
import { type ReactNode, useEffect, useRef, useState } from "react";
import { type UseFormReturn, useForm } from "react-hook-form";
import { DateTimeInput } from "../../components/date-time-input";
import { DeleteTrigger } from "../../components/delete-trigger";
import { EntryAmount } from "../../components/entry-amount";
import { Overlay } from "../../components/overlay";
import { ApiError } from "../../lib/api";
import {
  type CorrectionFormValues,
  correctionEditBody,
  correctionEditDefaults,
  correctionFormSchema,
} from "../../lib/correction";
import {
  getTransaction,
  prepareTransactionEdit,
  prepareTransactionUndo,
} from "./api";
import { EntryCard } from "./entry-sheet";

type Form = UseFormReturn<CorrectionFormValues>;

/** A static row: a name and what it holds. */
function InfoRow({ title, children }: { title: string; children: ReactNode }) {
  return (
    <div className="ui-row ui-row-static">
      <span className="ui-row-main">
        <span className="ui-row-title">{title}</span>
      </span>
      <span className="ui-row-end" aria-live="polite">
        {children}
      </span>
    </div>
  );
}

/** The date and the note, which both sheets share. */
function WhenAndNote({ form, idPrefix }: { form: Form; idPrefix: string }) {
  const {
    register,
    formState: { errors },
  } = form;
  return (
    <EntryCard>
      <div className="entry-field">
        <label htmlFor={`${idPrefix}-date`}>Date</label>
        <DateTimeInput
          label="Date"
          required
          id={`${idPrefix}-date`}
          type="date"
          min="0001-01-01"
          max="9999-12-31"
          aria-invalid={!!errors.date}
          {...register("date")}
        />
        {errors.date && <p className="field-error">Choose a valid date.</p>}
      </div>
      <div className="entry-field">
        <label htmlFor={`${idPrefix}-note`}>Note</label>
        <textarea
          id={`${idPrefix}-note`}
          maxLength={2000}
          rows={2}
          {...register("note")}
        />
      </div>
    </EntryCard>
  );
}

/** The amount in big figures, with a quiet name above it (the field's own label is read aloud). */
function BigAmount({
  form,
  id,
  name,
  currency,
}: {
  form: Form;
  id: string;
  name: string;
  currency: string;
}) {
  const {
    register,
    formState: { errors },
  } = form;
  return (
    <div className="entry-amount-block">
      <span className="form-help" aria-hidden="true">
        {name}
      </span>
      <EntryAmount
        id={id}
        label={`${name} (${currency})`}
        currency={currency}
        invalid={!!errors.amount}
        describedBy={errors.amount ? `${id}-error` : undefined}
        inputProps={register("amount")}
      />
      {errors.amount && (
        <p id={`${id}-error`} className="field-error">
          {errors.amount.message}
        </p>
      )}
    </div>
  );
}

/**
 * The sheet for a saved balance correction: its amount (as money added or taken off), date and note, and Delete. It
 * is never offered Duplicate, and its kind and account stay (ADR 0059). The save, retry, reload and conflict rules are
 * the entry editor's.
 */
export function CorrectionEditor({
  ledgerId,
  transaction,
  account,
  writable,
  open,
  onDismiss,
  onSaved,
  onDeleted,
  onLock,
}: {
  ledgerId: string;
  transaction: Transaction;
  account: Account | undefined;
  writable: boolean;
  open: boolean;
  onDismiss: () => void;
  onSaved: (row: Transaction) => void;
  onDeleted: (row: Transaction) => void;
  onLock: (locked: boolean) => void;
}) {
  const [baseline, setBaseline] = useState(transaction);
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);
  const [uncertain, setUncertain] = useState(false);
  const [conflict, setConflict] = useState(false);
  const [confirmDelete, setConfirmDelete] = useState(false);
  const [operation, setOperation] = useState<"edit" | "delete">("edit");
  const attempt = useRef<(() => Promise<Transaction | undefined>) | null>(null);
  const inFlight = useRef(false);
  const form = useForm<CorrectionFormValues>({
    resolver: zodResolver(correctionFormSchema),
    defaultValues: correctionEditDefaults(transaction),
  });
  const { watch, setValue, handleSubmit, reset } = form;
  const values = watch();
  useEffect(() => {
    onLock(busy || uncertain);
  }, [busy, uncertain, onLock]);
  useEffect(() => {
    if (open && uncertain) document.getElementById("retry-correction")?.focus();
  }, [open, uncertain]);
  const execute = async (
    mode: "edit" | "delete",
    typed?: CorrectionFormValues,
  ) => {
    if (inFlight.current || conflict || !writable) return;
    if (!attempt.current) {
      if (mode === "edit" && !typed) return;
      if (mode === "delete") {
        const request = prepareTransactionUndo(ledgerId, baseline);
        attempt.current = async () => {
          await request();
          return undefined;
        };
      } else {
        attempt.current = prepareTransactionEdit(
          ledgerId,
          baseline,
          correctionEditBody(baseline, typed as CorrectionFormValues),
        );
      }
    }
    setOperation(mode);
    inFlight.current = true;
    setBusy(true);
    setError("");
    try {
      const saved = await attempt.current();
      attempt.current = null;
      setUncertain(false);
      onLock(false);
      if (mode === "delete") onDeleted(baseline);
      else if (saved) onSaved(saved);
    } catch (failure) {
      if (!(failure instanceof ApiError) || failure.status >= 500) {
        setUncertain(true);
        setError(
          "We couldn't confirm this action. Retry to confirm the same request.",
        );
      } else {
        attempt.current = null;
        setUncertain(false);
        setConflict(failure.status === 409 || failure.status === 404);
        setError(
          failure.status === 409
            ? "This correction changed. Reload the latest details before trying again. Reloading replaces this form."
            : failure.message,
        );
      }
    } finally {
      inFlight.current = false;
      setBusy(false);
    }
  };
  const reload = async () => {
    setBusy(true);
    try {
      const latest = await getTransaction(ledgerId, baseline.id);
      setBaseline(latest);
      reset(correctionEditDefaults(latest));
      attempt.current = null;
      setConflict(false);
      setConfirmDelete(false);
      setError("");
    } catch (failure) {
      setError(
        failure instanceof ApiError && failure.status === 404
          ? "This correction is no longer available. Close this dialog and refresh the list."
          : "Couldn't reload this correction. Try again.",
      );
    } finally {
      setBusy(false);
    }
  };
  const frozen = !writable || busy || uncertain || conflict;
  const currency = baseline.amount.currency;
  return (
    <>
      <Overlay
        open={open}
        title="Balance correction"
        description="Change or delete this balance correction."
        busy={busy}
        onDismiss={onDismiss}
        cancelLabel="Close"
        returnFocusId={`transaction-${baseline.id}`}
        fallbackFocusId="main-content"
        initialFocusId={uncertain ? "retry-correction" : "correction-amount"}
        footer={
          writable ? (
            uncertain ? (
              <button
                id="retry-correction"
                type="button"
                className="ui-btn ui-btn-primary"
                disabled={busy}
                onClick={() => void execute(operation)}
              >
                Retry {operation === "delete" ? "delete" : "save"}
              </button>
            ) : conflict ? (
              <button
                type="button"
                className="ui-btn ui-btn-primary"
                disabled={busy}
                onClick={() => void reload()}
              >
                Reload latest details
              </button>
            ) : (
              <>
                <DeleteTrigger
                  id="delete-correction"
                  label="Delete balance correction"
                  text="Delete"
                  disabled={busy}
                  onClick={() => setConfirmDelete(true)}
                />
                <button
                  type="submit"
                  form="edit-correction-form"
                  className="ui-btn ui-btn-primary"
                  disabled={busy}
                >
                  {busy ? "Saving…" : "Save changes"}
                </button>
              </>
            )
          ) : undefined
        }
      >
        <form
          id="edit-correction-form"
          noValidate
          className="entry-form"
          onSubmit={handleSubmit((typed) => execute("edit", typed))}
        >
          <fieldset className="entry-fields" disabled={frozen}>
            {account && (
              <EntryCard>
                <InfoRow title="Account">{account.name}</InfoRow>
              </EntryCard>
            )}
            <BigAmount
              form={form}
              id="correction-amount"
              name="Amount"
              currency={currency}
            />
            <SegmentedControl
              label="Money added or taken off"
              value={values.direction}
              disabled={frozen}
              onChange={(value) =>
                setValue("direction", value, { shouldDirty: true })
              }
              options={[
                { value: "positive", label: "Money added" },
                { value: "negative", label: "Money taken off" },
              ]}
            />
            <WhenAndNote form={form} idPrefix="correction" />
          </fieldset>
          {error && (
            <p role="alert" className="field-error">
              {error}
            </p>
          )}
        </form>
      </Overlay>
      <Overlay
        kind="question"
        open={confirmDelete}
        title="Delete this balance correction?"
        busy={busy}
        onDismiss={() => setConfirmDelete(false)}
        returnFocusId="delete-correction"
        fallbackFocusId="main-content"
        footer={
          <button
            type="button"
            className="ui-btn ui-btn-danger-filled"
            disabled={busy}
            onClick={() => {
              setConfirmDelete(false);
              void execute("delete");
            }}
          >
            Delete
          </button>
        }
      >
        <p>You can undo the deletion after it is confirmed.</p>
      </Overlay>
    </>
  );
}
