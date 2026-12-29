/** Order reward processing projection; accepted work is not a posted account credit. */
export type OrderPointsEarningState = "NONE" | "EXPECTED" | "PROCESSING" | "PENDING" | "AVAILABLE" | "RETRYABLE" | "MANUAL" | "SKIPPED" | "RECLAIMED";

/** Lifecycle of the order points hold and its subsequent returns. */
export type OrderPointsRedemptionState = "NONE" | "PROCESSING" | "HELD" | "RELEASED" | "CONSUMED" | "REFUND_PROCESSING" | "RETURNED" | "PARTIALLY_RETURNED";

/** Processing state of the order points refund projection. */
export type OrderPointsRefundState = "NONE" | "PROCESSING" | "MANUAL" | "COMPLETED";

/** StorePointType 的 status 取值域，按服务端契约校验。 */
export type StorePointTypeStatus = "DRAFT" | "ACTIVE" | "DRAINING" | "RETIRED";

/** StorePointAgreement 的 settleMode 取值域，按服务端契约校验。 */
export type StorePointAgreementSettleMode = "PER_ORDER" | "PERIODIC";

// 商家主体：证照与进件、员工与角色、套餐、结算与欠款、跨店汇总
//
// 三端共用的契约镜像，按域切开的一份 —— 口径与切开之前逐字相同，见 `index.ts`。

import type {
  CATEGORY_TYPE,
  SERVICE_SCOPE,
} from "@shared/utils/constants";
import type { CurrencyCode, ServiceScope } from "./core";
import type { PickupFeeMode } from "./fulfillment";
import type { Goods } from "./product";
import type { Review } from "./review";
import type { BusinessMode, Store, StoreRole, StoreState, StoreStatus } from "./store";
import type { AfterSaleStatus, AfterSaleType, Order } from "./trade";

/** Pay ledger views are scoped to the authenticated current store and one points type. */
export interface StorePointType {
  /** Whether new earning is paused; existing accounting obligations still complete. */
  earningPaused?: boolean;
  /** Whether this type is the server-selected default for order rewards. */
  orderDefault?: boolean;
  /** 积分名称 */
  name: string;
  /** 最大抵扣比例，万分比 */
  deductRatioBp: number;
  /** 无活动失效天数 */
  idleDays: number;
  /** 积分类型唯一编码 */
  typeCode: string;
  /** 市场代码 */
  market: string;
  /** ISO 货币代码 */
  currency: string;
  /** 货币最小单位精度 */
  scale: number;
  /** 积分与最小货币单位的换算比例 */
  rate: {
    /** 换算比例中的积分数量 */
    pointsUnit: number;
    /** 换算比例中的最小货币单位数量 */
    minorUnit: number;
  };
  /** 服务端业务状态 */
  status: StorePointTypeStatus;
}
export interface StorePointAccount {
  /** 服务端冻结的账务或准备快照 */
  snapshot: {
    /** 积分类型唯一编码 */
    typeCode: string;
    /** 账本持有人类型 */
    holderType: "STORE";
    /** 账本持有人编号，与持有人类型联合定位 */
    holderNo: string;
    /** 按账本分桶保存的积分余额 */
    buckets: Record<string, number>;
    /** 是否冻结该账户新增使用 */
    frozen: boolean;
    /** 服务端计算的过期时间，Unix 毫秒；无则为空 */
    expireAt: number | null;
    /** 账户失效计划修订号 */
    expiryRevision: number;
    /** 最近有效账务活动时间，Unix 毫秒 */
    lastActiveAt: number;
  };
  /** 账户是否已经创建，未创建不代表查询失败 */
  exists: boolean;
  /** 当前版本号，变更按版本校验 */
  version: number;
}
export interface StorePointEntryPage {
  /** 本页记录 */
  rows: {
    /** 持久记录主键 */
    id: number;
    /** 不可变积分分录编号 */
    entryNo: string;
    /** 原记账凭证编号 */
    voucherNo: string;
    voucherDocumentNo?: string | null;
    direction?: string | null;
    businessRef?: string | null;
    orderNo?: string | null;
    /** 账本持有人类型 */
    holderType: "STORE";
    /** 账本持有人编号，与持有人类型联合定位 */
    holderNo: string;
    /** 积分账本或资金池分桶 */
    bucket: string;
    /** 该分录积分变化，负值表示扣减 */
    deltaPoints: number;
    /** 该分录完成后的积分余额 */
    afterPoints: number;
    /** 服务端事件时间，Unix 毫秒 */
    at: number;
  }[];
  /** 下一页游标 */
  next: number;
  /** 是否还有后续记录 */
  hasMore: boolean;
}

/** Current store's published acceptance terms. */
export interface StorePointTerms {
  /** 当前版本号，变更按版本校验 */
  version: string;
  /** 发布条款的内容摘要 */
  hash: string;
  /** 发布条款正文 */
  text: string;
}
/** Frozen, store-scoped acceptance. Route fields are read-only server snapshots. */
export interface StorePointAgreement {
  /** 门店接受协议编号 */
  agreementNo: string;
  /** 积分类型唯一编码 */
  typeCode: string;
  /** 门店归属主体编号，不作为积分隔离维度 */
  merchantNo: string;
  /** 积分业务隔离的门店编号 */
  storeNo: string;
  /** 签署该门店协议的主体属主 */
  signedBy: string;
  /** 接受的条款版本 */
  termsVersion: string;
  /** 接受条款的内容摘要 */
  termsHash: string;
  /** 接受时冻结的条款正文 */
  termsText: string;
  /** 门店按单或按期结算方式 */
  settleMode: StorePointAgreementSettleMode;
  /** 冻结的直连或归集资金路径 */
  path: FundsMode;
  /** 冻结的支付通道编码 */
  channel: string;
  /** 冻结的收款账户版本 */
  accountVersion: string;
  /** 服务端处理状态 */
  state: string;
}
export interface StorePointSignRequest {
  /** 积分类型唯一编码 */
  typeCode: string;
  /** 接受的条款版本 */
  termsVersion: string;
  /** 接受条款的内容摘要 */
  termsHash: string;
  /** 门店按单或按期结算方式 */
  settleMode: StorePointAgreementSettleMode;
  /** 冻结的支付通道编码 */
  channel: string;
}

// ---------------------------------------------------------------- 商家
//
// 数据模型从一开始就按**多商家**建：merchantNo 贯穿商品/订单/评价/结算。
// 一期平台方是唯一入驻方，所有数据都挂在它名下 —— 二期开放第三方入驻是配置变更，不是重构。
// 形态与拆分时机见 docs/technical/ADR/ADR-001。

/**
 * 商家主体类型 —— **权威口径取通道侧**（ADR-010）。
 *
 * 主体类型的唯一硬约束来自支付通道：能不能进件、要什么资质、钱打到个人还是对公。
 * 展示名反而可以随便改。让权威贴着约束走，映射就只需要一个方向。
 *
 * 规则（要不要执照、受不受行业白名单限制、结算账户形态）在
 * `sys_merchant_subject` 表里，随通道调整；**这里只管取值域**。
 * 端上取 `GET /common/master-data`，不要在页面里写死。
 *
 * <p><b>不叫 `SubjectType`</b>：那个名字在平台端已经是**风控主体**
 * （DEVICE/MERCHANT/USER）。两个不同的概念同名，读代码的人迟早会把
 * 一个当成另一个 —— 类型对齐守卫正是为此存在的。
 */
/**
 * 资金路径：**钱先进谁的账户**。与 `mch_entity.funds_mode` 同值。
 *
 * ⚠️ **与「经营模式」（谁是销售主体）正交，不要合并** ——
 * 合成一个枚举后，「直连 + 自营」（钱进商家户却说平台是卖方）
 * 这种非法组合在类型上就是可表达的（同 ADR-013 教训）。
 *
 * 结算侧「要不要给积分补差」判的是**这一个**：
 * 钱在商家二级户才需要补进去，钱在平台户是平台自己少收。
 */
export type FundsMode = "AGGREGATED" | "DIRECT";
export type MerchantSubject = "NATURAL_PERSON" | "INDIVIDUAL" | "ENTERPRISE";
/**
 * 经营资格（轴①，法定）：**决定能不能交易**，与通道无关。
 *
 * - `REGISTERED` 已办市场主体登记（有营业执照）
 * - `EXEMPT` 依法免登记（电商法 §10 四类情形）—— **是合法经营者，不是无资质**
 * - `UNREGISTERED` 应登记而未登记 —— 违法经营，平台不得提供交易能力
 */
export type BizQualification = "REGISTERED" | "EXEMPT" | "UNREGISTERED";
/**
 * 免登记情形（电商法 §10）。
 *
 * ⚠️ **只有 `PETTY` 受 10 万元/年 约束**，其余三类无金额上限 ——
 * 农户卖 50 万自产柿饼仍然免登记。四类混起来监控会误伤前三类。
 */
export type ExemptType = "AGRI" | "HANDCRAFT" | "SERVICE" | "PETTY";
/**
 * @deprecated 用 {@link MerchantSubject}。旧取值 `PLATFORM/COMPANY/INDIVIDUAL` 已废弃 ——
 * 其中 `PLATFORM`（平台自营）**不是一种主体类型**：平台自营的主体也是个企业，
 * 「自营」是归属标记，混进主体枚举里让这一列同时承担了两件事。
 * 一期没有真实的自营商家，暂不为它单开字段。
 */
export type MerchantType = MerchantSubject;
/** 商品卡/详情上挂的商家简要信息 */
export interface MerchantBrief {
  /** 收藏列表的实际门店号，主体编号仍为 merchantNo。 */
  storeNo?: string;
  /** 商家单号。贯穿商品/订单/评价/结算，是多商家模型的主线（ADR-001） */
  merchantNo: string;
  /**
   * 这单是不是**平台自营**（销售主体是平台）。
   *
   * **必须显示出来 —— 电商法 §37 要求平台以显著方式区分标记自营业务，
   * 不得误导消费者。这是法定义务，不是产品选择。**
   *
   * 而它同时是资金模式合法性的一部分：归集路径下平台是销售主体，
   * 页面上却让消费者以为在跟商家交易，四流就不一致了（ADR-017 §3.4）。
   *
   * ⚠️ 自营时**商家信息照常展示**（供货商、产地、门店、评分）——
   * 要禁的是把销售方指给商家的**表述**，不是商家信息本身。
   * 见 `packages/shared/tests/seller-statement.test.ts` 的禁用词表。
   */
  selfOperated?: boolean;
  /** 店铺名 */
  name: string;
  /** 店铺 logo URL */
  logo: string;
  /** 综合评分，0–5，保留一位小数。**0 分要配合 `ratingCount` 一起看** */
  rating: number;
  /**
   * 计入评分的评价条数。
   *
   * **没有它就分不清「0 分」和「还没人评过」** —— 而这两件事对买家是相反的信号：
   * 一家 0 分的店是被人打差评打出来的，一家没人评过的店只是新开的。
   * 端上按 `ratingCount === 0` 显示「暂无评价」，不要显示 0 颗星。
   */
  ratingCount: number;
  /** 是否通过资质认证 */
  verified: boolean;
  /** 选定报价后不履约的次数。>0 会在报价卡上公示 —— 事后信用替代事前审核 */
  breachCount: number;
}
/** 消费过的商家（「我买过的」列表用） */
export interface VisitedMerchant extends Merchant {
  /** 在该商家的下单次数 */
  orderCount: number;
  /** 最近一次下单时间 */
  lastOrderAt: number;
}
export interface Merchant extends MerchantBrief {
  /** 商家类型：平台自营 / 企业 / 个体 */
  type: MerchantType;
  /** 店铺简介 */
  desc: string;
  /**
   * 经营范围 —— 邻里购物的核心约束：**商家是有服务半径的**。
   * 隔壁区的生鲜店对我没有意义，它送不到我的自提点。见 SERVICE_SCOPE。
   */
  serviceScope: ServiceScope;
  /** 覆盖哪些社区。**仅 scope=COMMUNITY 时有意义**，其余情况忽略 */
  serviceCommunityNos: string[];
  /** 覆盖哪个城市。**仅 scope=CITY 时有意义** */
  serviceCityCode?: string;
  /** 距当前社区的距离（米）。由服务端按用户当前社区算好下发，端上不自己算 */
  distance?: number;
  /** 累计订单量（评分权重之一） */
  salesCount: number;
  /** 参与评分的评价条数 */
  ratingCount: number;
  /** 在售商品数 */
  goodsCount: number;
  /**
   * 多少人收藏了这家店。**0 时端上不显示** ——
   * 收藏功能上线至今线上 0 行，显示「0 人收藏」等于自曝冷启动
   * （与不显示成交数同一个取向，TDD-C 端裂变与商家招募 §8.2 批 2）。
   */
  favoriteCount?: number;
  /** 店铺地址。纯线上商家可能没有 */
  address?: string;
  /** 营业时间文案 */
  openHours?: string;
  /** 入驻时间 */
  /** 入驻时间 */
  joinedAt: number;
  /** 店铺标签，如「生鲜」「次日达」。展示用，不参与筛选 */
  tags: string[];
  /** 分维度评分：商品/服务/时效 */
  scores: { goods: number; service: number; speed: number };
}
// ---------------------------------------------------------------- 订单


