import { cleanup, render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, expect, it, vi } from "vitest";
import { DeleteTrigger } from "./delete-trigger";

afterEach(cleanup);

it("shows the short word when given one but keeps the full name for screen readers and the tooltip", async () => {
  const onClick = vi.fn();
  render(
    <DeleteTrigger
      label="Delete transaction"
      text="Delete"
      onClick={onClick}
    />,
  );
  const button = screen.getByRole("button", { name: "Delete transaction" });
  expect(button).toHaveTextContent(/^Delete$/);
  expect(button).toHaveAttribute("title", "Delete transaction");
  await userEvent.click(button);
  expect(onClick).toHaveBeenCalledTimes(1);
});

it("shows the whole label when there is no short word", () => {
  render(<DeleteTrigger label="Delete loan" onClick={vi.fn()} />);
  expect(screen.getByRole("button", { name: "Delete loan" })).toHaveTextContent(
    "Delete loan",
  );
});
