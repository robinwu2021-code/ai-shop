// 枚举登记表 —— **端上每一个枚举都必须在这里有一条**。
//
// ─────────────────────────────────────────────────────────────────────────────
// 它解决什么
// ─────────────────────────────────────────────────────────────────────────────
// 此前「新增一个枚举」的成本是零：在自己那一端写一个联合类型就行。
// 于是三端积累了 121 个，其中 8 组同名不同义、8 组异名同义、24 个连具名声明都没有。
//
// 而当时的守卫（glossary.test.ts 的 MUST_COVER）只覆盖 8 个 —— 6.6% ——
// 且那 8 个**全部是出过事之后补进来的**。守卫守住的永远是上一次的事故。
//
// 这张表把「新增枚举」从零成本变成**必须登记**。G1 守卫扫端上所有具名枚举，
// 少登一个就报错。这是唯一能阻止 121 变成 150 的机制。
//
// ─────────────────────────────────────────────────────────────────────────────
// 为什么 ops-web 的条目也在 shared 包里
// ─────────────────────────────────────────────────────────────────────────────
// 因为「同名不同义」只有把三端放在一起看才能发现 —— ops-web 的 68 个枚举
// 此前从不被当成需要符合规范的对象，只在「值是不是编造的」那一检里当白名单用。
// 登记表是跨端契约，跟其它跨端契约一样放在 shared。运行期没有任何一端 import 它，
// 只有守卫读。
//
// ─────────────────────────────────────────────────────────────────────────────
// 三个字段怎么填
// ─────────────────────────────────────────────────────────────────────────────
// shape   STATUS（名字以 Status 结尾）受 L1 通用状态词表约束；CLASS 不受。
//         分类型枚举（Scene / Industry / Carrier）的取值本就是领域词汇，
//         拿状态词表去套它们只会产生噪音。
// words   STATUS 型里**不在 L1 表内**的取值，必须逐个列在这里 = 显式申报。
//         申报不是豁免：它逼着写的人回答「这个词为什么不能用 L1 里的」。
// verdict 这一条现在是什么状态。OK 之外的都是待办 —— 缺陷因此从散在文档里
//         变成代码里可统计、CI 盯着收敛的清单。
//
// L1 状态词表在 docs/requirements/项目词典.md，**那份 markdown 是权威**：
// 改它等同于改规范，需要评审；改代码去符合它不需要。这个不对称是规范能生效的前提。

/** 这一条现在是什么状态 */
export type Verdict =
  | "OK" // 合规
  | "RENAME" // 名字要改（同名不同义，或异名同义里被合并的一方）
  | "MERGE" // 与另一个枚举合并
  | "DELETE" // 重复或废弃，删掉
  | "TO_DICT" // 本该是运营字典，要改走接口下发
  | "PLANNED" // 含后端未实现的取值，等实现
  /**
   * 种子脚本填的，**还没人看过**。
   *
   * <p>为什么要有这个值：本表建起来时 96 条标着 `OK`，其中只有 4 条带 note ——
   * 约 68 条是生成器默认填的。`OK` 因此同时表示「看过了没问题」和「没人看过」，
   * 两者在数据里分不开。**一份把「没人看过」显示成「没问题」的登记表，
   * 比没有登记表更危险** —— 它会让下一个人以为已经盘过了。
   * 这正是词典曾经犯的病：默认值伪装成结论。
   *
   * <p>证据不用推测：P1.2 那 24 处内联枚举同样从没被看过，
   * 里面藏着两对异名同义、一处重复声明、一个自我引用的 interface。
   */
  | "UNREVIEWED";

export interface EnumEntry {
  /** `端:名字`。端 = shared / ops-web / c-app / b-app */
  decl: string;
  /** 领域对象 */
  dom: string;
  /** STATUS 受 L1 状态词表约束，CLASS 不受 */
  shape: "STATUS" | "CLASS";
  /** 现状判定 */
  verdict: Verdict;
  /** STATUS 型里不在 L1 表内的取值 —— 显式申报 */
  words?: string[];
  /** verdict 不是 OK 时**必填**：要改成什么、并到哪、在等什么 */
  note?: string;
}

