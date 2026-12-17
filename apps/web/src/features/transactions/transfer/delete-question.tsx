import { Overlay } from "../../../components/overlay";

/** The question before a transfer is deleted: both legs go, and the fee and the bonus may go with them. */
export function TransferDeleteQuestion({
  open,
  busy,
  onDismiss,
  onDelete,
  bonus,
  fee,
}: {
  open: boolean;
  busy: boolean;
  onDismiss: () => void;
  onDelete: () => void;
  /** Shown only when the transfer has one; `checked` is whether it is deleted too. */
  bonus: { checked: boolean; onChange: (checked: boolean) => void } | null;
  fee: { checked: boolean; onChange: (checked: boolean) => void } | null;
}) {
  return (
    <Overlay
      kind="question"
      open={open}
      title="Delete this transfer?"
      busy={busy}
      onDismiss={onDismiss}
      returnFocusId="delete-transfer"
      fallbackFocusId="main-content"
      footer={
        <button
          type="button"
          className="ui-btn ui-btn-danger-filled"
          disabled={busy}
          onClick={onDelete}
        >
          Delete
        </button>
      }
    >
      <p>Both legs will be deleted. You can undo the deletion.</p>
      {bonus && (
        <label className="split-toggle">
          <input
            type="checkbox"
            checked={bonus.checked}
            onChange={(event) => bonus.onChange(event.target.checked)}
          />{" "}
          Also delete its bonus transaction
        </label>
      )}
      {fee && (
        <label className="split-toggle">
          <input
            type="checkbox"
            checked={fee.checked}
            onChange={(event) => fee.onChange(event.target.checked)}
          />{" "}
          Also delete its fee transaction
        </label>
      )}
    </Overlay>
  );
}
