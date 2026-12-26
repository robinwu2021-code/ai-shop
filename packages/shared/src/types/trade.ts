// 交易主干：下单、订单、发票、售后
//
// 三端共用的契约镜像，按域切开的一份 —— 口径与切开之前逐字相同，见 `index.ts`。

import type { CategoryType, CurrencyCode, FulfillmentType, TrafficSource } from "./core";
import type { MerchantCapability } from "./merchant";
import type { CouponFunder } from "./marketing";
import type { RecipientSalutation } from "./user";
// FulfillStage 定义在策略层（售后规则矩阵与它同处）；契约类型按名引用，type-only 导入，编译期擦除不成环
import type { FulfillStage } from "../strategies/after-sale";

// ---------------------------------------------------------------- 售后

/**
 * 售后原因。**取值与后端 `/mp/after-sale/reasons` 下发的一致** ——
 * 端上不再自己硬编码一份清单（此前那份少两个、多一个，两边各自漂移，
 * 运营改后端那份端上纹丝不动）。
 *
 * 后端下发的是**码**不是文案：这是三语 App，翻译得留在端上。
 */
export type AfterSaleReason =
  | "NOT_WANTED"
  | "DAMAGED"
  | "MISSING"
  | "WRONG_ITEM"
  | "QUALITY"
  | "EXPIRED"
  | "OTHER";
// ---------------------------------------------------------------- 购物车

export interface CartItem {
  /** 商品单号 */
  goodsNo: string;
  /** SKU 单号。购物车按 SKU 去重，不是按商品 */
  skuNo: string;
  /** 商品标题快照 */
  title: string;
  /** 封面图快照 */
  cover: string;
  /** 规格文案快照 */
  spec: string;
  /** 加购时的单价（最小货币单位）。结算时以服务端最新价为准，不一致会提示 */
  price: number;
  /** 数量 */
  qty: number;
  /** 商品形态 */
  type: CategoryType;
  /** 用户选定的履约方式。跨履约方式的商品结算时会拆单 */
  fulfillment: FulfillmentType;
  /**
   * 所属商家。**后端 `CartItemVO` 一直在发这两个字段，是这里此前没声明**——
   * 于是数据到了端上就被丢掉，购物车只能按履约方式分组，店名一个字都显示不出来。
   *
   * 后果不是「少个标签」：用户从头到尾看到「一单」，提交后拿到的是按商家拆出的
   * N 笔子订单（`ord_sub_order`）。见 TDD-购物车商家可见。
   */
  merchantNo: string;
  /**
   * 商家名。**购物车按它分组** —— 一车东西来自几家店，
   * 结算时会拆成几笔子订单，分组是把这件事提前说清楚（见 TDD-购物车商家可见）。
   */
  merchantName: string;
  /**
   * 失效（已下架 / 已删除）。**为真即不可勾选结算**，端上放进失效区。
   *
   * ⚠️ **这里此前叫 `invalidReason?: string`，而后端从来没有发过那个名字** ——
   * 后端 `CartItemVO` 发的一直是 `invalid: boolean`。同物异名的后果不是「少个字段」：
   * 端上按 `!invalidReason` 判有效，于是**已下架的商品在购物车里完全正常**，
   * 能勾能结算，一直到下单那一刻才被后端拒。
   *
   * <p>不反过来让后端发那句中文原因：那是要显示给用户的话，而这个 app 有三门语言。
   * 端上拿 `invalid` 与 {@link available} 两个事实自己组装本地化文案，
   * i18n 守卫也才管得着它。见 TDD-购物车与下单优化 §3.6。
   */
  invalid?: boolean;
  /**
   * 可售库存。`0` = 售罄。
   *
   * ⚠️ **缺省表示「后端没给」，不是 0** —— 旧版本后端与 mock 都可能不发。
   * 每一处都要按「空 = 不设上限」处理；默认成 0 的后果是整车一件都加不了，
   * 而且只在没带这个字段的环境里才出现。
   */
  available?: number;
  /**
   * 失效原因**码**（不是文案）：`"OFF_SHELF" | "ACTIVITY_ENDED" | "SOLD_OUT"`，可售时缺省。
   *
   * ⚠️ 和上面 `invalidReason?: string` 那段旧坑**不是一回事**：这里是一个**枚举码**，
   * 端上 switch 到 i18n 词条，后端**不发中文**（见 {@link invalid} 注释）。
   * 它是 `invalid`/`available` 之上更细的一层：有它就按它出文案（能分出「活动结束」），
   * 没有（老后端）就回落到 `invalid`/`available` 的两分法。
   */
  invalidReason?: string;
  /**
   * 所属门店（ADR-031：商品只属于一家门店，子单按门店拆）。同主体两家店的货在购物车、
   * 结算页里各成一段，段头显示店名。老数据为空，回落主体。
   */
  storeNo?: string | null;
  /** 所属门店的店名：购物车段头显示它（同主体两家店才分得开）；老数据为空，回落商家名 */
  storeName?: string | null;
  /** 买赠自动带出的赠品件数（不计价） */
  giftQty?: number;
  /** 赠品说明，如「买 2 送 1」 */
  giftLabel?: string;
}
export type OrderStatus =
  | "WAIT_PAY"
  /** 积分原号受理中；此时不能付款，继续核验或显式重新确认。 */
  | "POINTS_PROCESSING"
  /**
   * 等商家当面收款（线下支付）。
   *
   * <p>**与 WAIT_PAY 分开是必须的**：那个的下一步是「去付款页」，
   * 这个的下一步是「见到商家/师傅时把钱给他」——
   * 合成一个的话，端上会给线下单画一个点不动的支付按钮。
   *
   * <p>也没有回到 WAIT_PAY 的边：改主意想线上付要重新下单。
   * 否则「这单收没收到钱」就有了两个真源（商家确认 与 支付回调），
   * 而它们可能同时到达。
   */
  | "WAIT_OFFLINE_PAY"
  /** 已付款，交付方还没行动。库里叫 `WAIT_FULFILL`，同一件事 */
  | "PAID"
  /**
   * 交付方已行动，等交接完成。
   *
   * ⚠️ **这里曾经是 `ARRIVED` 与 `SHIPPED` 两个值** —— 它们不是状态，
   * 是「状态 × 履约方式」的组合冒充状态：库里同为 `FULFILLING`，
   * 只因自提要「去取」、快递要「等着」而被拆成两个。
   *
   * 拆的动机是对的（用户下一步动作不同），做法不可扩展：
   * **每加一种履约就要加一批状态**（服务类差点又加了 `TO_USE`/`TO_SERVE`）。
   *
   * 现在的模型：状态集合封闭，履约集合开放，
   * 展示由 `(状态 × 履约 × 信息)` 决定 —— 见 {@link orderView}
   * 与《订单状态-统一整理》。页签是**谓词**（status + fulfillments），不是状态值。
   */
  | "FULFILLING"
  | "COMPLETED"
  | "CANCELLED"
  | "REFUNDED";

