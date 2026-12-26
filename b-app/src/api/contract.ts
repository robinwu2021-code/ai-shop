import type { ScheduledReachReq } from "./requests";
import type { ScheduledReachResult } from "./response-types";
import type {SalesInvoiceApi} from "./sales-invoice";
import type {StoredValueFinanceApi} from "./stored-value-finance";
import type { PayApi } from "./pay";
import type { MallApi } from "./mall";
import type { StoredValueGovernanceApi } from "./stored-value-governance";
import type { IssuerApi } from "./stored-value-issuers";
import type { ManagementApi } from "./management-types";
import type { OrderPointsEarning } from "@shared/types";
import type { AppVersionInfo, FeedbackReceipt, MerchantFeedback } from "@shared/types";
import type * as SV from './stored-value-types';
import type { StorePointStatementPage, StorePointStatementChange, StorePointStatement, StorePointStatementLinePage, StorePointStatementReceipt } from "@shared/types";
// B 端唯一契约。页面只依赖这个接口，不感知 mock / 真实后端。
// 端点对齐后端 B 端 BFF `/mb/**`（C 端是 `/mp/**`）。
//
// 类型全部来自 @shared/types —— **不在这里重复定义**。同一笔订单两端看到的是同一个
// Order 结构，只是可见字段与可执行动作不同；各定义一份必然漂移。
import type { PAY_MODE } from "@shared/utils/constants";
import type {
  MerchantAfterSaleWorkItem,
  MerchantFulfillmentChange,
  MerchantFulfillmentOptions,
  MerchantInventoryTrace,
  MerchantOrderWorkItem,
} from "./response-types";
export type { MerchantInventoryTrace } from "./response-types";
import type {
  // 进销存（P-18）
  StockOverview,
  StockSummary,
  ShipmentTrace,
  LogisticsUpdateRecord,
  ShipPrecheck,
  ActivityConflict,
  AfterSale,
  AppointmentEntry,
  AppointmentSlot,
  ArrivalIssueKind,
  AudienceItem,
  AudiencePreview,
  BatchPeriod,
  BatchPeriodDetail,
  BatchPurchaseLine,
  BatchTagResult,
  BizScope,
  Carrier,
  Category,
  CertRecognition,
  Community,
  CommunityApply,
  CommunityApplyReq,
  CouponIssueBatch,
  CouponRedeemResult,
  CouponRedeemView,
  CrossStoreCompare,
  CrossStoreOverview,
  CurrencyCode,
  CustomerReference,
  DailyFlowPage,
  DailyReport,
  DeliveryRule,
  Entity,
  EntityStores,
  FulfillmentImpactItem,
  GeoReverseResult,
  GeoTip,
  Goods,
  GoodsInvMode,
  GoodsParam,
  GoodsRank,
  GoodsStatus,
  GroupBuy,
  GroupPickupOption,
  GroupRequest,
  I18nText,
  IncomeSummary,
  InvCategorySetting,
  InvMode,
  InvModeChange,
  LoginReq,
  MarketId,
  MarketingSummary,
  MasterData,
  Member,
  MemberDetail,
  MemberMergePreview,
  MemberSegment,
  MemberSegmentDetail,
  MemberSegmentPreview,
  MemberSegmentRule,
  MemberSetting,
  MemberStats,
  MemberTag,
  MemberTagUsage,
  MerchantApplyReq,
  MerchantApplyStatus,
  MerchantCoupon,
  MerchantCouponDraft,
  MerchantCustomer,
  MerchantLoginResp,
  MerchantPlan,
  StorePointType,
  StorePointAccount,
  StorePointEntryPage,
  StorePointTerms,
  StorePointAgreement,
  StorePointSignRequest,
  MerchantProfile,
  MerchantRole,
  MerchantSpecDim,
  MerchantStaff,
  MerchantStats,
  MerchantTodo,
  Message,
  MonthlyReport,
  MyDebt,
  MyQualifications,
  MySettleBatch,
  OfflineSaleRow,
  Order,
  OrderStatus,
  PageQuery,
  PageResult,
  PaymentApplyment,
  PermOption,
  PickingRow,
  PickupCandidate,
  PickupOrder,
  PickupOverview,
  PlatformActivity,
  PlatformEnrollment,
  Poster,
  Qualification,
  QualificationSaveReq,
  Quote,
  RateCard,
  ReachPlan,
  ReachResult,
  ReachTask,
  Region,
  RegionSearchResult,
  ScopeParseResult,
  Review,
  SaleMode,
  ScopePreview,
  SellRule,
  ServiceArea,
  SettleBill,
  ShareKit,
  SkuIdentityReport,
  SpecOption,
  SpecOverride,
  SpecTemplate,
  SpecValueAdded,
  SpuStd,
  StaffLog,
  StaffRole,
  StockAlignMode,
  StockAlignRow,
  StockAlignmentBatch,
  StockBalance,
  StockCount,
  StockCountFilled,
  StockCrossStoreRow,
  StockDocument,
  StockItemDetail,
  StockLedgerPage,
  StockLineReq,
  StockLocation,
  StockMonthly,
  StockRank,
  StockSyncOperationRecord,
  StockSyncState,
  StockTransfer,
  Store,
  StoreActivity,
  StoreActivityDraft,
  StoreCategory,
  StoreCategorySpecs,
  StoreFulfillment,
  StoreProfile,
  StoreQrcode,
  Supplier,
  VerifyBatchResult,
  VerifyResult,
  RefundMode,
} from "@shared/types";

/** 拍照识别的结果。全部是**建议值**，店主可改可弃 */
/**
 * 对账单。**这是凭证不是报表** —— 小微供应商没有发票、没有对公流水，
 * 平台出的这份对账单是他唯一能说明「这笔钱是怎么来的」的东西。
 * 所以每一行都要能与外部账单勾对，且必须导得出去留存。
 */
/** 支付方式，与后端 PayModes 逐字一致。ONLINE 恒在，商家只决定要不要加 OFFLINE */
export type PayMode = (typeof PAY_MODE)[keyof typeof PAY_MODE];

export type { LogisticsUpdateRecord } from "@shared/types";

/** 门店收款方式。与后端 StorePaySettingService.PaySettingVO 同形 */
export interface StorePaySetting {
  storeNo: string;
  /** 买家可选「到店付款」，钱当面付给商家、平台不代收 */
  offlinePayEnabled: boolean;
  /** 商家自送 + 当面收款。关线下收款时后端连带关掉 */
  codEnabled: boolean;
  /** 主体有没有有效营业执照 —— 没有时开线下收款会被拒（80012），端上先说清楚 */
  qualified: boolean;
}

/** 一件商品支持的付款方式 */
export interface GoodsPayMode {
  goodsNo: string;
  payModes: PayMode[];
}

/** 密钥票据的端：B = 店主（btk_），OPS = 运营（otk_）。与后端 AutomationTicketVerifier.TicketRealm 同名 */
/**
 * 商家能自己开关的四条通道。
 *
 * <p>**与后端 `MchNotifyPref.SWITCHABLE` 的顺序一致**，而这里不重写一份名单 ——
 * 页面渲染用后端回的 `switches` 的键序，端上只需要这个类型做收窄。
 * 自己再列一份的后果是「后端加了第五条，页面上少一个开关」，而且零报错。
 *
 * <p>**没有 INAPP**：站内信是事实记录，恒发不可关。
 */
export type NotifyChannelCode = "WXSUB" | "WEBHOOK" | "SMS" | "MAIL" | "PUSH";

/** 一个场景的一组开关。`switches` 的键序即页面顺序 */
export interface NotifySceneSwitches {
  scene: string;
  switches: Record<string, boolean>;
}

export interface NotifySetting {
  /** 三个场景各一组：来单 / 售后申请 / 新评价。每件事都列五条通道，有的开了也没用；只给旧后端兜底 */
  scenes: NotifySceneSwitches[];
  /** 这家店能设的全部店员消息，顺序即页面顺序，只列真的会发的通道。旧后端没有这一栏 */
  items?: NotifySceneSwitches[];
  /** 这家店能设的顾客消息，口径同 `items`；站内消息照发。旧后端没有这一栏 */
  customerItems?: NotifySceneSwitches[];
  /**
   * 本店自填的额外短信号，**原值回显** —— 店主要能核对填对没有。
   * 最多两个；店主自己的登录手机号恒发、不在这里。
   */
  extraPhones: string[];
  /** 店主的登录手机号，只读。页面上标成「登录手机号」且不可删 */
  ownerPhone: string | null;
  /** 邮件地址，原值回显；空 = 没填 */
  email: string | null;
  /**
   * 本店的企微群配过没有。**URL 本身永远不下发** ——
   * 库里存的是明文（2026-10-10 的决定），但那是存储，不是下发：它仍然是凭据。
   */
  wecomReady: boolean;
}

export type AutomationRealm = "B" | "OPS";

/** 密钥票据换出的会话（ADR-027）。realm 为 B 时 token 是 btk_ */
export interface AutomationSession {
  realm: AutomationRealm;
  subject: string;
  token: string;
}

/**
 * 快递代下单（TDD-快递100商家寄件）。一家快递的报价，单位分。
 * `listPriceMinor` 是快递公司标准价，`priceMinor` 是平台实付的折后价 —— 两个都给，商家看得出省了多少。
 */
export interface ExpressQuote {
  /** 微信 delivery_id，与 `EXPRESS_COMPANIES` 同一套码 */
  carrier: string;
  carrierName: string;
  priceMinor: number;
  listPriceMinor: number;
}

/** 本店可选的一家快递公司（TDD-商户App快递公司 E1、E5） */
export interface ExpressCompanyOption {
  /** 承运商码：大陆是微信 delivery_id，台湾是我方自定义码；发货、改运单、发货设置都提交它 */
  code: string;
  /** 按市场原文给的展示名（不随语言翻译） */
  name: string;
  /** false = 照样能发货，只是查不到轨迹 */
  traceSupported: boolean;
}

/**
 * 本店能选的快递公司（`GET /biz/express/companies`，TDD-商户App快递公司）。
 * `companies` 的顺序就是发货界面的显示顺序；只随后端发版变化，按门店缓存到切店即可。
 */
export interface ExpressCompanyList {
  /** 已按部署默认回落的经营市场（门店所属主体没填市场时不再是空） */
  market: string;
  /** 这家店能不能「叫快递上门」：通道开着、且通道的承运商与本市场清单有交集 */
  courierPickupAvailable: boolean;
  companies: ExpressCompanyOption[];
}

/**
 * 门店发货设置（TDD-快递100商家寄件 §7 AC12）。五项都可空：空 = 用 `default*` 那一份
 * （门店名 / 店主登录手机 / 门店地址）。`default*` 给端上当 placeholder，让商家看到「不填会用什么」。
 */
export interface ShipSetting {
  storeNo: string;
  /** 寄件人。空 = 门店名 */
  senderName: string | null;
  /** 寄件电话。空 = 店主登录手机 */
  senderPhone: string | null;
  /** 寄件地址（带省市区的整条）。空 = 门店地址 */
  address: string | null;
  /** 默认快递公司，微信 delivery_id；叫快递与自己发货都先选中它 */
  carrier: string | null;
  /** 默认包裹重量（克） */
  weightG: number | null;
  /** 不填寄件人时用的名字（门店名） */
  defaultSenderName: string;
  /** 不填电话时用的号码（店主登录手机） */
  defaultSenderPhone: string;
  /** 不填地址时用的地址（门店地址，缺省份时已用区划补全） */
  defaultAddress: string;
}

/**
 * 本店适用的运费模板（TDD-快递100商家寄件 §8 AC19）：快递通道指定了就是它，没指定是平台默认。
 * 买家下快递单按它付运费；端上预估用 `@shared/utils/freight` 同一公式。重量克、金额分
 */
export interface StoreFreightTemplate {
  templateNo: string;
  /** 模板名，如「运城市发 · 中通快递」 */
  name: string;
  /** 首重（克） */
  firstWeightGram: number;
  /** 首重费（分） */
  firstFee: number;
  /** 续重单位（克） */
  addWeightGram: number;
  /** 每个续重单位的费用（分） */
  addFee: number;
  /** 满多少分包邮；0 = 不包邮 */
  freeThreshold: number;
  /** 地区规则：SURCHARGE 加收 surcharge 分；REJECT 不配送。按收货地址开头匹配省份 */
  rules: { region: string; action: "REJECT" | "SURCHARGE"; surcharge: number }[];
}

/** 取件单状态：已下单 / 已接单 / 已取件 / 已签收 / 已取消 / 失败 */
export type ExpressPickupStatus = "CREATED" | "ACCEPTED" | "PICKED" | "DONE" | "CANCELLED" | "FAILED";

/** 一张取件单。重量单位克，运费单位分；取件前没有计费重量与运费 */
export interface ExpressPickup {
  pickupNo: string;
  carrier: string;
  carrierName: string;
  status: ExpressPickupStatus;
  trackingNo: string | null;
  weightG: number;
  chargedWeightG: number | null;
  freightMinor: number | null;
  courierName: string | null;
  courierMobile: string | null;
  failReason: string | null;
  createdAt: number;
  /** 快递测试模式下的单：走快递100 测试环境，不真派快递员、运费不记欠款 */
  sandbox: boolean;
  /** 叫件结果未知：没收到快递公司答复，可能已经下单。再调一次 mBookExpress（同一家、同重量）确认，不会重复叫件 */
  unconfirmed: boolean;
}

export interface Statement {
  /** YYYY-MM；查全部时为空 */
  period: string;
  businessMode: string;
  /** 分 */
  grossMinor: number;
  commissionMinor: number;
  serviceFeeMinor: number;
  /** 代收的运费（分）。**不在 grossMinor 里** —— 不给的话这张凭证 gross−佣金−服务费 ≠ net */
  freightIncomeMinor: number;
  /** 平台代寄时垫付、从收款扣回的快递费（分）。商家自寄为 0 */
  freightCostMinor: number;
  netMinor: number;
  billCount: number;
  /**
   * 凭证号汇总。自营是付款凭证号（网银流水），第三方是分账回执号 ——
   * 两者语义不同但作用相同：**与外部账单勾对的锚点**
   */
  voucherNos: string[];
  lines: StatementLine[];
}

/** 一行 = 一张结算单 */
export interface StatementLine {
  documentNo?: string | null;
  settleNo: string;
  orderNo: string;
  subOrderNo: string;
  grossMinor: number;
  commissionMinor: number;
  serviceFeeMinor: number;
  /** 代收的运费（分）。**不在 grossMinor 里** —— 不给的话这张凭证 gross−佣金−服务费 ≠ net */
  freightIncomeMinor: number;
  /** 平台代寄时垫付、从收款扣回的快递费（分）。商家自寄为 0 */
  freightCostMinor: number;
  netMinor: number;
  /** 万分比。**逐行给** —— 只给合计的话商家每次都要来问客服 */
  commissionRate: number;
  status: string;
  invoiceStatus: string;
  settledAt?: number | null;
  /** 该行的凭证号；未结算时为空 */
  voucherNo?: string | null;
}

/**
 * 待开票摘要。
 *
 * **这一页最重要的数字是 payableMinor** —— 提交时后端校验
 * 「票面金额 == 这批单的应付合计」，对不上就拒收，
 * 而供应商猜错一次就要走红字流程重开。
 */
