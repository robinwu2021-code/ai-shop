import type { PrintTarget, PrintFleetHealth, PrintAlert, PrintReconcileRequest, PrintOperation } from "../print-types";

export interface PrintApi {
  /** Scoped fleet health from PrintMonitorDtos. */
  printHealth(q: PrintTarget): Promise<PrintFleetHealth>;

  /** Scoped alerts derived from print state; optional severity filter (CRITICAL / WARN / INFO). */
  printAlerts(q: PrintTarget & {severity?: string}): Promise<PrintAlert[]>;

  /** Audited maintenance; same key is retained for exact-intent error recovery. The result is returned once, there is no operation lookup. */
  reconcilePrint(q: PrintReconcileRequest, idempotencyKey: string): Promise<PrintOperation>;
}
