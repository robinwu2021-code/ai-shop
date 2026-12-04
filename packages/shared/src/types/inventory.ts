/** Delivery state of an inventory/order synchronization event. */
export type InventorySyncEventState = "COMPLETED" | "PENDING" | "FAILED" | "WARNING" | "SKIPPED" | "ARCHIVED";
/** Outbox mechanism which persisted the synchronization event. */
export type InventoryOutboxMode = "UNIFIED" | "LEGACY";

/** Inventory onboarding progression; MAPPED means a physical inventory mapping exists. */
export type InventoryOnboardingState = "UNMANAGED" | "INITIALIZING" | "MAPPED";

/** Current backend accounting policy: inventory is deducted when payment completes. */
export type InventoryAccountingMode = "PAYMENT_DEDUCT";

/** Processing state of a persisted stock synchronization command. */
export type StockSyncOperationState = "PROCESSING" | "WAITING" | "FAILED" | "BLOCKED" | "COMPLETED";

/** Preview and execution state of a stock alignment batch. */
export type StockAlignmentBatchState = "PREVIEW" | "PROCESSING" | "PARTIAL" | "BLOCKED" | "COMPLETED" | "STALE" | "EXPIRED";

/** Merchant stock overview; matches InventoryOverviewQuery. Null physical values mean unknown, not zero. */
export interface StockOverview {
  /** Merchant store identifier used to scope inventory values. */
  storeNo: string;
  /** SKU identifier for the inventory row. */
  skuNo: string;
  /** Physical stock unit; null when the SKU has no configured unit. */
  unit: string | null;
  /** Inventory onboarding state: unmanaged, initializing or mapped. */
  inventoryState: InventoryOnboardingState;
  /** Current accounting policy; the server only supports payment-time deduction. */
  accountingMode: InventoryAccountingMode;
  /** Physical on-hand quantity; null means the value is unknown. */
  onHand: number | null;
  /** Quantity reserved by open fulfillment work; null means unknown. */
  reserved: number | null;
  /** Physical quantity not reserved; null means it cannot be calculated. */
  available: number | null;
  /** Minimum desired physical quantity; null when no safety stock is configured. */
  safetyStock: number | null;
  /** Quantity currently available to fulfill supply-side demand. */
  supplyAvailable: number | null;
  /** Quantity the online store may currently sell. */
  onlineSellable: number;
  /** Quantity withheld from online sale by active locks. */
  onlineLocked: number;
  /** Rule controlling online sellable quantity. */
  salesStockMode: string;
  /** Rule scope and parameters that produced the online sellable quantity. */
  ruleSource: { scopeType: string; scopeRef: string; ruleType: string; param: number };
  /** Whether online stock changes are synchronized to inventory. */
  syncEnabled: boolean;
  /** Synchronization health marker returned by the service. */
  syncHealth: "NOT_ASSESSED";
  /** Millisecond timestamp at which this inventory view was calculated. */
  asOf: number;
}

// 进销存：库存余额、单据、盘点、调拨
//
// 三端共用的契约镜像，按域切开的一份 —— 口径与切开之前逐字相同，见 `index.ts`。

// ── 进销存（P-18 / B-1…B-21）────────────────────────────────────────────
//
// **逐字对着后端的 record 抄**，不是照界面拟的。上一轮运营端就是照自拟的形状
// 接的，mock 也照那份写，于是两边自洽、mock 自查全过，而真接口一个都调不通。
// 对照：`shop-inventory/.../dto/InventoryVOs.java` 与各 `Biz*Controller` 的 Req。

/** 库存总览的三个数（`SummaryVO`）。 */
export interface StockSummary {
  /** 在管货品数 */
  itemCount: number;
  /** 缺货件数（低于安全库存） */
  shortageCount: number;
  /** 滞销件数（长期未动销） */
  staleCount: number;
  /** 待收货的调拨单数。**按单不按件** —— 收货是按单做的，给件数点不进任何一张单 */
  inTransitCount: number;
  /**
   * 还开着的那张盘点单的单号，没有就没有这个字段。
   * **给单号不给个数**：工作台的「继续盘点」要带着它跳，
   * 不带的话那一页会开一张**新的**盘点单，而按钮上写着「继续」。
   */
  openCountNo?: string | null;
}
/**
 * 一家供应商（`SupplierVO`）。进货单指向的那个**稳定对象** ——
 * 在它之前只有一个会漂的名字字符串。
 */
