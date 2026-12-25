export interface P3Options {
  merchantNo: string;
  storeNo: string;
  blockers: string[];
  accounts: { accountNo: string; testMode: boolean; posProductOpen: boolean; blockers: string[] }[];
}
export type P3Registration = Pick<P3Options,"merchantNo"|"storeNo"> & {
  accountNo: string; sn: string; model: string; reason: string;
};
export function eligibleAccounts(store: {storeNo: string; merchantNo: string | null}, options: P3Options) {
  if (!store.merchantNo || store.merchantNo !== options.merchantNo || store.storeNo !== options.storeNo || options.blockers.length) return [];
  return options.accounts.filter(a => a.posProductOpen && typeof a.testMode === "boolean" && !a.blockers.length);
}
export function normalizeSn(raw: string) {
  const sn = raw.replace(/\s+/g, "").toUpperCase();
  return sn.length <= 64 ? sn : "";
}

export interface OpenItem { kind: string; no: string; status: string; closable: boolean }
export function canClosePayment(w: Omit<OpenItem, "no">) {
  return w.kind === "ORDER" && w.status === "AWAITING_PAYMENT" && w.closable === true;
}