export interface PendingInvoice {
  /** 应付合计（分）。票面金额必须**等于**它 */
  payableMinor: number;
  /** 覆盖多少笔结算单。0 = 当前没有待开票的单 */
  billCount: number;
  /**
   * 覆盖到的月份（YYYY-MM）。**不是筛选条件** ——
   * 一张票永远覆盖该主体全部待开票的单，跨月时这里不止一个，
   * 而商家要知道，否则他会以为自己只开了这个月的。
   */
  periods: string[];
  /** 覆盖的结算单号 —— 对不上账时要能逐笔核 */
  settleNos: string[];
}

/** 平台开票信息。供应商照着它开票，开错抬头要退回重开 */
export interface PlatformInvoiceTitle {
  companyName?: string;
  taxNo?: string;
  address?: string;
  phone?: string;
  bankAccount?: string;
}

/** 我提交过的进项票 */
export interface PurchaseInvoice {
  invoiceNo: string;
  period: string;
  invoiceNumber: string;
  invoiceType: string;
  titleName: string;
  /** 分 */
  amountMinor: number;
  /** PENDING 待核验 / VERIFIED 已核验 / REJECTED 已驳回 */
  status: string;
  /** 驳回时必有 —— 不给原因他只会原样再传一次 */
  rejectReason?: string | null;
  settleNos: string[];
}

/**
 * 保证金账户。后端 {@code mch_deposit} + 准入档位算出来的几个数。
 *
 * **这一页要回答的不是「我押了多少」，是「我还差多少、我能收多少」** ——
 * 前者他自己记得，后两个只有平台知道，而它们直接决定他今天能不能收款。
 */
export interface DepositAccount {
  /** 实缴（分） */
  paidMinor: number;
  /** 理赔冻结中（分）。这部分钱还在账上，但**不能用来撑准入** */
  frozenMinor: number;
  /** 可用（分）= 实缴 − 冻结 */
  availableMinor: number;
  /** 本档位要求缴多少（分） */
  requiredMinor: number;
  /** 够不够。不够时**收款会被限额拦**，而那时他看到的只是「支付失败」 */
  sufficient: boolean;
  /** 单笔收款上限（分）。0 = 未设置，不拦 */
  singleOrderLimitMinor: number;
  /** 每日收款总额上限（分）。0 = 未设置，不拦 */
  dailyAmountLimitMinor: number;
}

/** 保证金流水一行 */
export interface DepositTxn {
  txnNo: string;
  /** PAY 缴纳 / REFUND 退还 / DEDUCT 扣划 / FREEZE 冻结 / UNFREEZE 解冻 */
  txnType: string;
  /** 分。**带符号** —— 退还与扣划是负的 */
  amountMinor: number;
  /** 这笔之后的余额（分） */
  balanceAfterMinor: number;
  reason: string;
  operator: string;
  createdAt: string;
}

/** 收款账户状态。**只有 ACTIVE 能收钱** —— 待审的那张卡收不到这一期的货款 */
export type PayoutAccountStatus = "PENDING" | "ACTIVE" | "REJECTED" | "DISABLED";

/** 收款账户形态。与后端 sys_legal_form.settle_account_type 同值域 */
export type PayoutAccountType = "PERSONAL_BANK_CARD" | "CORPORATE";

/**
 * 我的收款账户（ADR-011）。
 *
 * <b>没有明文账号字段</b>：后端压根不回传，只给掩码。
 * 换卡是提交一张新的等运营核，不是原地改账号。
 */
export interface PayoutAccount {
  accountNo: string;
  entityNo: string;
  accountType: PayoutAccountType;
  /** 户名。必须与营业执照主体名一致，否则这笔支出税上站不住 */
  accountName: string;
  /** 账号掩码，只留尾四位 */
  accountMasked: string;
  bankName: string | null;
  bankBranch: string | null;
  status: PayoutAccountStatus;
  /** 驳回原因，原样展示给店主 */
  auditRemark: string | null;
  auditedAt: number | null;
}

export interface GoodsGuess {
  title: string;
  /** 一句话卖点。模型从包装上的广告语里提取，店主可改可弃 */
  subtitle: string;
  type: Goods["type"];
  /**
   * 类目编号。**后端已按候选表校验过** —— 模型给出的编号不在类目树里时是空串，
   * 不会把一个查无此项的编号塞进草稿（那样商家要到点保存那一刻才撞上类目校验）。
   */
  categoryNo: string;
  /**
   * 识别置信度 0–1。低于阈值时页面不预填，只提示「没认出来」。
   *
   * <p>⚠️ 它答的是「**我看这张图看得准不准**」，不是「这是不是一个能上架的商品」。
   * 拿一张纯色纹理图去识别，模型会 0.95 地确信那是「红色斜纹图案」—— 实测过。
   * 所以这道闸拦得住「看不清」，拦不住「看清了但那不是商品」。
   */
  confidence: number;
}

/** 规格组草稿：一个维度（如「重量」）与它的取值（「5 斤」「10 斤」） */
export interface SpecGroupDraft {
  /** 规格维度名，如「重量」「香型」 */
  name: string;
  /** 该维度的可选值 */
  options: string[];
  /**
   * 与 options 一一对应的模板编码。来自平台模板的有值，手输/改过的为空。
   * **一期只存不用** —— 但不存的话，二期做规格聚合要刷全部历史商品。
   */
  optionCodes?: (string | undefined)[];
  /** 该规格组来自哪个平台模板。手输的为空 */
  templateNo?: string;
}

/**
 * SKU 草稿。`optionValues` 的顺序与 `specGroups` 一一对应 ——
 * 这是矩阵的坐标，错位就会出现「5 斤卖成 10 斤的价」。
 */
export interface SkuDraft {
  /** 已有 SKU 带上原编号，改价改库存不会丢历史订单的引用 */
  skuNo?: string;
  /** 各规格维度上的取值，顺序与 specGroups 一一对应 */
  optionValues: string[];
  /** 当前市场的价（最小货币单位）。兼容单市场调用 */
  price: number;
  /**
   * **按市场分别定价**（B6）。未填的市场不在该市场售卖 ——
   * 汇率换算出的价没有价格心理学（¥29.9 → $4.19 不是任何人会标的价），
   * 且汇率一动全店价格跟着抖，而商家并没有调价。
   *
   * <p>⚠️ 键是**市场码**（CN/AE/US），不是币种码。这两套码一一对应，所以写错了
   * 不报任何错 —— 但落到 `prd_sku.market` 上就成了一行 `market='CNY'` 的死数据：
   * C 端按市场取价永远取不到它。此前端上按 `currency` 发，于是每个新 SKU 多一行脏数据，
   * 且商家在 AED/USD 页签填的价**在那两个市场一分钱也卖不出去**。
   */
  priceByMarket?: Partial<Record<MarketId, number>>;
  /** 可售库存 */
  stock: number;
  /**
   * 划线价（最小货币单位）。**留空 = 不改**，传 0 = 清掉。
   *
   * <p>它是派生展示值（标折扣用），不是定价 —— 必须**高于售价**，
   * 否则渲染出来是个「涨价了」的折扣标，后端会拒。
   *
   * <p>此前有列、有契约、**没有写入路径**：折扣标因此永远不出现。
   */
  originPrice?: number;
  /**
   * 标称重量（克），生鲜按重计价用。**留空 = 不改**，传 0 = 清掉。
   * 「按标称预扣、称重后多退少补」这条链靠它，没有它整条链跑不起来。
   */
  nominalGram?: number;
  /**
   * 成本价（最小货币单位）。**留空 = 不改**，传 0 = 清掉。
   *
   * <p>只用来在编辑页实时算毛利，不参与任何对外计价，也**不下发买家端**。
   * 不校验与售价的大小关系 —— 引流款本来就可能亏本卖。
   */
  costPrice?: number;
  /**
   * 商品条码 EAN-13 / UPC（V252）。**只在商家侧下发** —— 它是商家与供应商/ERP
   * 之间的键，对买家没有用处，而条码还能反查到进货渠道。
   */
  barcode?: string;
  /** 商家自有货号。他 ERP 里的主键，同样只在商家侧下发 */
  merchantSkuCode?: string;
  /**
   * 计量单位（件 / 斤 / kg / 份）。**买家侧也要** ——
   * 「5」到底是 5 件还是 5 斤，买家同样需要知道才判断得了贵不贵。
   */
  saleUnit?: string;
}

/**
 * 商家侧商品草稿。单规格 = 一个规格组一个选项，与多规格同一套结构。
 *
 * 标题与副标题是**三语**：三语是一期范围（C端清单 §五之二），
 * 但此前商品文案只有一份，中文抄进三语 —— 切到英文看到的还是中文。
 * **只有中文必填**，其余留空时由服务端回落中文并标注未翻译（不做机翻，见 §M8-2）。
 */
export interface GoodsDraft {
  /** 商品单号。新建时不传，编辑时必传 */
  goodsNo?: string;
  /** 商品标题（多语言）。后端按 Accept-Language 下发对应语言给 C 端 */
  title: I18nText;
  /** 副标题/卖点（多语言） */
  subtitle: I18nText;
  /**
   * 图文详情正文（纯文本，非多语言）。**不传 = 不改**，传空串 = 清空。
   *
   * <p>不做多语言：详情是商家自己一段一段敲的长文，逼他填三遍的结果是两遍空着，
   * 而空着的那两个语种看到的是一整块空白 —— 不如统一回落。
   */
  detail?: string;
  /**
   * 类目单号（三级树的任意一级，通常是叶子）。**必填，且是唯一的分类输入。**
   *
   * <p>商品形态（`Goods["type"]`：NORMAL/FRESH/SERVICE/VIRTUAL/CARD）**由它派生** ——
   * 类目节点上带着 `template`，两者是同一件事的两套码。草稿里因此**没有 type 字段**：
   * 后端拿到也会忽略，自己按 categoryNo 查一遍。
   *
   * <p>此前两者是两个并列的输入，商家把同一件事填两遍，而且填得出
   * 「叶菜类目 + 日用品形态」这种组合 —— 页面只提示不阻断，代价要到下单
   * 那一刻才显形（生鲜要截单、服务不发货）。
   *
   * <p>**保存草稿时不校验资质，上架时才校验** —— 商家可能正准备去申请那张证，
   * 保存这一步就拦住他，等于逼他先把商品归到一个错误的类目下。
   */
  categoryNo: string;
  /**
   * 引用的平台标准品；**不传 = 自建品，也 = 脱离标准品**。
   *
   * <p>传了它，服务端会用标准品的 `categoryNo` 与 `optionCode` **覆盖**请求里的值 ——
   * 端上「从标准品开始」只是把字段填进表单，而填充过的表单商家能随便改。
   * 标题与图改了没关系；类目与 code 不行：前者决定形态，后者是跨店可比的唯一依据。
   *
   * <p>与其余字段的「不传 = 不改」**相反**：商家点「脱离标准品」之后端上就是不再带它，
   * 而「不改」会让他脱不掉 —— 商品继续被收敛，界面上却已经不显示来源了。
   */
  stdNo?: string;
  /**
   * 封面图 URL（来自 `mUploadImage`）。
   *
   * <p>此前<b>页面上传了封面却没放进提交体</b> —— 店主选了图、页面上也显示出来了，
   * 保存后 C 端拿到的却是空封面。而空封面不报错，只是列表里一块留白。
   */
  cover?: string;
  /** 详情轮播图 */
  images?: string[];
  /**
   * 详情区长图，按顺序全宽竖排。**不传 = 不改**，传空数组 = 清空。
   *
   * <p>与 `images` 分开：那是详情页顶部可左右滑的方图，这些是正文下方一张接一张的长图。
   */
  detailImages?: string[];
  /**
   * **商品参数**（产地 / 保质期 / 材质…）。**不传 = 不改**，传空数组 = 清空。
   *
   * <p>与 `specGroups` 的差别是性质不是范围：那些进笛卡尔积生成 SKU，
   * 这些一项也不进 —— 买家不用挑，只是看。
   */
  params?: GoodsParam[];
  /**
   * 限购地区（#3）：不卖到的省级 regionCode 列表。不传 = 不改，传空数组 = 清空（全国）。
   * 排除语义:默认全国可售、列表内不可售。
   */
  restrictedRegions?: string[];
  /** 运费模板（ADR-031）：平台模板号。不传 = 不改；空串 = 跟随门店 */
  freightTemplateNo?: string;
  /**
   * 这一版**怎么录的**：MANUAL 手填 / QUICK_TEXT 快速录入 / ZIP 压缩包 / IMAGE 图片识别。
   * 不传 = MANUAL。**只进提交历史**，不影响任何业务判断 ——
   * 它是识别与历史的接缝：三个月后问「这批参数哪来的」，答案在这一列。
   */
  entrySource?: GoodsEntrySource;
  /** 空数组 = 单规格。非空则 skus 必须是各组选项的笛卡尔积 */
  specGroups: SpecGroupDraft[];
  /** SKU 列表。单规格商品也有且仅有一条 */
  skus: SkuDraft[];
  /**
   * 该商品支持的履约方式：`STORE_PICKUP` / `NEIGHBOR_PICKUP` /
   * `MERCHANT_DELIVERY` / `EXPRESS`。
   *
   * <p><b>留空 = 不改</b>（新建时后端默认四种全支持，由商家收窄）。
   * 传空数组是另一件事 —— 一种履约都不支持的商品谁也买不了，后端会拒。
   *
   * <p>下单时会校验「用户选的方式该商品必须支持」，所以收窄之后
   * C 端就选不到被去掉的那几种了。
   */
  fulfillments?: string[];
  /** 每人限购，0 = 不限。**留空 = 不改** */
  limitPerUser?: number;
  /**
   * 生鲜段。**留空 = 不改**；只在商品形态是 `FRESH` 时生效（形态由类目派生）。
   *
   * <p>这几个字段此前只有种子数据写得进去 —— 商家建出来的生鲜没有截单时间、
   * 没有产地、不按实称，于是「按标称预扣、多退少补」在真实数据上跑不起来。
   */
  fresh?: {
    /** 当天几点前下单（毫秒时间戳）。与「到点」是两件事：截单管下单，到点管到货 */
    cutoffAt?: number;
    /** 预计到货描述，如「次日 17:00 前到点」 */
    arrivalDesc?: string;
    /** 是否按实称多退少补 */
    weighed?: boolean;
    /** 产地 */
    origin?: string;
  };
  /** 服务段。**留空 = 不改**；只在形态是 `SERVICE` 时生效 */
  service?: {
    /** 服务时长（分钟） */
    durationMin?: number;
    /** 可核销门店名 */
    storeName?: string;
  };
  /**
   * 拼团档。**留空 = 不改**；两个字段都传 `undefined` 的对象 = 显式关闭拼团。
   *
   * <p>两个值要么都给要么都不给 —— 缺一个后端拒。原因是「能不能开团」按两者都齐来判，
   * 只填一个的话商家在界面上填了团价却开不出团，而没有任何提示。
   *
   * <p>此前这两列没有任何写入路径，「可开团的商品」那一栏因此**恒为空**。
   */
  groupBuy?: {
    /** 起团人数，最小 2 —— 一个人不叫团 */
    minCount?: number;
    /** 团购价（最小货币单位） */
    price?: number;
  };
  /**
   * 销售方式（V340）。**不传 = 不改**（新建默认正常售卖）。
   * 在售商品改它与改价同一套：存草稿、发布后生效。
   */
  saleMode?: SaleMode;
}

/**
 * 发布预览（双版本）：草稿经服务端 dry-run 烘焙后与线上的字段级差异。
 *
 * <p><b>diff 必须在服务端算</b>：烘焙规则只有服务端有 —— 端上比原始 payload
 * 会漏掉「文案将随规格库刷新」这类变化（商家没碰规格，预览也要显示
 * 「小罐 → 迷你罐」），而那正是发布前最该看见的。
 */