export interface Supplier {
  /** 档案编号 `SUP…`。**进货单存的是它，不是名字** —— 名字会改，指向不会 */
  supplierNo: string;
  /** 全名。同一商家内唯一（后端 `uk_sup_name`），重名建档会被 10409 拒 */
  name: string;
  /** 短名，单据列表上显示它 —— 长名换行会把一行撑成两行 */
  shortName?: string | null;
  /** 联系人。**只作记录**，不发通知：这一版没有给供应商推消息的通道 */
  contactName?: string | null;
  /** 联系电话。同上，给人打的，不参与任何自动流程 */
  contactPhone?: string | null;
  /** 备注。**引用平台档案时这一列仍归商家写** —— 那是他自己的话 */
  remark?: string | null;
  /** ACTIVE 在用 · ARCHIVED 已停用。**停用不删除** —— 历史单据要指得回去 */
  status: string;
  /**
   * 引用平台档案。**据此把名称与联系方式置灰** ——
   * 不看这一位的话，商家会改了才发现改不动。
   */
  fromPlatform: boolean;
}
/** 一行库存（`BalanceVO`）。 */
export interface StockBalance {
  /** 物料号。**进销存自己的编号**，与商城的 skuNo 靠 inv_item_ref 对上 —— 跨库不能外键 */
  itemId: string;
  /**
   * 平台商品的 SKU 号。**绑码要它** —— 条码的真源是 `prd_sku.barcode`，
   * 那是商品域的列，那边不认识 `itemId`。
   *
   * 空 = 这件物料没有平台映射（独立交付形态下的自有主数据），**绑不了码**。
   * 空时不要拿 `itemId` 顶替：两个域的 ID 长得都像编号，冒充了不会有人报错。
   */
  skuNo?: string;
  /** 货品名 */
  name: string;
  /** 规格描述（「10斤装」）。人读的，不参与匹配 */
  specText?: string;
  /** 基本计量单位（个/斤/箱）。**所有数量都以它为准**，收货填别的单位要先换算 */
  baseUom?: string;
  /** 实存 */
  onHand: number;
  /** 预留：别人下了单还没付钱的量 */
  reserved: number;
  /** 可用 = 实存 − 预留。预留是别人下了单还没付钱的量，付了款才真扣 */
  available: number;
  /** 安全库存。低于它算缺货 —— 0 表示不设 */
  safetyStock?: number;
  /** 最后一次动过的时间；滞销判据 */
  lastMovedAt?: string;
  /** SHORTAGE 缺货 · STALE 滞销。**空数组 = 这件没事** */
  flags: string[];
}
/** 某个物料在各库位的分布（`ItemDetailVO`）。 */
export interface StockItemDetail {
  /** Optional platform mapping; never substitute itemId. */
  skuNo?: string | null;
  /** 物料号。**进销存自己的编号**，与商城的 skuNo 靠 inv_item_ref 对上 —— 跨库不能外键 */
  itemId: string;
  /** 货品名 */
  name: string;
  /** 规格描述（「10斤装」）。人读的，不参与匹配 */
  specText?: string;
  /** 基本计量单位（个/斤/箱）。**所有数量都以它为准**，收货填别的单位要先换算 */
  baseUom?: string;
  /** 条码。**一个物料可以有多个**（换包装还是同一件货），这里给主条码 */
  barcode?: string;
  /** 商家自己的货号，对接 ERP 用 */
  itemCode?: string;
  /** 实存 */
  onHand: number;
  /** 预留：别人下了单还没付钱的量 */
  reserved: number;
  /** 可用 = 实存 − 预留 */
  available: number;
  /**
   * 安全库存的**默认阈值**（物料上那一级）。低于它算缺货。
   *
   * **`0` 是「不预警」不是「低于 0 才报」** —— 界面上要写成「不预警」，
   * 显示成 0 的话商家会以为是个没设好的数而去改它。
   */
  safetyStock: number;
  /**
   * 在各库位的分布。总数与上面的 onHand 一致，对不上就是有库位没登记。
   *
   * `safetyStock` 是**该库位的覆盖值**，`undefined` = 跟随上面那个默认值。
   * 与「显式设成 0」是两件事：后者是这个库位不预警。
   */
  byLocation: {
    locationId: string;
    locationName: string;
    onHand: number;
    safetyStock?: number;
  }[];
}
/**
 * 跨店总览的一行（`CrossStoreVO`）：**一件货 × 全部库位**。
 *
 * 与 `StockBalance` 的区别是维度 —— 那一条是「一件货在一个库位」，
 * 多门店商家看到的是同一件货重复 N 行；这一条把 N 行收成一行。
 */