/**
 * 订单预览的返回。**后端返的是完整 OrderVO，这里只声明端上要用的那部分** ——
 * 预览页只关心金额与行，声明全套会让每次后端加字段都得改端上类型。
 */
export interface OrderPreview {
  /** 门店（后端 `OrderVO.store`）。**预览的主单上恒为空** —— 门店在 `subOrders[].store` 上，一组一家店 */
  store?: OrderStore | null;
  /**
   * 试算出来的金额。**页面显示的应付必须等于这里的 payableMinor** ——
   * 端上不要自己再算一遍：优惠叠加顺序（先活动后券）在后端，
   * 两处各算一次必然算出两个数，而用户看到的是「确认页 46.40、付款 51.40」。
   */
  amount: OrderAmount;
  /** 试算出来的订单行，含赠品行（价格 0）。数量与下单后落库的一致 */
  items: OrderItem[];
  /**
   * 按商家拆出来的子单，**带后端为每家配好的自提点**。
   *
   * 买家不再挑自提点：地址决定他在哪，点由后端按
   * 「这家商家承接哪些 ∩ 归属链上 ∩ 离他最近」配出来，属于多个就是多个。
   * 端上据此按**取货点**分组显示 —— 要在付款前说清楚「本单几个取货点」，
   * 等下单响应才知道就晚了，那时钱已经付了。
   *
   * `pickupNo` 为空 = 这家在买家那一带没有可用的点，付款前就要标出来。
   */
  subOrders?: Array<{
    merchantNo?: string;
    merchantName?: string;
    /** 这一组（子单）的门店（ADR-031）。预览按门店分组，同主体两家店是两组 */
    store?: OrderStore | null;
    pickupNo?: string;
    pickupName?: string;
    /**
     * 这个自提点离买家多远（米）。**点是后端按地址配的，买家没得挑** ——
     * 不说距离的话，他要到取货那天才知道有多远。
     *
     * `-1` = 这个点没标坐标（存量点是手填地址建的），**不是 0**：
     * 0 会被显示成「0 米」，那是一句假话。预览之外为空。
     */
    pickupDistanceM?: number | null;
  }>;
  /** 这笔优惠是怎么来的（活动名 / 券名 + 各减了多少）。空 = 没有优惠 */
  discountLines?: DiscountLine[];
  /**
   * 自送超出配送范围的商家名（待办设计 P6）。送得到时为空。
   * 预览不拦、建单才拦：确认页当场给「换地址 / 换配送方式」，不等他点了付款才说送不到。
   */
  outOfRange?: string[] | null;
  /**
   * 下单页的优惠选项与**最省组合**（优惠券全链路梳理 批 2）：每家店命中哪些活动、这次用上的是哪个；
   * 系统把「活动 × 券」一起枚举后建议的组合。顾客没动过就照建议来，动过就不再替他改。
   */
  offers?: CheckoutOffers | null;
  /** 预览恒为空 —— 只有订单详情在已取消 / 已退款时给（见 `Order.returned`） */
  returned?: OrderReturned | null;
  /** 预览恒为空 —— 只有订单详情给（见 `Order.instantRefundEligible`） */
  instantRefundEligible?: boolean | null;
  /**
   * 社区集单的提货日。**预览时恒为空** —— 期是下单那一刻才落定的（截单前后下单会进不同的期），
   * 预览只算钱，不预占期。与 `Order.arriveDate` 同一个后端字段。
   */
  arriveDate?: string | null;
  /** 同上：预览时恒为空。见 `Order.cancellableUntil` */
  cancellableUntil?: number | null;
}
/**
 * 结算页的<b>能力提示</b>：这一车货能不能开票、能用哪些支付方式、额度还够不够。
 *
 * <p>与 {@link OrderPreview} 分开是有意的：preview 回答「多少钱」，
 * 这个回答「付得了吗、票拿得到吗」。
 *
 * <p>三件事一起给，是因为它们的共同后果都是<b>付款那一刻才炸</b>——
 * 小微没有 H5/App 支付方式（混合购物车整单付不了）、小微不能开票
 * （买完才发现补救不了）、额度用尽（通道直接拒收）。
 * 每一条单独看都像偶发故障，放在一起看才是同一件事：
 * 平台放弱主体进来了，而结算页还没告诉买家这意味着什么。
 */
