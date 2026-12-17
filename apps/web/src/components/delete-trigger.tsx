import { Trash2 } from "lucide-react";
import "./icon-trigger.css";

/** The first step of deleting: only the trash on a phone, the words from 700 px. It asks; it never deletes. */
export function DeleteTrigger({
  id,
  label,
  text,
  disabled,
  onClick,
}: {
  id?: string;
  /** What it names, for the tooltip and screen readers ("Delete transaction"). */
  label: string;
  /** The word shown from 700 px when it should be shorter than the label ("Delete"). */
  text?: string;
  disabled?: boolean;
  onClick: () => void;
}) {
  return (
    <button
      id={id}
      type="button"
      className="ui-btn ui-btn-secondary ui-btn-danger ui-trigger"
      title={label}
      {...(text ? { "aria-label": label } : {})}
      disabled={disabled}
      onClick={onClick}
    >
      <Trash2 size={18} aria-hidden="true" />
      <span className="ui-trigger-label">{text ?? label}</span>
    </button>
  );
}