export interface StockCrossStoreRow {
  /** 货号，点开一行取分布用的键 */
  itemId: string;
  /** 商品名 */
  name: string;
  /** 规格文案（「500g/袋」这类），同名不同规格靠它分辨 */
  specText?: string;
  /** 基本单位，数量后面跟着显示 */
  baseUom?: string;
  /** 全部库位合计 */
  onHand: number;
  /** 已被订单占用的量（合计）—— 在库但不能再卖 */
  reserved: number;
  /** 可卖量合计 = onHand - reserved。**店主真正该看的是这个数** */
  available: number;
  /**
   * **缺货的库位数**，不是缺货的件数。列表按它降序 ——
   * 五家店断了三家的那件货，比某一家店少两袋更值得先看见。
   */
  shortageLocations: number;
  /** 各库位分布，**随列表一起下发**：点开一行不再发第二次请求 */
  byLocation: {
    locationId: string;
    locationName: string;
    onHand: number;
    safetyStock?: number;
  }[];
}
/** 台账一行（`LedgerVO`）。**不可变** —— 只有查看，没有编辑 */
export interface StockLedgerRow {
  /** 行号。台账不可变，它只用来分页定位 */
  id: number;
  /** 这一行动的是哪件货。**按单查靠它** —— 只给单号的话那一屏是一列没名字的数 */
  itemId: string;
  /** 货品名。台账只存 item_id，名字是 join 出来的 —— 只给单号的话那一屏是一列没名字的数 */
  itemName: string;
  /** IN 入库 / OUT 出库 */
  docKind: StockDocKind;
  /** 单号 */
  docNo: string;
  /** 变动原因码。**盘点差异不为 0 时必填** —— 说不出原因的调整事后查不了账 */
  reasonCode: string;
  /** 本行的变动量。**有符号**：入库为正、出库为负 */
  qtyDelta: number;
  /** 这一行之后的结存。台账靠它自证连续，断一行就能看出来 */
  balanceAfter: number;
  /** 业务发生时刻。**不是落库时刻** —— 补录昨天的进货，这里是昨天 */
  occurredAt: string;
  /** 经手人 */
  operator?: string;
}
/** 台账一页（`LedgerPageVO`）。游标由服务端给，前端不要自己拿最后一行的 id 推 */
export interface StockLedgerPage {
  /** 本页的台账行 */
  entries: StockLedgerRow[];
  /** 下一页游标。**由服务端给**，前端不要自己拿最后一行的 id 推 */
  nextCursor?: number | null;
}
/** 单据中心的一行（`DocumentVO`）。四类单据长得不一样，下发的是它们的交集 */
export interface StockDocument {
  /** IN 入库 · OUT 出库 · COUNT 盘点 · TRANSFER 调拨 */
  kind: string;
  /** 单号 */
  docNo: string;
  /** DRAFT / POSTED / VOIDED，调拨还有 SHIPPED / RECEIVED */
  status: string;
  /**
   * 取值域码，用来查文案：`PURCHASE` / `SCRAP` / `RETURN_SUPPLIER` / `COUNT` / `TRANSFER`……
   *
   * **文案在端上，不在后端。** 此前这些码被后端拼进 `subtitle` 直接下发，
   * 商家看到的是 `SCRAP`；而盘点与调拨那两行是后端硬编码的中文，
   * 阿语商家看到的是中文。两种坏法藏在同一个字段里。
   */
  label?: string;
  /**
   * **只有自由文本**：供应商名、去向名、订单号、库位名。
   *
   * 再往里塞枚举的话，上面那条修的东西下一轮就长回来了。
   */
  subtitle?: string;
  /** 本单合计数量，按明细行汇总 */
  totalQty: number;
  /** 业务发生时刻。**不是落库时刻** —— 补录昨天的进货，这里是昨天 */
  occurredAt: string;
  /** 经手人 */
  operator?: string;
}
/** 进销存月报（`MonthlyVO`）。界面上要能看出 期初 + 进 − 销 − 损 ± 调 = 期末 */
export interface StockMonthly {
  /** 月份（`2026-08`） */
  month: string;
  /** 期初结存 */
  opening: number;
  /** 本月进货 */
  purchased: number;
  /** 本月销售 */
  sold: number;
  /** 本月报损 */
  lost: number;
  /** 本月盘盈盘亏。**有符号** */
  adjusted: number;
  /** 期末结存。界面上要能看出 期初 + 进 − 销 − 损 ± 调 = 期末 */
  closing: number;
  /** 算式对不对得上。**对不上要显眼**，那说明台账漏了一笔 */
  balanced: boolean;
  /**
   * 本月销售出库的成本合计（分）。**按每一笔当时的单位成本累加**，
   * 不是「销量 × 当前成本价」—— 后者在进价波动时会把上个月的账算成今天的价。
   *
   * **这不是毛利。** 毛利 = 收入 − 成本，而收入不在进销存域：
   * 出库单只带成本、不带售价（同一件货不同渠道价不一样，写进来就有了第二个真源）。
   * 要毛利得由知道收入的那一侧拿这个数去减。
   */
  soldCostMinor: number;
  /** 本月报损 + 盘亏的成本合计（分）—— 「这个月亏了多少钱」那个数 */
  lostCostMinor: number;
}
/**
 * 榜单一行（`RankVO`）。
 *
 * @remarks `qty` 两种榜含义不同：动销榜是**销量**，滞销榜是**库存量**（后端取 onHand）。
 *   同一个字段两种意思不是好设计，但那是后端已有的形状 —— 端上照它读，不自己改名。
 */