/* ────────────────────────────────────────────────────────────────────────────
 * 以下这些类型此前都是**内联在 interface 里的字面量联合** —— 值是对的，
 * 但没有单一声明处：对账工具扫不到、别处要用只能再抄一遍、改名时必漏。
 * `CATEGORY_TYPE` 出事前正是这个状态。
 *
 * 具名化的过程本身就暴露了三对**异名同义**（都是内联时看不见的）：
 *   · `feeMode` 与 ops-web 的 `PickupFeeMode` 同值
 *   · `subjectType`（风控）与 ops-web 的 `SubjectType` 同值
 *   · `type: "REFUND_ONLY" | "RETURN_REFUND"` 就是已有的 `AfterSaleType`
 * ──────────────────────────────────────────────────────────────────────────── */

/** 结算账户形态。个人 openid 收款 / 对公商户号收款（ADR-002 §5） */
export type SettleAccountType = "PERSONAL_BANK_CARD" | "MERCHANT_ID";
/**
 * 支付**进件**状态（`MerchantPayment.applyStatus`）。
 *
 * ⚠️ 此前叫 `ApplyStatus`，与入驻审核的 `ApplyStatus` 同名不同义 ——
 * `ACTIVE`/`FROZEN` 两个值就是证据：审核不会有这两个态。
 *
 * `PENDING_ACTIVATION`：支付侧渠道账户待开通（渠道未对接或账户未核验，TDD-门店代码与商户渠道展示 C2）。
 */
export type PaymentApplyStatus = "NONE" | "APPLYING" | "ACTIVE" | "REJECTED" | "FROZEN" | "PENDING_ACTIVATION";
/**
 * 增值包订阅状态。
 *
 * `GRACE`（宽限期，7 天）**能力全保留** —— 到期当天就压店的话，
 * 一次忘记续费等于让他的店在客户面前消失，而他往往正在门店里忙。
 */
export type PlanStatus = "ACTIVE" | "GRACE" | "EXPIRED";
/** 员工账号状态 */
export type StaffStatus = "ACTIVE" | "DISABLED";
/**
 * 门店角色（B 端）。**一人一店可持有多个**，权限取并集。
 *
 * 分界线画在「出错的后果」上，而不是功能重要性 ——
 * 履约被拆成三种活，因为它们面对的对象不同：分拣对货、核销对顾客、发货对收件人。
 * 拆开之后理货员与配送员才装得下。判断依据见
 * `docs/requirements/三端角色权限功能对齐清单.md` §4。
 *
 * ⚠️ `CS` 与运营端的 `Role.CS` **同名不同义**：这个是商家自己雇的客服（只管自己店），
 * 那个是平台客服（跨商家、能仲裁）。
 *
 * 老板不在这里 —— 他是 `isOwner`，不需要逐店授权。
 */
export type StaffRole =
  | "MANAGER" // 店长：除结算与员工管理外的经营权限
  | "CLERK" // 店员：收银台 —— 核销、到货分拣、发货、改库存
  | "PICKER" // 理货员：只到货分拣，不核销（那要面对顾客）、不看金额
  | "COURIER" // 配送员：只自送，看不到金额与全店订单
  | "CS"; // 线上客服：回评价、处理售后、看单。不碰货、不碰钱
/**
 * 我在**当前门店**能做什么（`GET /biz/context`）。B 端每次会话恢复与切门店后都要重取。
 *
 * @property merchantNo 我所属的主体
 * @property currentStoreNo 当前门店。切门店由 `X-Store-No` 决定，不是本地推的
 * @property owner 是否主体属主。属主的 `perms` 是 `["*"]`
 * @property storeNos 我能碰数据的门店。老板是主体全部，员工只有被授权的那几家
 * @property pickupNos 我能核销的自提点，按门店算出来
 * @property groupNos 我发起的团
 * @property staffRoles 我在当前门店持有的角色，**只用于展示**。判权一律看 perms。
 *   比 {@link StaffRole} 多一个 `OWNER`：那个类型是「可以授予的角色」（授权面板用），
 *   而属主的身份不来自逐店授权，是 `mch_account.is_owner`。同名不同集合，
 *   混用的表现是授权面板里冒出一个点了会报错的「老板」选项
 * @property perms 当前门店上的权限码并集。空数组 = 这家店没给我任何角色 = 零权限
 */
export interface BizScope {
  /** 当前用户所属的商家主体 */
  merchantNo: string;
  /**
   * 当前选中的门店。
   *
   * **切门店后要重新拉这个接口** —— 角色跟着门店走：同一个人可能在 A 店是店长、
   * B 店是店员，权限跟着变。不重拉的话，界面按上一家店的权限渲染。
   */
  currentStoreNo: string;
  /** 是不是老板（主体所有者）。老板不受门店角色限制 */
  owner: boolean;
  /** 我能管哪些门店。空 = 只能看当前这家 */
  storeNos: string[];
  /** 我能核销哪些自提点 */
  pickupNos: string[];
  /** 我发起了哪些团。**第三个作用域**，与门店 / 自提点正交 */
  groupNos: string[];
  /** 我在**当前门店**持有的角色（可多个）。老板恒为 `["OWNER"]` */
  staffRoles: (StaffRole | "OWNER")[];
  /** 当前门店角色码对应的商家自定义名称，仅供展示，鉴权使用 perms。 */
  staffRoleNames?: Record<string, string>;
  /**
   * 主体已获批的经营类目码（如 `["FRESH_VEG"]`）。
   *
   * **与门店货架是两件事**：这是平台批的证（能不能卖这一类），
   * 货架是商家自己摆的（店里怎么摆）。
   */
  categoryCodes?: string[];
  /** 登录用户号（手持 POS 统一登录，TDD-POS统一登录与角色权限 S-3） */
  userNo?: string;
  /** 员工号 = `mch_account_no`；属主也有。刷卡收款、退款、店长授权里的操作人都是它 */
  staffNo?: string;
  /** 显示名：员工姓名，取不到时用手机或邮箱 */
  displayName?: string;
  /** 工号（商家自定）；没设时为 null */
  employeeCode?: string | null;
  /** 本主体是否开了收银 PIN（S-3b）；关着时 PIN 可以设但不用于锁屏 */
  pinEnabled?: boolean;
  /** 当前门店的门店代码（8 位，员工门店代码登录用；19 号方案 A5） */
  loginCode?: string | null;
  /** 当前服务随包交付的业务模块，仅用于裁剪入口。旧服务可能不返回此字段。 */
  businessModules?: string[];
  /**
   * 平台开关里与商家侧有关的那几个（后端 `/biz/context` 下发）。
   *
   * <p>`categoryGate`：类目资质校验**是否真的拦人**。
   *
   * <p>此前这是 `b-app/src/shared/flags.ts` 里的编译期常量，运营改一次开关要重新
   * 打包发版；更糟的是它与后端那份不同步时，症状是「点不动一个其实能按的按钮」
   * 或者「点下去吃一句说不清缘由的报错」—— 两种都难查，因为界面与后端各自看起来都对。
   *
   * <p>取不到时按 **false（不拦）** 处理：与后端默认值一致，且宁可放行也不要
   * 凭一个拿不到的开关把商家挡在门外。
   */
  switches?: Record<string, boolean>;
  /**
   * 这些角色合起来的权限码，**已取并集**（老板是 `["*"]`）。
   *
   * 端上照它裁剪入口，**不要自己按角色再推一遍** —— 两处各推一次迟早分岔，
   * 而分岔的表现是「看得见但点了报错」。
   */
  perms: string[];
  /**
   * 当前登录号（店主是 C 端用户号，手机号登录的店员是店员账号号）。
   * 判断收款记录是不是「我记的」用 `staffNo`，不要用它：`recordedBy`、`history[].by` 记的是员工号，
   * 店主的登录号与员工号不同。
   */
  actorNo?: string;
}
/**
 * 结算流水状态。**与后端 `StlBill` 逐字一致**。
 *
 * > 2026-08-11 收敛：这里此前是 `PENDING/PARTIAL/DONE/EXPIRED` —— 一套后端从来没有过的词，
 * > 描述的是「周期账单」而不是「按子单的分账流水」。内联时对所有工具不可见，
 * > 具名化之后才暴露出来（见 enum-registry 里这条的 note）。
 *
 * - `PENDING` 待分账 · `SPLITTING` 分账中
 * - `SPLIT` **指令已发出，等通道确认** · `SPLIT_CONFIRMED` **已到账**（终态）
 * - `RETRYING` 失败重试中 · `MANUAL` 转人工（重试用尽，**不会自动再动钱**）
 * - `REVERSED` 已回退（退款前必须先回退分账）
 * - `OFFLINE_SETTLED` 当面收款，不走分账（钱从没进过平台）
 * - 自营轨道：`PENDING_RECON` 待对账 · `CONFIRMED` 已确认应付 · `PAID` 已付款（自营终态）
 *
 * ⚠️ **两条轨道互不相通**：第三方的单不会走到 `PAID`，自营的单不会走到 `SPLIT` ——
 * 它们的钱根本不是同一条路径下去的。此前 shared 这份漏了自营那三个值，
 * 于是 b-app 判 `status === "PAID"` 时类型说「不可能」，而后端一直在下发。
 *
 * ⚠️ **`SPLIT` 曾经同时表示「指令已发出」与「钱已到」**，而底下调的是桩实现 ——
 * 账面显示已分账而一分钱没动。2026-08-26 拆开：`SPLIT` 退回「已发出」，
 * 到账另立 `SPLIT_CONFIRMED`，且**只能由通道回执产生**。
 * 端上措辞跟着改：`SPLIT` 不能再叫「已结算」——
 * 商家拿它去对银行流水，对不上就来找客服，而客服看到的状态也是同一个词。
 */
export type SettleBillStatus =
  | "PENDING"
  | "SPLITTING"
  | "SPLIT"
  | "SPLIT_CONFIRMED"
  | "OFFLINE_SETTLED"
  | "PENDING_RECON"
  | "CONFIRMED"
  | "PAID"
  | "RETRYING"
  | "MANUAL"
  | "REVERSED";
/**
 * 入驻申请的审核状态。与库 `mch_entity_apply.status` 逐字一致。
 * ⚠️ 与 {@link MerchantStatus}（B 端「我能不能干活」的合并视图）不是一回事。
 */
export type MerchantApplyReviewStatus = "PENDING" | "REVIEWING" | "APPROVED" | "REJECTED";
/**
 * 订单状态。**这是后端真实下发的取值**，不是端上想象的流程。
 *
 * ⚠️ 曾经这里还有一个 `PREPARING`（备货中）—— 那是 mock 里多出来的一步，
 * 后端从付款直接到 `PAID`（待发货），没有独立的备货态。
 * 端上按一个后端永远不会给的值去筛，筛出来的就是空列表，而且不报错。
 *
 * ⚠️ 也曾有一个 `REFUNDING` —— 那是**售后单**的状态（{@link AfterSaleStatus}），
 * 不是订单的。订单只会到 `REFUNDED`。这个混淆的代价是两端的「售后」页签：
 * 它们按 `order.status === "REFUNDING"` 筛，而后端从不下发，
 * **b 端「售后中」页签与工作台售后待办数因此恒为空 / 恒为 0**。
 *
 * 一个订单可以「已完成」的同时挂着一张处理中的售后单 —— 两者并存，
 * 做成互斥的状态就必须二选一，而那是表达不了的。售后要从 `/mp/after-sale`
 * 与 `/biz/after-sale` 单独查。
 */
