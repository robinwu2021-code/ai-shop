import type { EInvoiceApi } from "../contracts/invoice";
import type { Page } from "@/lib/types/common";
import type {
  EInvoice, EInvoiceChannelAccount, EInvoiceChannelAccounts, EInvoiceChannelRequest, EInvoiceChannelRoute,
  EInvoiceProviderCheck, EInvoiceProviderVerification, EInvoiceRange, EInvoiceSeller, EInvoiceTransmission,
} from "../invoice-types";
import { client } from "../http-client";

const enc = encodeURIComponent;
export const eInvoiceHttp: EInvoiceApi = {
  eInvoiceSellers: (q) => client.get<Page<EInvoiceSeller>>("/ops/sales-invoice-sellers", q),
  eInvoiceVerifyProvider: (entityNo) =>
    client.post<EInvoiceProviderVerification>(`/ops/sales-invoice-sellers/${enc(entityNo)}/provider-verifications`, {}),
  eInvoiceFetchRange: (entityNo, storeNo, periodCode) =>
    client.post<EInvoiceRange>(`/ops/sales-invoice-sellers/${enc(entityNo)}/provider-ranges`, periodCode ? { periodCode, storeNo } : { storeNo }),
  eInvoiceRanges: (entityNo, q) => client.get<EInvoiceRange[]>(`/ops/sales-invoice-sellers/${enc(entityNo)}/ranges`, q),
  eInvoiceAssignRangeStore: (entityNo, rangeNo, storeNo) =>
    client.put<EInvoiceRange>(`/ops/sales-invoice-sellers/${enc(entityNo)}/ranges/${enc(rangeNo)}/store`, { storeNo }),
  eInvoiceTransmissions: (q) => client.get<Page<EInvoiceTransmission>>("/ops/sales-invoice-transmissions", q),
  eInvoices: (q) => client.get<Page<EInvoice>>("/ops/sales-invoices", q),
  eInvoiceRetransmit: (invoiceNo) => client.post<EInvoice>(`/ops/sales-invoices/${enc(invoiceNo)}/retransmissions`, {}),
  eInvoiceProviderCheck: (invoiceNo) =>
    client.post<EInvoiceProviderCheck>(`/ops/sales-invoices/${enc(invoiceNo)}/provider-checks`, {}),
  eInvoiceChannelRequests: (q) => client.get<Page<EInvoiceChannelRequest>>("/ops/invoice-channel-requests", q),
  eInvoiceClaimChannelRequest: (requestNo) =>
    client.post<EInvoiceChannelRequest>(`/ops/invoice-channel-requests/${enc(requestNo)}/claims`, {}),
  eInvoiceRejectChannelRequest: (requestNo, merchantReason) =>
    client.post<EInvoiceChannelRequest>(`/ops/invoice-channel-requests/${enc(requestNo)}/rejection`, { merchantReason }),
  eInvoiceChannelAccounts: (entityNo) => client.get<EInvoiceChannelAccounts>("/ops/invoice-channel-accounts", { entityNo }),
  eInvoiceCreateChannelAccount: (cmd) => client.post<EInvoiceChannelAccount>("/ops/invoice-channel-accounts", cmd),
  eInvoiceSubmitChannelCredentials: (accountNo, cmd) =>
    client.post<EInvoiceChannelRoute>(`/ops/invoice-channel-accounts/${enc(accountNo)}/credentials`, cmd),
  eInvoiceActivateChannelAccount: (cmd) => client.post<EInvoiceChannelRoute>("/ops/invoice-channel-routes/activations", cmd),
};
