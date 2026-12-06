import type { Page } from "@/lib/types/common";
import type {
  EInvoice, EInvoiceProviderCheck, EInvoiceProviderVerification, EInvoiceQuery, EInvoiceRange, EInvoiceSeller,
  EInvoiceSellerQuery, EInvoiceTransmission, EInvoiceTransmissionQuery,
} from "../invoice-types";

/** 运营端 · 电子发票（finance:invoice:read 看；finance:invoice:verify 核验、领号、重传、查单）。 */
export interface EInvoiceApi {
  eInvoiceSellers(q: EInvoiceSellerQuery): Promise<Page<EInvoiceSeller>>;
  /** 代商家核验加值中心账号；通过即解除认证失败造成的上传暂停 */
  eInvoiceVerifyProvider(entityNo: string): Promise<EInvoiceProviderVerification>;
  /** 代商家向加值中心领号段；号段归 storeNo 这家店（字轨按店，必填）；periodCode 不传 = 当期 */
  eInvoiceFetchRange(entityNo: string, storeNo: string, periodCode?: string): Promise<EInvoiceRange>;
  /** 营业人的号段；storeNo 给了只看该店专用与主体共用（"*"），不给 = 全部 */
  eInvoiceRanges(entityNo: string, q: { periodCode?: string; storeNo?: string }): Promise<EInvoiceRange[]>;
  /** 把没用过的主体共用号段（"*"）改派到某家店 */
  eInvoiceAssignRangeStore(entityNo: string, rangeNo: string, storeNo: string): Promise<EInvoiceRange>;
  eInvoiceTransmissions(q: EInvoiceTransmissionQuery): Promise<Page<EInvoiceTransmission>>;
  eInvoices(q: EInvoiceQuery): Promise<Page<EInvoice>>;
  /** 代商家重传待人工处理的上传 */
  eInvoiceRetransmit(invoiceNo: string): Promise<EInvoice>;
  /** 代商家向服务商查单并对账 */
  eInvoiceProviderCheck(invoiceNo: string): Promise<EInvoiceProviderCheck>;
}