/**
 * 门店的预约时段与名额。
 *
 * **归属是门店不是商品**：能同时上几单取决于这家店有几个师傅，
 * 与卖的是保洁还是维修无关。
 *
 * `remaining` 是**派生值**（capacity - booked），后端算好下发 ——
 * 端上自己减的话就成了第三个可能与前两个对不上的数。
 *
 * ⚠️ 列表只是**那一刻**的快照，不是承诺：真正的判定在下单那条带条件的
 * UPDATE 里。两个人同时看到同一个「剩 1」，只有一个抢得到。
 */
/**
 * 商家收入按状态汇总。
 *
 * ⚠️ **四个数是四种状态，不是四个口袋** —— 它们加起来等于全部结算单。
 * 结算页此前只显示一个「商家实得」，读起来像已到手：商家拿它去对银行流水，
 * 对不上就来找客服，而客服看到的状态也只有一个词。
 */
export interface IncomeSummary {
  /** 已到账：通道回执确认过的 */
  receivedMinor: number;
  /** 已发起、等通道确认。**此前它混在「已到账」里**，而底下是桩 */
  inFlightMinor: number;
  /** 待结算 */
  pendingMinor: number;
  /** 当面收款：**他早就拿到了**，无需结算 */
  offlineMinor: number;
  /** 在途的结算单数。金额之外还要给条数 —— 一笔大的和十笔小的，商家的处理方式不同 */
  inFlightCount: number;
  /** 最早一笔在途的发起时刻。**「卡了多久」是商家真正想问的** */
  oldestInFlightAt?: number | null;
}
/**
 * 每日流水的一天（TDD-供应商结算与双轨资金 §3.3）。
 *
 * ⚠️ **与 {@link IncomeSummary} 是两个维度**：那四个数按状态分（钱在哪一档），
 * 这里按天分（哪天挣的）。同一批结算单，两种切法 ——
 * 所以两处的合计必须相等，不等就是有一侧的口径动过。
 */
export interface DailyFlow {
  /** yyyy-MM-dd */
  day: string;
  /** 成交额（分）。与结算单同口径 —— **不含运费**，运费单列（见 SettleBill.grossMinor） */
  grossMinor: number;
  /**
   * 退掉的（正数）。**来源与其余几列不同**：结算单上没有退款列，
   * 退款走的是回退单，所以它不冲减当天的成交额与净额 ——
   * 被退的那笔在它自己成交的那天已经记过。
   */
  refundMinor: number;
  /**
   * 平台佣金。**页面必须说出来** —— 它通常是扣款里最大的一项，
   * 而「商家问『这个月我的钱少在哪』只剩这张表能答」。
   * 契约从一开始就有这一列，端上此前零引用（TDD-B 端每日流水补齐与按天明细 §1）。
   */
  commissionMinor: number;
  /** 履约服务费。同上 —— 与佣金一起，是那句「少在哪」的另一半答案 */
  serviceFeeMinor: number;
  /**
   * 这一天被扣掉的实付快递费（分）。**只有平台代寄的才有** ——
   * 商家自寄是他自付，平台没垫钱也没扣。
   *
   * 提现入口撤掉之后（ADR-011 §6），商家问「这个月我的钱少在哪」只剩这张表能答。
   * 而快递费恰好是**他自己能改小的那一笔**（把商品重量填准），不说等于不让他改。
   */
  freightCostMinor: number;
  /** 商家净额。**不含 refund**，已扣掉 freightCostMinor */
  netMinor: number;
  /** 当天笔数。只给金额看不出「一笔大的还是很多笔」 */
  billCount: number;
}

/** 每日流水一页。`days` 按天倒序，**没有流水的那天不占一行** */
export interface DailyFlowPage {
  /** 按天倒序（最近的在前）。**没有流水的那天不占一行** —— 补零会让一屏里大半是空行 */
  days: DailyFlow[];
  /**
   * 没有成交日的存量单合计（早期数据 `accrued_at` 为空）。
   * **它们一天都归不进去，而悄悄丢掉等于让钱凭空消失** —— 页面要把这一行说出来，
   * 否则商家把每日流水加起来会发现对不上总览。
   */
  undatedMinor: number;
  /** 这样的单有几张 */
  undatedCount: number;
}

export interface MerchantCapability {
  /** 商家单号 */
  merchantNo: string;
  /** 这一组的门店（ADR-031：子单按门店拆）；空 = 老后端 */
  storeNo?: string | null;
  /** 商家名，展示用 */
  merchantName: string;
  /** 能否开票 */
  invoiceCapable: boolean;
  /** 该商家支持的支付方式；**空 = 未配置**（进件还没走完），不是「一种都不支持」 */
  payMethods: string[];
  /** 本期收款额度已用尽 —— 这家的货现在下不了单 */
  quotaExhausted: boolean;
  /** 加上本车这些货会超额 —— 还没用尽，但这一单过不去 */
  quotaWouldExceed: boolean;
  /**
   * 自送圆心的纬度（门店坐标，gcj02 ×1e6）。**可能为 null** —— 门店没在地图上标过点。
   *
   * 这三个字段是给结算页把**送不到的地址置灰**用的。端上判的口径必须与后端
   * `requireWithinDeliveryRadius` 完全一致，**包括三条放行**
   * （地址没坐标 / 门店没坐标 / 半径 ≤ 0）：端上比后端严，
   * 会把本来下得成的单挡在门外，而那种单用户永远查不出为什么下不了。
   */
  deliveryLatE6?: number | null;
  /** 自送圆心的经度（gcj02 ×1e6）。与纬度同生共死：一个为 null 就当没标过点 */
  deliveryLngE6?: number | null;
  /** 自送半径（米）。**null 或 ≤ 0 都表示「不限距离」**，一律放行 */
  deliveryRadiusM?: number | null;
}
// ================================================================ B 端（商家端）
// 说明：B 端复用 C 端的 Goods / Order / Review / Merchant 等主类型，
// 只在此追加「经营侧独有」的类型。两端共享同一份定义，避免契约漂移。

/**
 * 商家在 B 端的**综合状态**：既要表达「还没入驻成功」，也要表达「已经在经营」。
 *
 * ⚠️ 它是一个**展示用的合并视图**，底下是两条互不相干的生命周期：
 *   · 审核（`MerchantApplyStatus`）—— 商家还不存在时的事，归 `usr_merchant_apply`
 *   · 经营（ACTIVE / SUSPENDED）—— 商家已存在之后的事，归 `usr_merchant.status`
 *
 * B 端首页要在一个地方回答「我现在能不能做生意」，所以合并；
 * 但**库里绝不能合并** —— 一旦合并，「驳回一份申请」和「封禁一家店」就共用取值，
 * 而这两件事的操作人、审计口径、可逆性全都不同。
 */
export type MerchantStatus =
  | "NONE" // 未申请
  | "APPLYING" // 已提交，待审核（对应申请单 PENDING）
  | "REVIEWING" // 已受理，客服正在看 —— 让商家知道「有人在看」
  | "REJECTED" // 驳回，可补料重提
  | "PENDING_LICENSE" // 无证照先开店：能干活，但还不能开张营业（买家看不到）
  | "ACTIVE" // 正常经营
  | "SUSPENDED"; // 被封禁或被冻结 —— 见下方「为什么没有 FROZEN」
/*
 * **PENDING_LICENSE 与 SUSPENDED 的区别不是程度，是方向。**
 *
 * 被封的店「不能干活」；待补证照的店「能干活但不能开张」—— 他要进经营台
 * 录商品、配范围、加员工，把准备工作做完，只是买家还看不到他。
 * 所以它不能像 FROZEN 那样折叠进 SUSPENDED：折叠了 b-app 会按停业渲染整个工作台。
 *
 * ⚠️ 它也**不是 NONE**：那句「还没有开店 · 去入驻」对一个已经建好店、
 * 录了几十件商品的人来说，是在说他做的事不存在。
 */

/*
 * **为什么这里没有 FROZEN**（库里 mch_entity.status 是 ACTIVE/SUSPENDED/FROZEN）：
 * 后端在下发这一层就把 FROZEN 折叠进了 SUSPENDED（BizMerchantController.bizStatus），
 * 因为冻结与封禁对「我现在能不能干活」的答案一样。
 *
 * 补一个 FROZEN 进来是错的 —— 它永远不会被下发，只会变成一个筛不出东西的死分支。
 * 映射有测试：backend/.../portal/biz/MerchantStatusMappingTest.java
 */



/** 商家分层。为「流量起来后引入大商家」预留，一期只用 SMALL（ADR-004 §7） */
export type MerchantTier = "SMALL" | "MEDIUM" | "LARGE";
/** 登录后的商家会话 */
/** 正式认证接口选择的身份，与门店授权角色分别保存。 */
export interface MerchantSessionIdentity {
  /** 身份业务编号 */
  identityNo: string;
  /** 身份类别，取服务端当前协议值 */
  type: string;
  /** 所属商家编号 */
  merchantNo: string;
  /** 所属商家展示名 */
  merchantName: string;
  /** 该身份能访问的经营实体数 */
  entityCount: number;
  /** 身份角色展示码 */
  role: string;
  /** 授予该身份的角色码集合 */
  roleCodes: string[];
  /** 该身份能访问的门店数 */
  storeCount: number;
}

export interface MerchantProfile {
  /** 经营行业代码；旧档案未填写时为空 */
  industry?: string | null;
  /** 商家介绍；旧档案未填写时为空 */
  description?: string | null;
  /** 当前会话选中的门店，没有可进入门店时为空 */
  currentStoreNo?: string | null;
  /** 登录账号标识，支持手机或邮箱 */
  account?: string | null;
  /** 会话主体类别（USR个人账号 / MCH商家身份） */
  subjectKind?: string | null;
  /** 当前选中的登录身份；账号尚未进入商家身份时为空 */
  currentIdentity?: MerchantSessionIdentity | null;
  /** 账号用户编号，用于跨身份保留个人设置 */
  userNo?: string | null;
  /** 商家单号 */
  merchantNo: string;
  /** 店铺名 */
  name: string;
  /** 店铺 logo */
  logo: string;
  /** 入驻审核状态。非 ACTIVE 时 B 端只能看到入驻流程页 */
  status: MerchantStatus;
  /** 主体类型 */
  subject: MerchantSubject;
  /** 商家分层。一期恒为 SMALL */
  tier: MerchantTier;
  /** 登录手机号，也是商家账号的主标识 */
  phone: string;
  /** 当前登录账号的显示名（用户名）。空=没设过，端上显示「未设置」 */
  displayName?: string;
  /** 是否承接自提点 —— 决定 B 端是否出现「履约台」入口（ADR-005） */
  isPickupPoint: boolean;
  /** 承接的自提点单号。`isPickupPoint=true` 时有值 */
  pickupNo?: string;
  /** 驳回原因，status=REJECTED 时有值 */
  rejectReason?: string;
  /**
   * 被顾客收藏的次数。后端一直在发（`MerchantProfileVO`），契约此前没接 ——
   * 数据到端上就没了，而且不报错。店主看得见这个数才知道「关注我的人」在涨。
   */
  favoriteCount?: number;
  /** 本次会话的登录方式。第三方登录且 phone 为空时，要引导补绑手机号 */
  /**
   * 资金路径。**B 端价格字段叫什么由它决定** ——
   * 归集（钱进平台账户）下平台是销售主体、最终售价平台定，商家填的是「期望收购价」；
   * 直连下他自己就是销售主体，那就是「售价」。
   *
   * 判据用它而不是门店的 `businessMode`：与积分能力同一根轴 —— **责任跟着钱走**。
   *
   * 还没进件的申请人为空：那时资金路径尚未确定，
   * 猜一个默认值会让他在入驻页看到一个还轮不到他的字段名。
   */
  fundsMode?: FundsMode;
  /**
   * <b>《商家服务协议》还没人勾</b>（三期）。
   *
   * <p>只在**代填的单子**上为真 —— 运营代商家进件时不能替商户勾协议。
   *
   * <p>⚠️ **不是「agreed_at 为空」**：存量单子这一列同样全是空的
   * （协议勾选此前从没落过库），那样判会让全体存量商家明天一早都看到
   * 一条「你还没同意协议」，而他们当初确实勾过、只是没人记下来。
   * 一条对所有人恒亮的提示等于没有提示。
   *
   * <p>当前**只提示不拦截**：今天没有提现可挂，而拦上架或拦收款会打断
   * 一家已经审核通过的店的生意 —— 协议没勾是平台流程造成的（运营代填）。
   */
  agreementPending?: boolean;
}
export interface MerchantLoginResp {
  /** 访问令牌。**商家池与 C 端用户池是两套账号**，token 不通用 */
  token: string;
  /** 商家档案 */
  merchant: MerchantProfile;
}
/**
 * 一条**结构化资质**。
 *
 * 与 `MerchantApplyReq.licenses`（纯图片 URL 数组）并存，两者都传。
 * 只有这一份带类型/证号/有效期 —— **审核通过时才转得进 `mch_qualification`**，
 * 而上架的两个闸门（资质过期、类目授权）读的就是那张表。
 * 光有图片 URL 填不出那些列，所以此前商家传的执照停在申请单里，两个闸门从不触发。
 */
