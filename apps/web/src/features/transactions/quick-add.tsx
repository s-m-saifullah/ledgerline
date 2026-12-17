import type { Category, Transaction } from "@ledgerline/shared";
import { useQueryClient } from "@tanstack/react-query";
import { useEffect, useRef, useState } from "react";
import { LoadingSheet } from "../../components/loading-sheet";
import { Toast, toastDuration } from "../../components/toast";
import { ApiError } from "../../lib/api";
import { prepareTransactionUndo } from "./api";
import type { DuplicateTemplate } from "./duplicate";
import { type EntryType, TypePill } from "./entry-sheet";
import { TransferForm } from "./transfer-form";
import { useTransactionWorkspace } from "./workspace";

const uncertainFailure = (failure: unknown) =>
  !(failure instanceof ApiError) || failure.status >= 500;

import { invalidateLedger } from "../../lib/ledger-cache";
import { queryKeys } from "../../lib/query-keys";
import { useActiveAccounts } from "../../lib/use-accounts";
import { useCategories } from "../../lib/use-categories";
import { QuickAddForm } from "./quick-add-form";
export function QuickAdd({
  actorId,
  ledgerId,
  writable,
  open,
  onDismiss,
  returnFocusId,
}: {
  actorId: string;
  ledgerId: string;
  writable: boolean;
  open: boolean;
  onDismiss: () => void;
  returnFocusId: string;
}) {
  // What the pill shows. Moving to Transfer and back keeps the kind of entry that was chosen.
  const [type, setType] = useState<EntryType>("expense");
  const [kind, setKind] = useState<"expense" | "income">("expense");
  const changeType = (next: EntryType) => {
    setType(next);
    if (next !== "transfer") setKind(next);
  };
  const workspace = useTransactionWorkspace();
  // Duplicate opens this same sheet, filled from the saved row (ADR 0058): it counts as open and closes with it.
  const duplicate = workspace?.duplicate ?? null;
  const isOpen = open || !!duplicate;
  const dismiss = () => {
    workspace?.endDuplicate();
    onDismiss();
  };
  // A copy starts on its own kind (an expense, an income or a transfer); the next Add goes back to the kind it had.
  const [seen, setSeen] = useState<DuplicateTemplate | null>(null);
  const [before, setBefore] = useState<{
    type: EntryType;
    kind: "expense" | "income";
  } | null>(null);
  if (duplicate !== seen) {
    setSeen(duplicate);
    if (duplicate) {
      setBefore(before ?? { type, kind });
      changeType(
        duplicate.kind === "transfer" ? "transfer" : duplicate.values.kind,
      );
    } else if (before) {
      setType(before.type);
      setKind(before.kind);
      setBefore(null);
    }
  }
  const focusId = duplicate
    ? `transaction-${duplicate.sourceId}`
    : returnFocusId;
  const externalBlocked = workspace?.editorLocked ?? false;
  const setQuickAddLocked = workspace?.setQuickAddLocked;
  const client = useQueryClient();
  // The same answers Home and the shell have loaded, so the sheet opens ready.
  const accounts = useActiveAccounts(ledgerId, {
    ownOnly: true,
    enabled: isOpen,
  });
  const categories = useCategories(ledgerId, isOpen);
  const [saved, setSaved] = useState<Transaction | null>(null);
  // A saved transfer that came with a bonus or fee entry: Undo removes them too.
  const [savedBonus, setSavedBonus] = useState(false);
  const [savedFee, setSavedFee] = useState(false);
  const [undoError, setUndoError] = useState("");
  const [undoBusy, setUndoBusy] = useState(false);
  const [formLocked, setFormLocked] = useState(false);
  const [undoUncertain, setUndoUncertain] = useState(false);
  useEffect(() => {
    setQuickAddLocked?.(formLocked || undoBusy || undoUncertain);
  }, [formLocked, undoBusy, undoUncertain, setQuickAddLocked]);
  const undoAttempt = useRef<(() => Promise<void>) | null>(null);
  const undoInFlight = useRef(false);
  const invalidate = () => void invalidateLedger(client, ledgerId);
  const undo = async () => {
    if (
      !saved ||
      undoInFlight.current ||
      formLocked ||
      externalBlocked ||
      !writable
    )
      return;
    undoInFlight.current = true;
    setUndoBusy(true);
    setUndoError("");
    undoAttempt.current ??= prepareTransactionUndo(ledgerId, saved, {
      deleteBonus: savedBonus,
      deleteFee: savedFee,
    });
    try {
      await undoAttempt.current();
      setSaved(null);
      setUndoUncertain(false);
      undoAttempt.current = null;
      invalidate();
    } catch (failure) {
      if (uncertainFailure(failure)) {
        setUndoUncertain(true);
        setUndoError(
          "We couldn't confirm Undo. Retry to confirm the same action.",
        );
      } else {
        undoAttempt.current = null;
        setUndoUncertain(false);
        setUndoError(
          failure instanceof ApiError && failure.status === 409
            ? "This transaction changed. Open its latest details before deleting it."
            : failure instanceof ApiError
              ? failure.message
              : "Couldn't undo this transaction.",
        );
      }
    } finally {
      undoInFlight.current = false;
      setUndoBusy(false);
    }
  };
  const refreshed = async () => {
    await Promise.all([accounts.refetch(), categories.refetch()]);
  };
  const hasData = accounts.data && categories.data;
  return (
    <>
      {hasData && type === "transfer" ? (
        <TransferForm
          actorId={actorId}
          ledgerId={ledgerId}
          accounts={accounts.data}
          categories={categories.data}
          open={isOpen}
          writable={writable}
          blocked={undoBusy || undoUncertain || externalBlocked}
          onDismiss={dismiss}
          onLock={setFormLocked}
          returnFocusId={focusId}
          template={
            duplicate?.kind === "transfer" ? duplicate.values : undefined
          }
          typeControl={
            <TypePill
              value="transfer"
              withTransfer
              disabled={
                formLocked || undoBusy || undoUncertain || externalBlocked
              }
              onChange={changeType}
            />
          }
          onSaved={(transaction, info) => {
            setSaved(transaction);
            setSavedBonus(!!info?.bonus);
            setSavedFee(!!info?.fee);
            setUndoError("");
            setUndoUncertain(false);
            undoAttempt.current = null;
            invalidate();
            dismiss();
          }}
        />
      ) : hasData ? (
        <QuickAddForm
          startKind={kind}
          onTypeChange={changeType}
          returnFocusId={focusId}
          template={
            duplicate?.kind === "transaction" ? duplicate.values : undefined
          }
          actorId={actorId}
          ledgerId={ledgerId}
          accounts={accounts.data}
          categories={categories.data}
          open={isOpen}
          writable={writable}
          blocked={undoBusy || undoUncertain || externalBlocked}
          onDismiss={dismiss}
          onLock={setFormLocked}
          onRefresh={refreshed}
          onCategorySaved={(category) => {
            client.setQueryData<Category[]>(
              queryKeys.categories(ledgerId),
              (items) => [
                ...(items ?? []).filter((row) => row.id !== category.id),
                category,
              ],
            );
            void invalidateLedger(client, ledgerId);
          }}
          onSaved={(transaction) => {
            setSaved(transaction);
            setSavedBonus(false);
            setSavedFee(false);
            setUndoError("");
            setUndoUncertain(false);
            undoAttempt.current = null;
            invalidate();
            dismiss();
          }}
        />
      ) : (
        <LoadingSheet
          open={isOpen}
          title="Add transaction"
          description="Record money coming in or going out."
          loadingText="Opening transaction…"
          failedText="Couldn't load accounts and categories."
          failed={accounts.isError || categories.isError}
          onRetry={() => void refreshed()}
          onDismiss={dismiss}
          returnFocusId={focusId}
        />
      )}
      {saved && (
        <Toast
          label="Transaction notification"
          durationMs={
            undoBusy || undoUncertain || undoError ? null : toastDuration(true)
          }
          onExpire={() => {
            setSaved(null);
            undoAttempt.current = null;
          }}
          dismissDisabled={undoBusy || undoUncertain}
          onDismiss={() => {
            setSaved(null);
            setUndoError("");
            undoAttempt.current = null;
          }}
        >
          <p role="status">
            {saved.transferId ? "Transfer" : "Transaction"} saved
            {saved.status === "pending" ? " as pending" : ""}.
          </p>
          {undoError && (
            <p role="alert" className="field-error">
              {undoError}
            </p>
          )}
          <button
            type="button"
            className="ui-btn ui-btn-secondary"
            disabled={undoBusy || formLocked || externalBlocked || !writable}
            onClick={() => void undo()}
          >
            {undoBusy ? "Undoing…" : undoUncertain ? "Retry Undo" : "Undo"}
          </button>
        </Toast>
      )}
    </>
  );
}
