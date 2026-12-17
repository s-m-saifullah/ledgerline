import { getClient, getPayment, getReceipt, getService } from "../api";
import type { ClientOperation } from "./types";

/** The operation with everything it names read again, so a sheet always works from the latest saved details. */
export async function loadOperation(
  ledgerId: string,
  next: ClientOperation,
): Promise<ClientOperation> {
  let loaded = next;
  if (next.kind === "contact" && next.client)
    loaded = { ...next, client: await getClient(ledgerId, next.client.id) };
  else if (next.kind === "service")
    loaded = {
      ...next,
      client: await getClient(ledgerId, next.client.id),
      ...(next.service
        ? { service: await getService(ledgerId, next.service.id) }
        : {}),
      ...(next.from ? { from: await getService(ledgerId, next.from.id) } : {}),
    };
  else if (next.kind === "receipt")
    loaded = {
      ...next,
      client: await getClient(ledgerId, next.client.id),
      ...(next.receipt || next.receiptId
        ? {
            receipt: await getReceipt(
              ledgerId,
              (next.receipt?.id ?? next.receiptId) as string,
            ),
          }
        : {}),
      ...(next.from ? { from: await getReceipt(ledgerId, next.from.id) } : {}),
    };
  else if (next.kind === "payment") {
    const service = await getService(ledgerId, next.service.id);
    loaded = {
      ...next,
      service,
      client: await getClient(ledgerId, service.contactId),
      ...(next.payment
        ? {
            payment: await getPayment(ledgerId, service.id, next.payment.id),
          }
        : {}),
      ...(next.from
        ? { from: await getPayment(ledgerId, service.id, next.from.id) }
        : {}),
    };
  } else if (next.kind === "action") {
    loaded = {
      ...next,
      ...(next.client
        ? { client: await getClient(ledgerId, next.client.id) }
        : {}),
      ...(next.service
        ? { service: await getService(ledgerId, next.service.id) }
        : {}),
      ...(next.receipt || next.receiptId
        ? {
            receipt: await getReceipt(
              ledgerId,
              (next.receipt?.id ?? next.receiptId) as string,
            ),
          }
        : {}),
      ...(next.payment
        ? {
            payment: await getPayment(
              ledgerId,
              next.payment.receivableId,
              next.payment.id,
            ),
          }
        : {}),
    };
    if (loaded.payment) loaded.service = loaded.payment.receivable;
  }
  return loaded;
}