export interface StockRank {
  /** 物料号。**进销存自己的编号**，与商城的 skuNo 靠 inv_item_ref 对上 —— 跨库不能外键 */
  itemId: string;
  /** 货品名 */
  name: string;
  /** 规格描述（「10斤装」）。人读的，不参与匹配 */
  specText?: string;
  /** 数量。⚠️ **两种榜含义不同**：动销榜是销量，滞销榜是库存量 */
  qty: number;
  /**
   * 金额（分）。**滞销榜不算这个数，会是 `null`** ——
   * 后端没配 `NON_NULL`，null 是照常下发的，所以类型要允许它。
   * 兜底成 0 会让人以为这批货不值钱，而它恰恰是压着钱的那批。
   */
  costAmountMinor?: number | null;
}
/** 库位（`InvLocation`）。**仓是一种库位，不是一种门店** */
export interface StockLocation {
  /** 库位号 */
  locationId: string;
  /** 货品名 */
  name: string;
  /** STORE 门店 · WAREHOUSE 仓 · TRANSIT 在途（系统的，不可删） */
  kind: string;
  /** 门店库位对应的 storeNo */
  externalRef?: string;
  /** 发货源：设了之后这家店下单扣的是源仓的库存。**不允许接力** */
  sourceLocationId?: string;
  /** 默认库位。一个主体**恰好一个** —— 它是「没指定库位时进哪儿」的答案 */
  isDefault?: number;
  /** 状态 */
  status?: string;
  /** 所属主体（商家号） */
  ownerId?: string;
  /** 所属区域引用 */
  regionRef?: string;
  /** 停用时间；空 = 在用 */
  disabledAt?: string | null;
  /** 持有方引用（如在途库位挂的单据） */
  holderRef?: string | null;
  /** 创建时间 */
  createdAt?: string;
  /** 最后更新时间 */
  updatedAt?: string;
}
/** 单据行（`LineReq`）。`unitCostMinor` 只有入库要 */
export interface StockLineReq {
  /** 物料号。**进销存自己的编号**，与商城的 skuNo 靠 inv_item_ref 对上 —— 跨库不能外键 */
  itemId: string;
  /** 数量。⚠️ **两种榜含义不同**：动销榜是销量，滞销榜是库存量 */
  qty: number;
  /** 本行使用的计量单位，与 baseUom 不同时后端换算 */
  uom?: string;
  /** 单位成本（分）。空 = 沿用上一次的进价 */
  unitCostMinor?: number;
}
/** 盘点填数（`StockCountService.Filled`）。差异不为 0 时 `reasonCode` 必填 */
export interface StockCountFilled {
  /** 物料号。**进销存自己的编号**，与商城的 skuNo 靠 inv_item_ref 对上 —— 跨库不能外键 */
  itemId: string;
  /** 实盘数：人数出来多少 */
  countedQty: number;
  /** 变动原因码。**盘点差异不为 0 时必填** —— 说不出原因的调整事后查不了账 */
  reasonCode?: string;
}
/**
 * 一张盘点单（`CountVO`）。**`bookQty` 是开单那一刻的快照** ——
 * 端上不要拿当前余额去顶替它：盘的过程中照常卖，用当前数算差异，
 * 中间卖掉的量会被算成盘亏，而那是一笔凭空出现的损失。
 */