/**
 * 商品的一个提交版本（AC11）。
 *
 * <p>**故意没有差异字段**：两份 payload 的差异要在服务端算，而现有的差异计算比的是
 * 「线上实体 vs 提交体」。留一组恒空的字段比没有字段更糟 —— 页面会照着它排版，
 * 然后永远显示空白。
 */
/**
 * 一个提交版本的状态。**ONLINE 不一定是 revisionNo 最大的那一版** ——
 * 这是这张列表最容易看错的一点（「最新」≠「买家此刻看到的」）。
 *
 * EDITING / SUBMITTED 是在售商品的草稿（编辑中、待审核，一件商品至多一行）；
 * DISCARDED 是放弃了的草稿。DRAFT 是还没上架时直接保存的那一版，不是草稿。
 */
export type GoodsRevisionStatus =
  | "DRAFT"
  | "ONLINE"
  | "SUPERSEDED"
  | "REJECTED"
  | "EDITING"
  | "SUBMITTED"
  | "DISCARDED";

/** 这一版怎么录的。与后端 `prd_goods_revision.entry_source` 同一套取值 */
export type GoodsEntrySource = "MANUAL" | "QUICK_TEXT" | "ZIP" | "IMAGE";

export interface GoodsRevision {
  revisionNo: number;
  status: GoodsRevisionStatus;
  entrySource: GoodsEntrySource;
  /** 「改了哪几项」的摘要，给人看，不是结构化 diff。首版为 null */
  changeSummary: string | null;
  savedBy: string | null;
  savedAt: string | null;
  /** 发布人。与保存人常常不是同一个 */
  publishedBy: string | null;
  publishedAt: string | null;
  rejectReason: string | null;
  /** 这一版当年改了什么（对比它的基版）。**列表里是 null** —— 「没有改动」与「没算」是两件事 */
  changesFromPrev?: PublishPreview["changes"] | null;
  /** 它跟此刻线上差多少（决定要不要取回）。仅详情 */
  changesVsOnline?: PublishPreview["changes"] | null;
  /** 能不能以这一版建草稿。线上在售那一版取回毫无意义，所以它为 false */
  canFork?: boolean;
}

export interface PublishPreview {
  /** 逐字段差异。空 = 草稿与线上一致（发布不会改变任何东西） */
  changes: PublishDiffRow[];
  /**
   * 发布会被拦的档位清单（引用了已停用/已合并的规格档）。
   * 让商家在点发布**之前**就看到 —— 非空时发布按钮应当禁用。
   */
  blocked: string[];
  /**
   * 草稿基版过期：草稿建立之后线上被改过 —— 不止别人（运营强改/多端编辑），
   * 也包括商家**自己**的上下架与改截单（线上 version 每次更新都增）。
   * true 时发布要带 `confirmVersion = baseVersion` 才放行。
   */
  stale: boolean;
  /**
   * 此刻线上的 version。**冲突的出路靠它**：这份差异就是以这一版线上为基准算的，
   * 商家看完点「已核对差异，仍要发布」，端上把它原样带回 `mPublishGoods` ——
   * 对得上才放行；确认之后线上又变了照样拒（另一条出路是 `mDiscardGoodsDraft`）。
   */
  baseVersion: number;
  /**
   * 冲突时（`stale`）**你这一版会覆盖掉的项**：线上比你的基版多出来的改动。
   * 只说「存在冲突」没有用 —— 「现在发布，会把库存从 60 改回 200」才让人做得出决定。
   * 不冲突时为空数组。
   */
  overwrites?: PublishPreview["changes"];
  /** 线上那一版是谁发的。有了提交历史才答得出来 —— 在那之前只能说「线上变过」 */
  staleBy?: string | null;

}

/** 一行字段差异。`label` 给人看（服务端给中文名），`field` 给机器（title/spec/sku0…） */
export interface PublishDiffRow {
  field: string;
  label: string;
  before: string;
  after: string;
}

import type {
  CreateGroupReq,
  EnrollReq,
  DescribeGoodsReq,
  DescribeGoodsRes,
  GoodsTextParse,
  ZipPlan,
  ZipPlanReq,
  ZipImported,
  PickupSelfBuildReq,
  ResolveMemberCodeReq,
  StaffLoginReq,
  StoreEditReq,
  StoreFulfillmentSaveReq,
  SubmitPaymentReq,
  OpenFromMapReq,
  StockInboundReq, StockOutboundReq,
  SaveShipSettingReq,
  SubmitFeedbackReq,
} from "./requests";

/** 缓存里的一条小区。坐标必有 —— 没坐标的在服务端就被滤掉了（买家定位落不进去） */
export interface EstateItem {
  name: string;
  address?: string;
  latE6?: number | null;
  lngE6?: number | null;
  poiId?: string | null;
}

export interface EstateList {
  scopeCode: string;
  items: EstateItem[];
  /** 这一片抓过没有。false = 从没抓过（不是「抓过但是空的」） */
  cached: boolean;
  /** 抓过但超过 TTL：先用着，同时再问一次地图 */
  stale: boolean;
}

export interface MerchantApi extends SalesInvoiceApi,ManagementApi,IssuerApi,StoredValueGovernanceApi,StoredValueFinanceApi,PayApi,MallApi {
  mScopeCandidates(store:string,q:{keyword?:string;cursor?:string;size?:number}):Promise<SV.ScopeCandidatePage>;
  mScopeSelectCustomer(store:string,body:{source:SV.ScopeSelectionSource}):Promise<SV.ScopeSelectedCustomer>;
  mScopeEnrollMember(store:string,body:{phone:string;remark?:string;tagNos?:string[]}):Promise<SV.ScopeMemberSummary>;
  mSvCandidates(q:{storeNo:string;phone?:string;keyword?:string}):Promise<PageResult<SV.SvCandidate>>;
  mSvSelectCustomer(body:{storeNo:string;source:SV.SvSelectionSource}):Promise<SV.SvSelectedCustomer>;
  mSvConfirmOffline(body:SV.SvRechargeCreate,key:string):Promise<SV.SvProgress>;
  mSvContext(storeNo:string):Promise<SV.SvContext>;
  mSvPlans(q:{storeNo:string;status?:string;cursor?:string;size?:number}):Promise<SV.SvPage<SV.SvPlan>>;
  mSvPlan(planNo:string,storeNo:string):Promise<SV.SvPlan>;
  mSvCreatePlan(body:SV.SvPlanCreate,key:string):Promise<SV.SvPlan>;
  mSvPlanStatus(planNo:string,body:{storeNo:string;status:string;expectedRevision:number},key:string):Promise<SV.SvPlan>;
  mSvAccounts(q:{storeNo:string;keyword?:string;cursor?:string;size?:number}):Promise<SV.SvPage<SV.SvAccount>>;
  mSvAccount(accountRef:string,storeNo:string):Promise<SV.SvAccount>;
  mSvRecords(q:SV.SvRecordsQuery):Promise<SV.SvPage<SV.SvRecord>>;
  mSvRecord(recordNo:string,storeNo:string):Promise<SV.SvRecord>;
  mSvResolveRecharge(body:SV.SvRechargeCreate,key:string):Promise<{found:boolean;recharge:SV.SvProgress|null}>;
  mSvCancelCreate(body:SV.SvRechargeCreate,key:string):Promise<SV.SvProgress>;
  mSvCreateRecharge(body:SV.SvRechargeCreate,key:string):Promise<SV.SvProgress>;
  mSvRecharge(rechargeNo:string):Promise<SV.SvProgress>;
  mSvSubmit(rechargeNo:string,body:SV.SvReceipt,key:string):Promise<SV.SvProgress>;
  mSvReceive(rechargeNo:string,body:SV.SvReceive,key:string):Promise<SV.SvProgress>;
  mSvCancel(rechargeNo:string,body:{expectedRevision:number;reason:string},key:string):Promise<SV.SvProgress>;
  mResolveMemberCode(body:{memberCode:string;storeNo:string}):Promise<SV.SvCustomer>;

  // ---- 账号与入驻（B-11.1）
  mLogin(req: LoginReq): Promise<MerchantLoginResp>;
  mProfile(): Promise<MerchantProfile>;
  /** 上次提交的申请，驳回后回填用 */
  /**
   * 员工登录：手机号 + 验证码，**不建 C 端账号**。
   *
   * 与 {@link mLogin} 是两条路：那条走消费者账号（老板自己），
   * 这条走商家账号（`mch_account`）。店员多半**没有也不需要**消费者账号 ——
   * 要求他先注册成消费者才能上班，是把雇佣关系硬塞进一个消费关系里。
   *
   * 不是本主体在职员工时后端返回 403，**不是「账号不存在」** ——
   * 后者会把「谁是这家店的员工」变成一条可枚举的信息。
   */
  /**
   * 发送短信验证码。
   *
   * **它此前不在端点表里** —— B 端登录页的「发送验证码」按钮只是把 1234 填进输入框：
   * mock 下直接把 1234 填进输入框，于是这条缺失一直被盖住，
   * 而真实环境里没有人收得到验证码，登录整条路走不通。
   *
   * 返回体不含验证码（后端刻意如此）—— 这条别为了联调方便破例。
   */
  mSendOtp(phone: string): Promise<void>;

  /**
   * 设置 / 修改登录密码。**要求已登录** —— 当前会话即授权，不收旧密码
   * （要旧密码会把「忘了密码」变成死路，而重设的正路本来就是「验证码登录进来再设」）。
   */
  mSetPassword(password: string): Promise<void>;
  /** 改当前登录账号的显示名（用户名，1–20 字）。店员改自己的、店主改自己的 */
  mSetDisplayName(displayName: string): Promise<void>;

  /** 我设过密码没有 —— 决定「我的」页里显示「设置密码」还是「修改密码」 */
  mHasPassword(): Promise<{ hasPassword: boolean }>;

  mStaffLogin(payload: StaffLoginReq): Promise<MerchantLoginResp>;

  mApply(payload: MerchantApplyReq): Promise<MerchantProfile>;
  /**
   * 无证照快速开店：填个店名就把店开起来，不进审核队列。
   *
   * 与 {@link mApply} 是两条路：那条要交执照、等平台审；这条让老板先把准备工作
   * 做完（录商品、配范围、加员工），**补齐证照之前买家看不到、也下不了单**。
   * 之后补证照走的还是 `mApply`，服务端会认领这家店，店与货原样留着。
   */
  mQuickStart(payload: { storeName: string; address?: string }): Promise<MerchantProfile>;
  /**
   * 密钥票据换会话（ADR-027）。只给自动化测试用：票据由本机私钥签发、60 秒一次性，
   * 线上默认关（接口 404）。拿到的 token 与正常登录同一种（btk_）。
   */
  mAutomationLogin(ticket: string): Promise<AutomationSession>;
  /**
   * 上次申请。返回的是**申请单**而不是请求体 —— 回填要用的是「上次填了什么」，
   * 而「审到哪一步、为什么被驳回」和它是同一份数据，拆成两条接口只会让两边不同步。
   */
  mApplyDraft(): Promise<MerchantApplyStatus | null>;
  /**
   * <b>本人补勾《商家服务协议》</b>（三期）。
   *
   * 运营代商家进件时不能替他勾协议，那张单落库时这一栏是空的；
   * 而商户自己走的入驻表单里今天也没有这一勾 —— 登录页那一勾一路传到
   * 后端 `LoginCommand.agreed` 就断了，实现里一次都没引用过。
   * 所以这条接口对两条路都有意义：它是这套系统第一次真的记录协议同意。
   *
   * **只能勾自己的**：后端取登录身份，不接受「替谁勾」的参数。
   *
   * @returns 同意的时刻（毫秒）；没有申请单时 0。已经勾过返回原来那个时刻（幂等）
   */
  mAcceptAgreement(): Promise<number>;
  /**
   * 平台主数据：行业 / 主体类型 / 支付通道。
   *
   * 入驻表单需要它才能回答「这个行业能不能选小微」—— 此前主体列表是页面里的常量，
   * 微信放开某个行业的小微白名单要发版才能生效，而选错主体的后果是进件被拒。
   */
  mMasterData(): Promise<MasterData>;

  // ---- 收款进件（ADR-002）—— **与入驻审核是两条独立链路**
  /** 每通道一条。微信过了、支付宝还没过是正常状态，合并成一个会让人以为都没好 */
  /** @param entityNo 看哪张证照的进件，不传 = 当前证照 */
  mPayments(entityNo?: string): Promise<PaymentApplyment[]>;

  /**
   * 本店**能开的全部通道**，含还没开的（那几条 applyStatus=NONE）。
   *
   * 与 mPayments 的区别：那个只回答「已经开了的怎么样了」，
   * 而商家问的第一个问题往往是「我还能开什么」。
   */
  mPayChannels(entityNo?: string): Promise<PaymentApplyment[]>;
  /** 结算账号明文只在这一次请求里存在：库里只留掩码，回显也只有掩码 */
  mSubmitPayment(payload: SubmitPaymentReq): Promise<PaymentApplyment>;

  /**
   * 为某家门店**单独进件**，拿一个独立的收款号 —— 这是「分开结算」的入口。
   *
   * 不调它就是合并结算：门店不配号，走主体默认号。
   * 两种模式都是配置的结果，**没有开关**。
   */
  mOpenStorePayment(storeNo: string, payChannel?: string): Promise<PaymentApplyment>;
  /** 主动回查。留这个入口是因为**回调会丢**，丢了商家就永远停在「审核中」 */
  mRefreshPayment(payChannel: string): Promise<PaymentApplyment>;

  // ---- 店铺与获客（B-11.2）—— **一期主获客路径的商家侧**（ADR-004）
  mStore(): Promise<StoreProfile>;
  /** 设经营范围时可勾选的社区。真实环境应只返回该商家已签约自提点所在的社区 */
  mCommunities(): Promise<Community[]>;
  /**
   * 区划的**直接下级**，逐级往下点。`parent` 空取省级。
   *
   * 一次只给一级而不是整棵树：全国到街道是 4.4 万行，一次拉下来端上要等好几秒，
   * 而商家真正要点开的只有其中一条路径。
   */
  mRegions(parent?: string): Promise<Region[]>;
  /**
   * 街道/镇下的官方村名**词典**（提报村时的名称联想）。
   *
   * <p>不是导航层级：62 万村级行退出了选择器，但它是全国村名的唯一权威清单 ——
   * 不用它的话提报村全靠手打，同一个村会被打出三种写法。
   * 选中词典项的提报带 originCode，运营裁决时据此查重（一村一聚落）。
   */
  mVillageDict(street: string, keyword?: string): Promise<Region[]>;
  /**
   * 提报一个平台还没有的小区（ADR-013 阶段三）。
   *
   * 在这之前商家**无路可走**：覆盖项只能从已有社区里勾，而「让平台加一个小区」
   * 没有入口 —— 只能找 BD 口头说，说完没人知道进展。
   */
  mApplyCommunity(payload: CommunityApplyReq): Promise<CommunityApply>;
  /**
   * 地图上选中的小区**直接开通并返回**，商家当场就能勾。
   * 重复由后端三道闸挡（村码 / 同街道归一名 / 坐标 150 米内），撞上返回既有那条。
   */
  mOpenCommunityFromMap(payload: OpenFromMapReq): Promise<Community>;
  /** 我提报过的。没有它，提报出去等于石沉大海，商家只会隔几天再提一次同样的 */
  mMyCommunityApplies(): Promise<CommunityApply[]>;
  mSaveStore(payload: StoreProfile): Promise<StoreProfile>;
  /**
   * **保存前**看这一组范围会覆盖到哪儿、那儿有多少买家。只读，不写库。
   *
   * 后端走的是与可见性**同一段展开代码**（`previewReachable`）——
   * 另算一遍的话商家会照着预览做决定，保存之后才发现覆盖到的不是他看到的那些。
   *
   * 传的是**正要保存的那一份**，不掺库里的旧行：它回答的是「改成这样之后」。
   */
  mScopePreview(areas: ServiceArea[]): Promise<ScopePreview>;
  /**
   * 只改公告。与 mSaveStore 分开的一条路 —— 公告一天可能改两次，
   * 混在整份门面里保存，改一句话要连带提交地址与营业时间。
   */
  /**
   * 只改公告。
   *
   * @param payload.alsoStoreNos 同时发到这些门店（多店主体）。**默认不带** ——
   *                             「南门店今天停电」只对一家店成立；而「今天到货」
   *                             三家都成立时，让他进三次店发三遍是纯粹的重复劳动
   */
  mSaveAnnouncement(payload: {
    announcement: string; announcementUntil: number | null; alsoStoreNos?: string[];
  }): Promise<StoreProfile>;
  /** 从「常用」里删掉一条（按原文匹配）。删候选不动当前公告 */
  mDropNoticeRecent(text: string): Promise<StoreProfile>;