export interface CheckoutCapability {
  /** 一期固定关闭；旧接口缺字段也按关闭处理。 */
  pointsEnabled?: boolean;
  /**
   * 整单可用的支付方式 = <b>各商家支持集合的交集</b>。
   *
   * 交集而非并集：一笔支付覆盖整单，有一家不支持就用不了。
   * <b>空数组 = 这一车货没有任何方式能付</b>，端上要拦在结算页 ——
   * 让他点下去只会得到一个说不清原因的「支付失败」。
   *
   * <b>null = 未配置</b>（一个商家都还没进件完）——端上<b>不要拦</b>。
   * 两者混成空数组的话，一个完全正常的订单会被拦死。
   */
  usablePayMethods: string[] | null;
  /** 车里有商家开不了票。**必须在付款前告诉用户**：买完才发现，平台补救不了 */
  anyNotInvoiceCapable: boolean;
  /** 逐商家的能力，端上据此在对应的商家分组上打标 */
  merchants: MerchantCapability[];
  /**
   * 整单可用的**支付方式**（`PAY_MODE`：ONLINE / OFFLINE）。
   *
   * ⚠️ **与 `usablePayMethods` 是两根轴，别混**：那个是**通道**
   * （WECHAT / ALIPAY / H5…），这个是**线上付还是当面付**。
   * 一笔订单要同时确定两者。
   *
   * 同样取交集（一笔支付覆盖整单）。**ONLINE 永远在里面**，
   * 所以不会是空集，也就不需要 `null` 那一档 —— 与 `usablePayMethods`
   * 的取舍不同，因为那边真的可能「没配过」。
   */
  usablePayModes: string[];
}
export interface OrderItem {
  /** 商品单号 */
  goodsNo: string;
  /** 所属商家 —— 分账与「我买过的商家」都依赖它落在订单行上 */
  merchantNo: string;
  /** SKU 单号 */
  skuNo: string;
  /** 下单时的商品标题**快照**。商品后续改名不影响历史订单 */
  title: string;
  /** 封面图快照 */
  cover: string;
  /** 规格文案快照 */
  spec: string;
  /** 成交单价（最小货币单位）快照。改价不追溯已成交订单 */
  price: number;
  /** 数量 */
  qty: number;
  /** 商品形态 */
  type: CategoryType;
  /** FRESH 且按重计价：下单时的标称重量（克） */
  nominalGram?: number;
  /** 是否已实际称重。称重后按实重产生差价，见 `OrderAmount.weighAdjustMinor` */
  weighed?: boolean;
  /** 赠品行：价格为 0，不参与计价，履约时随单发出 */
  isGift?: boolean;
  /**
   * 这一行最多还能买几件。**只有下单页那一次预览有值**，历史订单为空。
   *
   * 上限只有后端算得准（可售库存按门店覆盖层算），端上手里那份是商品页缓存的旧数；
   * 猜大了提交才报错、猜小了少卖。取「可售库存」与「每人限购还剩几件」的小值（待办设计 P1）。
   */
  maxQty?: number | null;
  /** 是谁挡住了 `maxQty`。到顶时那句话要说对：库存等补货能买，限购补货也没用 */
  limitReason?: LimitReason | null;
  /** 每人限购（只在设了限购且平台开关开着时给） */
  limitPerUser?: number | null;
  /** 该用户已买量（未取消、未退款的单里的件数）。与 `limitPerUser` 同时出现 */
  boughtQty?: number | null;
}
/** 下单页的优惠选项（后端 `OrderVO.Offers`） */
export interface CheckoutOffers {
  /** 有活动可选的那几家店 */
  merchants: MerchantOffers[];
  /** 最省组合里每家店参加哪个活动（或 `ACTIVITY_NONE`） */
  suggestedChoices: ActivityChoice[];
  /** 最省组合用哪张券（用户持有的那张的号）；null = 不用券更省 */
  suggestedCouponNo?: string | null;
  /** 最省组合一共减多少（活动 + 券，不含积分） */
  suggestedDiscountMinor: number;
}
export interface MerchantOffers {
  /** 商家号 */
  merchantNo: string;
  /** 这一组的门店（ADR-031）。选活动按它回传；空 = 老后端，按商家号 */
  storeNo?: string | null;
  /** 店名（一单多家店时，面板里每家店的活动前面写它） */
  merchantName: string;
  /** 这家店命中的活动。金额 = 只参加它时减多少 */
  options: { activityNo: string; name: string; amountMinor: number }[];
  /** 这次预览用上的活动号；`ACTIVITY_NONE` = 顾客选了不参加；空 = 这次没有活动 */
  chosen?: string | null;
}
/** 顾客对某家店活动的选择：活动号，或 `ACTIVITY_NONE`（不参加） */
export interface ActivityChoice {
  /** 商家号 */
  merchantNo: string;
  /** 这一组的门店（ADR-031）；后端先按它认，没有再按商家号 */
  storeNo?: string | null;
  /** 活动号，或 `ACTIVITY_NONE`（这家店不参加活动） */
  activityNo: string;
}
/** 订单关闭后券与积分去了哪（后端 `OrderVO.Returned`） */
export interface OrderReturned {
  /** 这一单用过、现在已回到券包的券名 */
  couponTitle?: string | null;
  /** 退回的抵扣积分（该单 REFUND 流水之和） */
  pointsReturned?: number | null;
  /** 收回的本单赠送积分（该单 CLAWBACK 流水之和） */
  pointsClawedBack?: number | null;
}
/** 与后端 `OrderVO.ItemVO.LIMIT_STOCK / LIMIT_PER_USER` 逐字一致 */
export type LimitReason = "STOCK" | "PER_USER";
/**
 * 一条优惠的来历（TDD-C端优惠依据）。
 *
 * <p>合计在 `amount.discountMinor` 里，这几条只是把它拆开说清楚：
 * 「优惠 −¥10」此前来历不明 —— 活动？券？两者叠加？后端一直知道，只是没下发。
 * **明细是解释不是账**：与合计对不上时以合计为准。
 */
/**
 * 这笔优惠是活动给的还是券给的。
 *
 * **具名而不是内联联合**：内联的枚举对登记表与对账工具都不可见，改名必漏
 * （packages/shared 的枚举登记闸门拦的就是这条）。
 */
export type DiscountKind = "ACTIVITY" | "COUPON";

export interface DiscountLine {
  /** ACTIVITY（活动）/ COUPON（券） */
  kind: DiscountKind;
  /** 给人看的名字：活动名、券名。后端取不到名字时整条不下发，所以这里必有值 */
  name: string;
  /** 这一条减了多少（最小货币单位，正数） */
  amountMinor: number;
  /**
   * 谁出的钱：本店让利 / 平台补贴（批 3）。**只有订单详情给**，预览为空。
   * B 端详情据此写出来 —— 商家对账要知道这 ¥5 是他让的还是平台补的
   */
  funder?: CouponFunder | null;
}

