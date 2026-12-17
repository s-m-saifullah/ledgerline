import { Copy } from "lucide-react";
import "./icon-trigger.css";

/**
 * Starts a new transaction from a saved one (ADR 0058). Only its icon at every width: with Delete transaction and
 * Save changes the word does not fit a drawer's footer. The name is for screen readers and the tooltip.
 */
export function DuplicateTrigger({
  id,
  label,
  disabled,
  onClick,
}: {
  id?: string;
  /** What it names, for screen readers and the tooltip ("Duplicate transaction"). */
  label: string;
  disabled?: boolean;
  onClick: () => void;
}) {
  return (
    <button
      id={id}
      type="button"
      className="ui-btn ui-btn-secondary ui-trigger-icon"
      title={label}
      aria-label={label}
      disabled={disabled}
      onClick={onClick}
    >
      <Copy size={18} aria-hidden="true" />
    </button>
  );
}