/**
 * 资质类型码。取值同后端 `mch_qualification.qual_type`。
 *
 * ⚠️ **`BUSINESS_LICENSE` 是入驻校验的判据** —— 需要执照的档位必须含它，
 * 改名会让那条校验静默失效（找不到就当没传，然后放行）。
 */
export type QualificationType = "BUSINESS_LICENSE" | "FOOD_PERMIT" | "FOOD_WORKSHOP" | "OTHER";
export interface QualificationItem {
  /** 资质类型码 */
  type: QualificationType;
  /** 证照编号 */
  code: string;
  /** 证件照地址 */
  imageUrl: string;
  /**
   * 有效期截止（毫秒）。**长期有效传 `null`** ——
   * 不要用 0 或一个很大的数字冒充：过期扫描会把前者当成已过期、
   * 后者当成永不过期，两种都错且都不报错。
   */
  expireAt: number | null;
  /** 发证机关 */
  issuer?: string;
}
/**
 * 已登记的一张资质（`mch_qualification`）。
 *
 * 与 {@link QualificationItem} 的差别：那个是**入驻申请时提交的**（还没入库），
 * 这个是**已经登记在案的**（有编号、有状态、能被上架校验读到）。
 */
export interface Qualification {
  /** 资质记录号 */
  qualNo: string;
  /** 归属主体。端上其实用不到（只会看自己的），但后端在发 —— 声明出来免得契约守卫把它算成缺口 */
  entityNo?: string;
  /** 证件类型。**BUSINESS_LICENSE 是入驻校验的判据** */
  qualType: QualificationType;
  /** 证件名，如「食品经营许可证」。上架校验拿它与类目门槛的文案比对 */
  qualName: string;
  /** 证件编号，证上印的那一串 */
  qualNumber?: string | null;
  /** 证件照地址 */
  imageUrl?: string | null;
  /** 有效期截止（毫秒）。**空 = 长期有效**，与「已过期」是两回事 */
  expireAt?: number | null;
  /** VALID / EXPIRED / REVOKED */
  status: string;
}
/** 传一张证。`qualNo` 为空即新建 */
export interface QualificationSaveReq {
  /** 资质记录号。**为空 = 新增** */
  qualNo?: string;
  /** 证件类型。**BUSINESS_LICENSE 是入驻校验的判据** —— 需要执照的档位必须含它 */
  qualType: QualificationType;
  /** 证件名（「食品经营许可证」）。展示用 */
  qualName: string;
  /** 证件编号，证上印的那一串 */
  qualNumber?: string;
  /** 图片地址 */
  imageUrl?: string;
  /** 到期时刻（毫秒）。**到期前要提醒** —— 证件过期而没人发现，那家店会在某天突然卖不了货 */
  expireAt?: number | null;
  /** 传给哪张证照，可空 = 当前证照。多证照的老板从证照详情页进来时会带上它 */
  entityNo?: string;
}
/**
 * 门槛码字典的一条：这个码要哪一类证、对应哪些类目。
 *
 * `categoryNames` 由**应用层**拼（商家域不读商品域的类目，见 `CategoryUsagePort`
 * 的说明）—— 商家看的是「食品经营许可证能解锁：肉禽蛋、乳制品、熟食卤味」，
 * 而不是三个码。
 */
export interface AuthCodeInfo {
  /** 码值 */
  code: string;
  /** 名称 */
  name: string;
  /** 给人读的一句话，如「食品经营许可证」。空 = 这一类不需要证 */
  requiredQualification?: string | null;
  /** 机器判的类型，与 {@link QualificationType} 同值域。空 = 无需证件 */
  qualType?: QualificationType | null;
  /** 这个码能解锁的类目名。**由应用层拼** —— 商家看的是「食品经营许可证能解锁：肉禽蛋、乳制品」，不是三个码 */
  categoryNames: string[];
}
/** 「我的资质」这一页要的三份数据。 */
export interface MyQualifications {
  /** 我已经有的资质 */
  items: Qualification[];
  /** 已获授权的类目码。端上据此把「已解锁 / 待授权」标出来 */
  grantedCodes: string[];
  /** 平台的门槛码字典：哪些码要哪一类证 */
  catalog: AuthCodeInfo[];
}
/**
 * 证照识别结果，用来**预填**表单。与后端 `BizCertController.CertVO` 同形。
 *
 * ⚠️ **认不出的字段一律 null，不猜。** 猜出来的值会被商家当成「系统读到的」
 * 直接提交，比空着危险得多 —— 后端 `CertVisionPort.Cert` 的注释写的就是这条。
 */
export interface CertRecognition {
  /**
   * false = 模型没开或没认出来。**端上据此让他手填，不要弹错误** ——
   * 识别是锦上添花，没识别出来只是少省一次手打。
   *
   * 少了这一位、只看字段是不是 null 的话，端上分不清
   * 「模型说这张证上没有」与「压根没认」。
   */
  recognized: boolean;
  /** `BUSINESS_LICENSE` 营业执照 / `ID_CARD` 身份证 / `UNKNOWN` 认不出是什么证 */
  docType: string | null;
  /** 身份证专用：`FRONT` 人像面 / `BACK` 国徽面。其余证件为 null */
  side: string | null;
  /** 执照上的名称，或身份证上的姓名。**不是「证件名称」那一栏** */
  name: string | null;
  /**
   * 统一社会信用代码（执照）或身份证号。
   * **回给上传者本人是必要的**（他正要核对这一栏），
   * 但不要写进日志、不要转给第三方。
   */
  code: string | null;
  /** 执照类型：个体工商户 / 有限责任公司 …… */
  legalForm: string | null;
  /** 法定代表人 / 经营者 */
  person: string | null;
  /** 住所、经营场所或住址 */
  address: string | null;
  /** 成立日期。`YYYY-MM-DD` */
  issuedAt: string | null;
  /** 有效期止。`YYYY-MM-DD`，或字面量 `长期` */
  validTo: string | null;
  /** 模型自评 0–1。**只用来决定「预填还是仅提示」**，不作为放行依据 */
  confidence: number;
}
export interface MerchantApplyReq {
  /** 拟用店铺名 */
  name: string;
  /**
   * 主体类型。个人 → 个体户 → 企业，门槛前低后高。
   *
   * **选填**（2026-09-28）：C 端报名这一屏不再问它。它受行业白名单管控，
   * 端上选错要到进件那一步才炸，而报名的人多半分不清「个人经营者」与「个体工商户」。
   * 后端收到空时 `requireSubjectAllowedByIndustry` 直接放行（canonical == null 即 return），
   * 主体由运营在审核核营业执照时定。B 端代填仍然传 —— 那一侧填表的是运营自己。
   */
  subject?: MerchantSubject;
  /**
   * 联系人姓名。审核要打电话找人。
   *
   * **选填**（2026-09-28）：C 端只问手机号 —— 拨过去自然知道是谁，
   * 多一格输入换不来一条审核用得上的信息。后端不校验。
   */
  contactName?: string;
  /** 联系手机号 */
  contactPhone: string;
  /**
   * 推荐人手机号。**选填，端上一句奖励文案都不写** ——
   * 小程序里出现「邀请商家入驻得 X 元」是拉人头 + 奖励，会被判平台型经营而整包驳。
   * 奖励规则只在官网与企微里出现，发奖由运营按这个号人工处理
   * （TDD-C 端裂变与商家招募 §8.3）。
   */
  referrerPhone?: string;
  /** 主营类目 */
  category: string;
  /** 店铺简介。**选填**（2026-09-28）：C 端报名不问，通过后在商家版 App 里补 */
  desc?: string;
  /** 承接自提点：小店既是供给方也是取货点（ADR-005 type=STORE） */
  asPickupPoint?: boolean;
  /**
   * 结构化资质。**可选**：老版本端上还在只传 `licenses`，
   * 后端对未传该字段的请求跳过执照校验（见 `OpsServiceImpl.requireLicenseIfNeeded`）——
   * 校验必须晚于能满足它的 UI 上线，否则拦的不是坏商家，是所有人。
   */
  qualificationItems?: QualificationItem[];
  /**
   * 期望经营范围（ADR-009）。申请时可空，<b>审核通过时必须确定</b> ——
   * 否则商家上着架却对谁都不可见，且没有任何报错。
   */
  serviceScope?: ServiceScope;
  /** 期望覆盖的社区。scope=COMMUNITY 时审核通过必须非空 */
  communityNos?: string[];
  /**
   * 资质图片（营业执照/身份证）。**选填** —— 一期 EDI 不强制。
   *
   * 与下面的结算账户一样，属于**分账主体开户**而不是入驻申请本身（ADR-002）：
   * `usr_merchant_payment` 是独立一张表、有自己的 `apply_status`，就是这个道理。
   * 申请时能传就传，通过后在 B 端补也行 —— 逼一个还没通过审核的人先传营业执照，
   * 只会把人挡在门外。
   */
  licenses?: string[];
  /** 结算账户类型。真实账号由后端持有，C 端与 B 端都不回显（ADR-002 §5）。**选填**，同上 */
  settleAccountType?: SettleAccountType;
  /**
   * 行业（`sys_industry.industry`）。
   *
   * **它决定这家店能不能以小微主体进件** —— 微信的小微白名单是按行业给的，
   * 也是 `points_forced` 默认值的来源。
   *
   * 后端一直在收、库里一直有这一列，但契约没登记、端也没传，
   * 于是 `mch_entity.industry` 恒空：进件时才发现主体类型选错了，
   * 而那时商家已经开完店、上完架。
   */
  industry?: string;
  /**
   * 商家**自己写的**行业（V360）。只在 `industry === "OTHER"` 时有意义 ——
   * 选了具体行业时后端会置空，留着就是两个对不上的答案。
   *
   * `sys_industry` 只有七个大类，而意向表要收的正是归不进大类的那些。
   */
  industryNote?: string;
}
/**
 * 平台主数据快照（`GET /common/master-data`）。
 *
 * 合成一个响应而不是三条接口，是因为它们在**同一屏上被同时用到**：
 * 「选行业 → 据此过滤可选主体 → 主体决定要不要传营业执照」。
 * 分三次请求会出现「行业回来了、主体还没回来」的中间态，
 * 而那个中间态里表单不知道该不该禁用某个选项。
 */