export interface OrderAmount {
  /** 商品小计（最小货币单位），不含运费与优惠 */
  goodsMinor: number;
  /** 运费 */
  freightMinor: number;
  /** 优惠合计（券 + 活动），正数表示减掉多少 */
  discountMinor: number;
  /**
   * 应付。下单前是 `goodsMinor + freightMinor - discountMinor - pointsDeductMinor`；
   * 已建好的单直接是这张单的应收，含服务费与税外加，可能不等于左边几项相加
   */
  payableMinor: number;
  /** 实付。未支付时为 0；称重差价补退后与 payableMinor 可能不等 */
  paidMinor: number;
  /** 称重差价（正=补款 负=退款），仅 FRESH */
  weighAdjustMinor?: number;
  /** 积分抵扣的金额 */
  pointsDeductMinor: number;
  /** 本单使用的积分数 */
  pointsUsed: number;
  /** 本单可获得的积分（订单完成时才真正入账） */
  pointsEarn: number;
  /** 下单时的货币，订单一经创建即锁定，不随用户切市场变化 */
  currency: CurrencyCode;
}
/**
 * 收件人。下单时固化在子订单上，**不是用户当前的地址簿条目**。
 *
 * 三端共用：C 端订单详情、B 端配送/发货、平台端查单。
 */
export interface OrderReceiver {
  /** 收货人姓名。取不到时为空 —— 空就是空，不要回落成「顾客」 */
  name?: string;
  /** 收件人称呼快照；老订单或用户未选择时为空。 */
  salutation?: RecipientSalutation | null;
  /** 脱敏程度由后端定，见 `Order.receiver` 的说明 */
  phone?: string;
  /** 省市区 + 详细，拼好的一行 */
  address?: string;
}
/**
 * 开票申请的状态（ADR-017 §3.4 条件 2）。
 *
 * 本版是**手工开票**：运营在票据系统里开完，回来回填票号。
 * 接票据系统是第二步，届时在 `ISSUED` 之后延长状态机，不改前面的。
 */
export type InvoiceRequestStatus = "REQUESTED" | "ISSUED" | "REJECTED";
/** 抬头类型。单位抬头必须有税号，否则对方入不了账 —— 票开出来等于白开 */
export type InvoiceTitleType = "PERSONAL" | "COMPANY";
/**
 * 开票申请：**平台开给消费者**的销项票。
 *
 * 与结算侧的采购发票（`stl_purchase_invoice`）是两回事：
 * 那是**进项**（供应商开给平台，决定平台能不能列支成本），
 * 这是**销项**（平台开给消费者，决定归集资金模式成不成立）。
 */
