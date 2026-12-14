/**
 * 运营端 · 电子发票（后端 OpsSalesInvoiceController，TDD-发票模块 §18）。
 * 与「买家开票申请」（/ops/invoice-requests，平台人工开票）不是一回事：这里是门店当场开的法定电子发票。
 */

/** 营业人一览的问题筛选 */
/** 生效供应商的来源 */
export type EInvoiceGatewaySource = "MERCHANT" | "DEFAULT";
export type EInvoiceProblem = "HELD" | "OVERDUE" | "REVIEW" | "BACKLOG" | "LOW_RANGE" | "SELLER_MISMATCH";
/** 上传任务状态（与后端 ivc_transmission.status 逐字一致） */
export type EInvoiceUploadStatus = "PENDING" | "SENDING" | "SENT" | "FAILED" | "HELD" | "REVIEW";

export interface EInvoiceSeller {
  entityNo: string;
  regimeCode: string;
  sellerTaxId: string;
  sellerName: string;
  /** 当前生效的供应商 */
  gatewayCode: string;
  /** MERCHANT 商家自选 / DEFAULT 跟随市场默认（平台改配置即切换） */
  gatewaySource: EInvoiceGatewaySource;
  status: string;
  providerAccountCode?: string | null;
  providerCredentialConfigured: boolean;
  /** 账号认证失败造成的上传暂停原因；空 = 正常 */
  providerHoldReason?: string | null;
  providerHeldAt?: string | null;
  currentPeriod?: string | null;
  currentRemaining: number;
  rangeLowWater: number;
  autoFetchRanges: boolean;
  pending: number;
  held: number;
  needsReview: number;
  dueSoon: number;
  overdue: number;
  /** 生效供应商的能力集合（VERIFY_ACCOUNT / ALLOCATE_RANGE / QUERY_STATUS …），按它显示处置按钮 */
  capabilities?: string[];
  /** 主体登记的发票使用类型（台湾发票 P1 S8）；查不到为空 */
  invoiceUsage?: string | null;
  /** 营业人统编与主体登记是否一致；主体没有统编或查不到时为空 */
  sellerMatchesEntity?: boolean | null;
  /** 主体登记的统编，不一致时对照 */
  entitySellerTaxId?: string | null;
  /** 本环境使用中的通道账户 */
  activeAccountNo?: string | null;
}

export interface EInvoiceSellerQuery {
  gatewayCode?: string;
  problem?: EInvoiceProblem;
  keyword?: string;
  page: number;
  size: number;
}

export interface EInvoiceTransmission {
  transmissionNo: string;
  entityNo: string;
  storeNo?: string | null;
  /** ISSUE / VOID / ALLOWANCE / ALLOWANCE_VOID */
  messageType: string;
  refNo: string;
  invoiceNo: string;
  fiscalNumber?: string | null;
  gatewayCode: string;
  /** 本任务所用供应商的能力集合 */
  capabilities?: string[];
  status: EInvoiceUploadStatus;
  attempts: number;
  lastError?: string | null;
  nextAttemptAt?: string | null;
  reportDeadlineAt?: string | null;
  overdue: boolean;
  createdAt: string;
}

export interface EInvoiceTransmissionQuery {
  entityNo?: string;
  status?: EInvoiceUploadStatus;
  overdue?: boolean;
  page: number;
  size: number;
}

/** 发票（后端 InvoiceVO 的运营端用到的字段） */
export interface EInvoice {
  invoiceNo: string;
  storeNo: string;
  sellerName: string;
  sellerTaxId: string;
  fiscalNumber: string;
  periodCode: string;
  issuedAt: string;
  currency: string;
  totalMinor: number;
  status: string;
  uploadStatus?: EInvoiceUploadStatus | null;
  uploadDeadlineAt?: string | null;
}

export interface EInvoiceQuery {
  entityNo?: string;
  storeNo?: string;
  fiscalNumber?: string;
  periodCode?: string;
  status?: string;
  page: number;
  size: number;
}

export interface EInvoiceProviderCheck {
  providerState: string;
  providerCode: string;
  expectedState: string;
  /** CONSISTENT / PENDING_UPLOAD / MISMATCH */
  verdict: string;
  reconciled: string[];
  checkedAt: string;
}

export interface EInvoiceProviderVerification {
  taxId: string;
  name?: string | null;
  qrKeyStored: boolean;
}

export interface EInvoiceRange {
  rangeNo: string;
  periodCode: string;
  track: string;
  startNo: number;
  endNo: number;
  remaining: number;
  regimeCode?: string;
  /** 使用门店；"*" = 主体内各店共用（存量，可改派到门店） */
  storeNo?: string;
  nextNo?: number;
  status?: string;
  /** MANUAL 商家登记 / PROVIDER 服务商配给 */
  allocationOwner?: string;
}

/** 发票开通代办（台湾发票 P1 S14）：店长在 Pocket 提交，运营认领后代建账户、代录凭据，启用即完成 */
export type EInvoiceChannelRequestStatus = "SUBMITTED" | "PROCESSING" | "DONE" | "REJECTED" | "CANCELLED";

export interface EInvoiceChannelRequest {
  requestNo: string;
  entityNo: string;
  storeNo: string;
  regimeCode: string;
  channelCode: string;
  contactName?: string | null;
  contactPhone?: string | null;
  note?: string | null;
  status: EInvoiceChannelRequestStatus;
  accountNo?: string | null;
  handlerNo?: string | null;
  rejectReason?: string | null;
  createdBy?: string | null;
  createdAt: string;
  updatedAt?: string | null;
  /** 同主体同厂商其他代办单的送出门店（发票设置优化 O1） */
  relatedStores?: string[];
}

export interface EInvoiceChannelRequestQuery {
  status?: EInvoiceChannelRequestStatus;
  entityNo?: string;
  page?: number;
  size?: number;
}

/** 开票通道账户；status PENDING 待录凭据 / ACTIVE 已核验 */
export interface EInvoiceChannelAccount {
  accountNo: string;
  entityNo: string;
  regimeCode: string;
  channelCode: string;
  environment: string;
  sellerTaxId?: string | null;
  currentRevision: number;
  status: string;
  verifiedAt?: string | null;
}

export interface EInvoiceChannelRoute {
  entityNo: string;
  regimeCode: string;
  environment: string;
  activeAccountNo: string;
  routeVersion: number;
  updatedAt?: string | null;
}

export interface EInvoiceChannelAccounts {
  accounts: EInvoiceChannelAccount[];
  routes: EInvoiceChannelRoute[];
}

/** 代录凭据：只走请求体，前端不留存 */
export interface EInvoiceChannelCredentials {
  entityNo: string;
  user: string;
  password: string;
  qrAesKeyHex?: string;
  /** 启用后绑定的号段 */
  rangeNo: string;
  /** 当前路由版本；还没有路由时 0 */
  expectedRouteVersion: number;
}