  // ---- 门店管理（M6）—— 与 mStore 的分工：那个管**一家店的门面**，这个管**有几家店**
  /** 含停用的。停用的也要看得见 —— 看不见的话商家会以为店被删了。**只给当前证照的店** */
  mStoreList(): Promise<Store[]>;

  // ---- 跨证照（多证照）。这三个**故意不吃当前证照的范围** ----
  /**
   * 我能进的所有门店，**按证照分组**（门店选择器）。
   *
   * <p>与 {@link mStoreList} 的分工：那个是「当前这张证照下的门店」，
   * 这个是「我名下所有证照的门店」。没有分开的话，切到另一张证照的店这件事
   * 根本无从发起 —— 列表里压根看不到它。
   *
   * <p>店员也能调，结果按授权裁剪：他只拿到 `mch_store_role` 授权到的那几家。
   */
  mMyStores(): Promise<EntityStores[]>;

  /** 我名下的证照（只有我是持有人的那些）。「证照与账户」列表页用 */
  mEntities(): Promise<Entity[]>;

  /** 一张证照的详情与它的门店。**不是我的 → 403**（它存在，只是不属于我） */
  mEntity(entityNo: string): Promise<EntityStores>;

  /**
   * 门店送货方式（方案 v4）：四路开关。storeNo 传 "default" = 默认门店 ——
   * 单店商家不用感知门店号。
   */
  mStoreFulfillment(storeNo: string): Promise<StoreFulfillment>;

  /** 全量保存。「关一路」是 enabled=false 不是删配置 */
  mSaveStoreFulfillment(storeNo: string, payload: StoreFulfillmentSaveReq): Promise<StoreFulfillment>;
  /** 关掉某一路会影响的在售商品：本店货架上只勾了这一路的（P1） */
  mFulfillmentImpact(storeNo: string, channel: string): Promise<FulfillmentImpactItem[]>;
  /** 门店可引用的取货点候选：范围内的常驻点 + 本店自建的点（P1） */
  mPickupCandidates(storeNo: string): Promise<PickupCandidate[]>;
  /** 自建自提点 → PENDING 待运营核实（P1） */
  mSelfBuildPickup(payload: PickupSelfBuildReq): Promise<PickupCandidate>;
  /** 跨级搜索区划与聚落（P1） */
  /**
   * 跨级搜区划与聚落。带上位置时**村级按距离排** —— 同名的村全国到处都是，
   * 深圳的商家搜「福城」，不带位置排在最前的是新疆的「同和幸福城」。
   */
  mRegionSearch(kw: string, near?: { latE6: number; lngE6: number }): Promise<RegionSearchResult>;
  /** 经营范围文字录入：一句话 → 建议的范围项。只读，不落库（TDD-经营范围文字录入） */
  mRegionParse(text: string, near?: { latE6: number; lngE6: number }): Promise<ScopeParseResult>;
  /** 从省到自身的整条链路（选择器从搜索命中下钻用） */
  mRegionPath(code: string): Promise<Region[]>;
  /** 坐标转地址（P2）。未开通时抛 10503，端上据此藏按钮 */
  mGeoReverse(lat: number, lng: number): Promise<GeoReverseResult>;
  /** 地点输入提示。未开通（后端没配 Web 服务 key）返回空数组，端上退回自由输入 */
  mGeoTips(kw: string, city?: string): Promise<GeoTip[]>;
  /**
   * 一片地方（街道 / 村·社区）里的小区。**服务端读穿透**：缓存新鲜直接给；
   * 缺失或过期，且给得出圆心（坐标，或一条能被地理编码的地址），就服务端自己
   * 现问地图、写回缓存、再返回。App 不用再自己调原生 SDK、也不用把结果传回来写缓存。
   *
   * @param opts.latE6/lngE6 已知坐标时给，省一次服务端地理编码
   * @param opts.addressPath 没坐标时用它地理编码（如「浙江省 / 杭州市 / 西湖区 / 北山街道 / 宝石社区」）
   * @param opts.city 高德 city 偏好（可选）
   * @param opts.rural 这一片是村委会还是社区/居委会。城乡搜法不一样：城区搜「住宅小区」，
   *                   农村搜「村」——沿用城区那套在农村会一条都搜不到
   */
  mEstates(regionCode: string, opts?: {
    parentCode?: string; latE6?: number; lngE6?: number; addressPath?: string; city?: string; rural?: boolean;
  }): Promise<EstateList>;
  /** 下辖各片的小区条数：列表要在每一行上预告「12 个小区 / 暂无小区」 */
  mEstateCounts(parentCode: string): Promise<Record<string, number>>;
  /** 新建。**超额直接拒** —— 建出来却打不开的店比拒绝更难解释 */
  mCreateStore(payload: StoreEditReq): Promise<Store>;
  mRenameStore(storeNo: string, payload: StoreEditReq): Promise<Store>;
  /** 停用/启用。**默认店不能停用** —— 停掉之后「这个主体的店在哪」就没答案了 */
  mSetStoreStatus(storeNo: string, lifecycle: "ACTIVE" | "DISABLED"): Promise<Store>;
  /** 转移默认标。显式动作 —— 勾选式会出现两家默认或零家默认的中间态 */
  mSetDefaultStore(storeNo: string): Promise<Store>;
  /**
   * 设门店代码（V357）—— 对外链接 `hxmall.top/s/<代码>` 里露出来的那一段。
   *
   * **传空串 = 清掉它**，链接回落系统发的店铺码。取错名字想撤回是真会发生的动作。
   * 格式不合给 `STORE_SLUG_INVALID`、被别家占了给 `STORE_SLUG_TAKEN` ——
   * 端上先用 `slugSuggest` 与同一套正则挡一遍，别让店主靠点保存来试规则。
   */
  mSetStoreSlug(storeNo: string, slug: string): Promise<Store>;
  /** 换收款号。只能挑本主体已开通的；传空 = 回到主体默认号（合法操作） */
  mSetStorePayment(storeNo: string, payMerchantNo?: string): Promise<Store>;

  /** 本店货架。**空数组是合法状态**（新店还没建过货），不是加载失败 */
  mStoreCategories(storeNo: string): Promise<StoreCategory[]>;
  /**
   * 我的资质 + 已获授权的类目码 + 码字典。
   *
   * <p>**此前商家侧没有任何入口**：只有入驻申请那一步能传，传完也看不到。
   * 于是「上架被拒 → 去哪补证」这条路在 B 端是断的 —— 他看到「你还没有该授权」，
   * 然后没有下一步（线上资质表 0 条、授权码全 NULL，就是这么来的）。
   */
  /** @param entityNo 看哪张证照的证件，不传 = 当前证照（存量单证照账号永远不传） */
  mQualifications(entityNo?: string): Promise<MyQualifications>;
  /** 传一张证。**传完不自动授码** —— 授权是平台看过证之后的动作，界面要说清楚 */
  mSaveQualification(payload: QualificationSaveReq): Promise<Qualification>;
  /**
   * 整份替换 —— 勾选式界面的天然形状。
   *
   * <p><b>撤掉一个底下还有商品的类目会被拒（80008）</b>：不拦的话那些商品会挂在
   * 一个这家店已经不存在的货架上，店铺页里就此消失，而商品列表里还看得到。
   * 没那张证的类目也会被拒（70002），端上要把「缺哪张证」说出来。
   */
  mSaveStoreCategories(
    storeNo: string,
    items: { categoryNo: string; displayName?: string; sort?: number }[],
  ): Promise<StoreCategory[]>;

  // ---- 员工与授权（B-11.10）
  /** 含停用的。手机号已脱敏 */
  mStaffList(): Promise<MerchantStaff[]>;
  /** 加员工。**不发密码、不建 C 端账号** —— 他用自己的手机号验证码登录 */
  mAddStaff(loginPhone: string, displayName?: string): Promise<MerchantStaff>;
  /** 停用/启用。**老板不能被停用** */
  mSetStaffStatus(mchAccountNo: string, active: boolean): Promise<MerchantStaff>;
  /** 授权到店。role 传空 = 收回这家店的授权 */
  /**
   * 授予或撤销**一个**门店角色（一人一店可多角色，权限取并集）。
   *
   * @param granted 不传 = 授予；传 false = 撤销这一个角色
   */
  /**
   * 我在当前门店的作用域与权限。**登录后与切门店后都要调**。
   *
   * 页面按返回的 `perms` 裁剪入口 —— 后端拒绝是安全边界，前端隐藏是体验，
   * 两者都要有：只做后端，员工会看到一堆点了报错的入口；只做前端，那不是安全。
   */
  mBizScope(): Promise<BizScope>;

  mGrantStore(mchAccountNo: string, storeNo: string, role: StaffRole,
              granted?: boolean): Promise<MerchantStaff>;
  /**
   * 员工与授权的变更记录。**与员工管理同一档权限**（老板）——
   * 「谁给谁加了什么权限」本身就是权限信息，能看它的人不该比能改它的人多。
   *
   * @param mchAccountNo 只看某个人的；不传看全部
   */
  mStaffLogs(mchAccountNo?: string): Promise<StaffLog[]>;

  // ---- 角色（V71 自定义角色）
  /**
   * 本主体可用的角色：6 个预置（只读）+ 自定义。
   *
   * **每个角色带 `permLabels`（中文）与 `usedBy`（几个人在用）** ——
   * 前者让老板勾权限时不用盲选，后者是删除按钮的依据。
   */
  mRoles(): Promise<MerchantRole[]>;
  /**
   * 自定义角色可以勾的权限点（不含 `biz:store:admin`）。
   *
   * **勾选面板的唯一取值来源** —— 不要拿 `mRoles()` 的并集当选项，
   * 那份少一条 `biz:finance`（只有老板有，而老板那行是 `*`）。
   */
  mRolePerms(): Promise<PermOption[]>;
  /**
   * 建自定义角色。
   *
   * ⚠️ **`biz:store:admin` 不在可勾列表里**，传了后端也会拒（70006）——
   * 那是「管人」的码，授出去等于让被授权的人能改所有人的授权。
   */
  mCreateRole(payload: { name: string; perms: string[] }): Promise<MerchantRole>;
  /** 改名 / 改权限。**预置角色会被拒**（10400），要改先复制一份 */
  mUpdateRole(roleCode: string, payload: { name: string; perms: string[] }): Promise<MerchantRole>;
  /** 删除。**还有人在用时拒**（10409）—— 删了那些人的权限凭空消失 */
  mDeleteRole(roleCode: string): Promise<void>;

  mStoreQrcode(): Promise<StoreQrcode>;
  /** 分享素材：整店或单品。文案要带「还差 N 人」这类可直接转发的内容 */
  mShareKit(goodsNo?: string): Promise<ShareKit>;
  /** 真海报：封面/店名/价格/小程序码合成的一张图。整店或单品，取决于传不传 goodsNo */
  mPoster(goodsNo?: string): Promise<Poster>;

  // ---- 工作台（B-10.1 + B-11 汇总）
  mTodo(): Promise<MerchantTodo>;
  mStats(): Promise<MerchantStats>;

  /**
   * 近几日的逐日与合计（R1）。`days` 只认 7 / 14 / 30，传别的由服务端落到最近一档。
   *
   * ⚠️ 逐行的 `complete` 要显示出来：`false` 是「日结还没算到」，
   * **不是「那天没单」** —— 两者在界面上长得一模一样。
   */
  mDailyReport(days?: number): Promise<DailyReport>;

  /**
   * 商品销售榜（R3）。`orderBy` 只认 `qty` / `amount`，别的落到件数。
   *
   * ⚠️ 行里的 `qty` **不含赠品**，赠出量在 `giftQty` —— 两个数要分开显示。
   */
  mGoodsRank(q?: { days?: number; orderBy?: string; limit?: number }): Promise<GoodsRank>;

  /**
   * 按月营收（R2），默认回看 6 个月。
   *
   * ⚠️ **本月那一行多半不全** —— 日结只算到 T-1，今天的单还没进去。
   * 端上要按 `statsThrough` 提示，别让商家把半个月当整月去比。
   */
  mMonthlyReport(months?: number): Promise<MonthlyReport>;

  // ---- 跨店总览与对比（B-11.12.5 / 11.12.6，增值包 P2）
  /**
   * 按店并列的今日 / 本月 / 三项待办。**单店商家也能打开** —— 他看到的就是他那一家，
   * 不是空列表也不是报错。
   *
   * ⚠️ **无能力位（FREE 档）会抛 `ApiError(70023)`**（`PLAN_CAPABILITY_REQUIRED`，
   * 文案带当前档位）。调用方要接住它并渲染**示例态**：
   * 入口照常显示、点进去看得到这一页长什么样 + 一句升档说明。
   * 渲染成空白页或红色报错的话，商家看到的是「功能坏了」而不是「这是付费功能」。
   */
  mCrossStoreOverview(): Promise<CrossStoreOverview>;
  /**
   * 按店对比：销售额 / 订单数 / 复购率 / 缺货数，外加一个**主体级**评分。
   *
   * ⚠️ 返回体里的 `rating` **不在每店那一行上**（`rvw_review` 只有 `entity_no`）——
   * 画成表格的一列会让各店显示同一个数字。放在页面顶部作主体口径说明。
   *
   * @param days 回看天数（含今天），默认 30。后端夹在 1–365 并在 `days` 字段回显实际值
   */
  mCrossStoreCompare(days?: number): Promise<CrossStoreCompare>;

  // ---- 我的增值包（B-11.13，增值包 P4）
  /**
   * 我的档位、用量与三档对比。
   *
   * ⚠️ **只有老板调得到**（`biz:store:admin`）—— 店长会拿到 403。
   * 端上按 `can('biz:store:admin')` 决定要不要渲染入口，别让店长点进去看报错。
   *
   * 用量（`storeUsed` / `staffUsed`）**一律用后端给的**：自己拿门店列表数会与
   * 建店那道闸的口径分岔（闸门只数营业中的店），表现是「页面说满了、其实还能建」。
   */
  mMyPlan(): Promise<MerchantPlan>;
  /**
   * 自助开通试用。**一主体一次，永不回退**。
   *
   * 能不能点看 `MerchantPlan.trialTier`（null = 不能）。**不要自己用
   * `planCode === 'FREE' && !trialUsed` 推** —— 那会漏掉「平台把试用天数配成 0」。
   *
   * @returns 开通后的视图，直接用它重渲染，不必再拉一次 {@link mMyPlan}
   */
  mStartTrial(): Promise<MerchantPlan>;