export interface InvoiceRequest {
  /** 开票申请号 */
  requestNo: string;
  /** 按**主单**申请，不按子单 —— 消费者眼里那是一次购买，票也该是一张 */
  orderNo: string;
  /** `PERSONAL` 个人 / `COMPANY` 单位。单位抬头必须有税号 */
  titleType: InvoiceTitleType;
  /** 发票抬头 */
  title: string;
  /** 单位抬头必填 */
  taxNo?: string;
  /** 电子票只能发到这里，填错就是开了也收不到 */
  email: string;
  /** 开票金额快照。**不实时读订单** —— 退款会改订单金额，已开的票不会跟着变 */
  amountMinor: number;
  /** 状态 */
  status: InvoiceRequestStatus;
  /** 发票号。开出来之后才有 */
  invoiceNo?: string;
  /** 开票时刻。空 = 还没开 */
  issuedAt?: number;
  /** 驳回原因。不写原因的驳回等于让消费者再猜一遍 */
  rejectReason?: string;
  /** 申请时刻 */
  createdAt?: number;
}
/** 子单的门店（后端 `OrderVO.StoreBrief`） */
export interface OrderStore {
  /** 门店号：同主体两张子单靠它分开（商家号相同） */
  storeNo: string;
  /** 门店名：段头 / 收银台子单列表显示它；取不到为空，回落商家名 */
  storeName?: string | null;
  /** 门店所在市场的时区名（如 `Asia/Taipei`），与商家端 `Store.timeZone` 同义。旧后端不给；市场查不到为空 */
  timeZone?: string | null;
}
export interface Order {
  /** Human order number (OD/OS); historical unmapped rows leave it empty. */
  documentNo?: string | null;
  /** Core main-order summary number (OD), corresponding to payOrderNo; not a Pay attempt number. */
  payDocumentNo?: string | null;
  /** 订单单号 */
  orderNo: string;
  /**
   * 支付单号（主单号）。后端 `OrderVO.payOrderNo` 一直在发，此前没声明。
   * **订单视角**下 orderNo 是子单号、这里是主单号；**支付视角**下两者相等。
   * 按主单寻址的资源（开票）要用它 —— 拿子单号去查必然 NOT_FOUND。
   */
  payOrderNo?: string;
  /** 已确认收款但订单需人工处理；存在时禁止再次付款。 */
  paymentResolution?: PaymentResolution | null;
  /** 这张（子）单由哪家门店卖、哪家门店发（ADR-031）。主单与老数据为空 */
  store?: OrderStore | null;
  /** 订单状态。粗粒度；售后细节见 `afterSale` */
  status: OrderStatus;
  /** 履约方式，下单时锁定 */
  fulfillment: FulfillmentType;
  /** 订单行。含赠品行（`isGift`，价格为 0） */
  items: OrderItem[];
  /** 金额明细 */
  amount: OrderAmount;
  /** 自提码 / 核销码 */
  verifyCode?: string;
  /** PICKUP：自提点单号 */
  pickupNo?: string;
  /** PICKUP：自提点名称快照 */
  pickupName?: string;
  /**
   * PICKUP：这个自提点离买家多远（米）。**只有确认页那一次预览有值**，
   * 历史订单为空 —— 距离是按买家当时的坐标算的，存下来下次看又该变了。
   * `-1` = 点没标坐标，**不是 0**（0 会显示成「0 米」，那是一句假话）。
   */
  pickupDistanceM?: number | null;
  /**
   * 这笔优惠是怎么来的。空 = 没有优惠，或这一单是老模型下的（没有那张账）。
   * 预览与订单详情有值，列表没有 —— 列表一次几十条，逐条回查就是 N+1。
   */
  discountLines?: DiscountLine[];
  /**
   * 已取消 / 已退款时，券与积分的去向（待办设计 P3）。**只在详情、只在这两个状态有值**。
   * 从数据查，不从状态推：每一项有才给，端上有才说 ——
   * 编一句「已为你退回」是在说一句可能不成立的话。
   */
  returned?: OrderReturned | null;
  /** 订单上恒为空 —— 只有预览给（见 `OrderPreview.outOfRange`） */
  outOfRange?: string[] | null;
  /** 订单上恒为空 —— 只有预览给（见 `OrderPreview.offers`） */
  offers?: CheckoutOffers | null;
  /**
   * 现在申请「仅退款」会不会立即退（极速退）。**只在订单详情有值**。
   *
   * 由后端判定：此前端上拿 `TRADE_RULES.instantRefundMaxMinor` 比金额，而那份常量是 ¥50、
   * 后端阈值是 ¥100 —— 差了一倍；常量也表达不了规则里的另两半（总开关、下单 N 小时内）。
   * 于是「会不会秒退」这句话在页面上说的，和在后端做的，从来不是同一个判断。
   */
  instantRefundEligible?: boolean | null;
  /** EXPRESS：快递单号，发货后才有 */
  expressNo?: string;
  /**
   * EXPRESS：快递公司，微信的 `delivery_id`（见 `@shared/utils/express-companies`）。
   *
   * **与 `expressNo` 成对**：微信发货信息录入两者缺一就拒。
   * V344 之前发的存量单是空的 —— 当时根本没收集过。
   */
  expressCompany?: string;
  /**
   * 商家点「开始备货」的时刻（毫秒）。空 = 还没备货。
   *
   * 售后判进度的分水岭之一（售后规则 §2.1）：生鲜备货后，非质量退款从「自由退」
   * 变成「商家确认」。B 端据它在待发货单上显示「开始备货」还是「已备货」。
   */
  preparedAt?: number | null;
  /** APPOINTMENT：预约开始时间戳 */
  appointmentAt?: number;
  /** 下单时间 */
  createdAt: number;
  /** 支付截止时间。超时自动取消，仅 WAIT_PAY 有意义 */
  payDeadlineAt?: number;
  /** 状态流转轨迹，按时间正序。订单详情的进度条据此渲染 */
  timeline: OrderTimelineNode[];
  /** 下单幂等 key。端上生成，重复提交返回同一笔订单而不是新建 */
  idempotencyKey?: string;
  /** 下单人昵称。团长视角（分拣单/核销台）要看得见是谁的单 */
  buyerNickname?: string;
  /**
   * 收件人（下单时的**快照**，自提单没有）。
   *
   * 快照而不是现查地址：买家下完单把地址改成新家，商家看到的就跟着变了，
   * 而货已经按旧地址在路上。
   *
   * ⚠️ **`phone` 的脱敏程度由后端按履约方式决定**：**商家自送与快递都给完整号**
   * （自送要打电话找人、快递要填运单且快递员要联系收件人，2026-10-04 放开快递这一档），
   * 其余履约方式（到店核销 / 预约等）给 `****1234`。
   * 端上**不要自己判**要不要打码 —— 两处规则迟早分叉。
   */
  receiver?: OrderReceiver;
  /** 已评价 */
  reviewed?: boolean;
  /**
   * 客流来源。**决定平台费率档**：商家自带客流建议零佣金 —— 他带来的客户
   * 在别家的消费才是平台的收益（ADR-004 §6）。从店铺码/店铺分享进入即为 MERCHANT_OWNED。
   */
  trafficSource?: TrafficSource;
  /** 参与的团。邻里自提的核销作用域就靠它裁剪（E16） */
  groupNo?: string;
  /** 售后单。订单状态只有粗粒度的 REFUNDING/REFUNDED，细节在这里 */
  afterSale?: AfterSale;
  /**
   * 本单归属的商家。**一单只属于一个商家** —— 购物车跨商家时拆成多笔子订单（E3）。
   * 不拆的话分账无从谈起：一笔钱要分给几家、各分多少，没有承载的单据。
   */
  merchantNo?: string;
  /** 商家名快照 */
  merchantName?: string;
  /**
   * 这次支付一共覆盖几笔子订单。缺省 1。
   *
   * ⚠️ **这里原本是 `payGroupNo?: string`，而那个字段库里、后端 VO 里都不存在** ——
   * 是 mock 里造出来的概念，于是详情页那句「本次支付覆盖多笔订单」永远不出现。
   * 真实模型里这件事由「主单下有几张子单」表达，所以发的是个数不是编号：
   * 端上要判的本来就是「是不是多于一笔」。
   */
  payGroupSize?: number;
  /**
   * **仅支付视角**：这次付款覆盖的各商家订单。订单视角为空。
   *
   * 后端 `OrderVO` 一直在发（同一个结构承担订单/支付两种视角），
   * 端上此前没声明 —— 于是收银台是整条拆单链路里**唯一哑掉的一屏**：
   * 购物车说会拆 2 单、确认页说会拆 2 单、订单详情各自标着商家，
   * 中间付款那一步却只有一个总额。
   */
  subOrders?: Order[];
  /**
   * 社区集单的提货日 YYYY-MM-DD（原型 s37）。非集单单为空 —— 那时提货日就是按履约方式走的那一套。
   */
  arriveDate?: string | null;
  /**
   * 社区集单：**截单时刻**，此前买家可以取消（全额退款），此后不能 —— 商家已按这一期的量去采购。
   * 已截单或已退款时为空：端上只看「有没有」，不必自己再比一次时钟。
   */
  cancellableUntil?: number | null;
  /**
   * 物流轨迹（TDD-圆通物流直连 Y4）。**只有订单详情、快递履约、缓存里有记录时才下发** ——
   * 非快递、未发货、或承运商还没查到（没配凭据 / 轮询还没跑）时不下发，端上显示「暂无轨迹」。
   * 轨迹来自承运商、经缓存，不是平台编的。
   */
  trace?: ShipmentTrace;
  /** B 端提交发货后即时回显；渠道仍在补偿时 pending=true。 */
  logisticsSync?: { status: string; source?: string | null; lastEventAt?: number | null;
    pending: boolean; reason?: string | null } | null;
}