export interface MasterData {
  /** 可选行业。**决定能不能以小微主体进件**，也是 points_forced 默认值的来源 */
  industries: MasterDataIndustry[];
  /**
   * 行业的**意向口径**：`industries` 之外还带上这一期尚未开放的那几档。
   *
   * 两个列表量的不是同一件事。`industries` 回答「平台能不能接这类商家」——
   * 它挂着小微白名单与执照经营范围，进件与审核照它走。这一份回答
   * 「商家能不能表达想做这一类」。**入驻意向那一屏要用这一份**：
   * 一期只开了零售与生活服务两档，按前一把尺渲染的话，想开餐饮的人
   * 只能选「线下零售」，而意向表的价值恰恰在于收集平台还接不了的那些。
   */
  intentIndustries: MasterDataIntentIndustry[];
  /** 可选主体类型（法律形态）。决定资质要求与结算账户形态 */
  subjects: MasterDataSubject[];
  /** 可用支付通道与其能力位 */
  channels: MasterDataChannel[];
  /**
   * **这一期开放的经营范围档位**（`SERVICE_SCOPE` 的启用子集，运营在后台配）。
   *
   * 端上要照它渲染选项，**不要把三档写死**。写死的后果不是「多了个选项」：
   * 一期自营模式关掉了 `PLATFORM`，而 B 端照样把「全平台发货」摆在那里，
   * 商家点下去得到的是「当前不支持这个经营范围」—— 一个必被拒的选项，
   * 而他无从知道自己该选什么。2026-08-11 的端到端实测撞到过。
   *
   * 拿到 EDI 切平台模式时运营在后台放开，端上不发版就跟着变 ——
   * 这正是它下发而不是写死的理由。
   */
  serviceScopes: ServiceScope[];
}
export interface MasterDataIndustry {
  /** 行业码（`sys_industry.industry`），提交申请时回传的就是它 */
  industry: string;
  /** 展示名。**取服务端的**，不要在端上再维护一份翻译 */
  name: string;
  /** 该行业能否以小微主体进件。**false 时小微选项要禁用**，不是提交后才报错 */
  microAllowed: boolean;
}
export interface MasterDataIntentIndustry {
  /** 行业码（`sys_industry.industry`） */
  industry: string;
  /** 展示名。取服务端的 */
  name: string;
  /**
   * 平台这一期是否已开放。
   *
   * **false 时给一句「这一类还没开放，我们会先记下来」，但不要禁用、不要拦提交** ——
   * 拦了就等于又拿准入的尺子量意向，那正是这个字段存在要解决的问题。
   */
  open: boolean;
}
export interface MasterDataSubject {
  /** 主体类型码 */
  subjectType: MerchantSubject;
  /** 展示名 */
  name: string;
  /** 要不要传营业执照 */
  needLicense: boolean;
  /** 是否受行业白名单管控（小微受管，其余不受） */
  industryGated: boolean;
  /** 该主体默认的结算账户形态：小微打个人，其余打对公 */
  settleAccountType: SettleAccountType;
}
export interface MasterDataChannel {
  /** 通道码（`sys_pay_channel.pay_channel`），如 WECHAT */
  payChannel: string;
  /** 展示名 */
  name: string;
  /** 通道是否可用。关掉时下单页不给这个支付方式，而不是点了才失败 */
  enabled: boolean;
  /** 该通道支持的支付方式，如 JSAPI / APP / H5 */
  payMethods: string[];
}
/**
 * 收款进件状态（每通道一条）。
 *
 * <p><b>它与入驻审核是两件事</b>：入驻过了店就能开、货能上架，
 * 但通道没批就收不了钱。合成一个「入驻进度」，商家问「我能收钱了吗」就没法回答。
 */
export interface PaymentApplyment {
  /** 通道码，如 WECHAT */
  payChannel: string;
  /** 通道展示名。取服务端的，端上不要再维护一份翻译 */
  channelName: string;
  /** NONE / APPLYING / ACTIVE / REJECTED / FROZEN */
  applyStatus: PaymentApplyStatus;
  /**
   * 这个通道现在能不能收钱。
   *
   * **照着它显示，不要自己去比 applyStatus** —— 比错的表现是
   * 「显示能收钱但收不了」，而这种错要到第一笔订单才暴露。
   */
  canReceiveMoney: boolean;
  /** 收款商户号业务键，通过后才有。门店挂收款号引用的就是它 */
  payMerchantNo?: string;
  /** 二级商户号掩码。完整号不回显 */
  subMchidMasked?: string;
  /** 结算账户形态：小微打个人（PERSONAL_BANK_CARD），其余打对公（MERCHANT_ID） */
  settleAccountType?: SettleAccountType;
  /** 结算账号掩码。**明文永不回显**，包括给商家自己（ADR-002 §5） */
  settleAccountMasked?: string;
  /** 驳回原因。驳回时必有 —— 没有原因商家只能反复重提 */
  rejectReason?: string;
  /** 还缺哪些资料（settleAccount / licenses / settleAccountType）。空 = 资料齐了在等通道 */
  missing: string[];
  /**
   * **有没有真的发给通道过。**
   *
   * <p>没有它，`APPLYING` 同时表示两件相反的事：入驻通过时建的占位（商家还没填过
   * 任何东西）与「已发给通道、在等回执」。都显示成「审核中」的话，新商家读到的是
   * 球在平台，而球其实在他自己脚下 —— 这正是「不能收钱」最常卡死的一步。
   */
  submitted: boolean;
  /** 提交进件的时间。没提交过为空 */
  appliedAt?: number;
  /** 通道开户完成的时间 —— 从这一刻起才真的能收钱 */
  activatedAt?: number;
  /**
   * 这条进件是**为哪家门店**做的；空 = 主体级默认号。
   *
   * 多门店商家会有多条「微信 · 已开通」，不显示门店就分不清哪条是哪家店 ——
   * 等于让他猜自己的钱打进了哪张卡。
   */
  storeNo?: string;
  /**
   * 渠道商户号**全号**（TDD-门店代码与商户渠道展示 C1）。只在主体已有支付侧支付商户时给；本地进件行为空。
   */
  channelMerchantId?: string | null;
  /** 测试（沙箱）渠道。本地进件行为空 */
  sandbox?: boolean | null;
  /** 渠道状态，运营维护：ENABLED 已开通 / PENDING 待开通 / DISABLED 已停用。本地进件行为空 */
  channelStatus?: string | null;
  /** 待开通原因：CHANNEL_NOT_LIVE 平台尚未支援此渠道 / ACCOUNT_UNVERIFIED 待补密钥并完成核验；可用时为空 */
  pendingReason?: string | null;
  /** 已启用该渠道账户的门店。本地进件行为空 */
  enabledStores?: { storeNo: string }[] | null;
}
/**
 * 一张**证照**（营业执照）。库里叫 `mch_entity`，**对外一律叫「证照」**——
 * 老板不认识「主体」「实体」这两个词。
 */
export interface Entity {
  /** 当前渠道/平台审核状态，按服务端状态码返回 */
  review?: string | null;
  /** 当前进件申请编号；未申请时为空 */
  applyNo?: string | null;
  /** 审核驳回原因 */
  rejectReason?: string | null;
  /** 税号或统一编号 */
  taxNo?: string | null;
  /** 证照持有人展示名 */
  owner?: string | null;
  /** 平台资料审核状态，与支付进件状态分开 */
  platformReview?: string | null;
  /** 当前草稿资料版本，尚无草稿时为空 */
  draftVersion?: number | null;
  /** 已审核通过的资料版本 */
  approvedProfileVersion?: number | null;
  /** 已绑定的支付商户编号，尚未进件时为空 */
  payMerchantNo?: string | null;
  /** 证照所在集团（mch_entity.management_no），还没归集团时为空 */
  managementNo?: string | null;
  /** 进件就绪：主体下有现在能收钱的收款号。只有 GET /biz/entities 算它（选连锁主体用），其余为 false */
  paymentReady?: boolean;
  /** 商家主体号 */
  entityNo: string;
  /**
   * 执照上的名称。**待补证照时它是老板随手填的店名**——
   * 补齐执照、审核通过后被执照上的正式名称覆盖
   */
  name: string;
  /**
   * ACTIVE 营业中 / PENDING_LICENSE 待补证照 / SUSPENDED、BANNED 已停业。
   * **端上照它给下一步**：待补证照给「去补执照」，已停业给客服入口
   */
  status: MerchantStatus;
  /** 平台已认证。待补证照恒为 false —— 这个标是审核给的，不能自己开店就带上 */
  verified: boolean;
  /** 个体户 / 有限公司…… 待补证照时为空，那时还不知道是哪种 */
  legalForm?: string;
  /** 这张证照下**我能进**的门店数。老板 = 全部；店员 = 只数被授权到的那几家 */
  storeCount: number;
  /** 默认证照。不带 `X-Store-No` 时后端解析到的就是它 */
  isPrimary: boolean;
  /** 我是不是这张证照的持有人。**只有持有人能改资料、交执照、挂收款号** */
  canManage: boolean;
}
/**
 * 一张证照 + 它下面我能进的门店。门店选择器按这个分组渲染。
 *
 * **为什么分组而不是拍平**：两家店同名是常事（「文三路店」在两张执照下各有一家），
 * 拍平之后点哪个都不知道进了哪张证照，而进错的表现是「商品怎么全没了」。
 */
export interface EntityStores {
  /** 所属主体（一张证照） */
  entity: Entity;
  /** 这张证照下我能进的门店 */
  stores: Store[];
}
/**
 * 商家员工（B 端账号 + 他在各门店的角色）。
 *
 * <p>**逐店授权**：A 店店长可以同时是 B 店店员 —— 老店的店长去新店帮忙，
 * 但新店不归他管，这是小连锁的常态。
 */
export interface MerchantStaff {
  /** 商家账号号。**不叫 staffNo** —— 那个名字被平台运营占着，两者是不同的人 */
  mchAccountNo: string;
  /**
   * 姓名（老板自己写的，如「小张」）。**认人靠它** ——
   * 一列号码谁也分不清。为空时端上回落 `loginPhone`。
   */
  displayName?: string;
  /** 登录手机号。仅用邮箱的员工可为空。 */
  loginPhone: string | null;
  /** 管理员登记的登录邮箱。 */
  loginEmail?: string | null;
  /** 主体内唯一的员工编号，保留前导零。 */
  employeeCode?: string | null;
  /** 员工是否已绑定邮箱登录身份。 */
  emailVerified?: boolean;
  /** 老板。**不受门店授权限制**，他的店都归他管 */
  isOwner: boolean;
  /** ACTIVE / DISABLED */
  status: StaffStatus;
  /** 他在各门店的角色。老板为空 —— 不是"没授权"，是"不需要授权" */
  roles: StoreRole[];
  /** 帐号类型（19 号方案 §15）：CONTACT 有手机或 Email / STORE_ONLY 门店型，只能门店代码登录（Pocket） */
  accountKind?: 'CONTACT' | 'STORE_ONLY';
  /** 拿着临时密码、还没改过（「待改密碼」） */
  pwdChangeRequired?: boolean;
  /** 只在新建门店型员工那一次响应里有：临时密码原文（10 位），之后查不到 */
  tempPassword?: string;
  /** 临时密码过期时间（24 小时） */
  tempPasswordExpiresAt?: string;
}
/**
 * 一条员工与授权的变更记录（B-11.10.3）。
 *
 * **授权变更是权限扩散的唯一入口** —— 加人、停用、给角色、撤角色。
 * 别的动作都有业务单据兜底，唯独这几个此前做完就没了：
 * 三个月后问「谁把张三提成了店长」，库里只有一行当前状态。
 */
export interface StaffLog {
  /** 操作人手机号（脱敏）。取不到当时身份时为空 —— 空就是空，不写「系统」 */
  actor?: string;
  /** 被操作员工的手机号（脱敏） */
  targetName?: string;
  /** STAFF_ADD / STAFF_ENABLE / STAFF_DISABLE / ROLE_GRANT / ROLE_REVOKE */
  action: string;
  /** 涉及门店的名字。加人与启停为空 */
  storeName?: string;
  /** 涉及的角色码。加人与启停为空 */
  role?: StaffRole;
  /** 人能读的一句话，直接展示 */
  detail?: string;
  /** 发生时间，毫秒时间戳 */
  at: number;
}
/**
 * 一个角色：6 个平台预置（只读）+ 商家自定义（V71）。
 *
 * **权限码的中文说明由后端给**（`permLabels`），前端不抄一份 ——
 * 抄的那份迟早与权限码本身漂开，而漂开的表现是
 * 「界面写着能改库存，实际打不通」。
 */
export interface MerchantRole {
  /** 角色码。预置是 `OWNER`/`MANAGER`… ，自定义是生成的业务键 —— **别拿它给店主看** */
  roleCode: string;
  /** 显示名。预置角色也有 —— 别拿 `MANAGER` 直接给店主看 */
  name: string;
  /** 平台预置：**只读**，要改先「复制为自定义角色」 */
  builtin: boolean;
  /** 当前门店是否允许新分配。关闭后已授权员工仍可使用。 */
  assignable?: boolean;
  /** 这个角色带的权限码。老板那行是 `["*"]`（全部），别按长度当权限数 */
  perms: string[];
  /** 与 `perms` 一一对应的中文短说明 */
  permLabels: string[];
  /** 几个人在用。删除按钮据此禁用，并且要显示出来 */
  usedBy: number;
}
/**
 * 自定义角色**可以勾的一个权限点**。
 *
 * 为什么不让端上「把预置角色的权限并起来」当选项：那个并集**少一条** ——
 * `biz:finance` 只有老板有，而老板那行是 `*`。于是后端明明收这个码，
 * 界面上却勾不到，看起来像功能没做。
 */
