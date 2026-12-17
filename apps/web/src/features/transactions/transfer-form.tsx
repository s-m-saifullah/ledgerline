import { zodResolver } from "@hookform/resolvers/zod";
import {
  type Account,
  bonusFromBps,
  type Category,
  currencyDigits,
  type Transaction,
  type Transfer,
} from "@ledgerline/shared";
import { useQueryClient } from "@tanstack/react-query";
import { useContext, useEffect, useMemo, useRef, useState } from "react";
import { useForm } from "react-hook-form";
import { DeleteTrigger } from "../../components/delete-trigger";
import { DuplicateTrigger } from "../../components/duplicate-trigger";
import { Overlay } from "../../components/overlay";
import { ReadOnlyNote } from "../../components/read-only-note";
import { amountMinor } from "../../lib/amount-input";
import { ApiError } from "../../lib/api";
import { defaultFeeText, feeMinor, parseFee } from "../../lib/fee";
import { invalidateLedger } from "../../lib/ledger-cache";
import { decimalFromCents } from "../../lib/money";
import { PrivacyContext } from "../../lib/preferences";
import { prepareTransactionUndo } from "./api";
import { rememberAccount } from "./form";
import { buildTransferBody } from "./transfer/build-body";
import { TransferDeleteQuestion } from "./transfer/delete-question";
import {
  renderAccountsAndWhen,
  renderAmountFields,
  renderFeeAndBonus,
  renderTagsAndNote,
} from "./transfer/fields";
import type { TransferFormContext } from "./transfer/form-context";
import { defaults, makeSchema, type Values } from "./transfer/schema";
import { getTransfer, prepareTransferSave, transferLeg } from "./transfers";