export interface StockCount {
  /** 盘点单号 */
  countNo: string;
  /** COUNTING 进行中 / POSTED 已过账 */
  status: string;
  /** 库位号 */
  locationId?: string;
  /** 开始盘点的时刻 */
  startedAt?: string;
  /** 经手人 */
  operator?: string;
  /** 明细行 */
  lines: StockCountLine[];
}
export interface StockCountLine {
  /** 物料号。**进销存自己的编号**，与商城的 skuNo 靠 inv_item_ref 对上 —— 跨库不能外键 */
  itemId: string;
  /** 货品名 */
  name: string;
  /** 规格描述（「10斤装」）。人读的，不参与匹配 */
  specText?: string;
  /** 基本计量单位（个/斤/箱）。**所有数量都以它为准**，收货填别的单位要先换算 */
  baseUom?: string;
  /** 账面数：系统认为有多少 */
  bookQty: number;
  /** 还没填时是 null，**不是 0** —— 0 的意思是「盘了，一件不差」 */
  countedQty?: number | null;
  /** 差异 = 实盘 − 账面。**正负都要能填**：多了和少了是两种问题 */
  diffQty?: number | null;
  /** 变动原因码。**盘点差异不为 0 时必填** —— 说不出原因的调整事后查不了账 */
  reasonCode?: string;
}
/**
 * 调拨单状态。**与后端 `InvEnums.TransferStatus` 逐字一致。**
 *
 * DRAFT 草稿（还没有行）· SHIPPED 已发出（在途）· RECEIVED 已收到 · VOIDED 已作废。
 *
 * 此前这里是 `status: string`，取值只写在一句注释里 —— 于是
 * `inv_transfer_order.status` 一直挂在 `known-unregistered-value-domains.txt` 上，
 * 而端上有 7 处 `status === "…"` 的裸字面量比较，拼错一个字母不报错、
 * 那个分支从此不进（在途角标、数量、操作条都挂在 SHIPPED 上）。
 *
 * VOIDED 是这次补上的：注释里原本只写了三个，而页面已经在比较它了。
 */
export type TransferStatus = "DRAFT" | "SHIPPED" | "RECEIVED" | "VOIDED";
/** 一张调拨单（`TransferVO`）。**草稿态没有行**（行在发出的那张出库单上），不是空单 */
export interface StockTransfer {
  /** 调拨单号 */
  transferNo: string;
  /** 见 {@link TransferStatus} */
  status: TransferStatus;
  /** 调出库位 */
  fromLocationId?: string;
  /** 调出库位名 */
  fromLocationName?: string;
  /** 调入库位 */
  toLocationId?: string;
  /** 调入库位名 */
  toLocationName?: string;
  /** 发货时刻。空 = 还没发 */
  shippedAt?: string;
  /** 收货时刻。空 = 在途 —— **在途的货两头都不算实存** */
  receivedAt?: string;
  /** 承运方名字快照。空 = 自己送或发货时没记 —— 不是「数据缺失」 */
  carrierName?: string;
  /** 运单号。与 carrierName 一起给收货方核对用 */
  trackingNo?: string;
  /** 本单合计数量，按明细行汇总 */
  totalQty: number;
  /** 明细行 */
  lines: { itemId: string; name: string; specText?: string; qty: number; uom?: string }[];
}
/** 库存台账的方向。IN 入库 / OUT 出库 —— 台账不可变，只有查看没有编辑 */
export type StockDocKind = "IN" | "OUT";

// ---- 记不记库存（TDD-商品纳入进销存开关 §3）
//
// 形状逐字对着后端 `InvManagedService.CategorySetting / GoodsInvMode`
// 与 `InvManagedAppService.ModeChange / AffectedGoods`。

