import type { Transaction } from "@ledgerline/shared";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import {
  createContext,
  type ReactNode,
  useCallback,
  useContext,
  useRef,
  useState,
} from "react";
import { LoadingSheet } from "../../components/loading-sheet";
import { Toast, toastDuration } from "../../components/toast";
import { UndoPill } from "../../components/undo-pill";
import { ApiError } from "../../lib/api";
import { invalidateLedger } from "../../lib/ledger-cache";
import { queryKeys } from "../../lib/query-keys";
import { useAllAccounts } from "../../lib/use-accounts";
import { useCategories } from "../../lib/use-categories";
import { CategoryMergeWorkspace } from "../categories/merge-workspace";
import { ClientsWorkspace } from "../clients/workspace";
import { getTransaction, prepareTransactionRestore } from "./api";
import { CorrectionEditor } from "./correction-editor";
import {
  type DuplicateTemplate,
  transactionTemplate,
  transferTemplate,
} from "./duplicate";
import { TransactionEditor } from "./editor";
import { TransferForm } from "./transfer-form";
import { getTransfer } from "./transfers";

type Workspace = {
  blocked: boolean;
  editorLocked: boolean;
  setQuickAddLocked: (value: boolean) => void;
  openTransaction: (row: Transaction) => void;
  /** The copy Add is showing (ADR 0058): set by Duplicate, cleared when the Add sheet closes. */
  duplicate: DuplicateTemplate | null;
  endDuplicate: () => void;
};
const TransactionContext = createContext<Workspace | null>(null);
export const useTransactionWorkspace = () => useContext(TransactionContext);