  // ---- 商品（B-11.3）
  /**
   * @param q.keyword 按标题模糊搜。服务层一直支持，端点此前写死传 null ——
   *                  商品一多，没有搜索的列表就只能靠滚
   */
  /**
   * @param status 四个状态词 + `OUT_OF_STOCK`（缺货）。
   *               缺货不是 `GoodsStatus` 的一员 —— 库里没有这个状态，它是按
   *               「所有 SKU 可用量都 ≤ 0」算出来的，且与在售**不互斥**
   *               （一件在售商品照样能全规格断货）。
   * @param categoryNo 按类目筛（通常是二级）。类目变必填之后，这是商家找货的主路径
   */
  /**
   * 标准品搜索 —— 建品页「从标准品开始」。按标题与别名匹配，只返回启用中的。
   *
   * <p>**搜不到不是错误**：标准库对「张姐家的酱菜」永远无效，而那类货是这个平台的
   * 一部分主力。端上必须让「搜不到 → 直接自建」这条路一样顺。
   */
  mSpuStdSearch(q: { keyword?: string; categoryNo?: string; limit?: number }): Promise<SpuStd[]>;
  mGoodsList(q: PageQuery & {
    status?: GoodsStatus | "OUT_OF_STOCK";
    keyword?: string;
    categoryNo?: string;
  }): Promise<PageResult<Goods>>;
  mGoodsDetail(goodsNo: string): Promise<Goods>;
  mSaveGoods(payload: GoodsDraft): Promise<Goods>;
  mToggleGoods(goodsNo: string, onSale: boolean): Promise<Goods>;
  mSaveStock(goodsNo: string, skuNo: string, stock: number): Promise<Goods>;
  /**
   * 改**当前门店**的库存（多门店）。门店走 `X-Store-No` 头，http-client 自动带。
   *
   * ⚠️ 第一次对某个 SKU 调用它，这个 SKU 就整体转为按店管理 ——
   * 此后没设过库存的门店卖不出这件商品（视为 0，不是回退主体总量）。
   * 所以只在商家**确实有多家店**时才用它，单店仍走 mSaveStock。
   */
  mSaveStoreStock(goodsNo: string, skuNo: string, stock: number): Promise<Goods>;

  /**
   * 改**当前门店**的售价。
   *
   * <p>与门店库存回退方向相反：没设过价的门店按主体价卖（设成 0 就是白送）。
   * `price` 传 `null` = <b>取消本店单独定价</b>，回到主体价 ——
   * 没有这条，商家给某店定过价之后就再也回不去。
   */
  mSaveStorePrice(goodsNo: string, skuNo: string, price: number | null): Promise<Goods>;

  /**
   * 提交审核：草稿 → 待审。
   *
   * <p>新建落的是**草稿**，不进运营的待审队列 —— 此前是「保存即提审」，
   * 商家填一半点保存就进了队列，而他自己看到「审核中」，既不敢改也不知道在等什么。
   * <b>重复调用无副作用</b>。
   */
  mSubmitGoods(goodsNo: string): Promise<Goods>;

  // ---- 双版本发布（V279）：在售商品的编辑落草稿、线上照卖，发布时原子换版

  /**
   * 读草稿内容（编辑页回填用）。返回的就是上次 `mSaveGoods` 发出去的那份 ——
   * 后端存的是提交体镜像，不为草稿另发明一套形状。**无草稿返回 `null`**，
   * 那是常态（编辑页转而读线上），不是错误。
   */
  mGoodsDraft(goodsNo: string): Promise<GoodsDraft | null>;
  /**
   * 发布预览：服务端把草稿 dry-run 烘焙后与线上做字段级 diff。
   * 发布确认页用它展示「本次发布将改变……」清单；`blocked` 非空时禁用发布。
   */
  mPublishPreview(goodsNo: string): Promise<PublishPreview>;

  /**
   * 提交历史：这件货的每一版。新的在前。
   *
   * <p>发布预览回的是「当前草稿 vs 此刻线上」**一份**差异，发布完草稿行就被删掉。
   * 此前发完只剩线上那一份，查不到「发过什么」—— 连冲突时「线上在你保存之后变过」
   * 也说不出是谁改的。不分页：版本数以十计，而「线上在售那一版」要一眼找得到。
   */
  mGoodsRevisions(goodsNo: string): Promise<GoodsRevision[]>;

  /** 某一版的详情：两份差异（对比基版 / 对比此刻线上）+ 能不能取回 */
  mGoodsRevision(goodsNo: string, revisionNo: number): Promise<GoodsRevision>;

  /**
   * 以这一版建草稿。**不直接改线上** —— 回滚也是一次发布，要走同一道差异确认。
   * 手上已有未发布草稿时，这一下是把那一版换掉，不是多出一版。
   */
  mForkRevision(goodsNo: string, revisionNo: number): Promise<GoodsRevision>;
  /**
   * 发布草稿。审核关：**原子换版**，买家看到的从整份旧版直接变整份新版，
   * 没有「先下架再上架」的真空期；审核开：提交待审，**线上继续卖旧版**。
   *
   * <p>草稿基版过期时后端以 **80018** 拒。出路是 `confirmVersion`：
   * 取自 `mPublishPreview` 的 `baseVersion`（商家看过以此刻线上为基准的差异），
   * 原样带回即放行 —— 确认之后线上又变了照样拒，不存在静默覆盖。
   * **确认发布不改在售态**：被运营强制下架过的商品，发完内容仍是下架的。
   */
  mPublishGoods(goodsNo: string, confirmVersion?: number): Promise<Goods>;
  /**
   * 放弃草稿：草稿删除、线上一个字节不动 —— 冲突后的另一条出路
   * （「以线上最新版为准重新编辑」），也是存了一版不想要的修改时的正常退路。
   * <b>幂等</b>：重复点击不报错。
   */
  mDiscardGoodsDraft(goodsNo: string): Promise<Goods>;

  /**
   * 只改截单与到货说明（生鲜）。<b>不触发重审、不下架</b> ——
   * 生鲜商家每天晚上定明天的截单，走 `mSaveGoods` 的话改一次等于停一天生意。
   */
  mSavePresale(goodsNo: string, cutoffAt?: number, arrivalDesc?: string): Promise<Goods>;

  // ---- 商品图片与拍照建品（B-11.3.7 / E9）
  /** 上传一张图，返回可访问 URL。小程序侧走 uploadFile，域名需在白名单 */
  mUploadImage(tempPath: string): Promise<{ url: string }>;

  /**
   * 识别一张证照，用来预填表单。**识别不出不是错误** ——
   * `recognized=false` 时端上让他手填，不要弹错。
   *
   * `code` 是信用代码或身份证号：**原样回给上传者本人**（他正要核对这一栏），
   * 但不要写进日志、不要转给第三方。
   */
  mRecognizeQualification(tempPath: string): Promise<CertRecognition>;
  /**
   * 拍照识别：**只用来猜一个标题**，猜错不影响，店主可改。
   * ⚠️ 绝不做「一拍就自动上架」—— 识别错了价格也错，货会以错价卖出去。
   */
  mRecognizeGoods(imageUrl: string): Promise<GoodsGuess>;
  /**
   * 按商品名与主图生成**图文详情草稿**。
   *
   * <p>返回空串 = 没生成出来（模型不可达或写不出来）。这不是错误：
   * 「自动生成」是省事的捷径，不是必经步骤 —— 端上提示一句，商家照样能自己写。
   *
   * <p>结果**只填进输入框，不直接保存**：模型不知道这家店真实的产地与保质期，
   * 一键写进详情等于替商家做了他没做过的承诺。
   */
  mDescribeGoods(req: DescribeGoodsReq): Promise<DescribeGoodsRes>;
  /** 从一段文字识别商品信息（规则+LLM）。全部是草稿，弹框确认后才落表单 */
  mParseText(text: string, categoryNo?: string): Promise<GoodsTextParse>;
  /** 压缩包的文件结构归到标准结构（模型为主、目录规则兜底）。只看路径与宽高，不传图片 */
  mZipPlan(req: ZipPlanReq): Promise<ZipPlan>;
  /** 整包上传、服务端解压（小程序端没有本地解压能力）。回已落库的图 + txt 内容 */
  mZipImport(tempPath: string): Promise<ZipImported>;

  // ---- 类目（B-11.3.1）
  /**
   * 平台类目树（两级封顶）—— 编辑商品时选类目用。
   *
   * ⚠️ 与 `Goods["type"]`（五品类）**不是一回事**：type 决定履约与合规，平台硬编码；
   * 类目决定归类与经营准入，运营可维护。挂了资质门槛的类目，
   * 没拿到授权的商家**上架时**会被拒（保存草稿不拦）。
   */
  mCategoryTree(): Promise<Category[]>;

  // ---- 规格模板（B-11.3.2）
  /** 按类目取可用模板：平台预置 + 本商家存的常用 */
  /**
   * 可用规格模板。**两层：类目级优先于品类兜底。**
   *
   * <p>只传品类是不够的：品类只有 3 个而二级类目有 32 个，
   * STANDARD 一个就盖住 18 个 —— 手机数码与鲜花共用「包装：袋装/瓶装/罐装」
   * 这种推荐等于没有推荐。传上已选类目，后端会把该类目的专属模板排在前面，
   * 并用同名规格组顶掉兜底那条。
   */
  mSpecTemplates(categoryType?: Goods["type"], categoryNo?: string): Promise<SpecTemplate[]>;
  /**
   * 「加一个规格组」能挑的维度。**顺序即建议顺序**：
   * 本类目已配的（`categoryNo` 有值）→ 平台通用（`categoryNo` 为空、`scope=PLATFORM`）
   * → 这家店自建的（`scope=MERCHANT`）。
   *
   * <p>与 {@link mSpecTemplates} 的差别是范围：那个只给本类目配好的几条（自动预填用它），
   * 这个多给平台通用维度 —— 让商家**先看后挑**。此前他点「自定义规格」是对着一个
   * 空输入框凭记忆敲维度名：后端有「与平台重名就用平台那个」的兜底，
   * 但那要他恰好敲对字，敲「味道」而平台叫「口味」就撞不上，
   * 于是多出一个只有他一家能用的维度，他的货从此掉出跨店聚合。
   */
  mPickableDims(categoryNo?: string): Promise<SpecTemplate[]>;
  /**
   * 这一类的**商品参数**（产地 / 保质期 / 材质…）。
   *
   * <p>与 {@link mSpecTemplates} 的差别不是范围而是**性质**：那些是销售规格，
   * 买家要挑一档、每档单独定价单独算库存；这些只描述，不分 SKU、不影响价格。
   * 混在一起的后果是「本地 × 500g」变成一个要单独定价备货的行，
   * 而他只想说「这袋菜是本地的」。
   *
   * <p>形状复用 `SpecTemplate`：后端就是同一条装配链路出来的（只换 usage 判据），
   * 端上再造一个几乎一样的类型只会让两边慢慢长歪。
   */
  mSpecProps(categoryNo?: string): Promise<SpecTemplate[]>;
  /**
   * 还能加进这一类的**商品参数**。与 {@link mPickableDims} 是同一对关系
   * （那个之于销售规格），差别只在 usage。
   *
   * <p>参数也要能加：平台给这一类配的几条是起点不是上限 ——
   * 卖山货的想标「海拔」，平台没配，他该有地方把它加进来。
   */
  mPickableProps(categoryNo?: string): Promise<SpecTemplate[]>;
  /**
   * 在**平台维度**下加一个自己的规格值：「我这袋是 750g，平台没这一档」。
   *
   * <p>它挂在平台维度上，所以与平台值天然同轴 —— 跨店比价照样成立。
   * 撞上平台已有的那一档时后端不新建，直接把那一档返回来（端上按返回的 label 用）。
   *
   * <p>量纲维度（重量、容量…）会从文案里抽数字并换算（「1.5kg」→ 1500g）；
   * 抽不出来会拒，端上提示商家把数量写清楚。
   */
  mAddSpecValue(dimNo: string, label: string): Promise<SpecValueAdded>;

  // ---- 商品编码批量导入导出（P4）
  /**
   * 导出本店全部规格行的条码 / 货号 / 单位。
   *
   * <p>回的是 CSV 文本，不是文件流 —— 端上要先拿到内容才能显示、才能转 Blob 存盘，
   * 而 http 客户端只认 `{code,msg,data}` 信封（裸文件会被判成「响应格式不符合契约」）。
   */
  mSkuIdentityExport(): Promise<{ csv: string }>;
  /**
   * 试算：这份表会改什么、哪几行有问题。**不写库**。
   *
   * <p>批量写入必须先算后做：只报一个「导入成功」，商家会以为每行都生效了，
   * 而匹配不上的那些恰恰是他最需要知道的。
   */
  mSkuIdentityPlan(csv: string): Promise<SkuIdentityReport>;
  /** 真写。只写没问题的行，问题照旧报出来 */
  mSkuIdentityImport(csv: string): Promise<SkuIdentityReport>;
  /**
   * 自建一个规格维度（平台没有的，如「辣度」）。
   *
   * <p>**只在本店可用，不参与跨店比价** —— 这是它的定义，不是缺陷，界面上要说出来。
   * 与平台维度重名时后端直接返回平台那个：他要的是「按这个维度分规格」，
   * 而不是拥有一个自己的颜色维度。
   */
  /**
   * @param usageType `SALE`（默认，销售规格）/ `PROP`（商品参数）。
   *   **在「商品参数」栏里建出来的必须是参数** —— 建成销售规格的话它会跑去分 SKU，
   *   而他只是想标一个「海拔」。不传按 SALE，老调用方行为不变。
   */
  mAddSpecDim(name: string, labels: string[], usageType?: "SALE" | "PROP"): Promise<SpecTemplate>;

  /**
   * 「我的规格」：这家店自己建的维度 + 用量 + 配额。
   *
   * <p>此前商家**只能建、不能管** —— 建品页里输一个名字就落进规格库，
   * 之后没有任何地方看得到它。建错了只能一直留着，还占着配额，
   * 而配额用完那句报错也说不清是被什么占了。
   */
  mMySpecDims(): Promise<MerchantSpecDim[]>;
  /**
   * 本店货架类目各自能用的规格。**「我的规格」那一页的主体** ——
   * 自建规格线上是 0 条，只列自建的话这一页对所有商家都是空的，
   * 而它该回答的是「我能用哪些」。
   */
  mStoreSpecDims(storeNo?: string): Promise<StoreCategorySpecs[]>;
  /**
   * 保存本店对某个类目规格的覆盖。**返回合并后的最新结果** ——
   * 端上照它重渲染，省一次往返，也免得两边各算一遍合并规则。
   */
  /**
   * 某个规格下平台有的全部档位 —— 给「＋」做候选。
   *
   * <p>类目通常只裁了其中几档，而商家要加的往往正是没裁进来的那一档。
   * 不给候选他只剩手输，而手输的值没有编码，跨店聚合就断了。
   */
  mDimValues(dimNo: string): Promise<SpecOption[]>;
  mSaveSpecOverride(categoryNo: string, dims: SpecOverride[]): Promise<SpecTemplate[]>;
  /**
   * 改名。**不影响已建商品** —— 商品存的是规格快照。
   *
   * <p>不声明返回值：改完之后配额没变但用量可能变（改名会让老商品对不上，
   * 那是有意的 —— 历史不该被改名波及），就地更新反而容易与服务端不一致。
   * 页面整份重拉，一次请求换一个准确的界面。
   */
  mRenameSpecDim(dimNo: string, name: string): Promise<void>;
  /**
   * 停用 / 启用。**停用不是删除**：历史商品的规格组要靠它解释自己是什么。
   * 停用后只是建品时挑不到。
   */
  mArchiveSpecDim(dimNo: string, archived: boolean): Promise<void>;
  /** 把当前编辑的规格组存为「我的常用」，下次建品直接套 */
  mSaveSpecTemplate(payload: { name: string; options: string[] }): Promise<SpecTemplate>;