export const ENUM_REGISTRY: EnumEntry[] = [
  { decl: "ops-web:FoodPayPolicy", dom: "store", shape: "CLASS", verdict: "OK",
    note: "餐饮门店收款方案：先付后吃或先吃后付，与 fnb_store_policy.pay_policy 一致；商家自己设，平台只读。" },
  { decl: "ops-web:TemplateAvailability", dom: "platform", shape: "CLASS", verdict: "OK", note: "角色模板开放、关闭与归档状态。" },
  { decl: "ops-web:TemplateAudience", dom: "platform", shape: "CLASS", verdict: "OK", note: "角色模板向全部商家或名单内主体开放。" },
  { decl: "ops-web:OpsApiKeyAccess", dom: "platform", shape: "CLASS", verdict: "OK",
    note: "员工 API 密钥的只读或管理档位，两档均受路由、角色和数据域约束。" },
  { decl: "ops-web:OpsApiKeyStatus", dom: "platform", shape: "STATUS", verdict: "OK", words: ["EXPIRED", "REVOKED"],
    note: "服务端由到期与撤销时间得出的密钥状态，与员工状态独立。" },
  { decl: "ops-web:AdmissionEntryType", dom: "merchant", shape: "CLASS", verdict: "OK", note: "统一准入列表来源，区分代申请与平台自营主体。" },
  { decl: "ops-web:StoreOperationalReviewStatus", dom: "store", shape: "STATUS", verdict: "OK", note: "门店开业审核结论，与经营状态独立。" },
  { decl: "ops-web:StoreOperationalReviewSource", dom: "store", shape: "CLASS", verdict: "OK", note: "开业审核的人工或商城订单来源。" },
  { decl: "ops-web:PurchaseModel", dom: "commerce", shape: "CLASS", verdict: "OK", note: "平台销售报表的订单来源模型：主体套餐 ENTITY 或门店商城 STORE；两种模型独立保留。" },
  { decl: "ops-web:MallCollectionMethod", dom: "commerce", shape: "CLASS", verdict: "OK", note: "商城线下收款方式：银行转账或业务员代收；不表示资金到账状态。" },

  { decl: "b-app:OfflineRecordMethod", dom: "trade", shape: "CLASS", verdict: "OK",
    note: "商家自报的 App 外收款方式，与 BizOfflineRecordController.METHODS 的请求校验一致；不代表平台支付通道。" },
  { decl: "b-app:OfflineRecordStatus", dom: "trade", shape: "STATUS", verdict: "OK", words: ["RECORDED", "VOIDED", "REFUNDED"],
    note: "外部记账当前状态，与 OfflineReceipt 常量一致；作废仍保留审计历史。" },
  { decl: "b-app:OfflineRecordAction", dom: "trade", shape: "CLASS", verdict: "OK",
    note: "外部记账只追加事件的动作，与 OfflineReceiptEvent.CREATE / CORRECT / VOID / REFUND 一致。" },
  // 网关接口资源（TDD-网关层与统一权限，V679；运营端「接口资源」页）
  { decl: "ops-web:ApiResourceAccess", dom: "platform", shape: "CLASS", verdict: "OK", note: "接口要求的权限类别：PUBLIC 公开 / LOGIN 登录即可 / POINT 需功能点 / DEFER 交给入口方法判；对应 sys_api_resource.access。" },
  { decl: "ops-web:ApiResourceAdjustableAccess", dom: "platform", shape: "CLASS", verdict: "OK", note: "运营可在库里把接口调整成的类别，是 ApiResourceAccess 去掉 PUBLIC 的子集（不允许调成公开）。" },
  { decl: "ops-web:ApiResourceSource", dom: "platform", shape: "CLASS", verdict: "OK", note: "接口资源来源：SCAN 启动扫描登记 / MANUAL 手工登记；对应 sys_api_resource.source。" },
  { decl: "ops-web:ApiResourceStatus", dom: "platform", shape: "STATUS", verdict: "OK", words: ["ENABLED", "DISABLED"], note: "接口资源是否生效；与 MallCategoryStatus 同样用启用 / 停用两值。对应 sys_api_resource.status。" },
  { decl: "ops-web:MallCategoryLocale", dom: "commerce", shape: "CLASS", verdict: "OK", words: ["zh-CN", "zh-TW", "en"],
    note: "Language keys of a biz-mall category name; a subset of the platform locales." },
  { decl: "ops-web:MallCategoryStatus", dom: "commerce", shape: "STATUS", verdict: "OK", words: ["ENABLED", "DISABLED"],
    note: "Whether a biz-mall category is shown to merchants." },
  { decl: "shared:FeedbackCategory", dom: "message", shape: "CLASS", verdict: "OK", words: ["BUG", "PAYMENT", "IDEA", "OTHER"],
    note: "商户问题回报分类（notify_ticket.category）。冻结四个（TDD-商户App问题回报与版本 P4）；端上读到不认识的按 OTHER 显示" },
  { decl: "shared:FeedbackStatus", dom: "message", shape: "STATUS", verdict: "OK", words: ["OPEN", "REPLIED"],
    note: "商户回报状态，即客服工单状态 notify_ticket.status（MsgTicket.OPEN/REPLIED/CLOSED）" },
  { decl: "shared:AppPlatform", dom: "platform", shape: "CLASS", verdict: "OK", words: ["ANDROID", "IOS"],
    note: "App 版本策略的平台（sys_app_version.platform）。回报里的 client_platform 多一个 OTHER，是另一列" },
  { decl: "ops-web:EInvoiceProblem", dom: "finance", shape: "CLASS", verdict: "OK", words: ["OVERDUE", "REVIEW", "BACKLOG", "LOW_RANGE"],
    note: "运营端电子发票营业人一览的问题筛选（TDD-发票模块 §18，后端 OpsSellerQuery.problem）。HELD 上传暂停 / OVERDUE 逾期 / REVIEW 待人工 / BACKLOG 有积压 / LOW_RANGE 余量低于水位。" },
  { decl: "ops-web:EInvoiceGatewaySource", dom: "finance", shape: "CLASS", verdict: "OK", words: ["MERCHANT", "DEFAULT"],
    note: "与 b-app:SiGatewaySource 同一取值域（TDD-发票模块 §20），运营端营业人一览标明供应商是商家自选还是跟随默认。" },
  { decl: "ops-web:EInvoiceUploadStatus", dom: "finance", shape: "STATUS", verdict: "OK", words: ["SENDING", "SENT", "HELD", "REVIEW"],
    note: "与 b-app:SiUploadStatus 同一取值域（ivc_transmission.status），运营端跨商家查看用。" },
  { decl: "ops-web:EInvoiceChannelRequestStatus", dom: "finance", shape: "STATUS", verdict: "OK", words: ["SUBMITTED", "DONE"],
    note: "发票开通代办状态（ivc_channel_request.status，台湾发票 P1 S14）。SUBMITTED 待认领 / PROCESSING 处理中 / DONE 已开通 / REJECTED 驳回 / CANCELLED 店长撤回。" },
  { decl: "ops-web:AppVersionPlatform", dom: "platform", shape: "CLASS", verdict: "OK", words: ["ANDROID", "IOS"],
    note: "同 shared:AppPlatform，运营端版本策略页用" },
  { decl: "ops-web:AppVersionLang", dom: "platform", shape: "CLASS", verdict: "OK", words: ["zh-Hant", "zh-Hans", "en", "ar"],
    note: "版本更新说明的语言键（sys_app_version.notes 的 JSON 键）；zh-Hant 必填，其余回落 zh-Hant" },
  { decl: "ops-web:TicketSource", dom: "message", shape: "CLASS", verdict: "OK", words: ["C_USER", "B_MERCHANT"],
    note: "工单来源（notify_ticket.source）：C 端用户工单 / 商户 App 回报；两边按它隔离" },
  { decl: "ops-web:TestIdentityType", dom: "core", shape: "CLASS", verdict: "OK", words: ["PHONE", "EMAIL"],
    note: "Kind of a test-identity allowlist entry (usr_test_identity.identity_type)." },
  { decl: "ops-web:EarningRuleAction", dom: "finance", shape: "CLASS", verdict: "OK",
    note: "Reward rule audit actions; IMPORT records legacy ingestion and cannot be submitted by operators." },
  { decl: "shared:InventoryOnboardingState", dom: "inventory", shape: "STATUS", verdict: "OK", words: ["UNMANAGED", "INITIALIZING", "MAPPED"],
    note: "Inventory onboarding progression; MAPPED means a physical inventory mapping exists." },
  { decl: "shared:StockSyncOperationState", dom: "inventory", shape: "STATUS", verdict: "OK", words: ["WAITING", "BLOCKED", "COMPLETED"],
    note: "Processing state of a persisted stock synchronization command." },
  { decl: "shared:StockAlignmentBatchState", dom: "inventory", shape: "STATUS", verdict: "OK", words: ["PREVIEW", "PARTIAL", "BLOCKED", "COMPLETED", "STALE", "EXPIRED"],
    note: "Preview and execution state of a stock alignment batch." },
  { decl: "shared:OrderPointsEarningState", dom: "finance", shape: "STATUS", verdict: "OK", words: ["NONE", "EXPECTED", "AVAILABLE", "RETRYABLE", "MANUAL", "SKIPPED", "RECLAIMED"],
    note: "Order reward processing projection; accepted work is not a posted account credit." },
  { decl: "shared:OrderPointsRedemptionState", dom: "finance", shape: "STATUS", verdict: "OK", words: ["NONE", "HELD", "RELEASED", "CONSUMED", "REFUND_PROCESSING", "RETURNED", "PARTIALLY_RETURNED"],
    note: "Lifecycle of the order points hold and its subsequent returns." },
  { decl: "shared:OrderPointsRefundState", dom: "finance", shape: "STATUS", verdict: "OK", words: ["NONE", "MANUAL", "COMPLETED"],
    note: "Processing state of the order points refund projection." },
  { decl: "ops-web:EarningRewardMode", dom: "finance", shape: "CLASS", verdict: "OK", words: ["RATIO", "FIXED"],
    note: "Reward calculation mode; historical fixed rewards remain readable." },
  { decl: "shared:InventorySyncEventState", dom: "inventory", shape: "STATUS", verdict: "OK", words: ["COMPLETED", "WARNING", "SKIPPED", "ARCHIVED"],
    note: "Delivery outcomes of the shared inventory/order event, including legacy archived events." },
  { decl: "shared:InventoryOutboxMode", dom: "inventory", shape: "CLASS", verdict: "OK", words: ["UNIFIED", "LEGACY"],
    note: "Persisted event mechanism; this is a source classification, not a lifecycle state." },
  { decl: "c-app:StoredValueType", dom: "finance", shape: "CLASS", verdict: "OK", words: ["ALL", "RECHARGE", "REDEMPTION", "REFUND"],
    note: "Stored-value record filter; ALL is a query selection and never a persisted record type." },

  { decl: "shared:RecipientSalutation", dom: "user", shape: "CLASS", verdict: "OK",
    note: "地址簿与订单收件人快照的称呼码；usr_address.salutation 注释给出完整值域。" },
  { decl: "shared:ShipPrecheckVerdict", dom: "fulfillment", shape: "CLASS", verdict: "OK",
    note: "商家提交运单前的渠道预检结论，与 ShipPrecheck.verdict 字段逐字对应。" },
  { decl: "b-app:MerchantOrderActionKind", dom: "trade", shape: "CLASS", verdict: "OK",
    note: "商家订单待办行的动作类型，驱动售后、收款、履约或核销入口。" },
  { decl: "shared:FulfillStage", dom: "trade", shape: "CLASS", verdict: "OK", words: ["NOT_PREPARED", "PREPARING", "LABELED", "SHIPPED", "RECEIVED"],
    note: "订单投影的履约阶段，与资金状态分离。" },
  { decl: "shared:StorePointTypeStatus", dom: "finance", shape: "STATUS", verdict: "OK", words: ["DRAINING", "RETIRED"],
    note: "积分服务端契约或运营交互的明确取值域；不代表门店已接线或允许任意状态迁移。" },
  { decl: "shared:StorePointAgreementSettleMode", dom: "finance", shape: "CLASS", verdict: "OK", words: ["PER_ORDER", "PERIODIC"],
    note: "积分服务端契约或运营交互的明确取值域；不代表门店已接线或允许任意状态迁移。" },
  { decl: "ops-web:PointsTypeConfigStatus", dom: "finance", shape: "STATUS", verdict: "OK", words: ["DRAINING", "RETIRED"],
    note: "积分服务端契约或运营交互的明确取值域；不代表门店已接线或允许任意状态迁移。" },
  { decl: "ops-web:PointsTypeChangeAction", dom: "finance", shape: "CLASS", verdict: "OK", words: ["ACTIVATE", "DRAIN", "RETIRE"],
    note: "积分服务端契约或运营交互的明确取值域；不代表门店已接线或允许任意状态迁移。" },
  { decl: "ops-web:PointsFallbackMode", dom: "finance", shape: "CLASS", verdict: "OK", words: ["FIXED", "RATIO"],
    note: "积分服务端契约或运营交互的明确取值域；不代表门店已接线或允许任意状态迁移。" },
  { decl: "ops-web:PointsFundsTargetPath", dom: "finance", shape: "CLASS", verdict: "OK", words: ["DIRECT", "AGGREGATED"],
    note: "积分服务端契约或运营交互的明确取值域；不代表门店已接线或允许任意状态迁移。" },
  { decl: "ops-web:PointsPlanAction", dom: "finance", shape: "CLASS", verdict: "OK", words: ["TOPUP_U", "TOPUP_B", "TRANSFER_U_TO_B"],
    note: "积分服务端契约或运营交互的明确取值域；不代表门店已接线或允许任意状态迁移。" },
  { decl: "ops-web:PointsExecutionStatus", dom: "finance", shape: "STATUS", verdict: "OK", words: ["SUCCEEDED", "UNKNOWN"],
    note: "积分服务端契约或运营交互的明确取值域；不代表门店已接线或允许任意状态迁移。" },
  { decl: "ops-web:PointsStatementChangeAction", dom: "finance", shape: "CLASS", verdict: "OK", words: ["CONFIRM", "DISPUTE", "REDRAFT", "PREPARE_PAYOUT"],
    note: "积分服务端契约或运营交互的明确取值域；不代表门店已接线或允许任意状态迁移。" },
  { decl: "ops-web:PointsFlowViewBucket", dom: "finance", shape: "CLASS", verdict: "OK", words: ["U", "C", "D", "B", "RESERVED_B", "LOCKED_U", "LOCKED_B"],
    note: "积分服务端契约或运营交互的明确取值域；不代表门店已接线或允许任意状态迁移。" },
  { decl: "ops-web:OrderPointsIntegrationQScene", dom: "finance", shape: "CLASS", verdict: "OK", words: ["ONLINE", "OFFLINE"],
    note: "积分服务端契约或运营交互的明确取值域；不代表门店已接线或允许任意状态迁移。" },
  { decl: "ops-web:OrderPointsIntegrationPolicyMode", dom: "finance", shape: "CLASS", verdict: "OK", words: ["DETACHED", "DRAINING"],
    note: "积分服务端契约或运营交互的明确取值域；不代表门店已接线或允许任意状态迁移。" },
  { decl: "ops-web:PointsStatsQScope", dom: "finance", shape: "CLASS", verdict: "OK", words: ["TOTAL", "STORE", "USER"],
    note: "积分服务端契约或运营交互的明确取值域；不代表门店已接线或允许任意状态迁移。" },
  { decl: "ops-web:PointsScope", dom: "finance", shape: "CLASS", verdict: "OK", words: ["GLOBAL", "REGION", "TYPE", "SCENE", "CLIENT", "MERCHANT", "STORE", "USER"],
    note: "积分服务端契约或运营交互的明确取值域；不代表门店已接线或允许任意状态迁移。" },
  { decl: "ops-web:PointsFlow", dom: "finance", shape: "CLASS", verdict: "OK", words: ["EARN", "REDEEM", "BOTH"],
    note: "积分服务端契约或运营交互的明确取值域；不代表门店已接线或允许任意状态迁移。" },
  { decl: "ops-web:PointsPoolAction", dom: "finance", shape: "CLASS", verdict: "OK", words: ["TOPUP_U", "TOPUP_B", "TRANSFER_U_TO_B", "WITHDRAW_U", "WITHDRAW_B"],
    note: "积分服务端契约或运营交互的明确取值域；不代表门店已接线或允许任意状态迁移。" },
  { decl: "ops-web:PointsRecoveryOperation", dom: "finance", shape: "CLASS", verdict: "OK", words: ["PAYOUT", "TRANSFER", "REFUND_COLLECTION", "REFUND_COMPENSATION"],
    note: "积分服务端契约或运营交互的明确取值域；不代表门店已接线或允许任意状态迁移。" },
  { decl: "ops-web:PointsHolder", dom: "finance", shape: "CLASS", verdict: "OK", words: ["MINT", "ISSUE", "USER", "STORE", "RECEIVE"],
    note: "积分服务端契约或运营交互的明确取值域；不代表门店已接线或允许任意状态迁移。" },
  { decl: "ops-web:PointsBucket", dom: "finance", shape: "CLASS", verdict: "OK", words: ["ISSUED", "ISSUABLE", "AVAILABLE", "HELD", "REFUND_RESERVED", "RECIRCULATABLE"],
    note: "积分服务端契约或运营交互的明确取值域；不代表门店已接线或允许任意状态迁移。" },
  { decl: "ops-web:PointsPositionKind", dom: "finance", shape: "CLASS", verdict: "OK", words: ["GRANT", "REDEEM", "REFUND", "PAYOUT", "STATEMENT", "TRANSFER"],
    note: "积分服务端契约或运营交互的明确取值域；不代表门店已接线或允许任意状态迁移。" },
  { decl: "ops-web:PointsTransactionDirection", dom: "finance", shape: "CLASS", verdict: "OK", words: ["EARN", "REDEEM", "REVERSAL"],
    note: "积分业务流水的发放、核销与冲正方向。" },
  { decl: "c-app:PointsOrderStatePhase", dom: "finance", shape: "CLASS", verdict: "OK", words: ["NONE", "RAW", "ADMITTED", "UNKNOWN", "READY", "RECONFIRM", "CANCEL_REQUESTED"],
    note: "积分服务端契约或运营交互的明确取值域；不代表门店已接线或允许任意状态迁移。" },
  { decl: "c-app:OrderPointsQuoteState", dom: "finance", shape: "CLASS", verdict: "OK", words: ["AVAILABLE", "UNAVAILABLE"],
    note: "积分服务端契约或运营交互的明确取值域；不代表门店已接线或允许任意状态迁移。" },
  { decl: "c-app:BuyerPointsAccountStatus", dom: "finance", shape: "STATUS", verdict: "OK", words: ["DRAINING", "RETIRED"],
    note: "积分服务端契约或运营交互的明确取值域；不代表门店已接线或允许任意状态迁移。" },
  { decl: "c-app:BuyerPointsEntryBucket", dom: "finance", shape: "CLASS", verdict: "OK", words: ["AVAILABLE", "HELD"],
    note: "积分服务端契约或运营交互的明确取值域；不代表门店已接线或允许任意状态迁移。" },
  { decl: "shared:Scene", dom: "payment", shape: "CLASS", verdict: "OK",
    note: "MP_WECHAT/MP_ALIPAY/IOS/ANDROID/H5 与库 ord_order.pay_scene 的注释逐字一致" },
  { decl: "shared:PayChannel", dom: "payment", shape: "CLASS", verdict: "OK",
    note: "WECHAT/ALIPAY 与后端 SysPayChannel 的两个常量一致" },
  { decl: "shared:PayMethod", dom: "payment", shape: "CLASS", verdict: "OK",
    note: "JSAPI/APP/H5/NATIVE 与库 pay_method / sys_pay_channel.pay_methods 一致" },
  { decl: "shared:Industry", dom: "payment", shape: "CLASS", verdict: "TO_DICT",
    note: "sys_industry 是字典表，配 4 个 ops 接口。待确认行业会不会新增" },
  { decl: "shared:PaymentApplyStatus", dom: "payment", shape: "STATUS", verdict: "OK",
    words: ["NONE", "APPLYING", "PENDING_ACTIVATION"],
    note: "PENDING_ACTIVATION 申报为领域特有词（TDD-门店代码与商户渠道展示 C2）：支付侧渠道账户已登记、"
      + "但渠道尚未对接或账户尚未补密钥核验 —— 「待开通」。不能用 L1 的 PENDING：同一字段里 APPLYING 已表示"
      + "「进件已提交、等通道」，PENDING 读起来就是它的同义词，而待开通的球不在通道、在平台或商户补资料" },
  { decl: "shared:SkinId", dom: "ui", shape: "CLASS", verdict: "OK",
    note: "端上皮肤主题 id，纯展示层。后端零出现，也不该有 —— 换肤是端上的事" },
  { decl: "shared:ModeId", dom: "ui", shape: "CLASS", verdict: "OK",
    note: "端上明暗模式，纯展示层。后端零出现" },
  { decl: "shared:SurfaceTone", dom: "ui", shape: "CLASS", verdict: "OK",
    note: "端上表面色阶（卡片/背景层级），纯样式令牌。后端零出现" },
  { decl: "shared:SkinGroup", dom: "ui", shape: "CLASS", verdict: "OK",
    note: "皮肤分组，纯展示层。后端零出现" },
  { decl: "shared:ImageSource", dom: "ui", shape: "CLASS", verdict: "OK",
    note: "取图来源（相机/相册），端上能力选择。后端零出现" },
  { decl: "shared:PushPlatform", dom: "message", shape: "CLASS", verdict: "OK",
    note: "APP_ANDROID/APP_IOS，与后端 notify_push_token.platform 及 MsgPushToken 的常量逐字一致。**不含 WEB** —— Web Push 是另一条通道（触达能力矩阵 G6），混进来会让「有 token 就能推」不再成立" },
  { decl: "shared:PushProvider", dom: "message", shape: "CLASS", verdict: "OK",
    note: "GETUI/FCM/APNS，与后端 PushProvider 及 notify_push_token.provider 逐字一致（设计：多渠道推送与运营端触达配置 · 需求 2）。决定一台设备的推送交给哪家 gateway：uni-push 底座即个推(GETUI)，海外 Android 走 FCM、iOS 可直连 APNS。**GETUI 是默认** —— 存量与 uni-push 打包上报的都是个推 cid" },
  { decl: "ops-web:NotifyFailReason", dom: "message", shape: "CLASS", verdict: "OK",
    note: "CRED/QUOTA/TARGET/NETWORK。**不是 wire 契约**：后端只回自由文本 error，这四类是端上对它的归因分桶（lib/notify-reason.ts），用来把「下一步该做什么」显示给运营。归不出来时返回 null，不硬塞一个兜底类" },
  { decl: "ops-web:InboxMessageType", dom: "message", shape: "CLASS", verdict: "OK",
    note: "运营收件箱的消息类型，与后端 MsgMessage 的三个常量逐字一致。与 shared:MessageType 同值不同端 —— 端上各有一份是既有惯例" },
  { decl: "shared:MessageType", dom: "core", shape: "CLASS", verdict: "OK",
    note: "TRADE/MARKETING/SYSTEM 与后端 MsgMessage 的三个常量逐字一致" },
  { decl: "shared:AfterSaleReason", dom: "core", shape: "CLASS", verdict: "TO_DICT",
    note: "后端 /mp/after-sale/reasons 已下发，端上这份应只作兜底" },
  { decl: "shared:BizQualification", dom: "core", shape: "CLASS", verdict: "OK",
    note: "经营资格（轴①，法定）。与 mch_entity.biz_qualification 同值。**决定能不能交易** —— UNREGISTERED 是违法经营，平台不得供交易能力；EXEMPT 是电商法 §10 明文豁免的合法经营者，不是「无资质」" },
  { decl: "shared:ExemptType", dom: "core", shape: "CLASS", verdict: "OK",
    note: "电商法 §10 免登记四类情形。**只有 PETTY 受 10 万元/年 约束**，其余三类无金额上限 —— 混起来监控会误伤农户/手工业者" },
  { decl: "shared:MerchantSubject", dom: "core", shape: "CLASS", verdict: "OK",
    note: "权威码，V87 起三档为 NATURAL_PERSON/INDIVIDUAL/ENTERPRISE —— 正是税务系统对经营者的标准三分。**旧值 MICRO 已改名**：那是支付通道发明的收款档位，不是法律形态，且与法规「小微企业（有照）」重名含义相反；它保留在 mch_payment_merchant 上作为通道档。规则（needLicense/settleAccountType/行业白名单）由 /common/master-data 下发，端上不硬编码" },
  { decl: "shared:FundsMode", dom: "settle", shape: "CLASS", verdict: "OK",
    note: "资金路径（轴②：钱先进谁的账户）。与 ops-web:FundsMode、mch_entity.funds_mode 同值。**canPoints 判的就是它** —— 补差只在 DIRECT 下发生，用 BusinessMode 判会在两者不一致时判错" },
  { decl: "ops-web:FundsMode", dom: "settle", shape: "CLASS", verdict: "OK",
    note: "资金路径（轴②：钱先进谁的账户）。与 mch_entity.funds_mode 同值。**与 BusinessMode（轴③：谁是销售主体）正交，不要合并** —— 合成一个枚举后「直连+自营」这种非法组合在类型上就可表达（同 ADR-013 教训）。结算侧「要不要给积分补差」判的是这一个，不是 BusinessMode" },
  { decl: "ops-web:NotifyChannel", dom: "message", shape: "CLASS", verdict: "OK",
    note: "SMS/MAIL/WXSUB/PUSH 与后端 SysNotifyLog 的四个常量、sys_notify_log.channel 三处一致。**站内信 INAPP 刻意不在此枚举**：它不进 sys_notify_log，自己就是 notify_message 那张表（TDD-运营端触达中心 §1.1）" },
  { decl: "ops-web:NotifyStatus", dom: "message", shape: "STATUS", verdict: "OK",
    // SENT 不在 L1 词表里，申报为领域特有词：这条链路的终态就是「发出去了」，
    // 而 L1 的 COMPLETED/SUCCESS 指的是业务完成 —— 短信发出去不等于用户看到了，
    // 两者语义不同，套用会让人以为这张表能证明「用户收到了」。
    words: ["SENT"],
    note: "SENT/FAILED 与 sys_notify_log.status 一致。**只有两态是有意的** —— "
      + "没有 PENDING：发送是同步的，装饰器在通道返回之后才落库，不存在「发送中」" },
  { decl: "ops-web:QualificationType", dom: "core", shape: "CLASS", verdict: "OK",
    note: "与 shared:QualificationType 同值同义（运营端有自己的一套类型文件）。两端都列是现状，不是漂移 —— 取值由后端 MchQualification 的四个常量定" },
  { decl: "shared:QualificationType", dom: "core", shape: "CLASS", verdict: "OK",
    note: "资质证件类型，与后端 MchQualification 的四个常量逐字一致（V79 结构化资质）。**BUSINESS_LICENSE 是入驻校验的判据** —— 需要执照的档位必须含它，改名会让那条校验静默失效：找不到就当没传，然后放行" },
  { decl: "shared:ReviewAppealStatus", dom: "core", shape: "STATUS", verdict: "OK" },
  { decl: "shared:OrderStatus", dom: "core", shape: "STATUS", verdict: "OK",
    // FULFILLING 是领域特有词：L1 表里没有能表达「交付方已行动、等交接完成」的通用词。
    // 它替下了 ARRIVED/SHIPPED —— 那两个是「状态 × 履约」的组合，不是状态
    words: ["POINTS_PROCESSING", "WAIT_PAY", "WAIT_OFFLINE_PAY", "PAID", "FULFILLING", "COMPLETED", "REFUNDED"] },
  { decl: "shared:PAY_MODE", dom: "trade", shape: "CLASS", verdict: "OK",
    note: "支付方式 ONLINE / OFFLINE。**与「支付通道」（WECHAT/ALIPAY/H5）是两根轴，别混** —— 一笔订单要同时确定两者。⚠️ ONLINE 永远可用：四层判定（商品→类目→主体资质→门店）只收窄 OFFLINE，不这么定的话配错任何一层都会出现「这件商品谁也买不了」，那比多开一种支付方式糟得多。与后端 PayModes 逐字一致",
    words: ["ONLINE", "OFFLINE"] },
  { decl: "shared:DELIVERY_SHAPE", dom: "trade", shape: "CLASS", verdict: "OK",
    note: "履约方式的**交付形态**（自己去取 / 送到手上 / 去消费服务 / 服务上门 / 即时发放）。"
      + "它是订单状态与履约方式之间的中间层：状态集合封闭，履约集合开放，"
      + "页签谓词与状态文案都按形态分组 —— 加一种履约只需归入某一形态，不动状态枚举。"
      + "纯端上概念，后端只存具体履约值，故无对应后端枚举" },
  { decl: "shared:NEXT_ACTION", dom: "trade", shape: "CLASS", verdict: "OK",
    note: "买家的下一步动作（等 / 去 / 到点在场 / 已结束）。由 (状态 × 交付形态) 推出，"
      + "决定页签怎么归并、要不要给按钮。纯端上派生，不来自后端" },
  { decl: "shared:GrantType", dom: "core", shape: "CLASS", verdict: "PLANNED",
    note: "端上按微信三种登录场景拆成 WX_MINI/WX_PHONE/WX_OPEN，后端 AuthService 只有一个 GRANT_WECHAT_MP；PHONE_OTP 与 APPLE 两端一致。微信登录本身还没接（code2Session 是 TODO），接的时候两边一起定名" },
  { decl: "shared:MerchantStatus", dom: "core", shape: "STATUS", verdict: "RENAME",
    note: "→ MerchantWorkability。它是 B 端「我现在能不能干活」的合并视图，不是主体状态。P4 待确认（影响 B 端首页判断）",
    // PENDING_LICENSE 申报为领域特有词，**不能改成 L1 的 PENDING**：
    // 同一个枚举里已经有 APPLYING / REVIEWING 表示「在等审核」，
    // 而这个词说的是反过来的一件事 —— 已经建好店、能进经营台干活，
    // 只是还不能开张（买家看不到）。两者套用同一个 PENDING 会把
    // 「等着别人审」和「自己还差一份材料」混成一件事。
    //
    // 它也是库里承重的取值（MchEntity.PENDING_LICENSE），
    // BizIdentityResolverImpl 靠它放行占位主体进经营台 —— 改名要动迁移。
    words: ["NONE", "APPLYING", "REVIEWING", "PENDING_LICENSE"] },
  { decl: "shared:MerchantTier", dom: "core", shape: "CLASS", verdict: "OK" },
  { decl: "shared:SubOrderStatus", dom: "trade", shape: "STATUS", verdict: "OK",
    note: "子单履约状态，与主单的 OrderStatus 分开：主单管钱、子单管货。"
      + "此前端上没有这个具名类型，履约台把子单当主单用，"
      + "按主单的 ARRIVED 过滤 —— 真实后端发的是 WAIT_FULFILL，列表因此恒空",
    words: ["WAIT_PAY", "WAIT_FULFILL", "FULFILLING", "COMPLETED", "REFUNDED"] },
  { decl: "shared:ShipmentStatus", dom: "fulfillment", shape: "STATUS", verdict: "OK",
    note: "运单状态，与后端 lgs_waybill 一致（TDD-圆通物流直连 Y4；V387 起由 ful_shipment 改名）。"
      + "承运商轨迹推导出来的状态，订单详情据此显示物流进度。"
      + "五个都是物流领域特有词、L1 表里没有对应：CREATED 建单未揽、PICKED_UP 已揽、"
      + "IN_TRANSIT 运输中、DELIVERED 已签收、EXCEPTION 疑难件（非终态，可能之后又派成）。"
      + "2026-10-09 加 DELIVERING 派件中（TDD-物流模块 批 3）：从运输中拆出来，因为买家要的「今天能不能到、"
      + "到驿站了没有」只在这一档能回答；L1 表里没有「派送」这一档。CANCELLED 用 L1 的（发货撤回、换单号作废）",
    words: ["CREATED", "PICKED_UP", "IN_TRANSIT", "DELIVERING", "DELIVERED", "EXCEPTION"] },
  { decl: "shared:TraceDisplayMode", dom: "fulfillment", shape: "CLASS", verdict: "OK",
    note: "物流轨迹的展示渠道（TDD-物流轨迹多渠道 §2.1，与 ShipmentStatus 正交——那是「到哪了」，这是「用什么界面呈现」）。"
      + "后端 lgs_waybill.display_channel 的取值域，详情端点按请求端下发：wx-plugin 微信官方物流页"
      + "（仅小程序端、且已换到 waybill_token 时），self-map 自建地图+步骤条+时间线（三端兜底、不挑支付方式）。"
      + "刻意做成分类型而非双值布尔——后面要加支付宝小程序、承运商 H5 等渠道时只是多一个取值",
    words: ["wx-plugin", "self-map"] },
  { decl: "shared:GoodsStatus", dom: "core", shape: "STATUS", verdict: "RENAME",
    note: "与 ops-web SkuStatus 重叠，P4 待确认状态挂 SPU 还是 SKU。"
      + "AUDITING→PENDING **2026-08-12 真正归一**：此前只归在端上，"
      + "后端 /biz/goods 一直下发库列原值 AUDITING（联调实测），现已改发 PENDING；"
      + "列表筛选两个词都收，老客户端不至于筛出空列表",
    words: ["ON_SALE", "OFF_SALE"] },
  { decl: "shared:BusinessMode", dom: "merchant", shape: "CLASS", verdict: "OK",
    note: "门店经营模式（StoreVO.businessMode，TDD-门店经营类目）。与 ops-web:BusinessMode 同名同值 —— 同一个概念，两端各自声明" },
  { decl: "shared:SaleMode", dom: "core", shape: "CLASS", verdict: "OK",
    note: "商品的销售方式（V340，TDD-商品仅活动可售）。NORMAL/ACTIVITY_ONLY 与 prd_goods.sale_mode "
      + "及后端 PrdGoods.SALE_* 两个常量逐字一致。与 GoodsStatus 正交：那个说上架与审核，这个说能走哪条路买" },
  { decl: "shared:CampaignType", dom: "core", shape: "CLASS", verdict: "OK" },
  { decl: "shared:CampaignStatus", dom: "core", shape: "STATUS", verdict: "RENAME",
    note: "RUNNING 与 ops-web CouponStatus/MemberCardStatus 的 ACTIVE 同为「生效中」，二选一" },
  { decl: "shared:PickupPointType", dom: "core", shape: "CLASS", verdict: "OK" },
  { decl: "shared:AfterSaleType", dom: "core", shape: "CLASS", verdict: "OK" },
  // 营销域（TDD-营销域-详细设计）：玩法模板与集单的期
  { decl: "shared:ActivityTrigger", dom: "marketing", shape: "CLASS", verdict: "OK",
    note: "与后端 PmtActivity.TRIGGER_* 同一套；CUTOFF = 社区集单（ADR-024）" },
  { decl: "shared:PlayBenefit", dom: "marketing", shape: "CLASS", verdict: "OK",
    note: "PmtActivity.BENEFIT_* 的子集：模板只用 CUT / PRICE / GIFT，COUPON 随自己组合在 P3 放开" },
  { decl: "shared:ReachScene", dom: "marketing", shape: "CLASS", verdict: "OK",
    note: "会员触达场景（频次闸按它分档）。NOTICE/WAKEUP/COUPON 与 mbr_reach_log.scene、mbr_reach_task.scene "
      + "及后端 MbrReachLog.SCENE_* 三个常量逐字一致；enum-fields 两条按字段对账" },
  { decl: "shared:PlayInstance", dom: "marketing", shape: "CLASS", verdict: "OK",
    note: "玩法开出的实例：GROUP 开出团（mkt_group_buy），PERIOD 开出期（pmt_period）" },
  { decl: "shared:RuleField", dom: "marketing", shape: "CLASS", verdict: "OK",
    note: "新建活动「规则」组的行键，不下发、不落库 —— 纯界面结构" },
  { decl: "shared:BatchPeriodStatus", dom: "marketing", shape: "STATUS", verdict: "OK",
    words: ["OPEN", "SHORT", "CONFIRMED"],
    note: "SHORT = 截单时未达起订量、等商家处理；过了处理时限自动转 CANCELLED 并退款" },
  { decl: "shared:ActivityRuleKind", dom: "marketing", shape: "CLASS", verdict: "OK",
    words: ["CONDITION", "BENEFIT"],
    note: "自己组合（原型 s11）一行的种类；与 pmt_activity_rule.kind 同一套取值（服务端内部列，已在 DISMISSED 说明）" },
  { decl: "shared:EnrollmentStatus", dom: "marketing", shape: "STATUS", verdict: "OK",
    words: ["SUBMITTED", "WITHDRAWN"],
    note: "平台活动报名单（另有 L1 的 APPROVED / REJECTED）。审核通过的那一刻带条件占平台预算；只有 SUBMITTED 能审、能撤" },
  { decl: "shared:AfterSaleStatus", dom: "core", shape: "STATUS", verdict: "OK",
    words: ["APPLIED", "WAIT_RETURN", "RETURNING", "REFUNDING", "WAIT_RECEIPT", "REFUNDED", "ARBITRATING"],
    note: "WAIT_RECEIPT 申报为领域特有词：仅退款货在途、商家已同意，签收后由商家确认退款（售后规则 §2.3）——"
      + "L1 表里没有能表达「已同意、但货在途」这一档的通用词。"
      + "WAIT_RETURN / RETURNING（TDD-订单状态机 AC9）：退货的「等买家寄回」「已寄回待商家确认收货」，"
      + "此前混在 REFUNDING 里靠运单号有无去猜；L1 只有通用的 PENDING / PROCESSING，说不出是谁在等什么" },
  { decl: "shared:RefundMode", dom: "core", shape: "CLASS", verdict: "OK",
    note: "售后退款形式：CASH 原路退现金 / POINTS 折积分补偿（售后规则 §2.4，AC10）。与后端 OrdAfterSale.REFUND_MODE_* 一致" },
  { decl: "shared:InvoiceRequestStatus", dom: "core", shape: "STATUS", verdict: "OK",
    words: ["REQUESTED", "ISSUED"],
    note: "销项票（平台开给消费者）。与结算侧的 InvoiceStatus（进项，供应商开给平台）**同域不同向** —— 义务人、方向、法律后果都相反，不可合并。手工开票版；接票据系统时在 ISSUED 之后延长" },
  { decl: "shared:InvoiceTitleType", dom: "core", shape: "CLASS", verdict: "OK",
    words: ["PERSONAL", "COMPANY"] },
  { decl: "shared:CATEGORY_TYPE", dom: "core", shape: "CLASS", verdict: "OK" },
  { decl: "shared:GOODS_SERVICE", dom: "product", shape: "CLASS", verdict: "OK",
    note: "商品详情页的服务承诺码（极速退款 / 门店自提免运）。与后端 GoodsVO.SERVICE_* 同一份取值域；下发码不下发文案，因为这是三语 App。**逐件判**：极速退款受售后规则的金额上限与总开关约束，价高于上限就不该出现这一条" },
  { decl: "shared:ReviewFilter", dom: "product", shape: "CLASS", verdict: "OK",
    note: "评价列表的筛选（全部 / 有图 / 好评 / 差评）。与后端 ReviewService.FILTER_* 同一份；**不认识的值按全部处理**，筛选是便利，不该因为传错一个词把整页打空" },
  { decl: "shared:SERVICE_SCOPE", dom: "core", shape: "CLASS", verdict: "OK" },
  { decl: "shared:FULFILLMENT", dom: "core", shape: "CLASS", verdict: "OK" },
  { decl: "shared:FULFILLMENT_REACH", dom: "core", shape: "CLASS", verdict: "OK",
    note: "履约**能力**（这家店有什么送法，落在主体上），与 FULFILLMENT（某一单怎么送，落在订单上）是两个轴 —— 同名相近但不可合并。它与 SERVICE_SCOPE 的关系是取代：ADR-013 把三档拆成「能力 × 覆盖」，SERVICE_SCOPE 冻结为回滚锚点" },
  { decl: "shared:AREA_STATUS", dom: "core", shape: "STATUS", verdict: "OK",
    note: "覆盖项的生效状态。与 MchStoreAudit 的审核单状态是两回事：这个是「这一条覆盖算不算数」，那个是「这张审核单走到哪了」" },
  { decl: "ops-web:CommunityApplyStatus", dom: "core", shape: "STATUS", verdict: "OK",
    note: "与 shared:COMMUNITY_APPLY_STATUS 同一套取值（三端同一张提报单）。与 ops-web:StoreAuditStatus 的 PENDING/REJECTED 同名不同物：那个是门面内容审核单，通过叫 PASSED；这个通过叫 APPROVED，因为它的通过**建出了一个社区**" },
  { decl: "shared:COMMUNITY_APPLY_STATUS", dom: "core", shape: "STATUS", verdict: "OK",
    note: "商家提报新社区的单据状态。与 AREA_STATUS 的 PENDING 同名不同物：那个是「这条覆盖算不算数」，这个是「这张提报单走到哪了」——  APPROVED 意味着平台已经建出了社区" },
  { decl: "shared:AREA_MODE", dom: "core", shape: "CLASS", verdict: "OK",
    note: "覆盖项的方向（INCLUDE 纳入 / EXCLUDE 排除），与后端 "
      + "MchServiceArea.MODE_INCLUDE/MODE_EXCLUDE 逐字一致。"
      + "2026-09-09 从 ServiceArea.mode 上的内联字面量联合提出来 —— §D5 为它红着，"
      + "而它的两个邻居 AREA_LEVEL / AREA_STATUS 本来就是常量对象写法" },

  { decl: "shared:PLACE_KIND", dom: "core", shape: "CLASS", verdict: "OK",
    note: "解析出来的地名**有多具体**（COMMUNITY/POI/AOI/STREET/REGION）。"
      + "与 PLACE_SOURCE 是两个正交的轴，**刻意不合并** —— 合并之后"
      + "「库里拿到的建筑名」与「现问的街道名」就分不开了，而前者该不该沉淀成"
      + "聚落、该不该显示在顶栏上，答案并不一样。后端 GeoPlace.KIND_* 同一套取值" },
  { decl: "shared:PLACE_SOURCE", dom: "core", shape: "CLASS", verdict: "OK",
    note: "那个地名**从哪儿来**（COMMUNITY/PLACE_DB/MAP/PLACE_DB_STALE）。"
      + "端上据此决定要不要标「位置可能不是最新的」，运营端据此看「还要依赖地图多久」。"
      + "后端 PlaceResolver.SOURCE_* 同一套取值" },
  { decl: "shared:AREA_LEVEL", dom: "core", shape: "CLASS", verdict: "OK",
    note: "覆盖项粒度。取值与 sys_region.level 同源（COMMUNITY 除外——那是社区不是区划），后端不写字面量，值从库里带出来。2026-08-23 补 PROVINCE：经营范围本就是「任意一级的并集」，走快递的商家框的就是省；后端无需新分支——展开走国标码前缀（省码 2 位），审核归入「非社区非街道即待审」那一档。2026-10-10 补 POLYGON / UNLIMITED（ADR-034）：前者是商家在地图上画的多边形（refCode 是服务端算的几何指纹、形状在 geometry 里、经 S2 网格命中），后者是显式的「全平台不限」（refCode 恒为 `*`、一店一条、只对快递/自送生效）。**这两档都没有地名**，界面不能像别的粒度那样显示 name。加 UNLIMITED 的理由：此前「不限」靠「没框任何范围 + 开了快递/自送」隐式成立，而「没框范围」有四种成因（框写到别家店、没物化、框成排除、门店级错位），任何一种都会让商家在不知情的情况下铺满全平台且不报错——虹选粮油「框了嘉逸花园却全平台可见」就是这么来的。后端同一套取值在 MchServiceArea.LEVEL_*" },
  { decl: "ops-web:Role", dom: "auth", shape: "CLASS", verdict: "OK",
    note: "**已对齐（2026-08-11）**。判权改读后端下发的 staff.perms，前端 UI 码经 lib/perm-map.ts 的 UI_PERM_MAP 翻译成后端码 —— 两套码的粒度不同不是错（前端 45 个要控按钮，后端 14 个只管端点），错的是此前根本没连接。三条守卫在 ops-web/lib/perm-map.test.ts：页面用的码必须登记、映射到的后端码必须真存在于 Perms.java、前端的角色镜像必须与 Java 源码一致。角色码异名同义仍在 http 层翻译（BD↔MERCHANT_BD 等）。**ops-web 保留 11 个角色**：它们与需求矩阵 §2.3 逐条对应，后端只配了 4 个 —— 那是后端的缺口，不是前端多造，砍前端等于砍需求" },
  { decl: "ops-web:FieldType", dom: "ui", shape: "CLASS", verdict: "OK",
    note: "运营端表单控件类型，纯渲染层。后端零出现" },
  { decl: "ops-web:ModeRiskType", dom: "settle", shape: "CLASS", verdict: "OK",
    note: "经营模式风险清单的档（TDD-门店经营模式与结算口径 §7）。后端 ModeRiskVO.riskType 的两个取值，"
      + "端上只读不写；两档的处置方式不同，所以不能合并成一个布尔" },
  { decl: "ops-web:BusinessMode", dom: "settle", shape: "CLASS", verdict: "OK",
    note: "经营模式，与后端 MchStore.SELF_OPERATED / THIRD_PARTY 同一套取值。**它与「分账时机」是两个正交的轴，不要合并** —— 合并之后「自营 + 直连分账」这种非法组合在类型上就是可表达的" },
  { decl: "ops-web:FeeTrafficSource", dom: "settle", shape: "CLASS", verdict: "OK",
    note: "费率适用的流量来源。**2026-09-10 起它与订单上的 TrafficSource 相同** —— "
      + "后者此前多 INVITE/CHANNEL，而这一条的存在正是当时绕开那个宽类型的产物 —— "
      + "两者相等之后它可以并掉，但那要连 stl_fee_rule 的引用一起改，属独立一批" },
  { decl: "ops-web:LegalForm", dom: "merchant", shape: "CLASS", verdict: "OK",
    note: "主体档位，与后端 mch_entity.legal_form 同一套取值。**三档锁定不再增删**：准入矩阵里的 S1/S2/S3 是对这三个值的读法，不是另一个枚举" },
  { decl: "ops-web:DepositTxnType", dom: "merchant", shape: "CLASS", verdict: "OK",
    note: "保证金流水类型，与后端 MchDepositTxn 常量一致。冻结/解冻动的是冻结额、其余动实缴 —— 两组语义不同但同属一个枚举，因为它们记在同一张流水表上" },
  { decl: "ops-web:ToastType", dom: "ui", shape: "CLASS", verdict: "OK",
    note: "运营端提示条样式，纯展示层。后端零出现" },
  { decl: "ops-web:Locale", dom: "ui", shape: "CLASS", verdict: "RENAME",
    note: "与 shared:Lang 异名同义，且取值不一致：Lang 是 zh-CN/en/ar，Locale 是 zh/en。后端 i18n 已补齐 ar（此前阿语用户收到中文报错）；ops-web 的 zh 与 zh-CN 靠 AcceptHeaderLocaleResolver 兜住没炸，但两套写法要归一" },
  { decl: "ops-web:AfterSaleType", dom: "aftersale", shape: "CLASS", verdict: "PLANNED",
    note: "多一个 EXCHANGE，一期不做换货" },
  { decl: "ops-web:AfterSaleStatus", dom: "aftersale", shape: "STATUS", verdict: "OK",
    words: ["APPLIED", "WAIT_RETURN", "RETURNING", "REFUNDING", "WAIT_RECEIPT", "ARBITRATING", "REFUNDED"],
    note: "WAIT_RECEIPT / WAIT_RETURN / RETURNING：与 shared / 后端同义（见 shared:AfterSaleStatus）" },
  { decl: "ops-web:Liability", dom: "aftersale", shape: "CLASS", verdict: "PLANNED",
    note: "PLATFORM/MERCHANT/PICKUP 三方定责，后端 ord_after_sale 有 liability 列但没有取值常量 —— 后端补常量时按这三个定" },
  { decl: "ops-web:PickupPointType", dom: "community", shape: "CLASS", verdict: "OK" },
  { decl: "ops-web:PickupFeeMode", dom: "community", shape: "CLASS", verdict: "OK",
    note: "与后端 PickupQueryPortImpl.feeModeOf 的 NONE/PER_ITEM/RATE 一致" },
  { decl: "ops-web:PickupStatus", dom: "community", shape: "STATUS", verdict: "OK",
    note: "与后端 CommunityAdminServiceImpl 的 ACTIVE/SUSPENDED/MIGRATING 逐字一致，迁移规则两端也同构",
    words: ["MIGRATING"] },
  { decl: "ops-web:MaterialKind", dom: "content", shape: "CLASS", verdict: "PLANNED",
    note: "运营素材类型，后端无素材库" },
  { decl: "ops-web:MaterialScope", dom: "content", shape: "CLASS", verdict: "PLANNED",
    note: "素材可见范围，同上" },
  { decl: "ops-web:PostAuthorType", dom: "content", shape: "CLASS", verdict: "PLANNED",
    note: "社区帖子作者类型，后端无内容模块" },
  { decl: "ops-web:PostStatus", dom: "content", shape: "STATUS", verdict: "OK",
    words: ["OFFLINE"] },
  { decl: "ops-web:RankingKind", dom: "content", shape: "CLASS", verdict: "PLANNED",
    note: "榜单类型，后端无榜单" },
  { decl: "ops-web:QuestionStatus", dom: "content", shape: "STATUS", verdict: "OK",
    words: ["ANSWERED", "OFFLINE"] },
  { decl: "ops-web:SettleStatus", dom: "finance", shape: "STATUS", verdict: "OK",
    note: "**已收敛到后端口径（2026-08-11）**。此前 ops-web 这份是按「周期结算单」设计的，而后端从来是「订单成交即生成一张」的即时模型 —— 页面按周期汇总的样子做了很久，对不上任何真实数据。随 /ops/settlements 落地一并对齐：FAILED 拆成 RETRYING（自动重试中）与 MANUAL（重试用尽转人工），FROZEN_BACK 去掉（后端没有超时解冻这件事），补上自营轨道的 PENDING_RECON/CONFIRMED/PAID。**两条轨道互不相通**：第三方的单不会走到 PAID，自营的单不会走到 SPLIT。**2026-08-26 拆开 SPLIT**：此前它同时表示「分账指令已发出」与「资金已划转」，而底下调的是 StubSplitGateway —— 账面显示已分账而一分钱没动，商家看着以为钱在路上。现在 SPLIT 退回「已发出」，到账另立 SPLIT_CONFIRMED，且**只能由通道回执产生**（不给人工入口，与提现单 APPROVED→PAID 同一条规矩）。另补 OFFLINE_SETTLED：当面收款的钱从没进过平台，不走分账。",
    words: ["SPLITTING", "SPLIT", "SPLIT_CONFIRMED", "OFFLINE_SETTLED", "RETRYING", "MANUAL", "REVERSED", "PENDING_RECON", "CONFIRMED", "PAID"] },
  { decl: "ops-web:WithdrawStatus", dom: "finance", shape: "STATUS", verdict: "PLANNED",
    note: "【只读对账】提现整块后端未实现（库里没有 stl_withdraw）。PAID 不在 L1 表内，实现时一并定名",
    words: ["PAID"] },
  { decl: "ops-web:InvoiceTitleType", dom: "finance", shape: "CLASS", verdict: "PLANNED",
    note: "【只读对账】开票整块后端未实现（库里没有 stl_invoice）" },
  { decl: "ops-web:InvoiceStatus", dom: "finance", shape: "STATUS", verdict: "PLANNED",
    note: "【只读对账】同上，开票未实现",
    words: ["ISSUED"] },
  { decl: "ops-web:BatchStatus", dom: "fulfillment", shape: "STATUS", verdict: "PLANNED",
    note: "配送批次状态，后端 ful_batch 表在但没有状态流转实现",
    words: ["PLANNED", "DISPATCHED", "ARRIVED", "SIGNED"] },
  { decl: "ops-web:OverdueAction", dom: "fulfillment", shape: "CLASS", verdict: "PLANNED",
    note: "超时未取的处置动作，后端无超时策略" },
  { decl: "ops-web:Carrier", dom: "fulfillment", shape: "CLASS", verdict: "PLANNED",
    note: "快递承运商，后端 ord_sub_order 只存 express_no 不存承运商" },
  { decl: "ops-web:ShipmentStatus", dom: "fulfillment", shape: "STATUS", verdict: "OK",
    note: "运单状态，与 shared:ShipmentStatus 同一套（后端 lgs_waybill.status）。"
      + "原说明「后端无物流轨迹对接」已过时：2026-10-09 起物流独立成模块、渠道推送与微信查询驱动状态（TDD-物流模块）",
    words: ["CREATED", "PICKED_UP", "IN_TRANSIT", "DELIVERING", "DELIVERED", "EXCEPTION"] },
  { decl: "ops-web:ShipmentProfile", dom: "fulfillment", shape: "CLASS", verdict: "OK",
    note: "运单走哪套（后端 lgs_waybill.profile，登记时定死）：WX 有微信交易单号可用微信物流全套，SELF 其余（线下付款等）"
      + "不调任何微信物流接口。TDD-物流模块 批 5 运营端筛选用",
    words: ["WX", "SELF"] },
  { decl: "ops-web:SubscribeState", dom: "fulfillment", shape: "STATUS", verdict: "OK",
    note: "运单的渠道订阅状态（后端 lgs_waybill.sub_state）。FATAL 要人处理：换渠道重放（TDD-物流模块 O3）",
    words: ["DONE", "FATAL", "NA"] },
  { decl: "ops-web:BindState", dom: "fulfillment", shape: "STATUS", verdict: "OK",
    note: "微信 waybill_token 换取状态（后端 lgs_waybill.bind_state）。线下付款单恒 NA",
    words: ["NA", "WAITING", "DONE", "FATAL"] },
  { decl: "ops-web:LogisticsCapabilityKind", dom: "fulfillment", shape: "CLASS", verdict: "OK",
    note: "物流渠道的能力种类（后端 LogisticsAdminPortImpl.channels 的 capability 取值）。渠道总览 O4 用",
    words: ["SUBSCRIBE", "PUSH", "PROBE", "BIND"] },
  { decl: "ops-web:OutOfRangeAction", dom: "fulfillment", shape: "CLASS", verdict: "PLANNED",
    note: "超区处置动作，后端只判超区拒单（err.trade.out_of_delivery_range），没有可配策略" },
  { decl: "ops-web:PayMode", dom: "trade", shape: "CLASS", verdict: "OK",
    note: "与后端 PayModes 逐字一致：ONLINE 钱经平台走分账，OFFLINE 当面付给商家、平台不碰这笔钱",
    words: ["ONLINE", "OFFLINE"] },
  { decl: "ops-web:GroupStatus", dom: "group", shape: "STATUS", verdict: "OK",
    note: "与后端 MktGroupBuy 的常量逐字一致（此前端上是 RUNNING/SUCCESS，只存在于 mock 里）——"
      + "这两个词不能改成 L1 的说法，改了接真后端那天每一行都渲染成「未知」",
    words: ["OPEN", "FORMED"] },
  { decl: "ops-web:DemandStatus", dom: "group", shape: "STATUS", verdict: "OK",
    note: "与库 mkt_request.status 及 shared:GroupRequestStatus 逐字一致。2026-12-24 前是 OPEN/QUOTING/CHOSEN，"
      + "接真后端时每一行都认不出（运营端任务清单 B1）",
    words: ["COLLECTING", "QUOTED", "LOCKED", "CONFIRMED"] },
  { decl: "ops-web:StoreOrderPayState", dom: "order", shape: "STATUS", verdict: "OK",
    note: "门店订单页的收款筛选，取后端 OrderPageQueryService 的 payState；与订单状态分开看，PLATFORM_PAID 是钱由外部平台收",
    words: ["UNPAID", "PAID", "PARTIAL_REFUNDED", "REFUNDED", "PLATFORM_PAID"] },
  { decl: "ops-web:StoreOrderKind", dom: "order", shape: "CLASS", verdict: "OK",
    note: "门店订单种类：NORMAL 普通 / QUICK_PAY 快速收款 / DINE_BATCH 堂食批次" },
  { decl: "ops-web:TerminalExceptionStatus", dom: "finance", shape: "STATUS", verdict: "OK",
    note: "终端收款异常列表的两档筛选：核对不过没记进订单 / 已退回顾客",
    words: ["EXCEPTION", "RETURNED"] },
  { decl: "ops-web:AbnormalPaymentStatus", dom: "finance", shape: "STATUS", verdict: "OK",
    note: "异常收款列表的两档筛选：待退回 / 已退回；异常种类另见 reason",
    words: ["RETURNED"] },
  { decl: "ops-web:LoginStep", dom: "platform", shape: "CLASS", verdict: "OK", words: ["login", "verify"],
    note: "登录报错发生在哪一步：密码 / 第二因子。只用来选文案，不发给后端" },
  { decl: "ops-web:CancellationBlockedCode", dom: "order", shape: "CLASS", verdict: "OK",
    note: "不能取消订单的原因，取后端错误码的名字，与真去取消时拒绝的是同一个码" },
  { decl: "ops-web:AttrSource", dom: "growth", shape: "CLASS", verdict: "MERGE",
    note: "见 TrafficSource" },
  { decl: "ops-web:ConflictPolicy", dom: "growth", shape: "CLASS", verdict: "PLANNED",
    note: "增长活动冲突策略，后端无增长模块" },
  { decl: "ops-web:NewUserFactor", dom: "growth", shape: "CLASS", verdict: "PLANNED",
    note: "新客判定因子，同上" },
  { decl: "shared:LimitReason", dom: "trade", shape: "CLASS", verdict: "OK",
    note: "下单页步进器到顶是谁挡住的（OrderVO.ItemVO.limitReason，与后端两个常量逐字一致）。"
      + "库存挡住说「仅剩 N 件」、限购挡住说「每人限购 5 件，你已买 3 件」—— 前者等补货能买，后者不能" },
  { decl: "shared:DiscountKind", dom: "marketing", shape: "CLASS", verdict: "OK",
    note: "订单优惠明细里这一条是活动给的还是券给的（OrderVO.discountLines.kind，"
      + "与后端 OrderVO.DiscountLine 的两个常量逐字一致）。买家看到的「优惠 −¥10」"
      + "此前来历不明，这个字段决定那一行说「活动」还是「券」" },
  { decl: "shared:CouponFunder", dom: "marketing", shape: "CLASS", verdict: "OK",
    note: "券的出资方，与后端 PmtCoupon 的 BY_* 常量一致。平台券走平台预算，商家券从结算里扣 —— 这个字段决定钱从谁账上出，不是展示用" },
  { decl: "shared:CouponType", dom: "marketing", shape: "CLASS", verdict: "OK",
    note: "两个取值由后端 CouponVO 给出。与 ops-web:CouponType 是同一件事的两套声明 —— "
      + "那边此前多 NEWCOMER/TARGETED，2026-09-09 已删（后端列不允许、discountFor 也从未处理），现两侧相同" },
  { decl: "shared:CouponStatus", dom: "marketing", shape: "STATUS", verdict: "OK",
    note: "与 ops-web:CouponStatus 同值同义（ACTIVE/PAUSED/ENDED），两端各有一份声明是现状" },
  { decl: "ops-web:CouponBuildableType", dom: "marketing", shape: "CLASS", verdict: "OK",
    note: "建券表单能建的类型子集（POST /ops/coupons），是 CouponType 的两个真实取值" },
  { decl: "ops-web:CouponType", dom: "marketing", shape: "CLASS", verdict: "PLANNED",
    note: "FULL_CUT/DISCOUNT 已接 POST /ops/coupons（TDD-营销预算前置，2026-08-13）；"
      + "NEWCOMER/TARGETED 仍未接——discountFor 从未处理过这两种，没有算法撑着不给建" },
  { decl: "ops-web:CouponStatus", dom: "marketing", shape: "STATUS", verdict: "OK",
    note: "平台券（FULL_CUT/DISCOUNT）已实现，ACTIVE/PAUSED/ENDED 与后端 PmtCoupon 状态一致。"
      + "ACTIVE 与 shared:CampaignStatus 的 RUNNING 同义，是两个不同领域对象各自的说法，不合并" },
  { decl: "ops-web:OpsActivityType", dom: "marketing", shape: "CLASS", verdict: "OK",
    note: "运营端「活动」页给商家活动的分类。后端 pmt_activity 没有这一列：它由触发条件 × 优惠方式推出来"
      + "（opsActivityTypeOf），只用于显示与筛选，不回传后端。"
      + "旧的 MerchantCampaignType（mkt_campaign.type 的四种）随旧活动接口下线删除" },
  { decl: "ops-web:PlatformSlotType", dom: "marketing", shape: "CLASS", verdict: "PLANNED",
    note: "平台投放场次，后端尚无对应表。与店铺级 mkt_campaign 是两个领域对象，已按规范加限定词改名（原名 CampaignType 与 shared 同名不同义）" },
  { decl: "ops-web:PlatformSlotStatus", dom: "marketing", shape: "STATUS", verdict: "PLANNED",
    note: "随 PlatformSlotType 一起改名；后端尚无对应表",
    words: ["SCHEDULED"] },
  { decl: "ops-web:SlotKind", dom: "marketing", shape: "CLASS", verdict: "PLANNED",
    note: "会员权益位类型，后端无会员体系" },
  { decl: "ops-web:BenefitKind", dom: "marketing", shape: "CLASS", verdict: "PLANNED",
    note: "会员权益类型。页面已收起，等后端：唯一入口 /marketing?tab=member 登记在 ops-web/lib/backend-pending.ts，菜单、页签、搜索与直达网址都进不去；后端补上后删那一行恢复" },
  { decl: "ops-web:MemberCardStatus", dom: "marketing", shape: "STATUS", verdict: "PLANNED",
    note: "会员卡状态，后端无会员体系。ACTIVE 同上要与 RUNNING 二选一" },
  { decl: "ops-web:MerchantTier", dom: "merchant", shape: "CLASS", verdict: "OK",
    note: "取值已对齐分层（SMALL/MEDIUM/LARGE），与 shared 及 mch_entity.tier 一致。⚠️ 上一轮我把它判成「装的是主体类型，应改名 MerchantSubject」—— 那是错的：它绑定的后端字段 tier 确实是分层，错的是取值（写成了主体类型的旧取值 PERSONAL/INDIVIDUAL/COMPANY）。运营若要看主体类型，需后端在 ops 商家 VO 里补字段：mch_entity 上没有 subject 列" },
  { decl: "ops-web:MerchantStatus", dom: "merchant", shape: "STATUS", verdict: "OK",
    note: "库 mch_entity.status 口径；PENDING_LICENSE 是待补证占位，不能与入驻审核PENDING或已正常经营ACTIVE合并。", words: ["PENDING_LICENSE"] },
  { decl: "ops-web:ViolationAction", dom: "merchant", shape: "CLASS", verdict: "PLANNED",
    note: "商家违规处置动作，后端 mch_violation 表在但没有动作枚举" },
  { decl: "ops-web:ApplyStatus", dom: "merchant", shape: "STATUS", verdict: "OK",
    note: "入驻审核，与库 mch_entity_apply.status 逐字一致",
    words: ["REVIEWING"] },
  { decl: "ops-web:MsgChannel", dom: "message", shape: "CLASS", verdict: "PLANNED",
    note: "消息通道（站内/短信/推送），后端只有站内消息" },
  { decl: "ops-web:TicketStatus", dom: "message", shape: "STATUS", verdict: "OK",
    words: ["ASSIGNED", "RESOLVED"] },
  { decl: "ops-web:FulfillmentType", dom: "order", shape: "CLASS", verdict: "PLANNED",
    note: "STORE_VERIFY 后端未实现（与 shared 的 FULFILLMENT.STORE_VERIFY 同值）。此前叫 FulfillType 且那个值叫 SERVICE —— 名字与取值都是同一概念的第二套说法" },
  { decl: "ops-web:TrafficSource", dom: "order", shape: "CLASS", verdict: "MERGE",
    note: "与 growth 的 AttrSource 同义：STORE_CODE↔MERCHANT_OWNED、INVITER↔INVITE" },
  { decl: "ops-web:OrderStatus", dom: "order", shape: "STATUS", verdict: "OK",
    // 与 shared:OrderStatus 同一套抽象状态（2026-08-17 三端统一）
    words: ["POINTS_PROCESSING", "WAIT_PAY", "WAIT_OFFLINE_PAY", "PAID", "FULFILLING", "COMPLETED", "REFUNDED"] },
  { decl: "ops-web:PayChannel", dom: "payment", shape: "CLASS", verdict: "PLANNED",
    note: "多一个 BALANCE，后端未实现" },
  { decl: "ops-web:ReconDiffType", dom: "payment", shape: "CLASS", verdict: "PLANNED",
    note: "【只读对账】通道对账整块后端未实现（库里没有对账表），三种差异类型是运营端先画的" },
  { decl: "ops-web:ReconStatus", dom: "payment", shape: "STATUS", verdict: "OK",
    words: ["RESOLVED", "IGNORED"] },
  { decl: "ops-web:RecoverAction", dom: "payment", shape: "CLASS", verdict: "PLANNED",
    note: "【只读对账】对账差异的处置动作，同上未实现" },
  { decl: "ops-web:CategoryTemplate", dom: "product", shape: "CLASS", verdict: "OK" },
  { decl: "ops-web:Market", dom: "product", shape: "CLASS", verdict: "OK",
    note: "CN/SG 与后端 MARKET_CN/HOME_MARKET 的取值一致；SG 后端尚未启用，但它是市场码不是状态，留着不构成缺陷" },
  { decl: "ops-web:SkuStatus", dom: "product", shape: "STATUS", verdict: "OK",
    note: "P4 待确认与 GoodsStatus 的分层",
    words: ["ON_SALE", "OFF_SALE"] },
  { decl: "ops-web:ReviewStatus", dom: "review", shape: "STATUS", verdict: "OK",
    note: "PENDING/PASSED/REJECTED —— 三个词都在 L1 状态词表内，与评价审核的后端处理一致" },
  { decl: "ops-web:RiskFlag", dom: "review", shape: "CLASS", verdict: "PLANNED",
    note: "刷评信号，后端无风控信号计算（acceptCount30d 恒 0 是同一块缺口）" },
  { decl: "ops-web:AppealStatus", dom: "review", shape: "STATUS", verdict: "OK" },
  { decl: "ops-web:RiskType", dom: "risk", shape: "CLASS", verdict: "PLANNED",
    note: "风控事件类型，同上" },
  { decl: "ops-web:RiskStatus", dom: "risk", shape: "STATUS", verdict: "OK",
    words: ["CONFIRMED", "DISMISSED"] },
  { decl: "ops-web:SubjectType", dom: "risk", shape: "CLASS", verdict: "OK",
    note: "风控主体（USER/MERCHANT/DEVICE），与商家主体无关。同名冲突由 shared 侧删除解决" },
  { decl: "ops-web:BlacklistAppealStatus", dom: "risk", shape: "STATUS", verdict: "OK",
    words: ["NONE"] },
  { decl: "ops-web:StoreAuditKind", dom: "store", shape: "CLASS", verdict: "PLANNED",
    note: "门店装修审核项，后端 mch_store_audit 表在但只有整单状态没有分项" },
  { decl: "ops-web:StoreAuditStatus", dom: "store", shape: "STATUS", verdict: "PLANNED",
    note: "门店装修审核状态，后端有表待接" },
  { decl: "ops-web:StoreGovernStatus", dom: "merchant", shape: "STATUS", verdict: "OK",
    note: "门店经营状态，与库 mch_store.status 逐字一致（PENDING_OPEN/ACTIVE/READONLY/SUSPENDED）。⚠️ 与 ops-web:StoreAuditStatus 不同域：那个审的是门面内容，这个是「这家店还开不开门」。READONLY 与 SUSPENDED 必须分开——前者商家自己关的、自己开得回来，后者只有平台解得开（restoreStore）；压成一个 enabled 布尔的话运营看不出该找谁",
    // READONLY 不用 L1 的 DISABLED/CLOSED：那两个词说的是「关了」，
    // 而这家店**还在，只是不接单** —— 商品页照常可看、历史单照常售后，
    // 只有下单入口关着。用 CLOSED 的话运营会以为它已经不存在了
    // PENDING_OPEN 表示主体已建、门店尚未获准开业；PENDING 无法区分其他审核流程。
    // 2026-12-02 门店状态三维拆分：status 改为生命周期 PENDING_OPEN/ACTIVE/DISABLED/CLOSED，
    // READONLY/SUSPENDED 是老后端的值，保留一版。DISABLED = 商家停用（与员工 StaffStatus 同一个词）
    words: ["READONLY", "PENDING_OPEN", "DISABLED"] },
  { decl: "ops-web:StoreLifecycle", dom: "merchant", shape: "STATUS", verdict: "OK", words: ["PENDING_OPEN", "DISABLED"],
    note: "门店生命周期（TDD-门店状态三维拆分），= mch_store.status 的新取值；与 shared:StoreLifecycle 同义（ops-web 不引 shared）" },
  { decl: "ops-web:StoreBusinessState", dom: "merchant", shape: "STATUS", verdict: "OK", words: ["OPEN"],
    note: "门店营业维度 mch_store.business_state；停业是运营动作，与生命周期、下线正交" },
  { decl: "ops-web:StorePauseReason", dom: "merchant", shape: "CLASS", verdict: "OK",
    note: "mch_store.pause_reason：OPS 运营停业 / ENTITY_FROZEN 主体冻结级联" },
  { decl: "ops-web:StoreStateLabel", dom: "merchant", shape: "CLASS", verdict: "OK",
    note: "端上展示标签，由三维按优先级合成（lib/store-state.ts），不上线、后端不发" },
  { decl: "ops-web:ChainOwnership", dom: "merchant", shape: "CLASS", verdict: "OK",
    note: "门店在连锁里是直营还是加盟（09 §0.5 ChainRef.ownership）。后端 StoreChainPort.Ownership 判（按集团），不存列；端上只展示" },
  { decl: "ops-web:SectionKey", dom: "store", shape: "CLASS", verdict: "PLANNED",
    note: "门店装修版块键，后端 featured 只存商品列表，没有版块概念" },
  { decl: "c-app:HttpMethod", dom: "infra", shape: "CLASS", verdict: "OK",
    note: "HTTP 动词，端内契约描述用。后端零出现 —— 它是协议不是业务枚举" },
  { decl: "b-app:NotifyChannelCode", dom: "message", shape: "CLASS", verdict: "OK",
    note: "商家能自己开关的四条通道（TDD-来单四渠道与商家通知设置）。与后端 MchNotifyPref.SWITCHABLE 逐字一致。**没有 INAPP**：站内信是事实记录、恒发不可关，想关它的请求在服务层被拒。端上只用它做类型收窄，渲染顺序取后端回的 switches 键序 —— 另列一份名单的后果是「后端加了第五条，页面上少一个开关」且零报错。",
    words: ["WXSUB", "WEBHOOK"] },
  { decl: "c-app:InvoiceCarrierType", dom: "finance", shape: "CLASS", verdict: "OK", words: ["3J0002", "CQ0001"],
    note: "买方常用发票载具类别（ivc_user_carrier.carrier_type，/mp/invoice-carrier）。财政部载具代码：手机条码 / 自然人凭证；会员载具不在此存（号码即账号，服务端填）。" },
  { decl: "c-app:InvoiceChoiceKind", dom: "finance", shape: "CLASS", verdict: "OK", words: ["CONSUMER", "MEMBER", "CARRIER", "TAX_ID", "DONATE"],
    note: "买方给订单选的发票开法（PUT /mp/sales-invoice/choice 的 kind）。与后端 InvoiceChoiceReq.kind 的 @Pattern 逐字一致。" },
  { decl: "c-app:InvoiceChoiceOutcome", dom: "finance", shape: "CLASS", verdict: "OK", words: ["SAVED", "ISSUED", "ALREADY_ISSUED", "NOT_ENABLED", "MEMBER_CARRIER_UNAVAILABLE"],
    note: "选开法后每张子单的结果（ChoiceResultVO.outcome）。是一次调用的结果分类，不是持久状态，故不按 STATUS 约束。" },
  { decl: "c-app:BuyerInvoiceStatus", dom: "finance", shape: "STATUS", verdict: "OK", words: ["ISSUED", "VOIDED", "REVOKING", "REVOKED"],
    note: "买方「我的发票」看到的发票状态（ivc_invoice.status）。与 b-app:SiStatus 同一列、同一组值；两端 contract 不共享，各自具名。" },
  { decl: "b-app:SiSourceType", dom: "finance", shape: "CLASS", verdict: "OK",
    note: "销售发票的交易来源类型，对应 ivc_invoice.source_type。" },
  { decl: "b-app:SiStatus", dom: "finance", shape: "STATUS", verdict: "OK", words: ["ISSUED", "VOIDED", "REVOKING", "REVOKED"],
    note: "销售发票状态（ivc_invoice.status，ADR-063；V13 加注销）。与后端 IvcInvoice.status 逐字一致；作废后同来源可重开新号码，注销后可同号重开（TDD-发票-注销与同号重开）。" },
  { decl: "b-app:SiUploadStatus", dom: "finance", shape: "STATUS", verdict: "OK", words: ["SENDING", "SENT", "HELD", "REVIEW"],
    note: "发票开立报文上传状态（ivc_transmission.status）。SENT 只表示已交给通道（Turnkey 为文件已落目录），不代表大平台已受理。" },
  { decl: "b-app:SiAllowanceStatus", dom: "finance", shape: "STATUS", verdict: "OK", words: ["VOIDED"],
    note: "折让单状态（ivc_allowance.status，V7）。VOIDED 后累计折让回退、折让证明单不再出纸、G0501 上传。" },
  { decl: "b-app:SiRangeOwner", dom: "finance", shape: "CLASS", verdict: "OK", words: ["MANUAL", "PROVIDER"],
    note: "字轨号段来源（ivc_number_range.allocation_owner，V5）。MANUAL 商家在 B 端登记；PROVIDER 由加值中心（鲸跃）配给。" },
  { decl: "b-app:SiTrackMode", dom: "finance", shape: "CLASS", verdict: "OK", words: ["NONE", "AUTO", "MANUAL"],
    note: "服务商侧配号方式（TrackCapability.AllocationMode，汎宇 Z33：0 无记录 / 1 自动 / 2 手动）。只读展示，不落库。" },
  { decl: "b-app:SiCapability", dom: "finance", shape: "CLASS", verdict: "OK", words: ["VERIFY_ACCOUNT", "ALLOCATE_RANGE", "QUERY_STATUS", "MANAGE_TRACKS", "REPORT_BLANK", "REVOKE"],
    note: "开票供应商能力（ProviderCapability，TDD-发票-供应商能力定义完善 D1）。由后端按实现的能力接口与声明的上传报文推导；页面只认它，不认厂商码。" },
  { decl: "b-app:SiCredentialSlot", dom: "finance", shape: "CLASS", verdict: "OK", words: ["ACCOUNT_CODE", "KEY_ID", "SECRET"],
    note: "供应商凭据在账号三元里的位置（CredentialField.Slot，D3）：代号存业务表，另两项进 secret 模块只写不读。" },
  { decl: "b-app:SiQrKeySource", dom: "finance", shape: "CLASS", verdict: "OK", words: ["MERCHANT", "VERIFY", "RANGE"],
    note: "证明联 QR 金钥来源（QrKeySource，D5）：商家手填 / 核验回传 / 领号回传。只读展示。" },
  { decl: "b-app:SiRangeWindow", dom: "finance", shape: "CLASS", verdict: "OK", words: ["CURRENT", "NEXT", "ANY"],
    note: "供应商能配给号段的期别窗口（RangeWindow，D6）。窗口外后端直接拒绝、不打服务商。" },
  { decl: "b-app:SiCredentialDerivedFrom", dom: "finance", shape: "CLASS", verdict: "OK", words: ["NONE", "SELLER_TAX_ID"],
    note: "凭据字段取值来源（CredentialField.derivedFrom）：SELLER_TAX_ID 由卖方统编带出，页面不渲染输入框。" },
  { decl: "b-app:SiGatewayCode", dom: "finance", shape: "CLASS", verdict: "OK", words: ["STUB", "TURNKEY", "CETUSTEK", "UNIVERSALEC"],
    note: "发票开票通道（ivc_regime_profile.gateway_code）。与后端 InvoiceGateway#code 一致；加值中心签约后各加一个码（CETUSTEK = 鲸跃，UNIVERSALEC = 汎宇）。" },
  { decl: "b-app:SiGatewaySource", dom: "finance", shape: "CLASS", verdict: "OK", words: ["MERCHANT", "DEFAULT"],
    note: "主体当前生效供应商的来源（TDD-发票模块 §20）。MERCHANT 商家自选（存在 gateway_code）；DEFAULT 跟随市场默认（gateway_code 为空，改配置即切换）。" },
  { decl: "b-app:PayStatementKind", dom: "finance", shape: "CLASS", verdict: "OK", words: ["PAYMENT", "REFUND"],
    note: "商家端收款日流水的行类型（/biz/payment/statement，TDD-支付服务-I5接入层 S8）。与后端 PayStatementService.Item.kind 逐字一致。" },
  { decl: "b-app:PayStoreMethodExclusion", dom: "finance", shape: "CLASS", verdict: "OK", words: ["STORE", "MERCHANT", "CATALOG", "STORE_STATE", "BINDING", "ACCOUNT", "PRODUCT"],
    note: "门店付款方式不可开 / 未开的层级（/biz/payment/store-method，TDD-门店付款方式-App设置）。与 near-pay StoreCollectionMethodService.Item.excludedBy 逐字一致；null 表示开启。" },
  { decl: "b-app:PayStoreMethodScene", dom: "finance", shape: "CLASS", verdict: "OK", words: ["CARD_READER", "POS_SCAN", "ONLINE"],
    note: "门店付款方式在哪里收（/biz/payment/store-method）。与 near-pay StoreCollectionMethodService.Item.scene 逐字一致。" },
  { decl: "b-app:PayStoreMethodMode", dom: "finance", shape: "CLASS", verdict: "OK", words: ["INHERIT", "OVERRIDE"],
    note: "门店收款策略模式（pay_collection_policy.mode）：跟随商户 / 门店自定。" },
  { decl: "b-app:PayQrKind", dom: "finance", shape: "CLASS", verdict: "OK", words: ["STORE", "TABLE"],
    note: "静态收款码的种类：门店码 / 桌台码（pay_qr_code.kind）。" },
  { decl: "b-app:PayQrStatus", dom: "finance", shape: "STATUS", verdict: "OK", words: ["DISABLED"],
    note: "静态收款码状态（pay_qr_code.status）；停用不可恢复，要用就重新生成。" },
  { decl: "b-app:PayGrantAction", dom: "finance", shape: "CLASS", verdict: "OK", words: ["COLLECT", "REFUND", "READ"],
    note: "商家授权第三方的动作（pay_app_grant.actions）；开放 API 按它换出调用方。" },
  { decl: "b-app:PayGrantStatus", dom: "finance", shape: "STATUS", verdict: "OK", words: ["REVOKED"],
    note: "第三方授权状态（pay_app_grant.status）；撤销即时生效。" },
  { decl: "b-app:HttpMethod", dom: "infra", shape: "CLASS", verdict: "OK",
    note: "HTTP 动词，端内契约描述用。后端零出现 —— 它是协议不是业务枚举" },
  { decl: "b-app:PayoutAccountStatus", dom: "finance", shape: "STATUS", verdict: "OK",
    note: "供应商收款账户的状态（V358，ADR-011 自营供应商模式）。与后端 MchPayoutAccount 的常量逐字一致，已登记进 check-enum-fields 的 FIELDS。**只有 ACTIVE 能收钱**：待审的卡收不到这一期货款。DISABLED 是「被新卡顶替」而不是「被停用」——换卡是提交新的等运营核，旧的自动退到这个状态，历史付款仍指向它所以不删行。",
    words: ["DISABLED"] },
  { decl: "b-app:PayoutAccountType", dom: "finance", shape: "CLASS", verdict: "OK",
    note: "收款账户形态（V358）。**与 sys_legal_form.settle_account_type 同值域**，不是另起一套：主体类型决定钱能打到个人卡还是必须对公，两处取值不一致的话，进件过得去而付款打不出。",
    words: ["PERSONAL_BANK_CARD", "CORPORATE"] },
  { decl: "b-app:ExpressPickupStatus", dom: "trade", shape: "STATUS", verdict: "OK",
    note: "快递代下单取件单的状态（TDD-快递100商家寄件）。与后端 OrdExpressPickup 常量同名同值；只有 B 端用。"
      + "申报四个词：它们是快递取件的环节名（下单 / 接单 / 取件 / 签收），L1 的 PENDING / PROCESSING 分不开"
      + "「已接单」与「已取件」—— 而后者是触发发货与记运费的那一步，必须单独可见",
    words: ["CREATED", "ACCEPTED", "PICKED", "DONE"] },
  { decl: "b-app:AutomationRealm", dom: "infra", shape: "CLASS", verdict: "OK",
    note: "密钥票据换会话的端（ADR-027）：B=店主、OPS=运营。与后端 AutomationTicketVerifier.TicketRealm 同名同值" },

  /*
   * 以下四条是**修好扫描盲区之后才浮现的**。
   *
   * 此前的扫描正则遇到「成员之间夹 JSDoc 的多行联合类型」会整条匹配不上 ——
   * 而这个仓库里给每个取值挂一段说明是常见写法。也就是说：注释写得越认真的枚举，
   * 越容易从雷达上消失。全量清点报的 97 个因此是**低估**，真实是 101 个。
   *
   * 这个盲区不是被 G1 抓到的（G1 也用那个正则），是被「登记表里不能有代码中
   * 不存在的条目」那一检抓到的 —— 改名后新名字扫不出来，被报成已删除。
   * **单向的守卫会漏，双向的不会。**
   */
  { decl: "shared:PointRecordType", dom: "growth", shape: "CLASS", verdict: "OK" },
  { decl: "shared:GroupBuyStatus", dom: "group", shape: "STATUS", verdict: "OK",
    note: "与库 mkt_group_buy.status 逐字一致。此前契约里没有这个字段，端上只能拿 reached 推 —— "
      + "而被平台中止的团人数可能已经够了，推出来是「已成团」，页面把作废的团当正常团显示",
    words: ["OPEN", "FORMED"] },   // FAILED 是 L1 状态词，不必申报
  { decl: "shared:GroupRequestStatus", dom: "group", shape: "STATUS", verdict: "OK",
    note: "取值已改为库里存的那套（mkt_request.status）—— 原先的 OPEN/QUOTING/MATCHED/EXPIRED 与后端一个都对不上，"
      + "页面上 status==='MATCHED' 恒 false。ops-web 的 DemandStatus 2026-12-24 起取值相同。"
      + "COLLECTING 是「开放接受报价」这个状态本身，不是「等某人处理」，与 L1 的 PENDING 语义不同，已申报",
    words: ["COLLECTING", "QUOTED", "LOCKED", "CONFIRMED"] },
  { decl: "ops-web:ViolationType", dom: "merchant", shape: "CLASS", verdict: "OK" },
  { decl: "ops-web:ExceptionKind", dom: "order", shape: "CLASS", verdict: "OK" },

  /*
   * 以下 15 条来自 P1.2「内联无主具名化」—— 它们此前内联在 interface 的字面量里，
   * **对所有工具不可见**：登记表登记不到、对账工具比对不到、改名时必漏一处。
   *
   * 具名化的过程本身就挖出四个问题（内联时一个都看不见）：
   *   · shared 的 feeMode 与 ops-web 的 PickupFeeMode 同值 —— 异名同义
   *   · 风控的 subjectType 与 ops-web 已有的 SubjectType 同值 —— 重复声明
   *   · c-app 的 type: "REFUND_ONLY" | "RETURN_REFUND" 就是已有的 AfterSaleType
   *   · ops-web 有一个 `interface FunnelStep { step: FunnelStep }` —— **自我引用**，
   *     字段类型指向了它自己所在的 interface。编译器不报错，因为它是合法的递归引用。
   */
  { decl: "shared:SettleAccountType", dom: "settle", shape: "CLASS", verdict: "OK" },
  // shared:PaymentApplyStatus 曾在这里又登记了一遍（与 payment 段里那条逐字相同）。
  // 重复不会让任何断言变红 —— 覆盖检查用的是 has()，两条都命中同一个名字。
  // 害处在改的时候：下一个人改了其中一条的 verdict / words，另一条原样留着，
  // 而登记表的全部价值就是「这一条现在是什么状态」只有一个答案。
  { decl: "shared:StoreStatus", dom: "merchant", shape: "STATUS", verdict: "OK",
    // 2026-12-02 门店状态三维拆分：管理类接口 status = 生命周期（PENDING_OPEN/ACTIVE/DISABLED/CLOSED）；
    // C 端门户 / 卡片仍是能否接单口径 ACTIVE/READONLY；SUSPENDED 是老后端的强制下线，保留一版
    words: ["READONLY", "PENDING_OPEN", "DISABLED"] },
  { decl: "shared:StoreLifecycle", dom: "merchant", shape: "STATUS", verdict: "OK", words: ["PENDING_OPEN", "DISABLED"],
    note: "门店生命周期（TDD-门店状态三维拆分；09 §0.4 state.lifecycle）" },
  { decl: "shared:StoreBusinessState", dom: "merchant", shape: "STATUS", verdict: "OK", words: ["OPEN"],
    note: "门店营业维度 state.businessState；本期只有运营端能改" },
  { decl: "shared:StorePauseReason", dom: "merchant", shape: "CLASS", verdict: "OK",
    note: "state.pauseReason：OPS 运营停业 / ENTITY_FROZEN 主体冻结级联" },
  { decl: "shared:StoreStateLabel", dom: "merchant", shape: "CLASS", verdict: "OK",
    note: "端上展示标签，由三维按优先级合成（utils/store-state.ts），后端不发" },
  { decl: "shared:StaffStatus", dom: "merchant", shape: "STATUS", verdict: "OK",
    words: ["DISABLED"] },
  { decl: "shared:StaffRole", dom: "merchant", shape: "CLASS", verdict: "OK" },
  { decl: "shared:SettleBillStatus", dom: "settle", shape: "STATUS", verdict: "OK",
    note: "2026-08-11 已收敛为后端 StlBill 的取值。此前是 PENDING/PARTIAL/DONE/EXPIRED —— 一套后端从来没有过的词，配的是同样虚构的「周期账单」结构；b-app 结算页整片字段连真后端都是 undefined，靠 mock 才看起来是好的。做 P4 结算分店时撞出来。**2026-08-26 拆开 SPLIT**：此前它同时表示「分账指令已发出」与「资金已划转」，而底下调的是 StubSplitGateway —— 账面显示已分账而一分钱没动，商家看着以为钱在路上。现在 SPLIT 退回「已发出」，到账另立 SPLIT_CONFIRMED，且**只能由通道回执产生**（不给人工入口，与提现单 APPROVED→PAID 同一条规矩）。另补 OFFLINE_SETTLED：当面收款的钱从没进过平台，不走分账。",
    words: ["SPLITTING", "SPLIT", "SPLIT_CONFIRMED", "OFFLINE_SETTLED", "RETRYING", "MANUAL", "REVERSED", "PENDING_RECON", "CONFIRMED", "PAID"] },
  { decl: "shared:SettleBatchStatus", dom: "settle", shape: "STATUS", verdict: "MERGE",
    note: "与 ops-web 的 SettleBatchStatus 同名同值 —— 两处声明，取值必须一起改。账期批次的状态：**它与 SettleBillStatus 不是一回事**，批次状态说「流程走到哪」（能不能放），单据状态说「钱在哪」（放得成不成）。合成一个的话，「已对账待放款」和「已到账」在界面上就成了同一句话。",
    words: ["COLLECTED", "RECONCILING", "BLOCKED", "RECONCILED", "RELEASED"] },
  { decl: "ops-web:SettleBatchStatus", dom: "settle", shape: "STATUS", verdict: "MERGE",
    note: "与 shared 的 SettleBatchStatus 同名同值。阶段 1 支付域独立后两处应一起收进支付域契约（ADR-021）",
    words: ["COLLECTED", "RECONCILING", "BLOCKED", "RECONCILED", "RELEASED"] },
  { decl: "shared:DebtTxnType", dom: "settle", shape: "CLASS", verdict: "MERGE",
    note: "与 ops-web 的 DebtTxnType 同名同值 —— 两处声明，取值必须一起改" },
  { decl: "ops-web:DebtTxnType", dom: "settle", shape: "CLASS", verdict: "MERGE",
    note: "与 shared 的 DebtTxnType 同名同值" },
  { decl: "ops-web:PayoutStatus", dom: "settle", shape: "STATUS", verdict: "OK",
    note: "放款记录（stl_payout，V391）：账期批次 × 收款号一笔网银转账。只有一个方向 PENDING→EXPORTED→PAID→MATCHED；FAILED 是退回。MATCHED **只能由出款对账轴写**（银行流水勾上），不给人工入口 —— 与 SPLIT_CONFIRMED 只能由通道回执产生同一条规矩。PAID 不用 L1 的 DONE/COMPLETED：这一步说的是「财务登记了凭证」，与 SettleBillStatus 的 PAID 同一个词 —— 结算单跟着放款翻 PAID，两处要是同一个字。",
    words: ["EXPORTED", "MATCHED", "PAID"] },
  { decl: "ops-web:PayoutChannel", dom: "settle", shape: "CLASS", verdict: "OK",
    note: "放款通道：一期全是网银手工（MANUAL）；BANK_API 预留，企业网银批量代发接上那天只换 EXPORTED→PAID 那一步，对账轴一行不改。",
    words: ["BANK_API"] },
  { decl: "ops-web:ReconScope", dom: "settle", shape: "CLASS", verdict: "OK",
    note: "对账覆盖面。SELF_ONLY 不是「对完了」，只是我方账内自洽 —— 通道账单下载还没接" },
  { decl: "shared:MerchantApplyReviewStatus", dom: "merchant", shape: "STATUS", verdict: "OK",
    words: ["REVIEWING"] },
  { decl: "shared:PickupOwnerType", dom: "community", shape: "CLASS", verdict: "OK" },
  { decl: "shared:PickupScope", dom: "community", shape: "CLASS", verdict: "OK" },
  { decl: "shared:PickupFeeMode", dom: "community", shape: "CLASS", verdict: "MERGE",
    note: "与 ops-web 的 PickupFeeMode 同名同值 —— 两处声明，取值必须一起改。内联时看不见，具名化才暴露出来" },
  { decl: "shared:SpecTemplateScope", dom: "product", shape: "CLASS", verdict: "OK" },
  { decl: "shared:SpecValueType", dom: "product", shape: "CLASS", verdict: "OK",
    note: "参数维度的取值类型（prd_spec_dim.value_type）。端上靠它分流录入：TEXT 渲染文本输入、填的字直接成为参数 label，ENUM/QUANT 走选值 chip。与后端同名同值" },
  { decl: "b-app:GoodsRevisionStatus", dom: "product", shape: "STATUS", verdict: "OK",
    note: "商品提交历史里一版的状态（prd_goods_revision.status，V377）。与 shared:GoodsStatus 不是一回事：GoodsStatus 是商品此刻的状态，这里是「这一版」后来怎样了 —— SUPERSEDED 表示历史版本被顶替。EDITING、SUBMITTED、DISCARDED 表示在售商品草稿的编辑、送审和放弃，区别于未上架商品保存的 DRAFT",
    words: ["ONLINE", "SUPERSEDED", "EDITING", "SUBMITTED", "DISCARDED"] },
  { decl: "shared:ZipTarget", dom: "product", shape: "CLASS", verdict: "OK",
    note: "压缩包里一个文件的去向（TDD-商品压缩包导入）：主图 / 详情 / 商品文案 / 不导入。与后端 ZipPlanning 的常量同名同值；不落库，只在 zip-plan 一次往返里用",
    words: ["MAIN", "DETAIL", "TEXT", "IGNORE"] },
  { decl: "b-app:ZipPlanSource", dom: "product", shape: "CLASS", verdict: "OK",
    note: "压缩包分法的来源：全部来自模型 / 全部按目录规则（模型关着、超时）/ 两者都有（模型那几条不合格，逐文件退回规则）",
    words: ["LLM", "RULE", "MIXED"] },
  { decl: "b-app:GoodsEntrySource", dom: "product", shape: "CLASS", verdict: "OK",
    note: "这一版怎么录的（prd_goods_revision.entry_source，V377）：手填 / 快速录入文字 / 压缩包 / 图片识别。只进提交历史，不影响商品本身",
    words: ["MANUAL", "QUICK_TEXT", "ZIP", "IMAGE"] },
  { decl: "shared:TrafficSource", dom: "growth", shape: "CLASS", verdict: "MERGE",
    note: "与 ops-web 的 TrafficSource 同名，那边多 INVITE/CHANNEL 两个值；且与 growth 的 AttrSource 也是同义" },
  { decl: "shared:ArrivalIssueKind", dom: "fulfillment", shape: "CLASS", verdict: "OK" },
  { decl: "ops-web:FunnelStep", dom: "dashboard", shape: "CLASS", verdict: "OK" },
  { decl: "ops-web:SectionLayout", dom: "store", shape: "CLASS", verdict: "OK" },

  // ── 2026-08-30 补登记的 5 个 ──

  { decl: "shared:LocationFailReason", dom: "ui", shape: "CLASS", verdict: "OK",
    note: "端能力（定位）的失败分类，不是业务状态，取值刻意是小写的 denied/unavailable —— "
      + "**分两类是因为端上的下一步不同**：denied 能引导去设置、再试就好；"
      + "unavailable（高德 2/4/6、超时）引导也没用，只能退回手动填。"
      + "合成一个「定位失败」会让前一种用户被推去做无用功" },

  { decl: "shared:PlanStatus", dom: "merchant", shape: "STATUS", verdict: "MERGE",
    // GRACE / EXPIRED 都不在 L1：GRACE 是这条业务独有的一档（宽限期 7 天，能力全保留）——
    // L1 里最近的 PAUSED 是「停了」，而宽限期恰恰是「没停」，套用会让人以为店已经被压了。
    // EXPIRED 与 L1 的 ENDED/CLOSED 也不同：那两个是「正常结束」，这个是「该续没续」。
    words: ["GRACE", "EXPIRED"],
    note: "与 ops-web:PlanStatus **逐字相同**（ACTIVE/GRACE/EXPIRED），两处各定义了一份。"
      + "归一到 shared 是对的，但要连 ops-web 的引用一起改，属独立一批" },

  { decl: "ops-web:PlanStatus", dom: "merchant", shape: "STATUS", verdict: "MERGE",
    words: ["GRACE", "EXPIRED"],
    note: "与 shared:PlanStatus 逐字相同，见那一条" },

  { decl: "ops-web:PlanQuotaSource", dom: "merchant", shape: "CLASS", verdict: "OK",
    note: "生效额度是哪来的：PLAN 档位快照 / OVERRIDE 单独谈的覆盖值 / CONFIG 兜底。"
      + "**运营必须看得出这个数的来源**，否则「这家怎么是 5 家？」只能靠翻审计日志回答" },

  // ── 2026-08-30：D5 提取出来的 11 个（此前内联在 interface 里，对工具不可见）──
  //
  // 内联的字面量联合登记不到、对账不到、改名必漏。提取是一行的成本，
  // 漏掉的代价是一个筛不出东西的死分支（见 SubOrderStatus 那条的教训）。

  { decl: "shared:SlotStatus", dom: "fulfillment", shape: "STATUS", verdict: "OK",
    // OPEN 不在 L1：L1 的 ACTIVE 是「生效中」，而这里说的是「这一档还收不收人」。
    // 一个 CLOSED 的时段仍然是生效的行 —— 已约的照常履约，只是不再接新的。
    // 只申报 OPEN —— CLOSED 本来就在 L1 里，申报它是填错了（守卫当场抓到）
    words: ["OPEN"],
    note: "预约时段。停约**不删行也不赶人**，所以不能用 ENDED/CANCELLED" },

  { decl: "shared:SpecTemplateStatus", dom: "core", shape: "STATUS", verdict: "OK",
    // ARCHIVED 不在 L1，且不能换成 CLOSED/ENDED：归档的模板没有「结束」，
    // 历史商品的规格快照照旧在用它，只是不再出现在选择器里。
    words: ["ARCHIVED"],
    note: "规格模板。停用它会影响什么，看的是按规格组名统计的 usedCount" },

  { decl: "shared:TransferStatus", dom: "inventory", shape: "STATUS", verdict: "OK",
    // 三个词都不在 L1 表内，逐个交代为什么不能换成表里的（申报不是豁免）：
    //   SHIPPED  已发出。L1 的 PROCESSING 是「在办」，说不出「货已经离开调出方、
    //            正躺在在途库位上」—— 而在途库存正是这一档存在的理由。
    //   RECEIVED 已收货。L1 的 CLOSED / ENDED 是通用终态，看不出「在途已清零」。
    //   VOIDED   已作废。**与 L1 的 CANCELLED 不是一回事**：作废会记一行反向流水，
    //            单据不消失、标成「已作废」（见 stockDocs.voidHintPosted 那句文案）；
    //            而 CANCELLED 在本仓库的用法是「这件事没发生过」。
    // 更硬的一条约束：这四个取值与后端 InvEnums.TransferStatus 逐字一致，
    // 端上单方面改名就等于两边分叉。
    words: ["SHIPPED", "RECEIVED", "VOIDED"],
    note: "调拨单状态，与后端 InvEnums.TransferStatus 逐字一致（DRAFT/SHIPPED/RECEIVED/VOIDED）。"
      + "2026-09-09 从 known-unregistered-value-domains.txt 摘下来的第一条：此前端上是 "
      + "`status: string`，取值只写在注释里，且注释漏了 VOIDED 而页面已经在比较它。"
      + "ops-web 没有调拨页面，所以只有 shared 一侧，不是漏登" },

  { decl: "shared:InvMode", dom: "inventory", shape: "CLASS", verdict: "OK",
    note: "单件商品记不记库存：跟随品类 / 记 / 不记。与后端 PrdGoods.INV_* 逐字一致。"
      + "三档而不是布尔：「跟随」与「显式记」在品类改了之后行为不同" },

  { decl: "shared:InvModeBlockerKind", dom: "inventory", shape: "CLASS", verdict: "OK",
    note: "挡住「改为不记库存」的在途单据种类，与 InventoryAclService.Blocker.kind 逐字一致。"
      + "界面按它说「进货单待收货 / 调拨在途 / 线上订单待出库」—— 店主要知道去哪儿把它办完" },

  { decl: "shared:InvModeChangeStatus", dom: "inventory", shape: "CLASS", verdict: "OK",
    note: "切换结果：已改 / 被在途单据拦下 / 还有库存要确认。不是单据状态，是一次请求的三种答复，"
      + "所以不走 L1 状态词表" },

  { decl: "shared:StockSyncStatus", dom: "inventory", shape: "CLASS", verdict: "OK",
    note: "门店库存同步的三档：未对齐 / 已对齐未开启 / 同步中。是一家店这项设置走到了哪一步，"
      + "不是单据状态，所以不走 L1 状态词表" },

  { decl: "shared:StockAlignMode", dom: "inventory", shape: "CLASS", verdict: "OK",
    note: "期初对齐方式：以商城为准（调实存）/ 已实地盘点（不调）。两者对实存的动作完全不同，店主要选清楚" },

  { decl: "shared:StockAlignNote", dom: "inventory", shape: "CLASS", verdict: "OK",
    note: "对齐清单里某一行为什么不参与对齐：商城是全店一个数而主体多店 / 进销存里没有这件货" },

  { decl: "shared:SellRuleScope", dom: "inventory", shape: "CLASS", verdict: "OK",
    note: "线上可售规则的作用范围：本店默认 / 类目 / 商品。取值顺序 商品 › 类目 › 本店默认" },

  { decl: "shared:StoreVisitSource", dom: "core", shape: "CLASS", verdict: "OK",
    note: "一家店怎么进入买家的「我的店」：分享 / 扫码 / 列表 / 搜索 / 商品页进店。与 usr_store_view.first_source "
      + "及 UsrStoreView 的五个常量逐字一致。只在首次进店时定 —— 分享的效果统计数的是 SHARE 这一档" },

  { decl: "shared:SellRuleType", dom: "inventory", shape: "CLASS", verdict: "OK",
    note: "线上可售规则：全部可售 / 给门店留 N 件 / 放出 P% / 最多放 M 件 / 手动 / 跟随上一级。与后端 PrdSellRule 常量逐字一致；"
      + "跟随上一级单列一档，是因为规则行只改不删（唯一键不含 deleted）" },

  { decl: "shared:StockDocKind", dom: "inventory", shape: "CLASS", verdict: "MERGE",
    note: "与 ops-web:InvDocKind 逐字相同（IN/OUT）。归一到 shared 是对的，"
      + "但要连 ops-web 的引用一起改，属独立一批" },

  { decl: "ops-web:SettlementKind", dom: "community", shape: "CLASS", verdict: "OK",
    note: "小区 / 村。**裁决的人要一眼看出是哪种聚落** —— 两者的重复判据不一样"
      + "（村有官方村码可比对，小区只能靠名字与坐标）" },

  { decl: "ops-web:DuplicateReason", dom: "community", shape: "CLASS", verdict: "OK",
    note: "判重依据：同名 / 坐标相近。摆出来运营才知道该不该合" },

  { decl: "ops-web:RegionMatchSource", dom: "community", shape: "CLASS", verdict: "OK",
    note: "行政区划是靠地址串匹配还是坐标反查定出来的。两者的可信度不同，要让人看见" },

  { decl: "ops-web:InvHealthKind", dom: "inventory", shape: "CLASS", verdict: "OK",
    note: "负库存 / 零库存仍在架 / 长期未动销。**它决定这一行怎么念，也决定该找谁**" },

  { decl: "ops-web:InvDocKind", dom: "inventory", shape: "CLASS", verdict: "MERGE",
    note: "与 shared:StockDocKind 逐字相同，见那一条" },

  { decl: "ops-web:JobTriggerType", dom: "platform", shape: "CLASS", verdict: "OK",
    note: "定时 / 手动 / 重试 / 补数。**排障时第一个要看的就是它** —— "
      + "同一个任务，定时跑失败和人手动补跑失败，要找的人不是同一个" },

  { decl: "ops-web:MediaBizType", dom: "platform", shape: "CLASS", verdict: "OK",
    note: "这张图当初为什么传的（商品 / 资质 / 售后）。运营靠它判断能不能删" },

  { decl: "ops-web:MediaPurgeStatus", dom: "platform", shape: "STATUS", verdict: "OK",
    // DONE 与 PARTIAL 都不在 L1。**PARTIAL 是这条链路的关键一档**：
    // 部分对象没删掉（多半是已经不在了）—— 归进 DONE 会让人以为清干净了，
    // 归进 FAILED 会让人把整批重跑一遍。L1 里没有能表达「一半」的词。
    words: ["QUEUED", "DONE", "PARTIAL"],
    note: "媒体清理批次。QUEUED 也不在 L1：L1 的 PENDING 是「等人处理」，"
      + "这里是「等机器排到」，对运营的含义不同（前者要催人，后者只要等）" },

  { decl: "ops-web:JobStatus", dom: "platform", shape: "STATUS", verdict: "OK",
    // 四个词不在 L1，各有各的理由，而**分组比取值本身重要** —— 它决定页面提示人做什么：
    //   SUCCESS   L1 没有「成功」这一档（PASSED/APPROVED 说的是审核过了，不是跑完了）
    //   SKIPPED   锁没抢到，是正常的并发保护，**不是故障** —— 归进 FAILED 会天天误报
    //   UNREACHABLE 调不通业务系统（多半正在发布），不是这个任务的问题
    //   TIMEOUT   超时没回，**结果未知不等于失败**，业务侧多半还在跑
    words: ["SUCCESS", "SKIPPED", "UNREACHABLE", "TIMEOUT"],
    note: "与 sys_job_run.status 一致。这 17 个定时任务在生产上一次都没跑过"
      + "（跑的是 api,ops 而任务全挂在 worker 上），这一页存在之前没人会发现" },

  /*
   * ── 2026-09-06 补登记 4 条 ──
   *
   * 它们不是新写的，是**一直没进雷达**：G1 从 2026-08 起就红着，而红着的守卫
   * 与没有守卫是同一件事。这次是逐个查后端有没有在发之后补的登记，不是照抄名字。
   */
  { decl: "ops-web:InvLinkChannel", dom: "inventory", shape: "CLASS", verdict: "OK",
    note: "平台↔进销存投影的方向。两个取值在后端都有（InvLinkService），不是端上编的" },
  { decl: "ops-web:InvLinkVerdict", dom: "inventory", shape: "CLASS", verdict: "OK",
    note: "**不叫 Status 是对的**：它不是「这条链路处在哪个态」，是「积压该找谁」——"
      + "DISPATCHER_STALLED 找发件侧、CONSUMER_FAILING 找收件侧。"
      + "套 L1 状态词会把这点信息抹平（见本表 shape 字段的说明）" },
  { decl: "ops-web:MerchantChainStuck", dom: "merchant", shape: "CLASS", verdict: "OK",
    note: "商家开店链路卡在哪一环，取第一个断掉的。六个取值后端都在发；"
      + "MerchantNudgeReason 是它 Exclude IN_AUDIT 的派生类型，不单独登记" },
  { decl: "ops-web:OnboardingStatus", dom: "payment", shape: "STATUS", verdict: "MERGE",
    words: ["NONE", "APPLYING"],
    note: "**与 shared:PaymentApplyStatus 异名同义**：五个取值逐字相同，两边都绑在"
      + "名为 applyStatus 的字段上，真源同为后端 PaymentApplymentVO.applyStatus。"
      + "并的方向应当是 ops-web 改用 shared 那个名字（shared 的名字带 Payment 前缀，"
      + "而 ops-web 这个 Onboarding 在本仓库另有含义——入驻审核链路也叫进件）。"
      + "记 MERGE 不记 OK：写 OK 等于说「两个名字指同一个概念没问题」，"
      + "而那正是这张表要挡住的那件事" },
/*
   * ── 2026-11-04 套餐商城（commerce Task 5）──
   *
   * 全部是 docs/api/commerce-mall-openapi.json（task8-v1，已冻结）的逐字镜像，
   * 真源是 commerce-api / commerce-core 的 Java 枚举，端上不改名不合并。
   * 订单刻意分成「总状态」与资金/权益/退款三条轴：轴与总状态里出现同名词（PAID、COMPLETED…）
   * 是后端的设计，不是同名不同义 —— 总状态只作概览，判断看轴。
   */
  { decl: "ops-web:MallEndScope", dom: "commerce", shape: "CLASS", verdict: "OK", note: "业务端作用域 STORE/SYSTEM，对应 commerce-api EndScope" },
  { decl: "ops-web:MallReleaseStatus", dom: "commerce", shape: "STATUS", verdict: "OK", words: ["PLANNED", "VERIFIED", "RETIRED"],
    note: "业务端验收状态，对应 commerce-api ReleaseStatus；VERIFIED 必须绑定部署验收清单" },
  { decl: "ops-web:MallPlanTier", dom: "commerce", shape: "CLASS", verdict: "OK", note: "门店初始化 FREE，行业 BASE/PRO/GROWTH/CHAIN，对应 commerce-api PlanTier" },
  { decl: "ops-web:MallProductKind", dom: "commerce", shape: "CLASS", verdict: "OK", note: "商城商品种类，对应 commerce-api ProductKind" },
  { decl: "ops-web:MallComponentKind", dom: "commerce", shape: "CLASS", verdict: "OK", note: "SKU/订单组件种类 PLAN/END_PACKAGE/HARDWARE，对应 commerce-api ComponentKind" },
  { decl: "ops-web:MallOrderStatus", dom: "commerce", shape: "STATUS", verdict: "OK",
    words: ["PENDING_INVENTORY", "AWAITING_PAYMENT", "PAYMENT_UNKNOWN", "PAID", "FULFILLING", "COMPLETED", "CANCEL_PENDING", "REFUNDING", "PARTIALLY_REFUNDED", "REFUNDED"],
    note: "商城订单总状态（概览），对应 commerce-api OrderStatus；资金/权益/退款另有三条独立轴" },
  { decl: "ops-web:MallAsyncStatus", dom: "commerce", shape: "STATUS", verdict: "OK", words: ["SUCCEEDED", "UNKNOWN"],
    note: "外部异步动作（付款尝试/发货/退款）结果，对应 commerce-api AsyncStatus；UNKNOWN 不能当失败释放" },
  { decl: "ops-web:MallPaymentAxis", dom: "commerce", shape: "STATUS", verdict: "OK", words: ["UNPAID", "PAYING", "PAYMENT_UNKNOWN", "CANCEL_PENDING", "PAID"],
    note: "订单资金轴，对应 commerce-core OrderState.Payment" },
  { decl: "ops-web:MallFulfillmentAxis", dom: "commerce", shape: "STATUS", verdict: "OK", words: ["WAIT_INVENTORY", "PARTIAL", "COMPLETED"],
    note: "订单权益/履约轴，对应 commerce-core OrderState.Fulfillment" },
  { decl: "ops-web:MallRefundAxis", dom: "commerce", shape: "STATUS", verdict: "OK", words: ["NONE", "REFUNDING", "PARTIAL", "REFUNDED"],
    note: "订单退款轴，对应 commerce-core OrderState.Refund" },
  { decl: "ops-web:MallOfflineClaimStatus", dom: "commerce", shape: "STATUS", verdict: "OK", words: ["SUBMITTED", "REVIEWING", "CONFIRMED", "MISMATCHED", "DECLINED"],
    note: "买家线下付款申报状态；申报不是到账，CONFIRMED 也只说明这份申报对上了某笔实收" },
  { decl: "ops-web:MallOfflineActionStatus", dom: "commerce", shape: "STATUS", verdict: "OK", words: ["ACCEPTED", "APPLIED", "UNMATCHED"],
    note: "核款/作废动作结果；ACCEPTED 只是受理、资金端未确认，UNMATCHED 记为 MALL_UNMATCHED 不发权益" },
  { decl: "ops-web:MallEvidencePurpose", dom: "commerce", shape: "CLASS", verdict: "OK", note: "运营凭证用途 PLATFORM_RECEIPT/RECONCILIATION/REFUND_PROOF" },
  // B 端平台商城（商家向平台采购，首期线下银行转账）—— 与运营端同一份 commerce 契约，取值逐字一致
  { decl: "b-app:MallCollectionMethod", dom: "commerce", shape: "CLASS", verdict: "OK", note: "商城线下收款方式，对应 commerce-api OfflineCollectionTerms.method" },
  { decl: "b-app:MallProductKind", dom: "commerce", shape: "CLASS", verdict: "OK", note: "商城商品种类，对应 commerce-api ProductKind；同 ops-web:MallProductKind" },
  { decl: "b-app:MallComponentKind", dom: "commerce", shape: "CLASS", verdict: "OK", note: "SKU/订单组件种类 PLAN/END_PACKAGE/HARDWARE，对应 commerce-api ComponentKind；有 HARDWARE 才要收货地址" },
  { decl: "b-app:MallOrderStatus", dom: "commerce", shape: "STATUS", verdict: "OK",
    words: ["PENDING_INVENTORY", "AWAITING_PAYMENT", "PAYMENT_UNKNOWN", "PAID", "FULFILLING", "COMPLETED", "CANCEL_PENDING", "REFUNDING", "PARTIALLY_REFUNDED", "REFUNDED"],
    note: "商城订单总状态，同 ops-web:MallOrderStatus；B 端页面按资金轴 paymentStatus 显示付款状态" },
  { decl: "b-app:MallOfflineClaimStatus", dom: "commerce", shape: "STATUS", verdict: "OK", words: ["SUBMITTED", "REVIEWING", "CONFIRMED", "MISMATCHED", "DECLINED"],
    note: "商家线下付款申报状态，同 ops-web:MallOfflineClaimStatus；申报不是到账，DECLINED 后用新申报号重报" },
  { decl: "ops-web:MallUnusedRefundPolicy", dom: "commerce", shape: "CLASS", verdict: "OK", note: "SKU 未使用数字权益的退款口径；已使用部分固定 MANUAL_ONLY" },
  { decl: "shared:ReachDeliveryStatus", dom: "member", shape: "STATUS", verdict: "OK", words: ["SCHEDULED", "SENDING", "SENT"], note: "预约、投递中、已发送与撤销，对应会员触达任务。" },
// 元器件的端上枚举（shared:Elec*）2026-09-30 随小程序迁到独立项目 ai-hxkey，登记在那边；
  // 这里只留运营端（ops-web:Elec*）的那几条 —— 运营端仍在 ai-shop。
];