export interface PermOption {
  /** 权限码，如 `biz:stock`。**只用于提交，不展示** */
  code: string;
  /** 中文短说明，兜底用。端上自己有中/英/阿三份文案 */
  label: string;
}
/**
 * 结算流水。**一个子订单一行**（ADR-002 §5），不是周期账单。
 *
 * > 2026-08-11 更正：这个类型此前描述的是一套「周期账单」（`billNo` / `periodStart`
 * > / `orderCount` / `settledMinor`），而后端 `/biz/settle/bills` 从来返回的都是
 * > 按子单一行的分账流水。**字段一个都对不上**，页面靠 mock 才看起来是好的 ——
 * > 连真后端会整片 undefined。与本轮反复撞到的「单看任一端都完整，断在两端之间」同形状。
 */
export interface SettleBill {
  /** 自营/第三方经营模式，决定是否展示进项票流程 */
  businessMode?: BusinessMode;
  /** 进项票审核状态；第三方为NO_INVOICE */
  invoiceStatus?: string;
  /** 网银等实际付款凭证编号；未付款时为空 */
  paymentRef?: string | null;
  /** 本单积分活动费用，最小货币单位；不并入履约费 */
  pointsFeeMinor?: number;
  /** Human-facing settlement batch number; absent for historical unmapped batches. */
  batchDocumentNo?: string | null;
  /** Human-facing document number; null or absent for historical unmapped records. */
  documentNo?: string | null;
  /** 结算单号 */
  settleNo: string;
  /** 对应的子订单号 —— 分账以它为单位 */
  subOrderNo: string;
  /** 所属主单号 */
  orderNo: string;
  /** 主体号 */
  merchantNo: string;
  /**
   * 结算基数（分）= 用户实付 + 平台补贴。**平台出资的优惠要补回给商家**。
   *
   * **不含运费**（V367 / TDD-快递100商家寄件 §9 AC21，2026-09-29 改的口径）：
   * 运费是代收代付的钱，算进基数等于让商家为平台代收的运费付佣金。
   * 它单列在结算单的 `freight_income_minor`。
   * 改口径之前这个数是「货款 + 运费」，按它做过的核对要重来一遍。
   */
  grossMinor: number;
  /** 平台佣金（分） */
  commissionMinor: number;
  /** 自提点履约服务费（分）。供货方付、承接方收，两个角色都是自己时账面抵消 */
  serviceFeeMinor: number;
  /**
   * 买家付的运费（代收，分）。**不在 `grossMinor` 里**，所以不进佣金基数。
   *
   * 非快递单为 0：只有 EXPRESS 走运费模板。
   */
  freightIncomeMinor: number;
  /**
   * 平台实付给快递公司的钱（分）。**只有平台代寄才有。**
   *
   * 商家自己填单号发货是他自付，平台一分没出，这里是 0 —— 扣了就是收两遍。
   * 判据是 `freightShipMode`，**不是「这个数是不是 0」**：
   * 平台代寄但还没称重回传时它也是 0，那种情况要等回传，不是不扣。
   */
  freightCostMinor: number;
  /**
   * `PLATFORM_CALL` 平台代寄 / `MERCHANT_SELF` 商家自寄；非快递单为空。
   *
   * **端上据它决定那一行说什么**：同样是 0 元快递费，
   * 「商家自寄，平台不扣」与「平台代寄，费用还没回传」是两件事，
   * 只显示金额的话商家看到的是同一行。
   */
  freightShipMode?: string;
  /**
   * 实付高于代收时的原因：`OVERWEIGHT` 超重 / `REGION_SURCHARGE` 地区加收 /
   * `OVER_CAP` 触发封顶（只扣到上限，差额待人工）。没有差额时为空。
   *
   * 商家被多扣一定会问为什么，而「超重」与「封顶只扣了一部分」要给两句不同的话。
   */
  freightDiffReason?: string;
  /**
   * 商家实得（分）= 基数 − 佣金 − 服务费 + 运费收入 − 实付快递费。
   *
   * 平台代寄且不超重时后两项对消，回到「货款 − 佣金」；
   * 商家自寄时实付为 0，运费全额留给商家。
   */
  netMinor: number;
  /** 客流来源：MERCHANT_OWNED 自带客流（零佣金）/ PLATFORM */
  trafficSource?: string;
  /** 佣金费率快照（万分比）。费率会变，历史账不跟着变 */
  commissionRate: number;
  /** PENDING / SPLIT / RETRYING / MANUAL / REVERSED */
  status: SettleBillStatus;
  /** 生成时间 */
  createdAt: number;
  /** 分账完成时间；没分完为空 */
  splitAt?: number;
  /**
   * 这笔钱是**哪家店**挣的（统计维度）。空 = 存量主体级流水。
   *
   * 它**不决定钱打给谁** —— 打给谁看 `payMerchantNo`。
   * 两家店可以共用一个收款号（合并结算），也可以各配各的（分开结算）。
   */
  storeNo?: string;
  /** 这笔钱打给**哪个收款号**（结算维度，生成时快照）。空 = 当时进件还没走完 */
  payMerchantNo?: string;
  /**
   * T2 可结算时刻。**空 = 还不可结算**（未履约，或售后未闭环），不是「立刻可结」。
   *
   * 与下面三个一起回答商家问的第一个问题：**「这笔什么时候到」**。
   * 此前这一页只给金额，商家拿它去对银行流水，对不上就来找客服 ——
   * 而客服看到的也只有一个金额。
   */
  settleableAt?: number;
  /** T3 应结日（本批的）。空 = 还没入批 */
  dueAt?: number;
  /** 归属批次。空 = 还没入批 */
  batchNo?: string;
  /**
   * 本批当前状态。空 = 还没入批。
   *
   * **单据状态说「钱在哪」，批次状态说「流程走到哪」** —— 两个都要看：
   * 单子还是 PENDING 但批次已 RECONCILED，说明就快放了。
   */
  batchStatus?: SettleBatchStatus;
  /** 批次被挂起的原因，**直接展示给商家的原话**。空 = 没挂起 */
  batchBlockedReason?: string;
  /**
   * 成交日（毫秒）。**空 = 存量行没有成交日**。
   *
   * ⚠️ **清单上要显示的是它，不是 `createdAt`**。每日流水按成交日聚合
   * （与运营端三维统计同口径），而 `createdAt` 是入库时刻 —— 两者可以差一天。
   * 点开「10-08 这一天」之后行上显示 10-07，看起来像筛坏了，
   * 而商家的下一步是打电话说「你们筛错了」。
   */
  accruedAt?: number | null;
}
/** 账期批次状态。DRAFT 收单中 · COLLECTED 已截批 · RECONCILING 对账中 · BLOCKED 已挂起 · RECONCILED 待放款 · RELEASED 已放款 */
export type SettleBatchStatus =
  | "DRAFT"
  | "COLLECTED"
  | "RECONCILING"
  | "BLOCKED"
  | "RECONCILED"
  | "RELEASED";
/**
 * 我的账期批次。**商家问的是「这一批什么时候放、卡在哪」**。
 */
export interface MySettleBatch {
  /** 结算批次所属经营主体 */
  entityNo?: string;
  /** 结算周期起点，Unix毫秒 */
  periodFrom?: number;
  /** 冻结截止时刻，Unix毫秒；无冻结时为空 */
  freezeExpireAt?: number | null;
  /** 本批结算基数，最小货币单位 */
  grossMinor?: number;
  /** 对账范围标识，服务端冻结值 */
  reconScope?: string | null;
  /** 挂起时刻，Unix毫秒；未挂起时为空 */
  blockedAt?: number | null;
  /** 最近一次人工处置人员编号 */
  decidedBy?: string | null;
  /** 最近一次人工处置备注 */
  decideRemark?: string | null;
  /** Human-facing document number; null or absent for historical unmapped records. */
  documentNo?: string | null;
  /** 批次号。**与结算单上的批次号是同一个** —— 商家照着单子来问的就是它 */
  batchNo: string;
  /** 支付通道码。**不同通道账期不同，所以不合批** */
  payChannel: string;
  /** 本批采用的账期规则，如 T+1 / WEEKLY */
  settleCycle: string;
  /** T3 应结日 */
  dueAt: number;
  /** 实际放行时刻。空 = 还没放 */
  releasedAt?: number;
  /** 本批走到哪一步 */
  status: SettleBatchStatus;
  /** 本批装了几笔 */
  billCount: number;
  /** 本批应放款合计（分） */
  netMinor: number;
  /** 挂起原因，**原话展示**（含具体数字与阈值），不要在端上再拼一遍 */
  blockedReason?: string;
  /** 超时未处置将自动放行的时刻 */
  blockExpireAt?: number;
  /**
   * 本批最近一笔放款到哪一步了（V391）。空 = 还没放款。
   * 批次状态 RELEASED 只说「放了」，没说钱到哪一步 —— 商家问客服的正是后者：
   * PENDING / EXPORTED 财务还没打；PAID 已登记凭证；MATCHED 银行流水勾上；FAILED 退回了。
   */
  payoutStatus?: "PENDING" | "EXPORTED" | "PAID" | "MATCHED" | "FAILED" | null;
  /** 凭证号（网银流水号）。商家拿它对自己的银行到账记录 */
  paymentRef?: string | null;
  /** 财务登记凭证的时刻（毫秒）。空 = 还没登记 */
  paidAt?: number | null;
}
/**
 * 我的欠款。
 *
 * ⚠️ **与保证金方向相反**：保证金是商家自己的钱，欠款是欠平台的。
 * 端上不要把两者放在一起算成一个「账户余额」。
 */
export interface MyDebt {
  /** 当前欠款（分）。**0 = 没有欠款，整块不显示** —— 绝大多数商家从没欠过 */
  balanceMinor: number;
  /** 流水，时间倒序。**余额从流水推得出来**，对不上时信流水 */
  txns: MyDebtTxn[];
}
/**
 * 欠款流水类型。**方向不由它推** —— amountMinor 自带符号。
 * 与 ops-web 的 DebtTxnType 同名同值：两处声明，取值必须一起改。
 */
export type DebtTxnType =
  | "INCUR"
  | "OFFSET"
  | "DEPOSIT"
  | "WRITE_OFF";
export interface MyDebtTxn {
  /** 流水号 */
  txnNo: string;
  /** INCUR 产生 / OFFSET 货款抵扣 / DEPOSIT 保证金抵扣 / WRITE_OFF 核销 */
  txnType: DebtTxnType;
  /** **有符号**：产生为正、偿还为负 */
  amountMinor: number;
  /** 这一笔之后的欠款余额 */
  balanceAfterMinor: number;
  /** 源单类型，如 REFUND */
  sourceType?: string;
  /** 源单号 —— 商家问「为什么欠」，答案在这里 */
  sourceNo?: string;
  /** 从哪一批扣的 —— 商家问「扣哪了」，答案在这里 */
  batchNo?: string;
  /** 记这一笔的理由，**给商家看的原话** */
  reason?: string;
  /** 发生时刻（毫秒） */
  at: number;
}
/** 工作台待办。**数字即入口** —— 商家打开 App 只想知道「有几件事要我做」 */
export interface MerchantTodo {
  /** 待发货单数（EXPRESS 履约） */
  toShip: number;
  /** 待自送单数（商家自送履约） */
  toDeliver: number;
  /**
   * 待备货单数（自提单已付款，货还没送到自提点）。**按门店算**，这是供货方的活。
   *
   * 与 {@link toPick} 是同一批单的两头，**两个数不相等**：
   * 买家常常选别家的自提点。`toPick` 按自提点算（我要在点上分多少），
   * 这一个按门店算（我要送出去多少）。
   */
  toStock: number;
  /** 待核销单数（自提到货、买家还没来取） */
  toVerify: number;
  /** 待分拣单数（到货后按商品汇总点数） */
  toPick: number;
  /** 待处理售后单数 */
  afterSale: number;
  /** 待回复的评价数 */
  toReply: number;
  /** 可报价的求团需求数 */
  quotable: number;
}
/**
 * 按月营收的一行（B 端报表 R2）。
 *
 * ⚠️ **`orders` 正是对账单答不了的那一个** —— `Statement` 只有 `billCount`
 * （结算笔数），与「这个月多少单」不是一回事。
 */
export interface MonthlyReportRow {
  /** `yyyy-MM` */
  month: string;
  /** 成交单量 */
  orders: number;
  /** 成交额（分） */
  gmvMinor: number;
  /** 当月**发生**的退款笔数（按退款日归属，不回冲原单那月） */
  refundOrders: number;
  /** 当月发生的退款额（分） */
  refundMinor: number;
  /** 佣金（分） */
  commissionMinor: number;
  /** 履约服务费（分） */
  serviceFeeMinor: number;
  /** 运费收入（分） */
  freightIncomeMinor: number;
  /** 应结（分） */
  netMinor: number;
}