  // ---- 订单与配送（B-11.4）
  /** `status` 用 `OrderStatus` 而不是 `string` —— 松成 string 后，前端传个 "toShip"
   *  这种 tab key 上去也编译得过，而服务端只认状态枚举（由 requests.ts 的 satisfies 抓出）
   *
   *  ⚠️ **配送员拿到的是裁剪档**：只有 `COURIER` 一个角色的人，后端返回
   *  `CourierOrderVO`（`orderNo` / `status` / `fulfillment` / `itemQty` / `createdAt`），
   *  **没有 `amount`、没有 `verifyCode`、没有 `items`**（需求 §4.4：他送的是货不是钱）。
   *  类型这里仍声明为 `Order` —— 收窄成联合类型会让每个用到订单的页面都要分支，
   *  而只有配送页会遇到裁剪档。**用到金额的地方按字段有无渲染**，别按角色判。 */
  /** `status` 与 `fulfillments` 正交，见 c-app 的 orderList 注释 */
  /**
   * 商家订单列表。
   *
   * <p>`from` / `to` 是 `yyyy-MM-dd`，**含两端**，按**下单时间**筛 ——
   * 与报表同一条时间轴，否则从报表点进来的单数对不上。
   * 非法日期服务端会报错而**不是静默忽略**：忽略的话拿到的是没筛过的全量列表，
   * 而调用方以为那就是那一天的单。
   */
  mOrderWorklist(q: PageQuery): Promise<PageResult<MerchantOrderWorkItem>>;
  mOrderList(
    q: PageQuery & {
      status?: OrderStatus;
      fulfillments?: string[];
      allStores?: boolean;
      from?: string;
      to?: string;
    },
  ): Promise<PageResult<Order>>;
  mOrderPointsEarning(orderNo: string): Promise<OrderPointsEarning[]>;
  mOrderDetail(orderNo: string): Promise<Order>;
  mOrderInventoryTrace(orderNo: string): Promise<MerchantInventoryTrace>;
  mFulfillmentOptions(orderNo: string): Promise<MerchantFulfillmentOptions>;
  mChangeFulfillment(orderNo: string, req: {
    targetFulfillment: string; reason: string; expectedVersion: number;
  }): Promise<MerchantFulfillmentChange>;
  /**
   * 物流轨迹（TDD-物流模块 B2）：比详情里的多承运商、单号、签收时间、到柜。不是快递 / 还没发货 → null。
   * `refresh` 只在后端配置放行时才真去问渠道（`refreshable` 说明这一单能不能）
   */
  mOrderTrace(orderNo: string, refresh?: boolean): Promise<ShipmentTrace | null>;
  mOrderUpdates(orderNo: string): Promise<LogisticsUpdateRecord[]>;
  /** 快递发货：回填运单号 */
  mShipPrecheck(orderNo: string, expressNo: string, expressCompany: string): Promise<ShipPrecheck>;
  mShip(orderNo: string, expressNo: string, expressCompany: string,
        confirmExistingTrace?: boolean): Promise<Order>;
  mCorrectWaybill(orderNo: string, expressNo: string, expressCompany: string, reason: string): Promise<Order>;
  /** 商家自送：老板点一下「已送达」。不做骑手轨迹（ADR-005 §5） */
  mDelivered(orderNo: string): Promise<Order>;
  /**
   * 开始备货：只记时刻、不改状态（仍待发货）。**幂等**，再点返回同一时刻。
   * 生鲜备货后，非质量退款从「自由退」变成「商家确认」（售后规则 §2.1）。
   */
  mPrepare(orderNo: string): Promise<Order>;
  /**
   * 确认线下收款。**这是整条链路上唯一一处「钱」离开系统、落到人当面执行的动作** ——
   * 平台不代收这笔款，能提供的只有一条留痕（谁在什么时候点的）。
   * 权限用 `biz:receive` 不是 `biz:order:view`：后者是只读权限，配送员也持有。
   */
  mConfirmOfflinePay(subOrderNo: string): Promise<Order>;

  /**
   * 本店可选的快递公司（门店范围，按门店所属主体的经营市场给；biz:ship 或 biz:store 任一即可读）。
   * 发货、改运单、发货设置的承运商从这里选，提交 `code`
   */
  mExpressCompanies(): Promise<ExpressCompanyList>;

  // ---- 快递代下单（TDD-快递100商家寄件）。权限与发货同一个 biz:ship
  /** 各家报价，按价从低到高；查不到价的那家不出现 */
  mExpressQuotes(orderNo: string, weightKg: number): Promise<ExpressQuote[]>;
  /** 平台代叫快递：快递员上门取件，取件后运单号自动回填、订单自动变成已发货 */
  mBookExpress(orderNo: string, carrier: string, weightKg: number): Promise<ExpressPickup>;
  /** 这一单最近一张取件单；没叫过为 null */
  mExpressPickup(orderNo: string): Promise<ExpressPickup | null>;
  /** 取件前取消。verifiedNotBooked：结果未知的单，已向平台核实没有下单，要关闭它 */
  mCancelExpress(orderNo: string, verifiedNotBooked?: boolean): Promise<ExpressPickup>;
  /** 本店适用的运费模板；平台一个模板都没配时为 null（此时快递单运费按 0 收） */
  mFreightTemplate(storeNo: string): Promise<StoreFreightTemplate | null>;
  /** 平台在用的运费模板（商品编辑页「运费模板」从这里选；不选 = 跟随门店） */
  mFreightTemplates(): Promise<StoreFreightTemplate[]>;
  /** 本店发货设置（寄件人、电话、地址、默认快递公司与重量） */
  mShipSetting(storeNo: string): Promise<ShipSetting>;
  /** 改发货设置。空串 = 改回默认。要 biz:store:admin */
  mSaveShipSetting(storeNo: string, body: SaveShipSettingReq): Promise<ShipSetting>;

  // ---- 预约排期（B-11.5）
  /** 工作台要不要显示「预约排期」：本店有没有上门服务商品、开没开过时段 */
  mAppointmentEntry(storeNo: string): Promise<AppointmentEntry>;
  /** 本店时段。**连约满的和停掉的一起列** —— 只给「还能约的」，商家看不出为什么没人约 */
  mAppointmentSlots(storeNo: string, from: number, to: number): Promise<AppointmentSlot[]>;
  mOpenAppointmentSlot(
    storeNo: string,
    slot: { startAt: number; endAt: number; capacity: number },
  ): Promise<AppointmentSlot>;
  /** 停约。**不删行也不赶人** —— 语义是「别再往里放人」 */
  mCloseAppointmentSlot(slotNo: string): Promise<AppointmentSlot>;
  mDeliveryRule(): Promise<DeliveryRule>;
  mSaveDeliveryRule(rule: DeliveryRule): Promise<DeliveryRule>;

  // ---- 自提点履约（B-10）
  /** 本自提点的订单 —— 含别家商家的货，字段已按履约必需裁剪（B12） */
  /** 自提点履约总览（后端已实现）。承接方进履约台第一眼要看的三个数 */
  mPickupOverview(): Promise<PickupOverview>;
  /**
   * 本自提点的待履约单。**返回的是 `PickupOrder`，不是 `Order`** ——
   * 承接方可能替别家收货，字段按履约必需裁到最小（B12），
   * 状态也是子单那一套（`WAIT_FULFILL`…），不是主单的。
   */
  mPickupOrders(): Promise<PickupOrder[]>;
  mPickingList(): Promise<PickingRow[]>;
  /**
   * 到货登记。
   *
   * @param pickupNo 给哪个自提点登记；不传 = 当前门店的那个点。
   *                 多点商家必须能指定 —— 否则另一个点的货永远登记不上
   */
  mMarkArrived(subOrderNos: string[], pickupNo?: string): Promise<PickupOrder[]>;
  /**
   * 核销自提码。核销成功 → C 端该订单立刻变已完成。
   *
   * ⚠️ **失败也是 code 0**，靠返回体的 `success` 判 —— 不要只看有没有抛异常。
   * 码无效、已核销、不是本点这三种都会带 `reason` 回来，
   * 而它们对店主意味着完全不同的下一步。
   */
  mVerify(code: string): Promise<VerifyResult>;
  /**
   * 批量核销（B-6.4 扩展）。高峰期一个个扫码是自提点的真实痛点。
   * **逐条尝试、失败逐条回报**，不整批回滚 —— 一张废码不该让另外四单白扫。
   */
  mVerifyBatch(codes: string[]): Promise<VerifyBatchResult>;
  /**
   * 按取货码**片段**搜单。输码核销的兜底之兜底：
   * 码磨花了、屏幕反光、邻居只记得后四位时，全码输入这条路也走不通。
   *
   * 返回的是 `Order`，端上据此让店主确认是哪一单再核销 ——
   * **不直接核销**：模糊匹配可能命中多单，替他选一单是替他承担风险。
   */
  mVerifySearch(keyword: string): Promise<PickupOrder[]>;

  // ---- 售后（B-11.5）
  /**
   * 待处理售后。**返回售后单，不是订单** —— 后端 /biz/after-sale 给的是
   * List<AfterSaleVO>，端上此前把它类型成 Order[]，形状根本对不上。
   */
  /**
   * 我的提现：能提多少 + 下限 + 历史记录。
   *
   * <b>三个数一起给</b>：只给可提余额的话，商家看不到上一笔在审的，
   * 会以为钱少了一截；没有下限的话他点了才知道太少。
   */
  mDeposit(): Promise<DepositAccount>;
  mDepositTxns(): Promise<DepositTxn[]>;
  mPendingInvoice(): Promise<PendingInvoice>;
  mInvoiceTitle(): Promise<PlatformInvoiceTitle>;
  mMyInvoices(): Promise<PurchaseInvoice[]>;
  mStatement(period?: string): Promise<Statement>;
  mSubmitInvoice(v: { period: string; invoiceNumber: string; invoiceType: string;
    titleName: string; amountMinor: number }): Promise<PurchaseInvoice>;
  /** 申请提现。**金额单位是分** —— 与全站契约一致，浮点不进钱的接口 */
  /** 我的收款账户（含历史）。倒序，账号只有掩码 */
  mPayoutAccounts(): Promise<PayoutAccount[]>;
  /**
   * 提交收款账户。落库即待审，**不能立刻收钱**。
   *
   * `accountNumber` 是明文，只在这一次请求里存在 —— 后端加密后即丢弃，不回传。
   */
  mSubmitPayoutAccount(v: { accountType: PayoutAccountType; accountName: string;
    accountNumber: string; bankName?: string; bankBranch?: string }): Promise<PayoutAccount>;

  mAfterSaleList(): Promise<AfterSale[]>;
  /** 服务端按当前门店分页，订单摘要与售后同页返回，避免只关联前 50 笔订单。 */
  mAfterSaleWorklist(q?: { pending?: boolean; page?: number; size?: number }):
    Promise<PageResult<MerchantAfterSaleWorkItem>>;
  mAfterSaleDetail(afterSaleNo: string): Promise<MerchantAfterSaleWorkItem>;
  mActiveAfterSaleForOrder(orderNo: string): Promise<AfterSale | null>;
  /**
   * 同意。仅退款未发货/已签收直接退，已揽收在途转「待收货后退款」；退货退款等收货（见 mConfirmReturn）。
   * 兼容旧参数；一期页面省略自定义金额，只申请全额现金退款，资金成功需等待确认。
   */
  mApproveAfterSale(
    afterSaleNo: string, reply: string,
    refundMinor?: number, refundMode?: RefundMode,
  ): Promise<AfterSale>;
  /** 驳回**必须给理由** —— 用户据此决定要不要上升平台，没理由就是把路堵死 */
  mRejectAfterSale(afterSaleNo: string, reply: string): Promise<AfterSale>;
  /**
   * 确认收到退货并准备退款；restockApproved 缺省 false，明确同意才恢复库存。
   * **退款必须在这一步之后** —— 同意即退的话，货没回来钱先出去了。
   */
  mConfirmReturn(afterSaleNo: string, request: import("./requests").ReceiveReturnReq): Promise<AfterSale>;
  /**
   * 在途仅退款（WAIT_RECEIPT）由商家确认退款。系统签收后只提醒，**不自动退**（TDD-订单状态机 AC8）。
   */
  mConfirmRefund(afterSaleNo: string, reason?: string): Promise<AfterSale>;

  // ---- 团购与报价（B-11.6）
  /** 我的团（s09）。status：OPEN（含待审）/ FORMED / FAILED；不传给全部 */
  mGroupList(status?: string): Promise<GroupBuy[]>;
  /** 开团（s34）：选活动、商品、自提点；人数与成团价从活动带出来 */
  mCreateGroup(req: CreateGroupReq): Promise<GroupBuy>;
  /** 团详情（s10） */
  mGroup(groupNo: string): Promise<GroupBuy>;
  /** 散团（s10）：还在拼的团置为已散，参团已付款的单逐张全额退款 */
  mDissolveGroup(groupNo: string, reason?: string): Promise<GroupBuy>;
  /** 开团可选的自提点（s34） */
  mGroupPickups(): Promise<GroupPickupOption[]>;

  // ---- 平台活动（s27 · s28）
  /** tab：ENROLLABLE / ENROLLED / ENDED；不传给全部 */
  mPlatformActivities(tab?: string): Promise<PlatformActivity[]>;
  mPlatformActivity(activityNo: string): Promise<PlatformActivity>;
  /** 报名（审核前可改）；「最多承担」由后端在这一刻算定 */
  mEnroll(activityNo: string, req: EnrollReq): Promise<PlatformEnrollment>;
  /** 撤回待审的报名 */
  mWithdrawEnrollment(activityNo: string): Promise<PlatformEnrollment>;
  /** 可报价的邻里需求单 */
  mRequestList(): Promise<GroupRequest[]>;
  /** 报价。改价留痕并公示涨价（ADR-003）；已锁价的不可改 */
  mQuote(
    requestNo: string,
    payload: { priceMinor: number; minCount: number; desc: string },
  ): Promise<Quote>;

  // ---- 评价（B-11.7）
  /** 一页最多 50 条，不给总数：给满了就还有下一页 */
  mReviewList(q?: { page?: number; size?: number }): Promise<Review[]>;
  mReplyReview(reviewNo: string, reply: string): Promise<Review>;
  /**
   * 申诉差评（B-9.4）。**只有低分评价可申诉** —— 四星五星去申诉没有意义，
   * 开放了只会变成「凡是不满意的评价都申诉一遍」，把平台裁决台淹掉。
   * 裁决在平台端（P-13.1），这里只负责把单送进去。
   */
  mAppealReview(reviewNo: string, reason: string, images?: string[]): Promise<Review>;