/** 运单状态（与后端 `lgs_waybill` 一致）。EXCEPTION 不是终态——疑难件可能之后又派送成功 */
export type ShipmentStatus =
  | "CREATED"
  | "PICKED_UP"
  | "IN_TRANSIT"
  /** 派件中（含已放到驿站 / 快递柜，见 `ShipmentTrace.atLocker`）。2026-10-09 起（TDD-物流模块 批 3） */
  | "DELIVERING"
  | "DELIVERED"
  | "EXCEPTION"
  /** 已作废：发货撤回、换了单号 */
  | "CANCELLED";

/** 展示渠道（TDD-物流轨迹多渠道）。**端上按它决定怎么渲染，自己不判断该用哪个** —— 判定在后端一处做完 */
export type TraceDisplayMode = "wx-plugin" | "self-map";

/** 城市路线：地图上「出发 / 当前 / 目的」三个标记。取不到时整个为空 */
export interface TraceRoute {
  /** 出发城市名 */
  from?: string | null;
  /** 当前所在城市名 */
  cur?: string | null;
  /** 目的城市名 */
  to?: string | null;
}

/** 物流轨迹（Y4）。`nodes` 按时间倒序（最新在前，页面从上往下读） */
export interface ShipmentTrace {
  /** 运单当前状态（最新一档），用于订单详情顶部的物流状态标签 */
  status: ShipmentStatus;
  /** 轨迹节点，按时间倒序（最新在前，页面从上往下读） */
  nodes: ShipmentTraceNode[];
  /**
   * 这一单用哪个渠道展示。`wx-plugin` → 给一个按钮，点开微信官方物流页；
   * `self-map` → 自己画地图 + 步骤条 + 时间线。缺省按 `self-map`
   */
  displayMode?: TraceDisplayMode;
  /** 微信插件要的 waybillToken，只有 `displayMode === "wx-plugin"` 时才有 */
  displayToken?: string | null;
  /** 城市路线，自建地图用 */
  route?: TraceRoute | null;
  /*
   * 以下只有物流页（GET /mp/order/{no}/trace）给，订单详情里的 trace 没有（TDD-物流模块 批 3）
   */
  /** 承运商码（SF / STO / YTO …） */
  carrier?: string | null;
  /** 运单号 */
  waybillNo?: string | null;
  /** 签收时间（毫秒） */
  signedAt?: number | null;
  /** 已放到驿站或快递柜 —— 取件码在节点原文里，渠道不给结构化的，不自己从文字里抠 */
  atLocker?: boolean;
  /** 最近一次有新进展的时刻（毫秒），显示「X 分钟前更新」用 */
  freshAt?: number | null;
  /** 这个界面的「刷新」能不能真的去问渠道 */
  refreshable?: boolean;
}

/** 物流刷新或订阅回调的渠道更新记录。 */
export interface LogisticsUpdateRecord {
  /** 更新渠道：wx、kuaidi100 等。 */
  source: string;
  /** QUERY 为主动查询，PUSH 为订阅推送。 */
  mode: string;
  /** 更新前的运单状态。 */
  beforeStatus: string | null;
  /** 更新后的运单状态。 */
  afterStatus: string | null;
  /** 本次新增的轨迹节点数。 */
  nodesAdded: number;
  /** 更新结果：ADVANCED、NODES_ADDED、UNCHANGED、NO_RESULT、ERROR、THROTTLED 等。 */
  outcome: string;
  /** 查询结果或最近节点摘要；不含收件人手机号。 */
  detail: string | null;
  /** 更新时间，UTC 毫秒时间戳。 */
  occurredAt: number;
}

/** 商家提交运单前的渠道预检结论。 */
export type ShipPrecheckVerdict = "VALID" | "INVALID" | "UNKNOWN" | "WARNING";

/** 商家提交运单前的渠道预检结果。 */
export interface ShipPrecheck {
  /** 提交前的运单有效性判断。 */
  verdict: ShipPrecheckVerdict;
  /** 给出判断的物流渠道。 */
  source?: string | null;
  /** 查询到的运单状态。 */
  status?: string | null;
  /** 查询时间，UTC 毫秒时间戳。 */
  checkedAt: number;
  /** 需要商家关注的判断说明。 */
  reason?: string | null;
  /** 是否需要商家确认后再发货。 */
  confirmationRequired: boolean;
}

/** 一个轨迹节点。`text` 原样来自承运商；`location` 城市/网点，可能没有 */
export interface ShipmentTraceNode {
  /** 扫描时刻（毫秒时间戳） */
  at: number;
  /** 节点描述，原样来自承运商（如「【深圳市】已揽收」），不翻译 */
  text: string;
  /** 所在城市/网点，承运商没给时省略 */
  location?: string;
  /**
   * 行政区中心纬度 ×1e6，地图用。**不是快件的实时位置** —— 聚合器只给到行政区中心点，
   * 所以地图只能画城市级折线。没解析出行政区的节点没有坐标
   */
  latE6?: number | null;
  /** 行政区中心经度 ×1e6 */
  lngE6?: number | null;
}

/** 商品详情的社区集单块（原型 s26）。不是集单商品时接口返回 null */
export interface GoodsBatch {
  /** 集单活动号 */
  activityNo: string;
  /** 活动名，如「每日鲜果」 */
  activityName: string;
  /** 集单价（分）。与商品详情里的现价一致 —— 现价已经按它算过了 */
  batchPriceMinor: number;
  /** 若此刻下单会落进的那一期的截单时刻（毫秒） */
  cutoffAt: number;
  /** 提货日 YYYY-MM-DD */
  pickupDate: string;
  /** 提货日几点起 HH:mm */
  pickupFrom?: string | null;
  /** 这一期已订份数（已付款且未退） */
  orderedQty: number;
}
export interface OrderTimelineNode {
  /** 流转到的状态 */
  status: OrderStatus;
  /** 展示文案，如「已到货，请到自提点取货」。后端下发已本地化 */
  label: string;
  /** 发生时间 */
  at: number;
}
/**
 * 子单状态（`ord_sub_order.status`）。
 *
 * **与 {@link OrderStatus} 不是同一套**：主单管钱（付没付、退没退），
 * 子单管货（这家商家的这批货履约到哪一步了）。一张主单拆给三家商家时，
 * 三个子单各走各的 —— 把两者合成一个字段，那三家里有一家发了货就说不清了。
 */