export function TransactionWorkspace({
  ledgerId,
  actorId,
  writable,
  children,
}: {
  ledgerId: string | undefined;
  actorId?: string | undefined;
  writable: boolean;
  children: ReactNode;
}) {
  const client = useQueryClient();
  const [selectionSequence, setSelectionSequence] = useState(0);
  const [selected, setSelected] = useState<Transaction | null>(null);
  const [open, setOpen] = useState(false);
  const [clientsLocked, setClientsLocked] = useState(false);
  const [mergeLocked, setMergeLocked] = useState(false);
  const [editorLocked, setEditorLocked] = useState(false);
  const [quickAddLocked, setQuickAddLocked] = useState(false);
  const [deleted, setDeleted] = useState<Transaction | null>(null);
  const [notice, setNotice] = useState("");
  const [duplicate, setDuplicate] = useState<DuplicateTemplate | null>(null);
  // The toast closes itself; a deletion stays undoable from a small pill until used or replaced.
  const [dismissedId, setDismissedId] = useState<string | null>(null);
  const toastId = deleted?.id ?? notice;
  const [undoError, setUndoError] = useState("");
  const [undoBusy, setUndoBusy] = useState(false);
  const [undoUncertain, setUndoUncertain] = useState(false);
  const attempt = useRef<(() => Promise<Transaction>) | null>(null);
  const inFlight = useRef(false);
  const accounts = useAllAccounts(ledgerId, !!selected);
  const categories = useCategories(ledgerId, !!selected);
  const detail = useQuery({
    queryKey: queryKeys.transactionDetail(
      ledgerId,
      selected?.id,
      selectionSequence,
    ),
    queryFn: () => getTransaction(ledgerId as string, selected?.id as string),
    enabled: !!ledgerId && !!selected,
    staleTime: 0,
  });
  const transfer = useQuery({
    queryKey: queryKeys.transferDetail(
      ledgerId,
      selected?.transferId,
      selectionSequence,
    ),
    queryFn: () =>
      getTransfer(ledgerId as string, selected?.transferId as string),
    enabled: !!ledgerId && !!selected?.transferId,
    staleTime: 0,
  });
  const invalidate = useCallback(() => {
    if (ledgerId) void invalidateLedger(client, ledgerId);
  }, [client, ledgerId]);
  const undo = async () => {
    if (
      !deleted ||
      !ledgerId ||
      !writable ||
      inFlight.current ||
      quickAddLocked ||
      clientsLocked ||
      mergeLocked ||
      editorLocked
    )
      return;
    inFlight.current = true;
    setUndoBusy(true);
    setUndoError("");
    attempt.current ??= prepareTransactionRestore(ledgerId, deleted);
    try {
      await attempt.current();
      attempt.current = null;
      setDeleted(null);
      setDismissedId(null);
      setUndoUncertain(false);
      setNotice("Deletion undone.");
      invalidate();
    } catch (failure) {
      const unknown = !(failure instanceof ApiError) || failure.status >= 500;
      setUndoUncertain(unknown);
      if (!unknown) attempt.current = null;
      setUndoError(
        unknown
          ? "We couldn't confirm Undo. Retry to confirm the same action."
          : failure instanceof ApiError
            ? failure.message
            : "Couldn't undo deletion.",
      );
    } finally {
      inFlight.current = false;
      setUndoBusy(false);
    }
  };
  const transactionBlocked =
    editorLocked || quickAddLocked || undoBusy || undoUncertain;
  // Undo waits while anything else is working, and for someone who may not write.
  const undoBlocked =
    undoBusy ||
    quickAddLocked ||
    editorLocked ||
    clientsLocked ||
    mergeLocked ||
    !writable;
  const otherBlocked = transactionBlocked || mergeLocked;
  const blocked = otherBlocked || clientsLocked;
  const dismiss = () => {
    setOpen(false);
    if (!editorLocked) setSelected(null);
  };
  // What every edit sheet does once its save or delete is confirmed.
  const afterSave = (message: string) => {
    setOpen(false);
    setSelected(null);
    setEditorLocked(false);
    setNotice(message);
    invalidate();
  };
  const afterDelete = (row: Transaction) => {
    setOpen(false);
    setSelected(null);
    setEditorLocked(false);
    setDeleted(row);
    setDismissedId(null);
    setNotice("");
    setUndoError("");
    attempt.current = null;
    invalidate();
  };
  // Duplicate closes the edit sheet and opens Add filled from the saved row (ADR 0058).
  const startDuplicate = (template: DuplicateTemplate) => {
    setOpen(false);
    setSelected(null);
    setDuplicate(template);
  };
  const linkedOpened = useCallback(() => {
    setSelected(null);
    setOpen(false);
  }, []);
  return (
    <CategoryMergeWorkspace
      ledgerId={ledgerId}
      writable={writable}
      blocked={transactionBlocked || clientsLocked || open}
      onLock={setMergeLocked}
    >
      <ClientsWorkspace
        ledgerId={ledgerId}
        actorId={actorId}
        writable={writable}
        blocked={otherBlocked || (open && !selected?.receivableId)}
        onLock={setClientsLocked}
        linkedTransaction={selected?.receivableId ? selected : null}
        onLinkedOpened={linkedOpened}
      >
        <TransactionContext
          value={{
            blocked,
            editorLocked:
              editorLocked ||
              undoBusy ||
              undoUncertain ||
              open ||
              clientsLocked ||
              mergeLocked,
            setQuickAddLocked,
            duplicate,
            endDuplicate: () => setDuplicate(null),
            openTransaction: (row) => {
              if (blocked) return;
              setSelectionSequence((sequence) => sequence + 1);
              setSelected(row);
              setOpen(true);
              setNotice("");
            },
          }}
        >
          {children}
          {editorLocked && !open && (
            <Toast label="Transaction action notification" durationMs={null}>
              <p role="status">A transaction action needs confirmation.</p>
              <button
                type="button"
                className="ui-btn ui-btn-secondary"
                onClick={() => setOpen(true)}
              >
                Resume transaction
              </button>
            </Toast>
          )}
          {selected &&
            !selected.receivableId &&
            ledgerId &&
            (selected.transferId &&
            transfer.data &&
            accounts.data &&
            categories.data ? (
              <TransferForm
                key={selected.id}
                ledgerId={ledgerId}
                transfer={transfer.data}
                accounts={accounts.data}
                writable={writable}
                open={open}
                onDismiss={dismiss}
                onLock={setEditorLocked}
                returnFocusId={`transaction-${selected.id}`}
                onDuplicate={(row) =>
                  startDuplicate(
                    transferTemplate(
                      row,
                      selected.id,
                      accounts.data,
                      categories.data,
                    ),
                  )
                }
                onSaved={() => afterSave("Transfer updated.")}
                onDeleted={afterDelete}
              />
            ) : selected.kind === "adjustment" &&
              detail.data &&
              accounts.data ? (
              <CorrectionEditor
                key={selected.id}
                ledgerId={ledgerId}
                transaction={detail.data}
                account={accounts.data.find(
                  (row) => row.id === detail.data.accountId,
                )}
                writable={writable}
                open={open}
                onDismiss={dismiss}
                onLock={setEditorLocked}
                onSaved={() => afterSave("Balance correction updated.")}
                onDeleted={afterDelete}
              />
            ) : selected.kind !== "adjustment" &&
              !selected.transferId &&
              detail.data &&
              accounts.data &&
              categories.data ? (
              <TransactionEditor
                key={selected.id}
                ledgerId={ledgerId}
                transaction={detail.data}
                accounts={accounts.data}
                categories={categories.data}
                writable={writable}
                open={open}
                onDismiss={dismiss}
                onLock={setEditorLocked}
                onDuplicate={(row) =>
                  startDuplicate(
                    transactionTemplate(row, accounts.data, categories.data),
                  )
                }
                onSaved={() => afterSave("Transaction updated.")}
                onDeleted={afterDelete}
              />
            ) : (
              <LoadingSheet
                open={open}
                title="Transaction details"
                description="Load the latest transaction and its historical labels."
                loadingText="Loading transaction…"
                failedText="Couldn't load this transaction. It may no longer be available."
                failed={
                  detail.isError ||
                  transfer.isError ||
                  accounts.isError ||
                  categories.isError
                }
                onRetry={() => {
                  void detail.refetch();
                  if (selected.transferId) void transfer.refetch();
                  void accounts.refetch();
                  void categories.refetch();
                }}
                onDismiss={dismiss}
                returnFocusId={`transaction-${selected.id}`}
              />
            ))}
          {deleted && dismissedId === toastId && (
            <UndoPill
              label="Undo"
              disabled={undoBlocked}
              dismissDisabled={undoBusy || undoUncertain}
              onUndo={() => void undo()}
              onDismiss={() => {
                setDeleted(null);
                setNotice("");
                setUndoError("");
                attempt.current = null;
              }}
            />
          )}
          {(deleted || notice) && dismissedId !== toastId && (
            <Toast
              label="Transaction history notification"
              durationMs={
                undoBusy || undoUncertain || undoError
                  ? null
                  : toastDuration(!!deleted)
              }
              onExpire={() => {
                if (deleted) setDismissedId(toastId);
                else setNotice("");
              }}
              dismissDisabled={undoBusy || undoUncertain}
              onDismiss={() => {
                setDeleted(null);
                setNotice("");
                setUndoError("");
                attempt.current = null;
              }}
            >
              <p role="status">
                {deleted
                  ? deleted.transferId
                    ? "Transfer deleted."
                    : deleted.kind === "adjustment"
                      ? "Balance correction deleted."
                      : "Transaction deleted."
                  : notice}
              </p>
              {undoError && (
                <p role="alert" className="field-error">
                  {undoError}
                </p>
              )}
              {deleted && (
                <button
                  type="button"
                  className="ui-btn ui-btn-secondary"
                  disabled={undoBlocked}
                  onClick={() => void undo()}
                >
                  {undoBusy
                    ? "Undoing…"
                    : undoUncertain
                      ? "Retry Undo"
                      : "Undo"}
                </button>
              )}
            </Toast>
          )}
        </TransactionContext>
      </ClientsWorkspace>
    </CategoryMergeWorkspace>
  );
}