  // ---- 客户与复购（B-11.2.8）
  mCustomers(): Promise<MerchantCustomer[]>;
  /** 识别会员码，返回仅在原主体、门店和操作人范围内有效的短期顾客引用；不代表支付授权。 */
  mResolveMemberCode(payload: ResolveMemberCodeReq): Promise<CustomerReference>;

  /**
   * 会员列表。
   *
   * @param q.phone **完整手机号才匹配** —— 前缀模糊会把会员库变成一本通讯录，
   *                所以给一半查不到人，这是设计不是 bug
   * @param q.storeNo 主体开了「按门店经营会员」时必填；按主体经营时留空
   */
  mMembers(q?: {
    storeNo?: string; level?: string; source?: string; status?: string; phone?: string;
    /** 逗号分隔的标签号。**取交集**：选两个是「都要满足」 */
    tagNos?: string;
    lastOrderBefore?: number; lastOrderAfter?: number; spentMin?: number; spentMax?: number;
    page?: number; size?: number;
  }): Promise<PageResult<Member>>;

  /** 四层人数 + 可触达 + 本月新增 + **未绑手机号因此未计入的买家数** */
  mMemberStats(storeNo?: string): Promise<MemberStats>;

  mMemberDetail(memberNo: string): Promise<MemberDetail>;

  /**
   * 手工录入一个手机号。
   *
   * 本人还没在平台出现过时返回的会员 `status` 是 `LEAD`（线索）——
   * **不可触达、不进任何受众**。这句话要在**保存之前**告诉商家，
   * 否则他会以为「发不出去」是功能坏了。
   *
   * 已存在就返回那一条并把备注并进去，不报错：店员重复录入是常态。
   */
  mEnrollMember(payload: {
    phone: string; remark?: string; tagNos?: string[]; storeNo?: string;
  }): Promise<Member>;

  /** 改备注 / 拉黑与恢复。**线索不能被商家点成正式会员** —— 那只能由本人绑号触发 */
  mPatchMember(memberNo: string, payload: { remark?: string; status?: string }): Promise<Member>;

  /** 批量打标 / 去标。先筛出人再一次性打 —— 一个个点是这一页最没必要的重复劳动 */
  mTagMembers(payload: { memberNos: string[]; add?: string[]; remove?: string[] }): Promise<void>;

  /**
   * 批量打 / 去**一个**标签。两种圈人方式二选一：`memberNos`（效果页「下单的 3 人」），
   * 或 `rule`（名单「这 37 人」，后端当场按条件筛，不信前端传来的名单）。
   * `confirm` 不传 = **只试算** —— 确认框上的「实际新增 32 人」就是它算的。
   */
  mBatchTagMembers(payload: {
    memberNos?: string[]; rule?: MemberSegmentRule; scopeStoreNo?: string;
    tagNo: string; action?: "ADD" | "REMOVE"; confirm?: boolean;
  }): Promise<BatchTagResult>;

  /**
   * 选人面板的试算：命中 / 收得到 / 收不到的原因。多项之间**取或**。
   * `forActivity` 只给命中数；`scene` 给了才判频次闸（发消息用）。
   */
  mAudiencePreview(payload: {
    audiences: AudienceItem[]; scene?: string; forActivity?: boolean;
  }): Promise<AudiencePreview>;

  /** 标签用在哪：引用它的活动与人群。停用 / 合并前先看 */
  mMemberTagUsage(tagNo: string): Promise<MemberTagUsage>;

  /** 人群详情：此刻人数（当场算）+ 引用它的活动与发券 */
  mMemberSegmentDetail(segmentNo: string): Promise<MemberSegmentDetail>;

  /** 标签字典 + 每个标签多少人 */
  mMemberTags(): Promise<MemberTag[]>;

  mCreateMemberTag(name: string): Promise<MemberTag>;

  /** `enabled` 非空 = 停用/恢复；否则按 `name` 改名。**系统标签两样都不许** */
  mEditMemberTag(tagNo: string, payload: { name?: string; enabled?: boolean }): Promise<MemberTag>;

  /**
   * 合并两个标签。
   *
   * `confirm` 不传或 false = **只试算**：返回影响面不落库。
   * 界面必须先把「多少人会改、其中多少人两个都有」摆出来再让他按 —— 合并不可逆。
   */
  mMergeMemberTag(tagNo: string, payload: {
    intoTagNo: string; confirm?: boolean;
  }): Promise<MemberMergePreview>;

  /** 会员经营口径（按主体 / 按门店）+ 支付自动入会开关 */
  mMemberSettings(): Promise<MemberSetting>;

  /**
   * 改经营口径。**只有店主能改**（`biz:store:admin`）—— 它一改，
   * 全主体的分层与所有活动受众跟着变。
   *
   * 界面上必须写清两件事：改成按门店后，在别的店买过的人**在这家店仍算新客**；
   * 以及**随时可以切回来，一个数都不少**（两份指标一直都在算）。
   */
  mSaveMemberSettings(payload: {
    memberScope?: string; autoJoinOnOrder?: boolean;
  }): Promise<MemberSetting>;

  /** 人群列表。`lastCount` 只是「上次算于 X 时」，别拿它当当前人数用 */
  mMemberSegments(): Promise<MemberSegment[]>;

  /**
   * 存人群。**存的是条件不是名单** —— 发券那一刻会重算，
   * 「那一刻命中了谁」记在发放记录里。
   *
   * 传 `segmentNo` 是改；不传且同名视为改同一个（不报重名错）。
   */
  mSaveMemberSegment(payload: {
    segmentNo?: string; name: string; scopeStoreNo?: string; rule: MemberSegmentRule;
  }): Promise<MemberSegment>;

  mRemoveMemberSegment(segmentNo: string): Promise<void>;

  /** 试算：命中多少人、其中多少人能真正收到。**两个数都要显示** */
  mPreviewMemberSegment(payload: {
    scopeStoreNo?: string; rule: MemberSegmentRule;
  }): Promise<MemberSegmentPreview>;

  // ---- 券（P4，新模型）
  /** 商家自己的券。`includeEnded` 为真时把已结束的也带上 */
  mCoupons(includeEnded?: boolean): Promise<MerchantCoupon[]>;

  mCoupon(couponNo: string): Promise<MerchantCoupon>;

  /**
   * 建券 / 改券。**敞口在这一步就要算清**，页面上四条硬校验与后端一致：
   * 折扣券必须封顶；折扣率是**万分比**且不低于一折（填 88 表示顾客付 0.88%，
   * 等于白送）；发行量只有定向发放允许留空；预算非零时必须兜得住
   * 发行量 × 单张最大优惠。
   *
   * 还有一条容易被当成后端小气的：**下单抵扣的券不能按类目或商品限定范围** ——
   * 算价拿不到商品明细，放行的话「仅限粮油」的券买猫粮照样能用。
   * 要按品类限，就得改成到店核销。
   */
  mSaveCoupon(payload: MerchantCouponDraft): Promise<MerchantCoupon>;

  /** 暂停 / 恢复 / 结束。**不动已经发到用户手上的券** —— 那是他已有的权益 */
  mSetCouponStatus(couponNo: string, status: string): Promise<MerchantCoupon>;

  /**
   * 按人群定向发券。
   *
   * 返回里的 `skipped` / `skipReasons` **必须显示在结果页上** ——
   * 不显示的话商家会以为人群里每个人都收到了。
   * 超预算时整批拒绝（不部分发放），这时抛错而不是返回一个「发了一半」的结果。
   */
  mIssueCoupon(couponNo: string, segmentNo: string | null, audiences?: AudienceItem[], requestKey?: string, reachableOnly?: boolean): Promise<CouponIssueBatch>;

  mCouponIssues(couponNo?: string): Promise<CouponIssueBatch[]>;

  /**
   * 到店核销「先看」那一步。**不要跳过它** ——
   * 扫完直接核的话，扫错一张没有回头路（线下核销不可撤销）。
   */
  mPeekCouponCode(code: string): Promise<CouponRedeemView>;

  /**
   * 核销一次。返回 `duplicated=true` 表示 3 秒内重复提交（店员连点），
   * **这不是失败**：要提示「刚才那次已经成功」，而不是报错让他再按一次。
   */
  mRedeemCoupon(code: string): Promise<CouponRedeemResult>;

  // ---- 活动（P5，新模型）
  mActivities(includeEnded?: boolean): Promise<StoreActivity[]>;

  mActivity(activityNo: string): Promise<StoreActivity>;

  /**
   * 建 / 改活动。**端上的校验与后端一字不差**：
   * 长期活动必须有限量或预算（没有结束时间又没上限 = 永久敞口）；
   * 改单价与送商品必须限量且必须选商品（单次成本由商品决定，卖得越好亏得越多）。
   */
  /**
   * `riskConfirmed`：常驻 + 无门槛 + 直减的活动，后端第一次会回 40034 要商家确认（待办设计 P7），
   * 商家在弹窗里点确认后带上它重提。
   */
  mSaveActivity(payload: StoreActivityDraft, opts?: { riskConfirmed?: boolean }): Promise<StoreActivity>;

  /** 启停 / 结束。**已结束的不能复活** —— 复活会覆盖掉「当初为什么停」 */
  mSetActivityStatus(activityNo: string, status: string): Promise<StoreActivity>;

  /** 冲突提示。不阻止保存，但要在保存前说出来 */
  mActivityConflicts(goodsNos: string[]): Promise<ActivityConflict[]>;

  // ---- 营销入口与社区集单（TDD-营销域-详细设计）
  /** 营销入口一屏的数字（s01）。全部现算 */
  mMarketingSummary(): Promise<MarketingSummary>;

  /** 集单的期，按状态筛（s31）。不传状态给全部 */
  mPeriods(status?: string): Promise<BatchPeriod[]>;

  /** 一期详情（s20 / s33） */
  mPeriod(periodNo: string): Promise<BatchPeriodDetail>;

  /** 提前截单。只能对收单中的期 */
  mCutoffPeriod(periodNo: string): Promise<BatchPeriod>;

  /** 未达起订量时的处理：`CANCEL` 取消本期（逐单全额退款）/ `PROCEED` 照常发货 */
  mDecidePeriod(periodNo: string, action: "CANCEL" | "PROCEED"): Promise<BatchPeriod>;

  /** 去采购：按 SKU 汇总 */
  mPeriodPurchaseLines(periodNo: string): Promise<BatchPurchaseLine[]>;

  // ---- 触达（P7）
  /**
   * 群发试算。**先算后发** —— 这是唯一会打扰真实用户的动作。
   * `scene` 决定频次闸的档位：`NOTICE` 公告 / `WAKEUP` 唤回 / `COUPON` 发券通知。
   */
  mPlanReach(payload: { segmentNo?: string; audiences?: AudienceItem[]; scene: string }): Promise<ReachPlan>;

  /** 真发。跳过分布要显示在结果里，不能只报一句「发送成功」 */
  mSendReach(payload: {
    segmentNo?: string; audiences?: AudienceItem[]; scene: string; title: string; body: string;
    /** 选人面板上那句受众描述，原样记进批次头 —— 「发出去的」列表直接显示它 */
    audienceDesc?: string;
  }): Promise<ReachResult>;

  /** 「发出去的」消息（原型 m19），新的在前。券的批次走 {@link mCouponIssues} */
  mScheduleReach(payload: ScheduledReachReq, requestKey: string): Promise<ScheduledReachResult>;
  mCancelReach(taskNo: string): Promise<void>;
  mReachTasks(page?: number): Promise<ReachTask[]>;

  /** 一次触达的效果（原型 m20）：发出 · 来了 · 成单，下单的人，没来的人数 */
  mReachTask(taskNo: string): Promise<ReachTask>;

  // ---- 结算（B-11.9）
  /**
   * 结算流水。**一笔子订单一行**，不是周期账单。
   *
   * @param allStores 是否看全部门店。默认（false）只看当前门店 ——
   *                  与订单页同一套惯例；「全部」对老板和店员不是一回事，后端按授权收窄
   */
  /**
   * @param day `yyyy-MM-dd`，只看这一天（按**成交日**）。空 = 全部。
   *            入口是收入页每日流水那一行 —— 点开核「这天是哪几笔」
   */
  mSettleList(allStores?: boolean, day?: string): Promise<SettleBill[]>;
  /** 费率卡（后端已实现）。把费率讲清楚是「自带客流零佣金」能起作用的前提 */
  mRateCard(): Promise<RateCard>;
  /**
   * 我的账期批次。**商家问的第一个问题是「什么时候到」** ——
   * 结算单只答得出「多少钱」，答不出「哪天」，那一半靠这个接口。
   */
  mSettleBatches(): Promise<MySettleBatch[]>;
  /**
   * 我的欠款与流水。**大多数商家永远是 0** ——
   * 端上按余额决定这一块显不显示，不要无条件占一屏。
   */
  mMyDebt(): Promise<MyDebt>;

  // ---- 到货异常上报（B-10.4.2）
  /** 破损 / 短少上报。下游是售后责任判定（平台 / 供货商家 / 自提点商家，M4 待定） */
  mReportShortage(
    subOrderNo: string,
    payload: { skuNo: string; kind: ArrivalIssueKind; qty: number; note: string },
  ): Promise<PickupOrder>;

  // ---- 当前门店积分账本
  /** 收入按状态汇总（四个数）。**门店收窄与 mSettleBills 逐字一致** —— 否则总览与明细对不上 */
  mIncomeSummary(allStores?: boolean): Promise<IncomeSummary>;

  /**
   * 每日流水：**「我哪天赚了多少」**。与 {@link mIncomeSummary} 用同一套门店收窄，
   * 所以顶部四档与这张表必然对得上。
   *
   * @param q `from`/`to` 是 yyyy-MM-dd 含两端；都不传 = 最近 30 天
   */
  mDailyFlow(q?: { from?: string; to?: string; allStores?: boolean }): Promise<DailyFlowPage>;

  mStorePointStatement(typeCode: string, statementNo: string): Promise<StorePointStatement>;
  mStorePointStatementLines(typeCode: string, statementNo: string, revision: number, after?: number, limit?: number): Promise<StorePointStatementLinePage>;
  mStorePointStatements(typeCode: string, after?: number, limit?: number): Promise<StorePointStatementPage>;
  mConfirmStorePointStatement(request: StorePointStatementChange): Promise<StorePointStatementReceipt>;
  mDisputeStorePointStatement(request: StorePointStatementChange): Promise<StorePointStatementReceipt>;
  mStorePointTypes(): Promise<StorePointType[]>;
  mStorePointAccount(typeCode: string): Promise<StorePointAccount>;
  mStorePointEntries(typeCode: string, after?: number, limit?: number): Promise<StorePointEntryPage>;
  mStorePointTerms(typeCode: string): Promise<StorePointTerms | null>;
  mStorePointAgreement(typeCode: string): Promise<StorePointAgreement | null>;
  mSignStorePointAgreement(request: StorePointSignRequest): Promise<StorePointAgreement>;
  mTerminateStorePointAgreement(typeCode: string): Promise<void>;

  // ---- 消息（新订单/售后/评价的落点；推送与响铃是三期的加速通道，这里是事实记录）
  mMessageList(): Promise<Message[]>;
  /** 未读数。tabBar 红点 30s 轮询用 —— 拉整个列表数未读是把带宽当角标用 */
  mMessageUnread(): Promise<number>;
  mMessageRead(messageNo: string): Promise<Message[]>;
  mMessageReadAll(): Promise<Message[]>;
  /**
   * 上报订阅消息授权结果（TDD-微信订阅消息优先 AC8）。accepted / rejected **各报一次** ——
   * 「允许」是攒一次发送额度，「拒绝」也要记，后端才知道这个人不想要。
   */
  mSubscribeReport(templateIds: string[], accepted: boolean): Promise<void>;