export type SubOrderStatus =
  | "WAIT_PAY"
  | "WAIT_FULFILL"
  | "FULFILLING"
  | "COMPLETED"
  | "CANCELLED"
  | "REFUNDED";
// ================================================================ 售后（完整状态机）

/**
 * 售后类型。**仅退款与退货退款的流程根本不同** ——
 * 仅退款同意即退；退货退款必须**先收到货再退款**，否则「退款了货没回来」。
 * 此前两者走同一条路，是售后闭环缺的后半段（B-7.3）。
 */
export type AfterSaleType = "REFUND_ONLY" | "RETURN_REFUND";
/**
 * 售后单状态。**这是后端 `OrdAfterSale` 真实存的取值。**
 *
 * ⚠️ 这里此前是完全另一套：`PENDING`/`AGREED`/`RETURNING`/`RECEIVED`/`DONE`/`DISPUTED`，
 * 与后端**只有 `REJECTED` 一个词重合**。c/b 两端按它判断、按它建 i18n 词条，
 * 于是售后详情页的状态永远落进兜底分支，「填退货单号」按钮永远不出现
 * （它 gate 在一个后端永远不会下发的 `AGREED` 上）。
 *
 * 2026-10-14（TDD-订单状态机 AC9）后端把退货的两段拆成了独立状态：
 * 同意退货 → `WAIT_RETURN`（等寄回），买家填运单 → `RETURNING`（等商家确认收货），
 * 之后才是 `REFUNDING`（钱在路上）。端上不再用「REFUNDING + 有没有运单号」去猜。
 */
/** 退款形式（售后规则 §2.4，AC10）：现金原路退 / 折积分补偿。 */
export type RefundMode = "CASH" | "POINTS";

export type AfterSaleStatus =
  | "APPLIED" // 待商家处理
  | "WAIT_RETURN" // 商家同意退货，等买家寄回
  | "RETURNING" // 买家已寄回，等商家确认收货
  | "REFUNDING" // 退款处理中（钱在路上）
  | "WAIT_RECEIPT" // 仅退款货在途，商家已同意；签收后由商家确认退款（不自动退）
  | "REFUNDED" // 退款完成
  | "REJECTED" // 商家驳回
  | "ARBITRATING" // 用户不服，已上升平台裁决
  | "CLOSED"; // 用户撤销，或超时关闭
/** 支付异常投影，不包含其他门店的现金明细。 */
export interface PaymentResolution {
  /** 处理状态，例如 MANUAL_REQUIRED。 */
  status: string;
  /** 服务端记录的原因码，页面映射为可理解的提示。 */
  reason: string;
  /** 原资金凭据引用。 */
  reference: string;
}
/** 资金执行与库存/优惠恢复是两个独立结果。 */
export interface RefundExecutionProgress {
  /** Persisted protocol version; absent means legacy recovery semantics. */
  closureVersion?: number | null;
  /** Whether order/resource closure is pending or complete. */
  closureStatus?: "LEGACY" | "PENDING" | "DONE" | null;
  /** Cash refund outcome reported by the payment execution. */
  cashStatus?: string | null;
  /** Whether points, coupons and other benefits have been restored. */
  benefitsStatus?: "PENDING" | "SETTLED" | null;
  /** 原退款执行号；恢复仍使用同一执行。 */
  executionNo: string;
  /** 资金流水号，尚未准备时可空。 */
  paymentNo?: string | null;
  /** 执行状态，以后端实际确认结果为准。 */
  status: string;
  /** 当前处理阶段。 */
  phase: string;
  /** 资金执行错误码。 */
  errorCode?: string | null;
  /** 原库存和优惠恢复状态，DONE 表示已恢复。 */
  resourceStatus: string;
  /** 资源恢复失败原因。 */
  resourceErrorCode?: string | null;
  /** 资金成功确认的毫秒时间戳。 */
  succeededAt?: number | null;
  /** 后端计划恢复的毫秒时间戳，不由客户端发起第二笔退款。 */
  nextAttemptAt?: number | null;
}
export interface AfterSale {
  /** Human-facing document number; null or absent for historical unmapped records. */
  documentNo?: string | null;
  /**
   * 售后单号。**售后是独立资源，不是订单上的一个字段** ——
   * 它有自己的生命周期（申请→同意/驳回→寄回→收货→退款），能被取消、能上升平台，
   * 一个订单还可能先后发起多次。挂在订单下用 orderNo 寻址，第二次申请就没法表达了。
   * 后端一开始就是这么建的（/mp/after-sale/{afterSaleNo}/**），这里向它对齐。
   */
  afterSaleNo: string;
  /** 原执行的资金进度和资源恢复结果；旧记录可缺省。 */
  refundExecution?: RefundExecutionProgress | null;
  /**
   * 所属**子订单**号（`SUB…`）。
   *
   * ⚠️ **要关联回订单卡片用的是这个，不是下面的 `orderNo`。**
   * C/B 两端列表里的一行是一张子订单，而 `Order.orderNo` 字段里装的就是子订单号
   * （后端 `OrderVO.orderNo` = `SUB…`）；售后单上的 `orderNo` 却是**主单号**（`SO…`）。
   * 两个字段同名不同物 —— 按 `orderNo` 去 join 一条也匹配不上，
   * 而症状是「售后页签空着」，与它本来要修的 bug 一模一样。
   */
  subOrderNo: string;
  /**
   * 所属**主订单**号（`SO…`）。跨商家下单会拆成多笔子订单，它们共用这一个主单号。
   * 展示「同一次下单」时用它，关联单张订单卡片请用 {@link subOrderNo}。
   */
  orderNo: string;
  /** 售后类型：仅退款 / 退货退款 */
  type: AfterSaleType;
  /** 售后单状态，独立于订单状态流转 */
  status: AfterSaleStatus;
  /** 用户填写的售后原因 */
  reason: string;
  /** 举证图（破损、少件的照片）。是否必填由售后类型决定 */
  images: string[];
  /**
   * 这张售后单要退的钱（分）。**不等于订单金额** ——
   * 一张子订单可以只退其中一件，也可以先后发起多次。
   *
   * <p>后端一直在发（`AfterSaleVO.refundMinor`），只是契约里漏了声明，
   * 于是 B 端售后页拿不到它，只能退而求其次显示**整张子订单的应付**。
   * 单件单品的单子上两个数恰好相等，所以这个错在联调环境里看不出来 ——
   * 直到有人退三件里的一件。
   */
  refundMinor: number;
  /**
   * 极速退：金额在阈值内的仅退款，系统自动通过。
   * **商家只可见不可拒**，所以这类单上不该出现同意/驳回按钮。
   */
  instant?: boolean;
  /** 商家同意/驳回时的说明 */
  merchantReply?: string;
  /**
   * 退款形式：现金 / 积分（售后规则 §2.4，AC10）。商家审核时定，默认现金。
   * 积分形式不退现金、不回冲分账，按核定额折积分补偿。
   */
  refundMode?: RefundMode;
  /** 退款形式为 POINTS 时发放的积分数；现金时为空 */
  refundPoints?: number | null;
  /** 商家核定的退款额（分），部分退款时 < 申请额；未核定为空（= 全额）（AC9） */
  approvedMinor?: number | null;
  /**
   * 申请当时的履约进度快照：未备货/备货中/已出单未揽收/已揽收/已签收。
   * B 端审核弹层显示实况，C 端据它给灰色档提示（AC13/AC15）。
   */
  fulfillStage?: FulfillStage | null;
  /** 是否「待收货后退款」：等价 `status === "WAIT_RECEIPT"`，端上少判一层（AC7） */
  waitReceipt?: boolean;
  /**
   * 买家此刻能否「申请平台介入」。**后端判**：被驳回、在途待签收，或商家超时未处理 / 未确认退货收货。
   * 端上按它显示按钮，不再自己按状态猜（TDD-订单状态机 AC10）。
   */
  canEscalate?: boolean;
  /** 用户寄回的运单号（RETURN_REFUND） */
  returnExpressNo?: string;
  /** 退货验收明细，仅 B 端收货确认使用；件数与品质由商家逐行确认。 */
  returnItems?: { itemId: number; skuNo?: string | null; title: string; requestedQty: number }[];
  /** 退货入库状态，与退款资金状态分开；PENDING/FAILED 需要继续追踪处理。 */
  returnInventoryStatus?: "PENDING" | "COMPLETED" | "FAILED" | "PLATFORM_UPDATED" | "NOT_TRACKED" | null;
  /** 上升平台时用户的申诉理由 */
  disputeReason?: string;
  /** 最后一次状态变更时间。超时自动同意等时效规则以它为基准 */
  updatedAt: number;
  /** 申请时间 */
  createdAt?: number;
  /** 责任方，平台裁决后才有（口径未定） */
  liability?: string;
  /** 售后自己的时间线（申请 → 同意 → 寄回 → 退款），与订单时间线分开 */
  timeline?: { status: string; label: string; at: number }[];
  /**
   * 同意这一笔之后会一并退回什么（待办设计 P2c，**只在商家侧**、待处理、整单最后一笔时给）。
   * 商家券的退回会让他少收一次券核销，所以要在点同意之前看见。
   */
  impact?: RefundImpact | null;
}
/** 整单退款会一并退回的券与积分（后端 `AfterSaleVO.RefundImpact`） */
export interface RefundImpact {
  /** 会一并退回的券名（此刻还占在这一单上的那张）；没用券或退券开关关着时为空 */
  couponTitle?: string | null;
  /** 退回用户的抵扣积分 */
  pointsReturn: number;
  /** 收回用户的赠送积分 */
  pointsRevoke: number;
}

