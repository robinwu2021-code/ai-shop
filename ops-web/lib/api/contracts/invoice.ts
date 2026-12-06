import type { Page } from "@/lib/types/common";
import type {
  EInvoice, EInvoiceProviderCheck, EInvoiceProviderVerification, EInvoiceQuery, EInvoiceRange, EInvoiceSeller,
  EInvoiceSellerQuery, EInvoiceTransmission, EInvoiceTransmissionQuery,
  EInvoiceChannelAccount, EInvoiceChannelAccounts, EInvoiceChannelCredentials, EInvoiceChannelRequest,
  EInvoiceChannelRequestQuery, EInvoiceChannelRoute,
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
  /** 开通代办队列（未完成的排前面），按运营数据范围过滤 */
  eInvoiceChannelRequests(q: EInvoiceChannelRequestQuery): Promise<Page<EInvoiceChannelRequest>>;
  /** 认领代办：SUBMITTED → PROCESSING */
  eInvoiceClaimChannelRequest(requestNo: string): Promise<EInvoiceChannelRequest>;
  /** 驳回代办；原因给店长看 */
  eInvoiceRejectChannelRequest(requestNo: string, merchantReason: string): Promise<EInvoiceChannelRequest>;
  /** 营业人在本环境的开票通道账户与使用中的路由 */
  eInvoiceChannelAccounts(entityNo: string): Promise<EInvoiceChannelAccounts>;
  /** 代建通道账户；营业人没有发票设定时按主体资料先建一份；带 requestNo 挂到代办上 */
  eInvoiceCreateChannelAccount(cmd: { entityNo: string; channelCode: string; accountCode?: string; regimeCode?: string; requestNo?: string }): Promise<EInvoiceChannelAccount>;
  /** 代录凭据（finance:invoice:credential）；核验通过即启用并切为使用中，挂着的代办随之完成 */
  eInvoiceSubmitChannelCredentials(accountNo: string, cmd: EInvoiceChannelCredentials): Promise<EInvoiceChannelRoute>;
  /** 把已核验账户设为使用中 */
  eInvoiceActivateChannelAccount(cmd: { entityNo: string; accountNo: string; expectedRouteVersion: number; rangeNo: string }): Promise<EInvoiceChannelRoute>;
}