  // ---- App 推送设备（ADR-018；仅 App 构建有 clientId）
  mRegisterPushToken(platform: string, provider: string, clientId: string): Promise<void>;
  /**
   * 解绑。**登出必须调** —— 门店共用一台手机换班时，
   * 上一班的人不能继续收到这家店的订单推送。
   */
  mUnregisterPushToken(clientId: string): Promise<void>;

  // ---- 问题回报与版本（TDD-商户App问题回报与版本）
  /**
   * 提交问题回报。账号级，不要求选门店；同一账号 10 分钟 5 条（超了 10429）。
   * 带的门店号不属于本账号时只丢弃门店号，照常落库。
   */
  mSubmitFeedback(req: SubmitFeedbackReq): Promise<FeedbackReceipt>;
  /** 我的回报：最近 50 条，新的在前，带客服回复。状态可能是 CLOSED（显示「已结案」） */
  mMyFeedback(): Promise<MerchantFeedback[]>;
  /**
   * 版本检查（匿名）。`build` 带了才回 `upgradeRequired`，端上以它为准。
   * 写请求带 `X-App-Platform` / `X-App-Version` 且低于最低版时，服务端回 10426 CLIENT_UPGRADE_REQUIRED。
   */
  mAppVersion(platform: string, build?: string): Promise<AppVersionInfo>;

  // ---- 通知设置（TDD-来单四渠道与商家通知设置）
  /** 本店的四条通道开关（三个场景各一组）与企微群是否配过 */
  mNotifySetting(): Promise<NotifySetting>;
  /**
   * 改一个开关。**后端会拒掉 INAPP** —— 站内信是事实记录，不给开关。
   *
   * @param scene `NotifySetting.items` 或 `customerItems` 里的一件；开关也只能是那件事列出来的通道
   */
  mSaveNotifySwitch(scene: string, channel: NotifyChannelCode,
                    enabled: boolean): Promise<NotifySetting>;
  /**
   * 录入本店的企微群地址。
   *
   * <p>**回显里永远拿不到它** —— 它是凭据，响应只给 `wecomReady`。想换就重填一次。
   */
  mSaveNotifyWecom(webhook: string): Promise<NotifySetting>;
  /** 往本店的群发一条测试。失败会抛（企微的 errcode 是唯一线索，别吞） */
  mTestNotifyWecom(): Promise<boolean>;
  /**
   * 改额外短信号。**传完整的新名单，不是追加** —— 删一个就是传剩下的那些。
   * 超过两个、或有一个不是大陆手机号，后端整笔拒。
   */
  mSaveNotifyPhones(phones: string[]): Promise<NotifySetting>;
  /** 改邮件地址。空串 = 不发邮件 */
  mSaveNotifyEmail(email: string): Promise<NotifySetting>;

  // ---- 进销存（P-18 / B-1…B-21）。**独立模块、独立库**，见 shop-inventory
  //
  // 这一组的形状**逐字对着后端 record 抄**，不照界面拟：运营端那三页就是照自拟的
  // 形状接的，mock 也照那份写，于是 mock 自查全过而真接口一个都调不通。

  /** 库存总览三个数：在售 SKU / 缺货 / 滞销 */
  mStockSummary(): Promise<StockSummary>;
  mStockOverview(storeNo: string, skuNo: string): Promise<StockOverview>;
  mStockOverviews(storeNo: string, skuNos: string[]): Promise<StockOverview[]>;
  /**
   * 库存列表。
   *
   * @param filter `todo` 只给有待办标记的（默认，**要处理的排最前**）· `all` 全部 ·
   *               `reserved` 有预留。一屏 200 多个 SKU，按字母排等于没排 ——
   *               商家打开这一页只为两件事：哪件断了、哪件压着
   * @param locationId 指定库位；不传就是当前门店那个。**调拨挑货必须传**——
   *               调出方可以是另一个库位，不传的话拿到的是当前门店的数，
   *               商家看到「可用 30」，点下去 `INV_INSUFFICIENT`
   */
  mStockBalances(q?: { filter?: string; locationId?: string; size?: number }): Promise<StockBalance[]>;
  /**
   * 跨店总览：一件货一行，把它在**全部库位**的分布收在一起。
   *
   * 只给多门店商家用 —— 单店商家的「跨店」就是 `mStockBalances`，
   * 多一个入口只是多一处要维护的重复。
   *
   * @param filter `shortage`（默认，只给至少一个库位缺货的）· `all`
   */
  mStockCrossStore(q?: { filter?: string; size?: number }): Promise<StockCrossStoreRow[]>;
  /**
   * 开单时挑货用。**与 `mStockBalances` 问的不是一件事**：
   * 那一条问「我有多少」（读余额），这一条问「哪件货」（读物料）。
   *
   * 余额行是按需建的，一件从没进过货的物料没有那一行 —— 读余额的话它不存在，
   * 于是**商家没法给它记第一笔进货**。进货、盘点两处必须走这一条。
   */
  mStockPickable(q?: { q?: string; size?: number }): Promise<StockBalance[]>;

  /** 供应商档案。**挑供应商传 activeOnly=true** —— 停用的不该出现在新单据里 */
  mSuppliers(q?: { keyword?: string; activeOnly?: boolean }): Promise<Supplier[]>;
  mSupplierCreate(body: { name: string; shortName?: string; contactName?: string; contactPhone?: string; remark?: string }): Promise<{ supplierNo: string }>;
  mSupplierUpdate(no: string, body: { name?: string; shortName?: string; contactName?: string; contactPhone?: string; remark?: string }): Promise<void>;
  mSupplierActive(no: string, body: { active: boolean }): Promise<void>;
  /** 单件明细：各库位分布 + 条码货号 */
  mStockItem(itemId: string): Promise<StockItemDetail>;
  /** 变动明细。每一行都带操作人、单据号、变动前后 —— 「昨天还有 20 袋今天剩 3 袋」从这里回答 */
  mStockLedger(q?: { itemId?: string; docNo?: string; cursor?: number; size?: number }): Promise<StockLedgerPage>;
  /**
   * 直接改数（把实存改成点出来的数）。
   *
   * **它不是「设置库存」** —— 后端按盘点走：生成一张单、落一行流水。
   * 差异不为 0 时 `reasonCode` 必填，否则这个月报损了多少永远汇总不出来。
   */
  mStockAdjust(req: { itemId: string; countedQty: number; reasonCode?: string }): Promise<void>;
  /**
   * 设安全库存 —— 缺货预警的那条线。低于它，这件货在库存页标红、进「缺货」那一档。
   *
   * `locationId` 不传 = 设物料上的默认值（绝大多数商家只用得到这一级）；
   * 传了 = 只设那个库位，`qty: null` 撤掉覆盖、跟回默认值。
   *
   * **`qty: 0` 是「不预警」**，与 `null`（跟随默认）是两件事。
   */
  mSafetyStock(itemId: string, body: { locationId?: string; qty: number | null }): Promise<void>;
  /**
   * 按条码找货。**没绑过回 `null` 不是抛错** —— 「这个码还没绑过」是常态
   *（线上条码 0/396），做成异常的话端上要靠 catch 走正常流程。
   */
  /**
   * 按**平台 SKU** 查这件货在进销存的账 —— 商品页与库存之间唯一的一条通路。
   *
   * 商品页上的「库存」是平台侧的数（`prd_sku.stock` / `prd_store_stock`），
   * 而进销存这本账是另一个数。两处都叫「库存」，商家没法回答哪个是对的。
   *
   * **没有账时回 `null`，不是报错** —— 刚建的 SKU 在投影跑到之前本来就没有物料。
   * 别家的 SKU 也回 `null`（不泄露「它存在但不是你的」）。
   */
  mItemBySku(skuNo: string): Promise<StockItemDetail | null>;
  mItemByBarcode(code: string): Promise<StockBalance | null>;
  /**
   * 绑码。**幂等** —— 同一个码绑同一件货重复调用是成功；
   * 绑到本店另一件货上会被拒（一个码指向两件货，扫出来该给哪一件没有答案）。
   *
   * 绑完要经事件投影到进销存才扫得到，**那条链依赖 outbox 投递任务在跑**。
   */
  mBindBarcode(body: { skuNo: string; barcode: string }): Promise<void>;

  /** 记一笔进货 → 单号。存草稿用它，过账另调 */
  mInboundCreate(req: StockInboundReq): Promise<string>;
  mInboundUpdate(no: string, req: StockInboundReq): Promise<void>;
  /** 过账。**过账才动库存**，草稿不动 */
  mInboundPost(no: string): Promise<void>;
  /** 作废。**已过账的只能整单作废重录** —— 改单据等于改历史 */
  mInboundVoid(no: string): Promise<void>;

  /** 报损/领用出库 → 单号。`purpose` 见 InvEnums.OutboundPurpose */
  mOutboundCreate(req: StockOutboundReq): Promise<string>;
  mOutboundPost(no: string): Promise<void>;
  mOutboundVoid(no: string): Promise<void>;

  /** 开一张盘点单 → 单号。**开单那一刻锁账面数**，盘的过程中照常卖不影响差异 */
  mCountOpen(itemIds: string[]): Promise<string>;
  /** 读回一张盘点单。**账面数是开单那一刻的快照**，端上直接用它算差异 */
  mCountDetail(no: string): Promise<StockCount>;
  mCountFill(no: string, lines: StockCountFilled[]): Promise<void>;
  /** 过账：盘盈生成入库单、盘亏生成出库单 —— 盘点自己不改库存，走同一个过账口 */
  mCountPost(no: string): Promise<void>;

  /** 调拨 → 单号。**一定生成两张单**，哪怕骑车十分钟就送到 */
  mTransferCreate(req: { fromLocationId: string; toLocationId: string; lines: StockLineReq[] }): Promise<string>;
  /** 读回一张调拨单。**草稿态没有行**（行在发出的那张出库单上），不是空单 */
  mTransferDetail(no: string): Promise<StockTransfer>;
  /**
   * 调拨发出。
   *
   * @param body **整个可空** —— 自己送、没记承运方也要发得出去；
   *             强制填的话商家就学会乱填一个，那比空着更坏
   */
  mTransferShip(no: string, body?: { carrierNo?: string; carrierName?: string; trackingNo?: string }): Promise<void>;

  /** 承运方可选列表。只列启用的 —— 停用的选了会指向一个已经不合作的公司 */
  mCarriers(): Promise<Carrier[]>;
  mTransferReceive(no: string): Promise<void>;
  /**
   * 作废一张**还没发出**的调拨单。
   *
   * 已发出的会回 CONFLICT：货正停在在途库位上，把它弄回去是**退回**不是作废，
   * 要再走一遍成对的一出一入 —— 混成一个动作的话，账上会凭空少一批货。
   */
  /** 作废还在盘的那张盘点单。**已过账的会被拒（10409）** —— 那是「反向再盘一次」，不是作废 */
  mCountVoid(no: string): Promise<void>;
  mTransferVoid(no: string): Promise<void>;

  /** 单据中心。`kind` 空=全部，否则 IN / OUT / COUNT / TRANSFER */
  mStockDocuments(q?: { kind?: string; no?: string; size?: number }): Promise<StockDocument[]>;
  /** 月报。`month` 形如 2026-08 */
  mStockMonthly(month: string): Promise<StockMonthly>;
  /** 榜单。`type` fast 动销 / slow 滞销 */
  mStockRanking(q?: { type?: string; size?: number }): Promise<StockRank[]>;

  /** 库位与仓。**在途是一个真实的库位**，不是「暂时没有」 */
  mStockLocations(): Promise<StockLocation[]>;
  mWarehouseCreate(name: string): Promise<string>;
  /** 设发货源。**不允许接力**（A→B→C）：第一个后果是环，第二个是没人说得清货从哪出 */
  mLocationSetSource(id: string, sourceLocationId: string | null): Promise<void>;

  /** 记库存的品类。设置挂在主体上，各门店共用 */
  mInvCategorySettings(): Promise<InvCategorySetting[]>;
  /**
   * 拨一个品类。改为不记时：有在途单据回 BLOCKED（什么都没改），
   * 还有库存且没带 `confirm` 回 NEEDS_CONFIRM —— 界面据此弹确认，确认后带 `confirm: true` 再来一次
   */
  mInvSetCategory(categoryNo: string, body: { managed: boolean; confirm?: boolean }): Promise<InvModeChange>;
  mGoodsInvModes(goodsNos: string[]): Promise<GoodsInvMode[]>;
  /** 单件优先于品类。判据与品类开关同一套 */
  mGoodsSetInvMode(goodsNo: string, body: { mode: InvMode; confirm?: boolean }): Promise<InvModeChange>;

  /** 本店库存同步状态 */
  mStockSync(storeNo: string): Promise<StockSyncState>;
  mStockSyncRecords(storeNo: string, q?: { skuNo?: string; page?: number; size?: number }): Promise<StockSyncOperationRecord[]>;
  /** 开 / 关同步。没做期初对齐时打开返回 70069 */
  mSetStockSync(storeNo: string, enabled: boolean): Promise<StockSyncState>;

  /** 本店收款方式 */
  mStorePaySetting(storeNo: string): Promise<StorePaySetting>;
  /** 改收款方式，字段不传 = 不改。开线下收款要有效营业执照（80012）；关线下连带关货到付款 */
  mSaveStorePaySetting(
    storeNo: string,
    body: { offlinePayEnabled?: boolean; codEnabled?: boolean },
  ): Promise<StorePaySetting>;
  /** 商品支持的付款方式（ONLINE 恒在） */
  mGoodsPayMode(goodsNo: string): Promise<GoodsPayMode>;
  /** 改商品付款方式。即时生效、不进草稿、不重审 */
  mSetGoodsPayMode(goodsNo: string, payModes: PayMode[]): Promise<GoodsPayMode>;
  /** 期初对齐清单 */
  mStockAlignment(storeNo: string): Promise<StockAlignRow[]>;
  /** 确认期初对齐。返回以商城为准时调了几行实存 */
  mConfirmAlignment(storeNo: string, mode: StockAlignMode): Promise<{ adjusted: number }>;
  mPreviewStockAlignment(storeNo: string, mode: StockAlignMode): Promise<StockAlignmentBatch>;
  mConfirmStockAlignmentBatch(storeNo: string, batchNo: string, operationNo: string, snapshotVersion: string): Promise<StockAlignmentBatch>;
  mStockAlignmentBatch(storeNo: string, batchNo: string): Promise<StockAlignmentBatch>;
  /** 本店线上可售规则 */
  mSellRules(storeNo: string): Promise<SellRule[]>;
  /** 存一条规则（STORE 级不传 scopeRef） */
  mSaveSellRule(storeNo: string, rule: Omit<SellRule, "scopeRef"> & { scopeRef?: string }): Promise<SellRule>;
  /** 本店某天的线下卖出；不传日期是今天 */
  mOfflineSales(storeNo: string, date?: string): Promise<OfflineSaleRow[]>;
  /** 记一笔线下卖出，当场过账；返回出库单号 */
  mOfflineSell(storeNo: string, lines: { skuNo: string; qty: number }[], remark?: string): Promise<{ docNo: string }>;
  /** 撤销一笔（开一张退回入库单，原单留着）；返回退回单号 */
  mOfflineSaleRevoke(storeNo: string, docNo: string): Promise<{ docNo: string }>;
}
