import type { PrintApi } from "../contracts/print";
import type { PrintAlert, PrintFleetHealth, PrintOperation } from "../print-types";
import { client } from "../http-client";
export const printHttp:PrintApi={
 printHealth: (q) =>client.get<PrintFleetHealth>("/ops/print/health",q),
 printAlerts: (q) =>client.get<PrintAlert[]>("/ops/print/alerts",q),
 reconcilePrint: (q, key) =>client.post<PrintOperation>("/ops/print/reconciliations",q,undefined,{"Idempotency-Key":key}),
};
