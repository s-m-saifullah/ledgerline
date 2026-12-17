import { newId, type Receivable } from "@ledgerline/shared";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { cleanup, render, screen, within } from "@testing-library/react";
import { afterEach, expect, it, vi } from "vitest";
import { json } from "../../test-support/category-fixtures";
import { ServiceSheet } from "./service-sheet";

const open = vi.fn();
vi.mock("./workspace", () => ({
  useClientsWorkspace: () => ({ blocked: false, deletedClientId: null, open }),
}));
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});
const usd = (amount: number) => ({ amount, currency: "USD" as const });
const stamp = "2026-10-01T00:00:00.000Z";
const service: Receivable = {
  id: newId(),
  ledgerId: newId(),
  contactId: newId(),
  description: "Website work",
  serviceDate: "2026-10-07",
  serviceTime: null,
  dueDate: null,
  amount: usd(30000),
  version: 1,
  createdAt: stamp,
  updatedAt: stamp,
  received: usd(0),
  remaining: usd(30000),
  outstanding: usd(30000),
  status: "unpaid",
  writtenOffAt: null,
  writtenOffAmount: null,
  writeOffReason: null,
};

it("offers no Edit or Duplicate while the client has not loaded, since both need the client", async () => {
  vi.stubGlobal(
    "fetch",
    vi.fn<typeof fetch>(async () => json({ items: [], nextCursor: null })),
  );
  render(
    <QueryClientProvider client={new QueryClient()}>
      <ServiceSheet
        service={service}
        client={undefined}
        ledgerId={service.ledgerId}
        writable
        today="2026-12-17"
        onClose={vi.fn()}
      />
    </QueryClientProvider>,
  );
  const sheet = await screen.findByRole("dialog", { name: "Website work" });
  expect(within(sheet).getByText("Record payment")).toBeTruthy();
  expect(within(sheet).queryByText("Edit service")).toBeNull();
  expect(within(sheet).queryByText("Duplicate service")).toBeNull();
});