/**
 * 免登录看件视图（TDD-收件人物流触达与分享裂变 §3）。后端 `GET /mp/track?t=<token>` 返回。
 *
 * <p>**这是一份删过的订单详情**：发给收件人的看件链接会被转发、截图，
 * 匿名视图只放物流 + 收货 + 店名 + 商品摘要；核验过收件手机号的视图可追加下单人昵称。
 * 价格与支付信息不下发。
 * 手机号是**掩码**的（后端出 `138****8000`）。
 *
 * <p>令牌无效 / 过期时后端返回 `null`，端上据此显示「链接已失效」。
 */
/**
 * 免登录看件视图（TDD-收件人物流触达与分享裂变 §3）。后端 `GET /mp/track?t=<token>` 返回。
 *
 * <p>**这是一份删过的订单详情**：发给收件人的看件链接会被转发、截图，
 * 所以只放物流 + 收货 + 店名 + 商品摘要 —— 价格、买家身份不下发（后端就不给）。
 * 手机号是**掩码**的（后端出 `138****8000`）。
 *
 * <p>令牌无效 / 过期时后端返回 `null`，端上据此显示「链接已失效」。
 */
export interface TrackView {
  /** Only returned after verifying the recipient's phone; absent from the anonymous H5 view. */
  buyerNickname?: string | null;
  /** 子订单号。 */
  subOrderNo: string;
  /** 契约抽象状态，与订单详情同口径 */
  status: OrderStatus;
  /** 履约方式。 */
  fulfillment: FulfillmentType;
  /** 发货门店名。空 → 退化成「商家」 */
  storeName?: string | null;
  /** 收件人姓名。 */
  receiverName?: string | null;
  /** 看件页使用的订单称呼快照。 */
  receiverSalutation?: "MR" | "MS" | "UNSPECIFIED" | null;
  /** 已掩码，非明文 */
  receiverPhoneMasked?: string | null;
  /** 收件地址。 */
  receiverAddress?: string | null;
  /** 快递公司。 */
  expressCompany?: string | null;
  /** 快递单号。 */
  expressNo?: string | null;
  /** 商品摘要，不含价格。 */
  items: TrackItem[];
  /** 物流轨迹，复用订单详情那套渲染；非快递/无单号时为 null */
  trace?: ShipmentTrace | null;
}

/** 看件页的商品摘要 —— **不含价格**。 */
/** 看件页的商品摘要 —— **不含价格**。 */
export interface TrackItem {
  /** 商品或规格展示标题 */
  title?: string;
  /** 商品封面地址 */
  cover?: string;
  /** 已选规格描述 */
  spec?: string;
  /** 履约商品数量 */
  qty: number;
}
