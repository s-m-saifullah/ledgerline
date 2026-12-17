import { cleanup, render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, expect, it, vi } from "vitest";
import { DuplicateTrigger } from "./duplicate-trigger";

afterEach(cleanup);

it("is a plain button named for what it duplicates, with the same name as its tooltip", async () => {
  const submitted = vi.fn((event: Event) => event.preventDefault());
  const onClick = vi.fn();
  render(
    <form onSubmit={(event) => submitted(event.nativeEvent)}>
      <DuplicateTrigger
        id="dup"
        label="Duplicate transaction"
        onClick={onClick}
      />
    </form>,
  );
  const button = screen.getByRole("button", { name: "Duplicate transaction" });
  expect(button).toHaveAttribute("id", "dup");
  expect(button).toHaveAttribute("title", "Duplicate transaction");
  expect(button).toHaveAttribute("aria-label", "Duplicate transaction");
  expect(button).toHaveAttribute("type", "button");
  await userEvent.click(button);
  expect(onClick).toHaveBeenCalledTimes(1);
  expect(submitted).not.toHaveBeenCalled();
});

it("does nothing while disabled", async () => {
  const onClick = vi.fn();
  render(
    <DuplicateTrigger label="Duplicate transfer" disabled onClick={onClick} />,
  );
  const button = screen.getByRole("button", { name: "Duplicate transfer" });
  expect(button).toBeDisabled();
  await userEvent.click(button);
  expect(onClick).not.toHaveBeenCalled();
});