/**
 * 按月营收（`GET /biz/report/monthly`）。
 *
 * <p>与对账单的分工：那一个是**单期对账**，逐笔能还原到订单号，是争议时说得清的那份；
 * 这一个是**跨月趋势**，并补上对账单答不了的订单数。
 */
export interface MonthlyReport {
  /** 回看几个月（含本月） */
  months: number;
  /** 币种 */
  currency: CurrencyCode;
  /** 日结算到哪一天（`yyyy-MM-dd`）。**本月那一行多半不全** —— 日结只算到 T-1 */
  statsThrough: string | null;
  /** 区间合计单量 */
  totalOrders: number;
  /** 区间合计应结（分） */
  totalNetMinor: number;
  /** 逐月，**新的月在前** */
  rows: MonthlyReportRow[];
}

/**
 * 商品销售榜的一行（B 端报表 R3）。
 *
 * ⚠️ **`qty` 不含赠品**，赠出量在 `giftQty`。合在一起的话「送出去 100 件」
 * 会被读成「卖了 100 件」—— 数字看着很好、决策全错，而且不报错。
 */
export interface GoodsRankRow {
  /** 商品号。按**商品**汇总，不按 SKU —— SKU 维度是二期 */
  goodsNo: string;
  /** 商品名。**是落表那一刻的快照**，不是当前值 —— 那张报表描述的是那几天 */
  title: string | null;
  /** 规格快照 */
  spec: string | null;
  /** 卖出件数，**不含赠品** */
  qty: number;
  /** 销售额（分） */
  amountMinor: number;
  /** 赠出件数（买赠活动送的，价格为 0） */
  giftQty: number;
}

/**
 * 商品销售榜（`GET /biz/report/goods`）。
 *
 * <p>**不含今天**：榜单看的是一段时间的趋势，少今天一天不改变结论，
 * 而「今天哪个商品卖得最好」要扫当天全部订单行，代价与收益不匹配。
 */
export interface GoodsRank {
  /** 回看天数（7 / 14 / 30） */
  days: number;
  /** 排序口径：`qty` 件数 / `amount` 销售额 */
  orderBy: string;
  /** 币种 */
  currency: CurrencyCode;
  /** 商品日结算到哪一天（`yyyy-MM-dd`）；`null` 表示从没跑过 */
  statsThrough: string | null;
  /** 已按 `orderBy` 倒序 */
  rows: GoodsRankRow[];
}

/**
 * 「近几日」报表的一行（B 端报表 R1）。
 *
 * ⚠️ **`complete: false` 不是「那天没单」**，是日结还没算到它 —— 两者在界面上
 * 长得一模一样，所以必须区分显示（否则商家会把「还没统计」读成「那天没生意」）。
 */
export interface DailyReportRow {
  /** `yyyy-MM-dd` */
  date: string;
  /** 当天成交单量，按结帐时间归日，含线上单 */
  orders: number;
  /** 当天成交额（分）。已经减掉优惠，没减退款 */
  gmvMinor: number;
  /** 当天**发生**的退款笔数。按退款日归属，不回冲原单那天 */
  refundOrders: number;
  /** 当天发生的退款额（分）。与 `gmvMinor` 是两列，不是把成交额减掉 */
  refundMinor: number;
  /** 当天成交单的优惠合计（分）。空 = 那天是加这个数之前统计的，不知道 */
  discountMinor: number | null;
  /** 当天实收（分）= 收 − 退 − 退回的异常收款，不含储值充值；就是门店首页的营业额。空同上 */
  receivedMinor: number | null;
  /** 这一天的数齐不齐 */
  complete: boolean;
}

/**
 * 近 N 天的逐日与合计（`GET /biz/report/daily`）。
 *
 * <p>今天那一行是**现算**的，T-1 及以前读日汇总 —— 今天的数还在变，
 * 而日结要到明天凌晨才跑到它。
 *
 * <p>`prev*` 是**上一个等长区间**的合计，用来算环比。
 * 按 B-13.1 的约定不画折线，趋势就靠这一对数字表达。
 */
export interface DailyReport {
  /** 回看天数（含今天）。只会是 7 / 14 / 30 —— 服务端把别的值落到最近一档 */
  days: number;
  /** 币种，金额跟着它走，不假设人民币 */
  currency: CurrencyCode;
  /** 本期合计单量 */
  totalOrders: number;
  /** 本期合计成交额（分） */
  totalGmvMinor: number;
  /** 上一个等长区间的合计单量，用来算环比 */
  prevOrders: number;
  /** 上一个等长区间的合计成交额（分） */
  prevGmvMinor: number;
  /** 日结算到哪一天（`yyyy-MM-dd`）；`null` 表示从没跑过 */
  statsThrough: string | null;
  /** 逐日，**从今天往前排** */
  rows: DailyReportRow[];
}

export interface MerchantStats {
  /** 今日订单数（自然日，按市场本地时区切分） */
  todayOrders: number;
  /** 今日成交额（最小货币单位） */
  todayGmvMinor: number;
  /** 本月订单数 */
  monthOrders: number;
  /** 本月成交额（最小货币单位） */
  monthGmvMinor: number;
  /** 统计口径的币种 */
  currency: CurrencyCode;
  /** 店铺综合评分，0–5 */
  rating: number;
  /** 参与评分的评价条数 */
  ratingCount: number;
  /** 自带客流占比（trafficSource=MERCHANT_OWNED），决定费率档（ADR-004 §6） */
  ownedTrafficRate: number;
  /**
   * 近 7 天到访**次数**（PV，§6）。扫码进店的次数，**主体级**聚合名下全部门店。
   * 单店商家 = 门店级；多店看到的是合计。
   */
  visitPv7d: number;
  /** 近 7 天到访**人数**（UV）。user 回落 device 去重 */
  visitUv7d: number;
}
/**
 * 跨店总览的一行 —— 一家门店的今日 / 本月 / 三项待办（B-11.12.5）。
 *
 * <p>**没有单的门店也占一行（全零），不会从列表里消失**：
 * 一家今天还没开张的店从总览里不见了，店主的第一反应是「我的店呢」。
 * 零是一个答案，缺席不是。
 */
export interface CrossStoreRow {
  /** 门店号。点进去切门店时用它 */
  storeNo: string;
  /** 门店名。列表里认店靠它，不要拿门店号显示 */
  storeName: string;
  /** 是否默认店。**一个主体恰好一家**，界面上要标出来 */
  isDefault: boolean;
  /** 生命周期（旧口径 ACTIVE / READONLY）。停用的店仍在列表里 —— 看不见会被当成「店被删了」 */
  status: StoreStatus;
  /** 门店状态三维（09 §0.4）；老后端不发 */
  state?: StoreState | null;
  /** 今日订单数（自然日，按市场本地时区切分） */
  todayOrders: number;
  /** 今日成交额（最小货币单位） */
  todayGmvMinor: number;
  /** 本月订单数 */
  monthOrders: number;
  /** 本月成交额（最小货币单位） */
  monthGmvMinor: number;
  /** 待发货单数（快递） */
  toShip: number;
  /** 待自送单数（商家自送） */
  toDeliver: number;
  /** 待备货单数（自提单已付款、货还没送到自提点）。按**门店**算 */
  toStock: number;
}
/**
 * 跨店总览（B-11.12.5）· `GET /biz/cross-store/overview`。
 *
 * <p>**只有门店维度的三项待办**：工作台上的 `toVerify`（待核销）与 `toPick`（待分拣）
 * 后端刻意不给 —— 那两个数是**自提点**维度且不限商家（一个自提点承接多家商家的货，
 * ADR-005）。摆进「门店」这一列，商家会读成「这家店的活」，点进去却是别人的货。
 *
 * <p>需要 `cross_store_stats` 能力位（PRO / CHAIN）。FREE 档访问会被后端以
 * `PLAN_CAPABILITY_REQUIRED`(70023) 拒绝 —— 端上要渲染**示例态 + 升档说明**，
 * 不是空白页也不是红色报错。
 */
export interface CrossStoreOverview {
  /** 统计口径的币种。与 `/biz/dashboard/stats` 同一个字段 */
  currency: CurrencyCode;
  /** 按店并列。顺序与门店列表一致（默认店在前），端上不必自己排 */
  stores: CrossStoreRow[];
}
/**
 * 跨店对比的一行 —— 窗口内这家店的销售额 / 订单 / 复购 / 缺货（B-11.12.6）。
 *
 * <p>⚠️ **这里没有评分**，它在 {@link CrossStoreCompare#rating} 上，是主体级的。
 */
export interface CrossStoreCompareRow {
  /** 门店号 */
  storeNo: string;
  /** 门店名 */
  storeName: string;
  /** 是否默认店 */
  isDefault: boolean;
  /** ACTIVE 正常营业 / READONLY 已停用 */
  status: StoreStatus;
  /** 窗口内订单数（不含已取消） */
  orders: number;
  /** 窗口内成交额（最小货币单位） */
  gmvMinor: number;
  /** 窗口内下过单的买家数（去重）。复购率的分母 */
  buyers: number;
  /** 其中下过 ≥2 单的买家数 */
  repeatBuyers: number;
  /** `repeatBuyers / buyers`，0–1。**分母为 0 时是 0**，一家还没开张的店显示 0% */
  repeatRate: number;
  /**
   * **这家店自己的**评分（V155，ADR-011：评价归门店）。
   *
   * ⚠️ 与顶层的 {@link CrossStoreCompare#rating} 是两个数：那个是主体整体分
   * （C 端商家卡上显示的那个），这个是「楼下那家」的分。两个都要显示 ——
   * 商家问「为什么我的店 4.9 而搜索里是 4.6」时，只有并排看得到才解释得通。
   */
  rating: number;
  /**
   * 计入这家店评分的条数。**0 = 暂无评价**，按条数判空而不是按分值 ——
   * 老评价没有门店归属，所以老店在第一条新评价到来之前也是 0。
   */
  ratingCount: number;
  /**
   * 该店可用量（stock − locked）≤ 0 的 SKU 数。
   * **只数已启用分店库存的 SKU** —— 一条店级行都没有的 SKU 走主体总量，不算这家店缺货。
   */
  outOfStockSkus: number;
}
/**
 * 跨店对比（B-11.12.6）· `GET /biz/cross-store/compare?days=30`。
 *
 * <p>门禁与 {@link CrossStoreOverview} 相同（`cross_store_stats` 能力位）。
 */
export interface CrossStoreCompare {
  /** **实际生效**的窗口天数（后端已夹在 1–365）。回显它，端上才知道传 99999 被截成了 365 */
  days: number;
  /** 统计口径的币种 */
  currency: CurrencyCode;
  /**
   * **主体整体评分**（各店的合成，也是 C 端商家卡上显示的那个）。
   * 每家店自己的分在 {@link CrossStoreCompareRow#rating} 上（V155 起）。
   *
   * 【历史】V155 之前 `rvw_review` 只有 `entity_no` 没有 `store_no`，
   * 门店维度的评分没有数据源，所以这个数只能放顶层。
   *
   * <p>渲染成一条「本店铺整体评分」的说明；对比表格里那一列用每行自己的
   * {@link CrossStoreCompareRow#rating}。**别拿这个数去填表格列** ——
   * 那样三家店会显示同一个数字，而这正是 V155 之前的样子。
   */
  rating: number;
  /** 计入评分的评价条数。0 = 还没人评过，显示「暂无评价」而不是 0 颗星 */
  ratingCount: number;
  /** 按店并列，顺序同门店列表 */
  stores: CrossStoreCompareRow[];
}
/**
 * 我的增值包（B-11.13，`GET /biz/plan`）。
 *
 * <p>与运营端那份（`MerchantPlanRow`）刻意是两个类型：运营看的是「这家商家买了什么」，
 * 商家看的是「我有什么、还差什么、能不能试」。挤成一个的结果是商家侧要接一堆
 * 用不上的字段（授予方、降级时间、额度来源），而它们每一个都会被端上误读成给他看的。
 */