export function TransferForm({
  actorId = "",
  ledgerId,
  transfer,
  accounts,
  categories = [],
  open,
  writable,
  blocked = false,
  onDismiss,
  onSaved,
  onDeleted,
  onDuplicate,
  onLock,
  returnFocusId = "add-transaction",
  typeControl,
  template,
}: {
  actorId?: string;
  ledgerId: string;
  transfer?: Transfer | undefined;
  accounts: readonly Account[];
  /** Used to pick the fee and bonus categories on a new transfer. */
  categories?: readonly Category[];
  open: boolean;
  writable: boolean;
  blocked?: boolean;
  onDismiss: () => void;
  onSaved: (row: Transaction, info?: { bonus: boolean; fee: boolean }) => void;
  onDeleted?: (row: Transaction) => void;
  /** Duplicate: starts a new transfer from this one as it is saved (ADR 0058). Edit only. */
  onDuplicate?: ((row: Transfer) => void) | undefined;
  onLock: (locked: boolean) => void;
  returnFocusId?: string;
  /** Add only: the type pill, with Transfer chosen. */
  typeControl?: React.ReactNode;
  /** Add only: the values of a transfer being duplicated (ADR 0058); the sheet opens filled with them. */
  template?: Values | undefined;
}) {
  const client = useQueryClient();
  const privateMode = useContext(PrivacyContext);
  const [baseline, setBaseline] = useState(transfer);
  const [busy, setBusy] = useState(false),
    [uncertain, setUncertain] = useState(false),
    [conflict, setConflict] = useState(false),
    [confirmDelete, setConfirmDelete] = useState(false),
    [error, setError] = useState("");
  const attempt = useRef<(() => Promise<Transfer | undefined>) | null>(null),
    inFlight = useRef(false);
  const operation = useRef<"save" | "delete">("save");
  const schema = useMemo(() => makeSchema(accounts), [accounts]);
  // A copy starts from the original's accounts, so the account defaults must not overwrite its fee and bonus.
  const copy = transfer ? undefined : template;
  const {
    register,
    reset,
    watch,
    getValues,
    setValue,
    trigger,
    handleSubmit,
    formState: { errors, isSubmitted },
  } = useForm<Values>({
    resolver: zodResolver(schema),
    defaultValues: copy ?? defaults(transfer, accounts, actorId, ledgerId),
  });
  const currencyOf = (id: string) =>
    accounts.find((row) => row.id === id)?.currency ?? "USD";
  const fromCurrency = currencyOf(watch("fromAccountId"));
  const toCurrency = currencyOf(watch("toAccountId"));
  const crossCurrency = fromCurrency !== toCurrency;
  // The bonus on a new transfer (ADR 0023): the destination's rate prefills it from the
  // received amount until the person types their own figure.
  const toAccount = accounts.find((row) => row.id === watch("toAccountId"));
  const toId = toAccount?.id;
  const toCategory = toAccount?.bonusCategoryId ?? "";
  const bps = !baseline ? (toAccount?.inboundBonusBps ?? null) : null;
  const bonusOn = watch("bonusOn");
  const receivedMinor = amountMinor(
    watch(crossCurrency ? "receivedAmount" : "amount"),
    toCurrency,
  );
  const bonusEdited = useRef(false);
  const lastTo = useRef(copy?.toAccountId || undefined);
  const hasBonus = !!baseline?.bonus && !baseline.bonus.deletedAt;
  const [alsoDeleteBonus, setAlsoDeleteBonus] = useState(true);
  useEffect(() => {
    if (baseline) return;
    if (lastTo.current !== toId) {
      lastTo.current = toId;
      bonusEdited.current = false;
      setValue("bonusOn", !!bps);
      setValue("bonusAmount", "");
      setValue("bonusCategoryId", toCategory);
    }
    if (bps && !bonusEdited.current)
      setValue(
        "bonusAmount",
        receivedMinor && receivedMinor > 0
          ? decimalFromCents(
              bonusFromBps(receivedMinor, bps),
              currencyDigits(toCurrency),
            )
          : "",
      );
  }, [baseline, toId, toCategory, bps, receivedMinor, toCurrency, setValue]);
  // The fee on a new transfer (ADR 0025): the sending account's remembered fee and category
  // prefill the box until the person types their own.
  const fromAccount = accounts.find((row) => row.id === watch("fromAccountId"));
  const fromId = fromAccount?.id;
  const feeEdited = useRef(false);
  const lastFrom = useRef(copy?.fromAccountId || undefined);
  const hasFee = !!baseline?.fee && !baseline.fee.deletedAt;
  const [alsoDeleteFee, setAlsoDeleteFee] = useState(true);
  const [moreOpen, setMoreOpen] = useState(false);
  useEffect(() => {
    if (baseline || lastFrom.current === fromId) return;
    lastFrom.current = fromId;
    feeEdited.current = false;
    setValue("feeText", defaultFeeText(fromAccount));
    setValue("feeCategoryId", fromAccount?.feeCategoryId ?? "");
  }, [baseline, fromId, fromAccount, setValue]);
  const feeText = watch("feeText");
  const feeInput = parseFee(feeText, fromCurrency);
  const sentMinor = amountMinor(watch("amount"), fromCurrency);
  const feeCost = feeMinor(feeInput, sentMinor);
  const feeCategoryId = watch("feeCategoryId");
  const bonusCategoryId = watch("bonusCategoryId");
  // The categories live under More; open it whenever one of them is needed and missing.
  const needsCategory =
    (feeInput.kind !== "none" &&
      feeInput.kind !== "invalid" &&
      !feeCategoryId) ||
    (bonusOn && !bonusCategoryId) ||
    !!errors.feeCategoryId ||
    !!errors.bonusCategoryId;
  useEffect(() => {
    if (needsCategory) setMoreOpen(true);
  }, [needsCategory]);
  useEffect(() => {
    onLock(busy || uncertain);
  }, [busy, uncertain, onLock]);
  useEffect(() => {
    if (open && uncertain) document.getElementById("retry-transfer")?.focus();
  }, [open, uncertain]);
  useEffect(() => {
    // Open with a copy: fill the sheet from it. Closed: back to a blank one. Either way an unconfirmed save keeps its values.
    if (baseline || attempt.current || inFlight.current || (open && !template))
      return;
    const fill = open ? template : undefined;
    reset(fill ?? defaults(undefined, accounts, actorId, ledgerId));
    lastTo.current = fill?.toAccountId || undefined;
    lastFrom.current = fill?.fromAccountId || undefined;
    feeEdited.current = false;
    bonusEdited.current = false;
    setMoreOpen(false);
    setError("");
  }, [open, template, baseline, accounts, actorId, ledgerId, reset]);
  const execute = async (mode: "save" | "delete", values?: Values) => {
    if (inFlight.current || !writable || blocked || conflict) return;
    if (!attempt.current) {
      if (mode === "delete" && baseline) {
        const run = prepareTransactionUndo(ledgerId, transferLeg(baseline), {
          deleteBonus: hasBonus && alsoDeleteBonus,
          deleteFee: hasFee && alsoDeleteFee,
        });
        attempt.current = async () => {
          await run();
          return undefined;
        };
      } else {
        if (!values) return;
        const body = buildTransferBody(values, accounts, baseline);
        attempt.current = prepareTransferSave(ledgerId, baseline, body);
      }
      operation.current = mode;
    }
    inFlight.current = true;
    setBusy(true);
    setError("");
    try {
      const row = await attempt.current();
      attempt.current = null;
      setUncertain(false);
      onLock(false);
      if (operation.current === "delete" && baseline)
        onDeleted?.(transferLeg(baseline));
      else if (row) {
        rememberAccount(actorId, ledgerId, row.fromAccountId);
        onSaved(transferLeg(row), {
          bonus: !!row.bonus && !row.bonus.deletedAt,
          fee: !!row.fee && !row.fee.deletedAt,
        });
      }
    } catch (failure) {
      const unknown = !(failure instanceof ApiError) || failure.status >= 500;
      setUncertain(unknown);
      if (!unknown) {
        attempt.current = null;
        setConflict(
          !!baseline && (failure.status === 409 || failure.status === 404),
        );
      }
      setError(
        unknown
          ? "We couldn't confirm this transfer. Retry to confirm the same request."
          : baseline && failure instanceof ApiError && failure.status === 409
            ? "This transfer or its accounts changed. Reload the latest details before trying again. Reloading replaces this form."
            : failure instanceof ApiError
              ? failure.message
              : "Couldn't save the transfer.",
      );
    } finally {
      inFlight.current = false;
      setBusy(false);
    }
  };
  const reload = async () => {
    if (!baseline || inFlight.current) return;
    setBusy(true);
    try {
      const latest = await getTransfer(ledgerId, baseline.id);
      await invalidateLedger(client, ledgerId);
      setBaseline(latest);
      reset(defaults(latest, accounts, actorId, ledgerId));
      setConflict(false);
      setConfirmDelete(false);
      setError("");
    } catch {
      setError("Couldn't reload this transfer. It may no longer be available.");
    } finally {
      setBusy(false);
    }
  };
  // Both accounts must be offered in the other field: an archived one is offered only in its own.
  const canSwap =
    !!fromAccount &&
    !!toAccount &&
    !fromAccount.archivedAt &&
    !toAccount.archivedAt;
  const swap = () => {
    const values = getValues();
    setValue("fromAccountId", values.toAccountId);
    setValue("toAccountId", values.fromAccountId);
    // Each figure stays with its own currency; a rate set by hand belonged to the old way round.
    if (crossCurrency) {
      setValue("amount", values.receivedAmount);
      setValue("receivedAmount", values.amount);
    }
    setValue("fxRate", "");
    if (isSubmitted) void trigger();
  };
  const form: TransferFormContext = {
    register,
    watch,
    setValue,
    errors,
    accounts,
    baseline,
    categories,
    privateMode,
    ledgerId,
    fromCurrency,
    toCurrency,
    crossCurrency,
    fromAccount,
    toAccount,
    bps,
    bonusOn,
    feeInput,
    feeCost,
    sentMinor,
    feeCategoryId,
    bonusCategoryId,
    feeEdited,
    bonusEdited,
    moreOpen,
    setMoreOpen,
    hasFee,
    hasBonus,
    swap,
    canSwap,
  };
  const saveDisabled =
    busy ||
    blocked ||
    (!baseline && accounts.filter((row) => !row.archivedAt).length < 2);
  return (
    <>
      <Overlay
        open={open}
        title={
          baseline
            ? writable
              ? "Edit transfer"
              : "Transfer details"
            : template
              ? "Duplicate transfer"
              : "Add transaction"
        }
        description="Move money between accounts. Both balances change together; this does not count as income or spending."
        busy={busy}
        onDismiss={onDismiss}
        cancelLabel={uncertain || baseline ? "Close" : "Cancel"}
        returnFocusId={returnFocusId}
        fallbackFocusId="main-content"
        initialFocusId={uncertain ? "retry-transfer" : "transfer-amount"}
        footer={
          writable ? (
            uncertain ? (
              <button
                id="retry-transfer"
                type="button"
                className="ui-btn ui-btn-primary"
                disabled={busy || blocked}
                onClick={() => void execute(operation.current)}
              >
                Retry {operation.current === "delete" ? "delete" : "save"}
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
                {baseline && (
                  <DeleteTrigger
                    id="delete-transfer"
                    label="Delete transfer"
                    disabled={busy}
                    onClick={() => setConfirmDelete(true)}
                  />
                )}
                {baseline && onDuplicate && (
                  <DuplicateTrigger
                    id="duplicate-transfer"
                    label="Duplicate transfer"
                    disabled={busy}
                    onClick={() => onDuplicate(baseline)}
                  />
                )}
                <button
                  type="submit"
                  form="transfer-form"
                  className="ui-btn ui-btn-primary"
                  disabled={saveDisabled}
                >
                  {busy
                    ? "Saving…"
                    : baseline
                      ? "Save changes"
                      : "Save transfer"}
                </button>
              </>
            )
          ) : undefined
        }
      >
        {typeControl}
        {blocked && (
          <p role="alert">
            Confirm the earlier transaction action before adding a transfer.
          </p>
        )}
        {!writable && <ReadOnlyNote />}
        {!baseline && accounts.filter((row) => !row.archivedAt).length < 2 && (
          <p role="status" className="form-help">
            Create two active accounts to record a transfer.
          </p>
        )}
        <form
          id="transfer-form"
          noValidate
          className="entry-form"
          onSubmit={(event) => {
            if (attempt.current) {
              event.preventDefault();
              void execute(operation.current);
            } else
              void handleSubmit((values) => execute("save", values))(event);
          }}
        >
          <fieldset
            className="entry-fields"
            disabled={busy || uncertain || conflict || blocked || !writable}
          >
            {renderAmountFields(form)}
            {renderAccountsAndWhen(form)}
            {renderFeeAndBonus(form)}
            {renderTagsAndNote(form)}
          </fieldset>
          {error && (
            <p role="alert" className="field-error">
              {error}
            </p>
          )}
        </form>
      </Overlay>
      <TransferDeleteQuestion
        open={confirmDelete}
        busy={busy}
        onDismiss={() => setConfirmDelete(false)}
        onDelete={() => {
          setConfirmDelete(false);
          void execute("delete");
        }}
        bonus={
          hasBonus
            ? { checked: alsoDeleteBonus, onChange: setAlsoDeleteBonus }
            : null
        }
        fee={
          hasFee ? { checked: alsoDeleteFee, onChange: setAlsoDeleteFee } : null
        }
      />
    </>
  );
}
