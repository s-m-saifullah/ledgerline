import { ChevronDown } from "lucide-react";
import type { ReactNode } from "react";
import "./fold.css";

/**
 * A shut card with one summary row that opens to more rows (Tags' archived, Users' recently deleted). A native
 * `<details>`, so the keyboard and screen readers get it for free; the rows inside are laid out by the caller.
 * Give `open` and `onToggle` to keep whether it is open somewhere else (the total on Transactions remembers it).
 */
export function Fold({
  summary,
  children,
  open,
  onToggle,
  className,
}: {
  summary: string;
  children: ReactNode;
  open?: boolean;
  onToggle?: (open: boolean) => void;
  className?: string;
}) {
  return (
    <details
      className={`ui-card ui-fold${className ? ` ${className}` : ""}`}
      {...(open === undefined ? {} : { open })}
      {...(onToggle
        ? { onToggle: (event) => onToggle(event.currentTarget.open) }
        : {})}
    >
      <summary>
        <span>{summary}</span>
        <ChevronDown size={18} aria-hidden="true" />
      </summary>
      <div className="ui-fold-body">{children}</div>
    </details>
  );
}