/** 库存设置页的一行：本店各门店经营类目的合集，每类一个开关 */
export interface InvCategorySetting {
  /** 平台类目号 */
  categoryNo: string;
  /** 类目名（平台类目树上的名字） */
  name: string;
  /** 生效值：记不记库存 */
  managed: boolean;
  /** 没设过、用的是平台默认 —— 界面写「默认不记」 */
  isDefault: boolean;
  /** 这一类下本店有几件商品 —— 拨开关之前让他知道会动到多少东西 */
  goodsCount: number;
}

/** 单件商品的设置。与后端 `PrdGoods.INV_*` 逐字一致 */
export type InvMode = "INHERIT" | "ON" | "OFF";

export interface GoodsInvMode {
  /** 商品号 */
  goodsNo: string;
  /** 单件设置：INHERIT 跟随品类 / ON 记库存 / OFF 不记库存 */
  mode: InvMode;
  /** 生效值 */
  managed: boolean;
  /** 品类那一级的生效值 —— 「跟随品类（记库存）」括号里写的就是它 */
  categoryManaged: boolean;
}

/**
 * 挡住「改为不记库存」的在途单据种类。
 * INBOUND 未收货的进货单 · OUTBOUND 未过账的出库单 · TRANSFER 已发出未收货的调拨 ·
 * RESERVATION 线上订单待出库 · COUNT 正在盘的盘点单
 */
export type InvModeBlockerKind = "INBOUND" | "OUTBOUND" | "TRANSFER" | "RESERVATION" | "COUNT";

export interface InvModeBlocker {
  /** 单据种类 */
  kind: InvModeBlockerKind;
  /** 单号。RESERVATION 是订单侧的锁号，界面不展示 */
  docNo: string;
}

export interface InvAffectedGoods {
  /** 商品号 */
  goodsNo: string;
  /** 商品标题 */
  title: string;
  /** 各库位实存合计。只在 NEEDS_CONFIRM 时有意义，其余为 0 */
  onHand: number;
  /** 挡住它的在途单据。只在 BLOCKED 时非空 */
  blockers: InvModeBlocker[];
}

/**
 * 切换的结果。BLOCKED：有在途单据、什么都没改 · NEEDS_CONFIRM：还有库存，带 confirm 再来一次 · DONE：已改
 */
export type InvModeChangeStatus = "DONE" | "BLOCKED" | "NEEDS_CONFIRM";

export interface InvModeChange {
  /** 结果 */
  status: InvModeChangeStatus;
  /** BLOCKED：被拦的商品 · NEEDS_CONFIRM：还有库存的商品 · DONE：生效值变了的商品 */
  goods: InvAffectedGoods[];
}

// ---- 门店库存同步（TDD-商品纳入进销存开关 §18）
//
// 形状逐字对着后端 `StockSyncAppService.SyncState / AlignRow / RuleRow`。

/** 同步状态。NOT_ALIGNED 还没做期初对齐 · ALIGNED 已对齐、未开启 · SYNCING 同步中 */
export type StockSyncStatus = "NOT_ALIGNED" | "ALIGNED" | "SYNCING";

/** 期初对齐方式。MALL 以商城库存为准（调实存）· COUNT 已实地盘点（不调） */
export type StockAlignMode = "MALL" | "COUNT";

export interface StockSyncState {
  /** 门店号 */
  storeNo: string;
  /** 同步状态 */
  state: StockSyncStatus;
  /** 是否在同步 */
  enabled: boolean;
  /** 期初对齐时间（毫秒）；没对齐为 null */
  alignedAt: number | null;
  /** 期初对齐方式；没对齐为 null */
  alignMode: StockAlignMode | null;
}

export interface StockSyncOperationRecord {
  /** Human-facing document number; null or absent for historical unmapped records. */
  documentNo?: string | null;
  /** Identifier of this stock synchronization operation. */
  operationNo: string;
  /** SKU whose stock was synchronized. */
  skuNo: string;
  /** Business reason recorded for the synchronization. */
  reason: string;
  /** Current processing state of the operation. */
  status: StockSyncOperationState;
  /** Applied quantity change or skip details; null before processing finishes. */
  result: { applied: boolean; skipped: string | null; ruleType: string | null; available: number; before: number; after: number } | null;
  /** Time when this operation was last updated. */
  updatedAt: string;
}