export interface MerchantPlan {
  /** 档位码。**文案用 `planName`，不要按 code 自己映射** —— 运营改了名端上不会跟着变 */
  planCode: string;
  /** 档位显示名（「成长版」） */
  planName: string;
  /**
   * ACTIVE 生效中 / GRACE 宽限期（**能力全保留**，7 天）/ EXPIRED 已过期并降级。
   *
   * <p>GRACE 要显示成「即将到期，请尽快续费」而**不是**「已失效」：
   * 他的门店、子账号、跨店数据一样都没少，这时候说失效只会让他打客服电话。
   */
  status: PlanStatus;
  /** 订阅起始时间（毫秒）。null = 还没有过任何订阅 */
  startAt?: number | null;
  /** 到期时间（毫秒）。null = 不到期（免费档） */
  expireAt?: number | null;
  /** 生效门店额度 */
  storeQuota: number;
  /** 已用门店数。**后端算，只数营业中的店** —— 端上自己数会与建店那道闸的口径分岔 */
  storeUsed: number;
  /** 生效子账号额度 */
  staffQuota: number;
  /** 已用子账号数（不含老板本人） */
  staffUsed: number;
  /** 有没有跨店总览与对比 */
  crossStoreStats: boolean;
  /** 试用是否已用过。**一主体一次，永不回退** */
  trialUsed: boolean;
  /**
   * 可试用的目标档位码；null = 现在不能试用（已用过 / 已经是付费档 / 平台没配试用）。
   *
   * <p>端上按它决定要不要显示「免费试用」按钮 —— 不要自己用
   * `planCode === 'FREE' && !trialUsed` 推：那会漏掉「平台把试用天数配成 0」这种情况。
   */
  trialTier?: string | null;
  /** 试用天数，配合 `trialTier` 显示「免费试用 14 天」 */
  trialDays?: number | null;
  /**
   * 因降级被压成只读的门店名。
   *
   * <p>**只含平台压的那几家**，商家自己停用的不在里面 ——
   * 页面要写明是「哪几家」：只说「部分门店已停用」，他得自己一家家点开去找。
   */
  suspendedStores: string[];
  /** 三档对比，顺序即展示顺序（后端按 sort 排好） */
  tiers: PlanTier[];
  /**
   * 同 `suspendedStores` 那几家，带门店号与未完成订单数。
   * `suspendedStores` 保持门店名数组不变（老端直接 join 显示它），新端读这个。
   */
  suspendedStoreDetails?: SuspendedStore[];
  /**
   * 宽限期截止（epoch 毫秒）= 到期 + 7 天；`EXPIRED` 或没有到期日为 null。
   * **后端算好给**，端上不要再按「到期 + 7 天」自己推。
   */
  graceUntil?: number | null;
}
/** 被方案降级压成只读的一家店。 */
export interface SuspendedStore {
  /** 门店号 */
  storeNo: string;
  /** 门店名 */
  name: string;
  /** 还没走完的子订单数（不在已完成 / 已取消 / 已退款）。压店只停新单，这些照常履约 */
  openOrders: number;
}
/** 档位对比的一行。 */
export interface PlanTier {
  /** 档位码。**文案用 planName，不要按 code 自己映射** —— 运营改了名端上不会跟着变 */
  planCode: string;
  /** 名称 */
  name: string;
  /** 门店数配额 */
  storeQuota: number;
  /** 员工数配额 */
  staffQuota: number;
  /** 这一档给不给跨店统计 */
  crossStoreStats: boolean;
  /** 0 = 这一档不提供试用 */
  trialDays: number;
  /** 是不是他现在用的那一档 */
  current: boolean;
}
/**
 * 入驻申请状态（C 端查自己的进度 / 平台端审核队列共用）。
 *
 * 状态机：`PENDING → REVIEWING → APPROVED | REJECTED`，`REJECTED → PENDING`（补料重提）。
 * **APPROVED 是终态** —— 已经建了商家、发了账号，回退没有意义。
 *
 * ⚠️ 这条是**审核**生命周期，与 `Merchant` 上的**经营**状态（ACTIVE/SUSPENDED）无关：
 * 审核发生在商家还不存在的时候，封禁发生在商家已经存在之后。混成一个枚举会让
 * 「驳回一份申请」和「封禁一家店」共用取值，两件事迟早互相踩。
 */
export interface MerchantApplyStatus {
  /** 申请单号 */
  applyNo: string;
  /** 申请时填的店铺名。**存快照** —— 后来改名不该让历史申请跟着变 */
  name: string;
  /** 主体类型。决定分账主体形态与所需资质（ADR-002 §4） */
  subject: MerchantSubject;
  /** 审核状态。迁移见本类型的注释，APPROVED 为终态 */
  status: MerchantApplyReviewStatus;
  /** 驳回理由。**驳回必须写** —— 不写就等于让人猜着改 */
  rejectReason?: string;
  /** 通过后生成的商家单号。未通过时为空 —— 商家在通过之前根本不存在 */
  merchantNo?: string;
  /** 提交时间 */
  createdAt: number;
  /** 审核完成时间。PENDING/REVIEWING 期间为空 */
  auditedAt?: number;

  // ── 以下是**申请时填的原样内容**，用于驳回后回填 ──────────────────
  //
  // 为什么整份带回来而不是只给状态：驳回往往只缺一张执照，
  // 让人从头重填一遍是把「补交」变成「重来」—— 而重来的人有相当一部分就不回来了。
  /** 联系人姓名 */
  contactName: string;
  /** 联系手机号。这是申请人自己填的联系号码，**不是登录号**，不脱敏 */
  contactPhone: string;
  /**
   * 推荐人手机号（V353）。后端 `MerchantApplyVO` 在发，契约此前没接。
   *
   * **端上不展示**：C 端报名这一屏已经不问它了（规则只在官网与企微里出现），
   * 声明它是为了驳回后回填不把这一格丢掉 —— 发奖靠这个号，丢了就找不到推荐人。
   */
  referrerPhone?: string;
  /** 主营类目。C 端报名以「经营范围」的说法出现 */
  category: string;
  /** 店铺简介 */
  desc: string;
  /** 期望经营范围（ADR-009） */
  serviceScope?: ServiceScope;
  /** 期望覆盖的社区 */
  communityNos?: string[];
  /** 已传的资质图（只有图片 URL，看不出是哪种证、什么时候过期） */
  licenses?: string[];
  /**
   * 结构化资质（V79）：**哪张证、证件号、有效期**。
   *
   * ⚠️ 这一段的标题写着「用于驳回后回填」，而此前只回填了 {@link licenses}
   * ——只有图片。**证件类型、编号、有效期三项全丢**，商家重提时得逐格再填一遍，
   * 而这正是本段注释想避免的那件事：「把补交变成重来」。
   *
   * 后端 `MerchantApplyVO` 一直在发它（审核台就靠它看类型与有效期），
   * 端上这里没声明。
   */
  qualificationItems?: QualificationItem[];
  /** 申请时选的行业。驳回回填要用它 —— 换个行业可能连主体类型都得跟着换 */
  industry?: string;
  /**
   * 商家自己写的行业（V360）。只在 `industry === "OTHER"` 时非空。
   * 驳回回填与「我的意向」那一屏都要用它 —— 不带回来这一格就丢了。
   */
  industryNote?: string;
  /**
   * 是否愿意承接自提点（ADR-005）。
   *
   * **只是意愿，不代表点已建立** —— 建点要谈服务费口径，一期由运营在通过后另行处理。
   * 所以商家勾了这一项、通过后却还没看到履约台，是正常的中间状态而不是故障。
   */
  asPickupPoint?: boolean;
  /**
   * <b>这张单是运营代填的</b>（三期）。
   *
   * <p>商户首次登录时必须看到这件事 —— 否则他会发现自己名下凭空有一家店，
   * 而资料是谁在什么时候录的无从得知。
   *
   * <p>给的是布尔而不是代填人账号：他要知道的是「这不是我自己填的」，
   * 运营的员工标识不该发给外部商户。要查是谁填的走审计日志。
   */
  onBehalf?: boolean;
  /**
   * 本人同意《商家服务协议》的时刻（毫秒）；<b>0 / 空 = 尚未同意</b>。
   *
   * <p>⚠️ 空<b>不等于</b>「他拒绝了」，也不等于「这是代填单」——
   * 存量单子同样是空的（协议勾选此前从没落过库，`agreed` 传到
   * `LoginCommand` 就断了）。要分开看 {@link onBehalf}。
   */
  agreedAt?: number;
}

/**
 * 店铺小程序码（海报用，`GET /mp/merchant/{merchantNo}/acode`）。
 *
 * **码是店铺码，不带邀请人**：`wxacode.getUnlimited` 是永久码且每个 appid 总量有限，
 * 一人一张会烧穿额度 —— 而烧穿之后新入驻的商家再也拿不到店铺码。
 * 所以海报归因到**店**，邀请归因走小程序内转发那条路。
 */
export interface StoreAcode {
  /** 码所属的商家。一店一码、生成一次落库复用，所以它就是这张码的身份 */
  merchantNo: string;
  /** PNG 的 base64（不含 `data:` 前缀）。**通道未开启时为 null** —— 端上画一张不带码的海报 */
  imageBase64: string | null;
}

/** Current-store statement projection; source positions and bank routes remain server-side. */
export interface StorePointStatement {
  /** 账单游标ID */
  id: number;
  /** 门店积分账单号 */
  statementNo: string;
  /** 积分类型编码 */
  typeCode: string;
  /** 账单所属门店号 */
  storeNo: string;
  /** 账期起始时间，毫秒时间戳 */
  fromMillis: number;
  /** 账期结束时间，毫秒时间戳 */
  toMillis: number;
  /** 账单当前状态 */
  state: string;
  /** 账单修订号，提交确认或异议时必须匹配 */
  revision: number;
  /** 本修订积分合计 */
  points: number;
  /** 当前异议原因，无异议时为空 */
  disputeReason: string | null;
  /** 历史修订摘要，number为修订号，points为积分数，reason为修订原因 */
  revisions: { number: number; points: number; reason: string | null }[];
}
export interface StorePointStatementPage {
  /** 本页记录 */
  rows: StorePointStatement[];
  /** 下一页游标，无更多记录时保留末尾游标 */
  next: number;
  /** 是否还有下一页 */
  hasMore: boolean;
}
export interface StorePointStatementChange {
  /** 请求幂等号，同一次操作重试保持不变 */
  requestId: string;
  /** 积分类型编码 */
  typeCode: string;
  /** 门店积分账单号 */
  statementNo: string;
  /** 账单修订号，提交确认或异议时必须匹配 */
  revision: number;
  /** 确认或异议的操作原因 */
  reason: string;
}

export interface StorePointStatementLinePage {
  /** 本页记录 */
  rows: { orderNo: string; subOrderNo: string; points: number }[];
  /** 下一页游标，无更多记录时保留末尾游标 */
  next: number;
  /** 是否还有下一页 */
  hasMore: boolean;
}

/** Receipt of an audited statement decision; this does not assert bank payout success. */
export interface StorePointStatementReceipt {
  /** 请求幂等号，同一次操作重试保持不变 */
  requestId: string;
  /** 已受理的操作类型 */
  operation: string;
  /** 积分类型编码 */
  typeCode: string;
  /** 操作关联的账单号 */
  reference: string;
  /** 操作受理时间，毫秒时间戳 */
  at: number;
}

/** Server-projected earning for an authorized order; accepted work is not an account credit. */
export interface OrderPointsEarning {
  /** Parent order identifier for the reward inspection. */
  orderNo: string;
  /** Unique points-type code; separate points types never share balances or rules. */
  typeCode: string;
  /** Human-readable name displayed for this business resource. */
  name: string;
  /** ISO currency code determining the interpretation of monetary amounts. */
  currency: string;
  /** Current processing projection for the submitted business operation. */
  state: OrderPointsEarningState;
  /** Processing state of the order's points hold, consumption and subsequent returns. */
  redemptionState: OrderPointsRedemptionState;
  /** Points actually consumed by this order's completed redemption. */
  usedPoints: number;
  /** Processing state of points returned for this order's refund. */
  refundState: OrderPointsRefundState;
  /** Points actually returned to the account by completed refund operations. */
  returnedPoints: number;
  /** Original expected reward points frozen when the order was accepted. */
  expectedPoints: number;
  /** Reward points actually posted to the account ledger. */
  grantedPoints: number;
  /** Granted points still awaiting conversion to an available balance. */
  pendingPoints: number;
  /** Granted points that have become available for use. */
  availablePoints: number;
  /** Previously granted points subsequently recovered by refunds or reversals. */
  reclaimedPoints: number;
  /** Business reason recorded for the operation, rejection or manual recovery. */
  reason: string | null;
}
