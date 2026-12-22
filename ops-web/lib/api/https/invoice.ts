import type { EInvoiceApi } from "../contracts/invoice";
import type { Page } from "@/lib/types/common";
import type {
  EInvoice, EInvoiceChannelAccount, EInvoiceChannelAccounts, EInvoiceChannelRequest, EInvoiceChannelRoute,
  EInvoiceProviderCheck, EInvoiceProviderVerification, EInvoiceRange, EInvoiceSeller, EInvoiceTransmission,
} from "../invoice-types";
import { client } from "../http-client";

export const eInvoiceHttp: EInvoiceApi = {
  eInvoiceSellers: (q) => client.get<Page<EInvoiceSeller>>("/ops/sales-invoice-sellers", q),
  eInvoiceVerifyProvider: (entityNo) =>
    client.post<EInvoiceProviderVerification>("/ops/sales-invoice-seller/provider-verifications", { entityNo }),
  eInvoiceFetchRange: (entityNo, storeNo, periodCode) =>
    client.post<EInvoiceRange>("/ops/sales-invoice-seller/provider-ranges", { entityNo, storeNo, ...(periodCode ? { periodCode } : {}) }),
  eInvoiceRanges: (entityNo, q) => client.get<EInvoiceRange[]>("/ops/sales-invoice-seller/ranges", { ...q, entityNo }),
  eInvoiceAssignRangeStore: (entityNo, rangeNo, storeNo) =>
    client.post<EInvoiceRange>("/ops/sales-invoice-seller/range/store", { entityNo, rangeNo, storeNo }),
  eInvoiceTransmissions: (q) => client.get<Page<EInvoiceTransmission>>("/ops/sales-invoice-transmissions", q),
  eInvoices: (q) => client.get<Page<EInvoice>>("/ops/sales-invoices", q),
  eInvoiceRetransmit: (invoiceNo) => client.post<EInvoice>("/ops/sales-invoice/retransmissions", { invoiceNo }),
  eInvoiceProviderCheck: (invoiceNo) =>
    client.post<EInvoiceProviderCheck>("/ops/sales-invoice/provider-checks", { invoiceNo }),
  eInvoiceChannelRequests: (q) => client.get<Page<EInvoiceChannelRequest>>("/ops/invoice-channel-requests", q),
  eInvoiceClaimChannelRequest: (requestNo) =>
    client.post<EInvoiceChannelRequest>("/ops/invoice-channel-request/claims", { requestNo }),
  eInvoiceRejectChannelRequest: (requestNo, merchantReason) =>
    client.post<EInvoiceChannelRequest>("/ops/invoice-channel-request/rejection", { requestNo, merchantReason }),
  eInvoiceChannelAccounts: (entityNo) => client.get<EInvoiceChannelAccounts>("/ops/invoice-channel-accounts", { entityNo }),
  eInvoiceCreateChannelAccount: (cmd) => client.post<EInvoiceChannelAccount>("/ops/invoice-channel-accounts", cmd),
  eInvoiceSubmitChannelCredentials: (accountNo, cmd) =>
    client.post<EInvoiceChannelRoute>("/ops/invoice-channel-account/credentials", { ...cmd, accountNo }),
  eInvoiceActivateChannelAccount: (cmd) => client.post<EInvoiceChannelRoute>("/ops/invoice-channel-routes/activations", cmd),
};