/** 对齐清单一行的提示。ENTITY_MULTI_STORE 这件货在商城是全店共用一个数、要先按店设一次库存 · NO_ITEM 进销存里还没有这件货 */
export type StockAlignNote = "ENTITY_MULTI_STORE" | "NO_ITEM";

export interface StockAlignRow {
  /** 商品号 */
  goodsNo: string;
  /** 商品标题 */
  title: string;
  /** SKU 号 */
  skuNo: string;
  /** 规格文字 */
  spec: string | null;
  /** 进销存实存；进销存里没有这件货时为 null */
  onHand: number | null;
  /** 进销存占用（线上订单锁着的） */
  reserved: number | null;
  /** 商城库存总量（含已锁定），与实存同口径 */
  mallStock: number;
  /** 商城已锁定 */
  mallLocked: number;
  /** 实存 − 商城库存；为 null 表示比不了 */
  diff: number | null;
  /** 为什么这一行不参与对齐；正常为 null */
  note: StockAlignNote | null;
}

export interface StockAlignmentBatch {
  /** Human-facing document number; null or absent for historical unmapped records. */
  documentNo?: string | null;
  /** Identifier of this inventory alignment batch. */
  batchNo: string;
  /** Store whose opening inventory is being aligned. */
  storeNo: string;
  /** Whether alignment adopts mall quantities or a physical count. */
  mode: StockAlignMode;
  /** Inventory snapshot version used to guard against stale confirmation. */
  snapshotVersion: string;
  /** Expiry time in milliseconds; null when the preview has no expiry. */
  expiresAt: number | null;
  /** Current preview or execution state of the batch. */
  status: StockAlignmentBatchState;
  /** Number of rows aligned successfully. */
  completed: number;
  /** Number of rows blocked from alignment. */
  blocked: number;
  /** Number of rows waiting for a later operation. */
  waiting: number;
  /** Per-SKU proposed and completed alignment results. */
  rows: Array<{
    skuNo: string; title: string; spec: string | null; beforeQty: number | null; reserved: number | null;
    mallStock: number; mallLocked: number; afterQty: number | null; status: string; operationNo: string; errorCode: string | null;
  }>;
}

/** 线上可售规则的作用范围。STORE 本店默认 · CATEGORY 某个类目 · GOODS 某件商品 */
export type SellRuleScope = "STORE" | "CATEGORY" | "GOODS";

/**
 * 线上可售规则。ALL 全部可售 · RESERVE 给门店留 N 件 · RATIO 放出 P% · CAP 最多放 M 件 · MANUAL 手动 ·
 * INHERIT 跟随上一级（类目 / 商品撤掉覆盖时存这一档）
 */
export type SellRuleType = "ALL" | "RESERVE" | "RATIO" | "CAP" | "MANUAL" | "INHERIT";

export interface SellRule {
  /** 作用范围 */
  scopeType: SellRuleScope;
  /** STORE 时为门店号，其余为类目号 / 商品号 */
  scopeRef: string;
  /** 规则 */
  ruleType: SellRuleType;
  /** RESERVE / CAP / MANUAL 为件数，RATIO 为百分比 */
  param: number;
}

/**
 * 一笔线下卖出（TDD-商品纳入进销存开关 §5.2）。柜台卖掉的货，账上要减。
 *
 * **没有金额**：出库单不带售价，线下卖出只回答「货少了几件」——
 * 线下收银是另一件事，混进来就有了第二个销售真源。
 */
export interface OfflineSaleRow {
  /** 出库单号。撤销时带它回去 */
  docNo: string;
  /** 记这一笔的时间（本地时间，`YYYY-MM-DDTHH:mm:ss`）。列表按天分组、只显示到分 */
  occurredAt: string;
  /** 这一笔合计几件 —— 卖出的口径只有件数 */
  totalQty: number;
  /** 已撤销：原单留着（删单等于账上从没发生过），列表上标出来 */
  revoked: boolean;
  /** 这一笔卖了哪几件货 */
  items: OfflineSaleItem[];
}

export interface OfflineSaleItem {
  /** 商城的 SKU 号 —— 记账时端上传的就是它，进销存那侧再换成物料号 */
  skuNo: string;
  /** 商品名（服务端查了写快照口径的当下值，人读的） */
  title: string;
  /** 规格描述（「10 斤装」）；没有规格时是空串 */
  spec: string;
  /** 这件货卖了几件 */
  qty: number;
}
