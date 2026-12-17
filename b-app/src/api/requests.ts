import type {CurrencyCode, StoreLifecycle} from "@shared/types";
import type { PayStoreMethodMode } from "./pay";
// B 端请求类型（wire contract）—— **入参的唯一真源**。
//
// 为什么需要这一层（与 C 端 `api/requests.ts` 同一个理由）：
//   contract.ts 的方法签名是位置参数（`mShip(orderNo, expressNo)`），页面调着方便，
//   但**实际发到网络上的是一个对象**。两者是两回事，只有后者才是与服务端的约定。
//   没有这层类型，`openapi-b.yaml` 里的 requestBody 只能是空的 —— 而生成器自己写着
//   「从方法签名反推 body 是猜，猜出来的契约比没有契约更坏」，于是干脆不生成。
//   结果是后端要实现的 35 条 B 端端点**没有入参定义可依**，只能靠读前端源码。
//
// 怎么强制不漂移：
//   http.ts 发出去的 body 一律标 `satisfies XxxReq` —— 字段名写错、少传、多传都在编译期报错。
//
// 为什么不放进 packages/shared：
//   ADR-007 §3 的边界：contract 层不共享。B 端有自己的 `/biz/**` 入参，
//   放一起会诱导两端互相复用不该复用的东西。
import type {
  ArrivalIssueKind,
  AudienceItem,
  CampaignDraft,
  SettleAccountType,
  StaffRole,
  DeliveryRule,
  GoodsStatus,
  GrantType,
  MerchantApplyReq,
  OrderStatus,
  GoodsParam,
  StoreProfile,
  SaleMode,
  RefundMode,
} from "@shared/types";
import type { GoodsDraft, GoodsEntrySource } from "./contract";
import type { OfflineRecordMethod, OfflineRecordStatus } from "./pay";
import type { ZipPick } from "@shared/ports/zip-media";

export interface CouponIssueReq {
  /** 定向发放的会员人群号。 */
  segmentNo?: string | null;
  /** 本次发放选择的受众条件。 */
  audiences?: AudienceItem[];
  /** 默认关闭。开启时按发券当时的 COUPON 场景判断站内消息资格。 */
  reachableOnly?: boolean;
}

// ---------------------------------------------------------------- 预约排期

/** 开一个时段。容量必须 ≥ 1 —— 0 等于开了个约不上的档，而它在列表里看着正常 */
export interface AppointmentSlotOpenReq {
  /** 开始时刻（毫秒） */
  startAt: number;
  /** 结束时刻（毫秒） */
  endAt: number;
  /** 这一档能约几个人 */
  capacity: number;
}

// ---------------------------------------------------------------- 门店送货方式（方案 v4）

export interface StoreFulfillmentSaveReq {
  /** 门店号（09-API设计 §0.6：不进路径）；不传 = 所选门店（X-Store-No） */
  storeNo?: string;
  /** 全量：四路各一条。channel 值域 = 商家可配四路，服务端在写入口拦越界 */
  channels: Array<{
    channel: string;
    enabled: boolean;
    /** 仅 EXPRESS：运费模板号，空 = 平台默认 */
    templateNo?: string | null;
    /** 仅 NEIGHBOR_PICKUP：取货点引用，全量替换；不传 = 不改 */
    pickupNos?: string[];
    /** P2：ALL / SUBSET；不传 = 不改 */
    scopeMode?: string;
    /** P2：SUBSET 时适用的范围项 area_no，全量替换 */
    areaNos?: string[];
  }>;
}

/** 商家自建自提点（P1）。坐标必填：没坐标的点买家用定位永远找不到 */
export interface PickupSelfBuildReq {
  /** 门店号 */
  storeNo: string;
  /** 名称 */
  name: string;
  /** 地址 */
  address: string;
  /** 纬度 ×1e6，同上 */
  latE6: number;
  /** 经度 ×1e6。**全站坐标一律 gcj02** */
  lngE6: number;
  /** 营业时间，人读的一行字 */
  openHours?: string;
  /** 不传 = 按坐标就近归到已开通社区 */
  communityNo?: string;
}

// ---------------------------------------------------------------- 账号与入驻

export interface MerchantLoginReqBody {
  /** 登录方式。**商家池与 C 端用户池是两套账号**，同一手机号登两端是两个身份 */
  grantType: GrantType;
  /** `WX_MINI`: wx.login code；`PHONE_OTP`: 手机号 */
  principal: string;
  /** `PHONE_OTP`: 验证码 */
  credential?: string;
  /**
   * 是否勾选了用户协议与隐私政策 —— 注册的合规前置，服务端要留痕。
   *
   * 登录页一直在发（`{ ...req }` 把 `LoginReq.agreed` 带了出去），
   * **漏的是这里没声明**，于是生成的 OpenAPI 里没有它，而后端 `LoginReq` 有。
   * 这类漏声明比漏发更难发现：联调时一切正常，直到有人照着 spec 写另一个客户端。
   */
  agreed?: boolean;
}

/** 入驻申请。字段与共享层的 `MerchantApplyReq` 一致，这里只是给契约一个稳定的 DTO 名 */
export type MerchantApplyReqBody = MerchantApplyReq;

// ---------------------------------------------------------------- 问题回报与版本（TDD-商户App问题回报与版本）

import type { FeedbackCategory, FeedbackDiagnostic } from "@shared/types";

/**
 * 提交问题回报。**正文严、附带资料宽**：分类、描述（去首尾空白 1–1000 字）、版本号不合规 → 10400；
 * 其余字段超长截断、不认得的平台归 OTHER，一律不拒单。端上输入框「至少 4 字、最多 500 字」是更严的端上约束。
 */
export interface SubmitFeedbackReq {
  /** 分类：BUG / PAYMENT / IDEA / OTHER */
  category: FeedbackCategory;
  /** 描述，去首尾空白后 1–1000 字 */
  description: string;
  /** 从哪个错误进来（≤64，超长截断） */
  errorCode?: string;
  /** 从哪一页进来（≤128，超长截断） */
  page?: string;
  /** 当前门店号；不属于本账号会被丢弃（照常落库） */
  storeNo?: string;
  /** App 版本（必填，≤32） */
  appVersion: string;
  /** android / ios；其它值归 OTHER */
  platform?: string;
  /** 诊断，最多留最后 300 条 */
  diagnostics?: FeedbackDiagnostic[];
}

/** 版本检查的查询参数 */
export interface AppVersionQuery {
  /** android / ios，不分大小写 */
  platform: string;
  /** 当前版本号；带了才回 upgradeRequired */
  build?: string;
}

// ---------------------------------------------------------------- 店铺

export type SaveStoreReqBody = StoreProfile;

export interface ShareKitQuery {
  /** 不传即整店分享素材；传了就是单品的 */
  goodsNo?: string;
}

// ---------------------------------------------------------------- 会员凭证

/** 仅提交扫描凭证与选定门店；租户、主体及操作人身份由后端会话确定。 */
export interface ResolveMemberCodeReq {
  /** 扫描获得的统一会员码凭证。 */
  memberCode: string;
  /** 当前选定的门店编号。 */
  storeNo: string;
}

// ---------------------------------------------------------------- 商品

export interface GoodsListQuery {
  /** 页码，从 1 起 */
  page?: number;
  /** 每页条数 */
  size?: number;
  /**
   * 按商品状态过滤。B 端能看到全部状态，C 端只看得到 ON_SALE。
   *
   * <p>`OUT_OF_STOCK` **不是 `GoodsStatus` 的一员**：库里没有这个状态列，
   * 它按「所有 SKU 可用量都 ≤ 0」算出来，且与在售**不互斥**
   * —— 一件在售商品照样能全规格断货。B-4.1 一直写着这一筛，代码里此前没有。
   */
  status?: GoodsStatus | "OUT_OF_STOCK";
  /**
   * 按标题模糊搜。**服务层一直支持，端点此前写死传 null** ——
   * 于是商品页没有搜索，而商品一多这一页就只能靠滚。
   */
  keyword?: string;
  /**
   * 按类目筛（通常是二级）。与 `keyword` 是同一种遗漏：服务层一直支持，
   * 端点写死传 null。类目变必填之后，按类目找货是商家的主路径。
   */
  categoryNo?: string;
}

/**
 * 保存商品的**线上格式**，与页面用的 {@link GoodsDraft} 不同形状。
 *
 * <p>后端要的是「基准语言的那一份 + 三语 map」两个字段，而不是一个三语对象。
 * 此前这里直接 `= GoodsDraft`，于是端上把 `title` 当对象发过去，
 * 后端反序列化直接抛 —— **b-app 保存商品在真实后端上一次都没成功过**，
 * 而 mock 上完全正常，所以没人发现。拍平在 `http.ts` 里做，页面不受影响。
 */
export interface SaveGoodsReqBody {
  /** 商品单号。新建时不传，编辑时必传 */
  goodsNo?: string;
  /** 基准语言（zh-CN）的标题。后端按 Accept-Language 下发时的兜底 */
  title: string;
  /** 基准语言（zh-CN）的副标题/卖点 */
  subtitle: string;
  /** 标题的三语原文，键是 Lang。缺译的语言按 R9 回落展示中文 */
  titleI18n: Record<string, string>;
  /** 副标题的三语原文，同上 */
  subtitleI18n: Record<string, string>;
  /**
   * 类目单号。**必填，且是唯一的分类输入** ——
   * 商品形态（生鲜要截单、服务不发货、iOS 可售规则）由它派生，请求体里不再有 `type`。
   */
  categoryNo: string;
  /** 封面图 URL（来自 mUploadImage）。漏传的话 C 端列表里是一块留白，且不报错 */
  cover?: string;
  /** 详情轮播图 */
  images?: string[];
  /** 详情区长图。**空数组也要发** —— 与 images 同一口径，不发就删不掉 */
  detailImages?: string[];
  /** 图文详情正文（纯文本）。**空串也要发** —— 后端「不传 = 不改」，删光了不发就删不掉 */
  detail?: string;
  /**
   * 商品参数（产地/保质期/材质…）。**整份覆盖，空数组也要发**。
   *
   * <p>此前这个字段**契约里没有、http.ts 也没发** —— 而编辑页一直在收集它
   * （`goods-edit` 里那一栏和 `paramValues` 都在）。于是商家填完保存，
   * 参数原地消失，且不报错：后端把 `params == null` 当「不改」，
   * 所以旧值还在、新填的进不去、想删的删不掉。
   */
  params?: GoodsParam[];
  /** 空数组 = 单规格。非空则 skus 必须是各组选项的笛卡尔积 */
  specGroups: GoodsDraft["specGroups"];
  /** 支持的履约方式；不传 = 不改（新建默认四种全支持） */
  fulfillments?: string[];
  /** SKU 列表。单规格商品也有且仅有一条 */
  skus: GoodsDraft["skus"];
  /** 每人限购，0 = 不限。不传 = 不改 */
  limitPerUser?: number;
  /** 生鲜段：截单 / 到货描述 / 是否按实称 / 产地。不传 = 不改 */
  fresh?: GoodsDraft["fresh"];
  /** 服务段：时长 / 可核销门店。不传 = 不改 */
  service?: GoodsDraft["service"];
  /** 拼团档：起团人数 + 团价，要么都给要么都不给 */
  groupBuy?: GoodsDraft["groupBuy"];
  /**
   * 引用的平台标准品。传了它，服务端会用标准品的 categoryNo 与 optionCode
   * **覆盖**请求里的值；不传 = 自建品 / 脱离标准品。
   */
  stdNo?: string;
  /**
   * 销售方式（V340）。不传 = 不改。草稿回读（mGoodsDraft）靠 `...d` 原样带回 ——
   * 所以这里必须声明，否则编辑一件有草稿的仅活动商品，再存一次就冲回了正常售卖。
   */
  saleMode?: SaleMode;
  /**
   * 限购地区：不卖到的省级 regionCode。**整份覆盖，空数组 = 清空恢复全国**；不传 = 不改。
   *
   * <p>2026-10-07 之前这个字段不在这里，`http.ts` 逐字段重建请求体时也就没有它 ——
   * 页面一直在交，到这一层被丢掉：生产上没有一件商品存下过限购地区，而 mock 收整个对象、照常显示。
   */
  restrictedRegions?: string[];
  /** 运费模板（ADR-031）：平台模板号。不传 = 不改；空串 = 跟随门店 */
  freightTemplateNo?: string;
  /** 这一版怎么录的，只进提交历史。不传 = 后端按 MANUAL 记（同一次丢失，历史那一列恒为「手填」） */
  entrySource?: GoodsEntrySource;
}

export interface ToggleGoodsReq {
  /** 目标状态：true 上架、false 下架。下架后详情页仍可访问但不可下单 */
  onSale: boolean;
}

export interface SaveStockReq {
  /** 要改库存的 SKU */
  skuNo: string;
  /** 改后的库存数。**是绝对值不是增量** */
  stock: number;
}

export interface UploadImageReq {
  /** 端上的临时文件路径。真实实现走 multipart，这里是 mock 与 H5 的折中 */
  tempPath: string;
}

/**
 * 自动生成图文详情。**主图可选** —— 没图时模型只按文字写，
 * 写出来更泛，但总比让商家对着空白框强。
 */
/**
 * 「自动生成」一次往返的结果：详情正文 + 替商家挑好的商品参数。
 *
 * <p>两件事同一个端点，因为商家点的是同一个按钮；新开一条 /biz 端点要在七处登记，
 * 为一个附带结果不值当。
 */
export interface DescribeGoodsRes {
  /** 空串 = 没生成出来。不是错误，提示一句即可 */
  detail: string;
  /**
   * 按**这一类目的参数模板**挑的值，可能为空数组。
   *
   * <p>是挑不是写：候选由平台的类目模板给定，模型只能在里面选，后端返回前还会逐个核验。
   * <b>同样是草稿</b> —— 端上摆成待确认，商家点了才落到表单里。
   */
  params: Array<{ dimNo: string; name: string; code: string; label: string }>;
}

export interface GoodsTextParse {
  /** 模型识别出的商品名，置信度不足时为空 */
  title?: string | null;
  /** 规格维度草稿（LLM 归类，P1 空） */
  specs: { name: string; options: string[] }[];
  /** 参数草稿（LLM 从类目模板挑，P1 空）。source=llm/rule */
  params: {
    dimNo: string; name: string; label: string; source: string; confidence: number;
    /** 原文叫法（净重）。`name` 是对上之后的标准名（净含量）。端上靠它找同义的旧自由参数 */
    rawName?: string;
  }[];
  /** 抽到的价（分）。带「元/￥」才算 */
  pricesMinor: number[];
  /** 重量/净重候选原文（4.5斤/140g） */
  weights: string[];
  /** 承运商（顺丰/圆通…） */
  carriers: string[];
  /** 履约方式。有快递→["EXPRESS"]（对齐 FULFILLMENT） */
  fulfillment: string[];
  /** 不发货区域文本，可空。**只回文本，不改运费模板**（经营范围那条跳转用） */
  excludeRegionText: string | null;
  /**
   * 不发货/限购地区 → 省级 regionCode（#3/#4①）。规则省名 ∪ LLM 省名映射去重。
   * 确认层确认后落进商品 restrictedRegions（反选器同一字段）。与 excludeRegionText 并存。
   */
  restrictedRegions: string[];
  /** 1=识别出了东西，0=没认出来 */
  confidence: number;
}

/** 压缩包分类的来源：全部来自模型 / 全部按目录规则 / 两者都有 */
export type ZipPlanSource = "LLM" | "RULE" | "MIXED";

/** 压缩包里的一个文件 */
export interface ZipPlanFile {
  /** 包里的相对路径（目录名、文件名就是模型分类的主要线索） */
  path: string;
  /** 图片宽，px；txt 或读不到时不传 */
  width?: number;
  /** 图片高，px；长图（高明显大于宽）倾向详情 */
  height?: number;
}

/** 压缩包分类请求（TDD-商品压缩包导入 AC11/AC12） */
export interface ZipPlanReq {
  /** 商品名，帮模型认出与这件货无关的图；可空 */
  title?: string;
  /** 当前类目；可空 */
  categoryNo?: string;
  /** 文件清单，系统文件已滤掉；超过 200 个服务端拒绝 */
  files: ZipPlanFile[];
  /** 根目录 txt 的前 500 字，帮模型判断它是不是商品文案；可空 */
  txtPreview?: string;
  /** 目录规则的分法，每个文件一条：模型那一条不合格时用它 */
  ruleHint: ZipPick[];
}

/** 服务端解压回来的一张图：已经过校验、落进媒体库，端上不用再逐张传 */
export interface ZipImportedFile extends ZipPlanFile {
  /** 媒体库里的稳定相对路径。有它就直接用，不要再 mUploadImage */
  url: string;
}

/**
 * 服务端解压结果（小程序端专用——那一端没有 plus.zip）。
 *
 * <p>`texts` 是包里的 txt：端上没有本地文件可读，内容只能随清单一起带回来。
 */
export interface ZipImported {
  /** 包里的图片：已过校验并落进媒体库，每条带 url，端上不用再传 */
  files: ZipImportedFile[];
  /** 包里的 txt：相对路径 → 内容。端上没有本地文件可读，只能随清单带回来 */
  texts: Record<string, string>;
}

/** 压缩包分类结果 */
export interface ZipPlan {
  /** 这份分法来自哪里 */
  source: ZipPlanSource;
  /** 每个文件一条，去向与顺序 */
  items: ZipPick[];
}

export interface ParseTextReq {
  /** 商家贴进来的原文（商品描述、规格、价格、不发货地区混在一起都行），上限 2000 字 */
  text: string;
  /** 当前选中的类目。给了才能把参数对到这个品类的标准参数；不给 = 参数都按自由参数回 */
  categoryNo?: string;
}

export interface DescribeGoodsReq {
  /** 图片地址 */
  imageUrl?: string;
  /** 商品名。必须有，否则模型只能瞎编 */
  title: string;
  /** 副标题 */
  subtitle?: string;
  /** 类目号 */
  categoryNo?: string;
  /**
   * **已经填好的商品参数**。不传时后端的提示词与加这个字段之前逐字相同。
   *
   * 传它的理由：提示词写死了「你只知道商品名、卖点、类目这三项，别的一概不知道」——
   * 那是两次编造（「散养土鸡蛋…蛋黄饱满」「明早截单，后天一早送到」）换来的规则。
   * 商家已填的参数是经过候选值核验的事实，模型照抄不算编，所以**补事实而不是放宽规则**。
   *
   * 只发中文名与中文值（`{ name: "产地", label: "山西运城临猗" }`），不发 dimNo/code：
   * 模型认得前者。售后类参数后端会挡掉（那是我们兑不了的承诺）。
   */
  params?: Array<{ name: string; label: string }>;
}

export interface RecognizeGoodsReq {
  /** 待识别的商品图 URL（先走 upload/image 拿到）。返回识别出的标题与类目建议 */
  imageUrl: string;
}

export interface SpecTemplatesQuery {
  /** 按**品类**过滤平台模板（兜底那一层）；不传则返回全部 + 商家自存 */
  categoryType?: string;
  /**
   * 已选**类目**。传了才拿得到类目级模板 —— 那是「专门给这一类的」那批，
   * 且会用同名规格组顶掉品类兜底。
   */
  categoryNo?: string;
}

export interface SaveSpecTemplateReq {
  /** 规格维度名，如「重量」 */
  name: string;
  /** 可选值列表。存成商家自己的模板（scope=MERCHANT），不影响平台模板 */
  options: string[];
}

// ---------------------------------------------------------------- 跨店对比

export interface CrossStoreCompareQuery {
  /**
   * 回看天数（含今天）。不传 = 30。
   *
   * 后端会夹在 1–365 并在返回体的 `days` 里回显 —— **窗口按回显的那个画**，
   * 不要照着自己发出去的值写「近 N 天」：传 99999 时两个数会对不上。
   */
  days?: number;
}

// ---------------------------------------------------------------- 订单与履约

export interface OrderListQuery {
  /** 页码，从 1 起 */
  page?: number;
  /** 每页条数 */
  size?: number;
  /** 按订单状态过滤，不传为全部 */
  status?: OrderStatus;
  /**
   * 看全部门店的单，不传/false 只看**当前门店**。
   *
   * ⚠️ 后端一直支持这个参数，端上从没传过 —— 于是订单页恒等于「当前门店」，
   * 而界面上既没有门店名也没有切换入口，多门店老板会以为自己看到的是全部。
   *
   * 「全部」对老板和店员**不是一回事**：老板的全部是主体名下所有店，
   * 店员的全部只是他被授权的那几家。这个区分在后端（allowedStoresOrAll），
   * 端上只管传不传。
   */
  allStores?: boolean;
}

/** 改门店发货设置（`mSaveShipSetting`）。**空串 = 改回默认**（门店名 / 店主手机 / 门店地址） */
export interface SaveShipSettingReq {
  /** 门店号（09-API设计 §0.6：不进路径）；不传 = 所选门店（X-Store-No） */
  storeNo?: string;
  /** 寄件人，≤64 字。空 = 门店名 */
  senderName: string;
  /** 寄件电话：手机或座机，数字与短横 7–20 位。空 = 店主登录手机 */
  senderPhone: string;
  /** 寄件地址，带省市区的整条，≤255 字。空 = 门店地址 */
  address: string;
  /** 默认快递公司，微信 delivery_id。空 = 不预选 */
  carrier: string;
  /** 默认包裹重量（克），100–30000。null = 不预填 */
  weightG: number | null;
}

/** 快递报价（`mExpressQuotes`，GET 查询参数）。重量公斤，0.1–30 */
export interface ExpressQuotesQuery {
  /** 申报重量（公斤），0.1–30。快递员上门称重后以计费重量为准 */
  weightKg: number;
}

/** 叫快递（`mBookExpress`）。重量公斤，0.1–30 */
export interface BookExpressReq {
  /** 微信 delivery_id */
  carrier: string;
  /** 申报重量（公斤），0.1–30。快递员上门称重后以计费重量为准 */
  weightKg: number;
}

export interface ShipReq {
  /** 快递单号。填了即视为已发货，订单流转到 SHIPPED */
  expressNo: string;
  /**
   * 快递公司，取 `EXPRESS_COMPANIES` 里的码（微信 delivery_id，如 SF / ZTO）。
   *
   * **与运单号成对必填**：微信发货信息录入缺一就拒（268485226 / 268485227），
   * 而不报的后果是那笔订单的货款一直冻在微信那边 —— 买家无感，商家几天后才发现。
   */
  expressCompany: string;
  /** Explicitly confirm shipping after the server detects a pre-existing carrier trace. */
  confirmExistingTrace?: boolean;
}

export type SaveDeliveryRuleReqBody = DeliveryRule;

export interface MarkArrivedReq {
  /** 批量：一次到货通常是一整批，逐单调用会让通知发成 N 条 */
  orderNos: string[];
  /**
   * 给哪个自提点登记；**不传 = 当前门店的那个点**。
   *
   * 一个商家两家店两个点是常态（自提点归属到门店之后）。不传且当前门店没有点时
   * 后端会拒 —— 而不是悄悄登记到另一个点上。
   */
  pickupNo?: string;
}

export interface VerifyReq {
  /**
   * 取货码。字段名必须是 `verifyCode` —— 后端 `BizPickupController.VerifyReq` 收的是它。
   * 这里曾经写作 `code`：**路径对得上、body 对不上**，守卫只比路径看不出来，
   * 联调时才会以 400 的形式暴露。
   */
  verifyCode: string;
  /** 代客核销（老人没带手机，店主代为确认）。留痕在服务端 */
  onBehalf?: boolean;
}

/** 批量核销（后端已实现 `/biz/pickup/verify/batch`）。高峰期一个个扫码是真实痛点 */
export interface VerifyBatchReq {
  /**
   * 一批取货码。**逐条尝试、不整批回滚** —— 失败的逐条回报（见 `VerifyBatchResult`），
   * 否则一张废码会让另外几单白扫。
   */
  verifyCodes: string[];
}

export interface ReportShortageReq {
  /** 出问题的 SKU */
  skuNo: string;
  /** 问题类型：少件 / 破损。两者的售后责任判定不同 */
  kind: ArrivalIssueKind;
  /** 缺/坏了几件。此前端上不收集这个数，后端落库恒为 1，分拣汇总的短缺数字从设计上就是错的 */
  qty: number;
  /** 情况说明。承接方填，供货方与平台据此定责 */
  note: string;
}

// ---------------------------------------------------------------- 售后

export interface HandleAfterSaleReq {
  /**
   * 驳回理由，**必填**（后端 `@NotBlank`）：用户拿不到理由只能升级平台，
   * 平台再回头问商家，多绕一圈。
   * 字段名是 `remark` 不是 `reply` —— 后端 `BizAfterSaleController.RejectReq` 收的是它。
   */
  remark: string;
}

/** 同意售后（TDD-售后规则 §2.4）。对应后端 `BizAfterSaleController.ApproveReq`。 */
export interface ApproveAfterSaleReq {
  /** 同意说明，可空 —— 驳回才强制，同意不强制 */
  remark?: string;
  /** 商家核定退款额(分)，可空。**仅已签收可传**（部分退款，AC9）；默认全额 */
  refundMinor?: number;
  /** 退款形式，可空（默认现金）：CASH / POINTS（AC10） */
  refundMode?: RefundMode;
}

// ---------------------------------------------------------------- 团购与报价

export interface CreateGroupReq {
  /** 要开团的商品，必须是本店已上架商品 */
  goodsNo: string;
  /** 页面上选的拼团活动；与这件货此刻所在的活动对不上时后端拒 */
  activityNo?: string;
  /** 成团范围（自提点）；不传 = 不限点 */
  pickupNo?: string;
}

/** 报名平台活动（s28 下半「报名信息」） */
export interface EnrollReq {
  /** 报名的货：必须是自己的、在售的 */
  goodsNos: string[];
  /** 报多少份 */
  quota: number;
}

/** 散团 */
export interface DissolveGroupReq {
  /** 散团原因，写进参团买家的退款记录；可空 */
  reason?: string;
}

/**
 * 报价。四个字段名全部按后端 `BizQuoteController.QuoteReq` 对齐 ——
 * 此前前端发的是 `{priceMinor, minCount, desc}`，后端收的是
 * `{unitPriceMinor, minQty, note, validDays}`，**没有一个对得上**，联调必 400。
 */
export interface QuoteReq {
  /** 单价（最小货币单位）。名字带 unit 是有意义的：报的是单价不是总价 */
  unitPriceMinor: number;
  /** 起订量 */
  minQty: number;
  /** 报价说明：规格、材质、是否含安装等，供发起人比价 */
  note: string;
  /** 报价有效期（天）。后端不传时默认 7 天 —— 报价不能无限期挂着 */
  validDays?: number;
}

// ---------------------------------------------------------------- 评价

export interface ReplyReviewReq {
  /** 回复内容。公开展示在评价下方，一条评价只能回一次 */
  reply: string;
}

export interface AppealReviewReq {
  /** 申诉理由。这是**唯一**能把差评送进平台裁决台的入口 */
  reason: string;
  /** 举证图：聊天记录、物流截图 */
  images?: string[];
}

// ---------------------------------------------------------------- 营销

export type SaveCampaignReqBody = CampaignDraft;

export interface ToggleCampaignReq {
  /** 目标状态：true 启动、false 暂停。暂停不影响已领取的券 */
  running: boolean;
}

/**
 * 提交收款进件。
 *
 * @property settleAccount 结算账号**明文**。只在这一次请求里存在 ——
 *   服务端转给通道后只留掩码，任何回显都是掩码（ADR-002 §5）。
 *   端上也不要缓存它：表单提交完就清空。
 */
export interface SubmitPaymentReq {
  /** 给哪个通道进件，如 WECHAT */
  payChannel: string;
  /** 结算账户形态。不传时后端按法律形态取默认（小微打个人、其余对公） */
  settleAccountType?: SettleAccountType;
  /** 结算账号明文。见上方说明：**不落库、不进日志、不回显** */
  settleAccount: string;
  /** 资质图地址。小微免传，个体户与企业必传 */
  licenses?: string[];
  /** 进件联系人。通道核对资料时联系他，不一定等于登录人 */
  contactName?: string;
  /** 进件联系电话 */
  contactPhone?: string;
  /**
   * 为**哪家门店**进件；不传 = 主体级默认号（单店永远走这条）。
   *
   * 传它就是在走「分开结算」：微信侧一个商户号只能绑一个结算账户，
   * 两家店各收各的钱，就得进件两次拿两个号。
   */
  storeNo?: string;
  /** 给哪张证照进件，可空 = 当前证照。多证照的老板在证照详情页进来时会带上它 */
  entityNo?: string;
}

/** 新建/改名门店。门面其余部分（公告/营业时间/主推）走 SaveStoreReqBody */
/**
 * 从地图上选中的点直接开通聚落 —— 商家侧没有「提报/等审核」这一步了。
 * 重复由后端三道闸挡（村码 / 同街道归一名 / 坐标 150 米内），撞上返回既有那条。
 */
export interface OpenFromMapReq {
  /** 名称 */
  name: string;
  /** 地址 */
  address?: string;
  /** 纬度 ×1e6，同上 */
  latE6: number;
  /** 经度 ×1e6。**全站坐标一律 gcj02** */
  lngE6: number;
  /** 端上已知的街道码（9 位），只在服务端逆地理不可用时兜底 */
  streetCode?: string;
}

export interface StoreEditReq {
  /** 改名时要改的门店号（09-API设计 §0.6：不进路径）；不传 = 所选门店。新建时不用传 */
  storeNo?: string;
  /** 门店名 */
  name: string;
  /** 门店地址 */
  address?: string;
  /**
   * 这家店摆哪些货架（**只有新建时有意义**，改名时后端忽略）。
   *
   * <p><b>不传 = 复制默认店的</b>：多门店商家开分店卖的多半是同一批货，
   * 从零勾选是纯负担。一个都没有也合法 —— 建品时会自动加入。
   */
  categoryNos?: string[];
  /**
   * 这家店挂在哪张证照下（多证照）。
   *
   * <p><b>不传 = 当前证照</b>，与单证照时代一模一样 —— 只有一张证照的账号
   * 端上整个不渲染这一步。传了别人的证照号后端直接 403，不会静默落到当前这张。
   *
   * <p>注意**额度按证照算**：挂到另一张证照下时撞的是那张的门店额度，
   * 而不是当前这张的。这是应该的，额度是那张证照买的。
   */
  entityNo?: string;
}

/** 停用/启用（门店与员工共用同一个形状） */
export interface SetActiveReq {
  /** true 启用 / false 停用 */
  active: boolean;
}

/** 停用/启用员工：员工账号号走请求体（09-API设计 §0.6） */
export interface SetStaffStatusReq extends SetActiveReq {
  /** 员工账号号 */
  mchAccountNo: string;
}

/** 门店启用 / 停用：只动生命周期（TDD-门店状态三维拆分）。关店只能运营端做 */
export interface SetStoreLifecycleReq {
  /** 门店号（09-API设计 §0.6：不进路径）；不传 = 所选门店（X-Store-No） */
  storeNo?: string;
  /** 只收 ACTIVE 启用 / DISABLED 停用；PENDING_OPEN、CLOSED 后端拒 */
  lifecycle: StoreLifecycle;
}

/** 换门店收款号。**不传或传空 = 回到主体默认号**，这是合法操作不是清空错误 */
export interface SetStorePaymentReq {
  /** 门店号（09-API设计 §0.6：不进路径）；不传 = 所选门店（X-Store-No） */
  storeNo?: string;
  /** 目标收款商户号。只能是本主体已开通的号；空 = 回到主体默认号 */
  payMerchantNo?: string;
}

/**
 * 设门店代码（V357）—— 对外链接 `hxmall.top/s/<代码>` 里露出来的那一段。
 *
 * **空串 = 清掉它**（链接回落系统发的店铺码），不是「不改」。
 * 所以这个字段是必填的 string 而不是可选 —— 可选会让「清掉」与「没传」长得一样，
 * 而后端对这两种情况的处理不同。
 */
export interface SetStoreSlugReq {
  /** 门店号（09-API设计 §0.6：不进路径）；不传 = 所选门店（X-Store-No） */
  storeNo?: string;
  /** 门店代码。小写字母/数字/连字符，3-32 位，首尾不是连字符；空串 = 清掉 */
  slug: string;
}

/** 加员工。提交手机号或邮箱。 */
export interface AddStaffReq {
  /** 员工登录手机号，可用邮箱代替。 */
  loginPhone?: string;
  /** 员工登录邮箱，由员工验证后绑定认证身份。 */
  loginEmail?: string;
  /** 员工显示名。 */
  displayName?: string;
  /** 公司内唯一的 4–8 位员工编号。 */
  employeeCode?: string;
  /** 有初始门店角色时同时提交门店和角色。 */
  storeNo?: string;
  /** 在所选门店授予的角色码。 */
  role?: StaffRole;
}

/**
 * 授予或撤销**一个**门店角色。
 *
 * **增量式，不是覆盖式**：这一次只动 `role` 这一个角色，不碰他在这家店的其他角色。
 * 覆盖式在多角色下是错的 —— 老板想「再加一个配送员」，结果把「店员」冲掉了。
 */
export interface GrantStoreReq {
  /** 员工账号号（09-API设计 §0.6：不进路径） */
  mchAccountNo: string;
  /** 授权到哪家店。只能是本主体的门店 */
  storeNo: string;
  /**
   * 要授予/撤销的那一个角色：预置角色码（MANAGER / CLERK / PICKER / COURIER / CS）
   * **或本商户的自定义角色码**（`POST /biz/roles` 建的那些；V71 起按 `mch_role` 有无该行判）。
   * 不能是 `OWNER`（老板不在门店角色表里）。
   */
  role: StaffRole | (string & {});
  /** true 授予（默认）、false 撤销。撤到一个不剩 = 从这家店移除他 */
  granted?: boolean;
}

/** 员工登录。与商家登录同形状，但打的是另一个端点、解析出的是另一套身份 */
export interface StaffLoginReq {
  /** 员工的登录手机号（老板在员工管理里加的那个） */
  phone: string;
  /** 短信验证码 */
  code: string;
}

// ── 进销存单据的请求体 ──────────────────────────────────────────────────
// 对着 `BizStockDocController` 的 record 抄。`occurredAt` 是**发生日期**
// 而不是录入时间：昨天进的货今天补录，账要落在昨天。

import type { StockLineReq } from "@shared/types";

export interface StockInboundReq {
  /** PURCHASE 采购 / RETURN 退货 / TRANSFER_IN 调拨入 / COUNT_GAIN 盘盈 / OTHER */
  sourceType: string;
  /** 供应商**随手填的一行字，不建档案** —— 小店的供应商是微信里那个人 */
  supplierName?: string;
  /** 业务发生时刻。**不是录入时刻** —— 昨天进的货今天补录，账要落在昨天 */
  occurredAt?: string;
  /** 备注 */
  remark?: string;
  /** 明细行。空数组会被拒 —— 一张没有行的单据落库之后没人能解释它是什么 */
  lines: StockLineReq[];
}

export interface StockOutboundReq {
  /** SALE 销售 / TRANSFER_OUT 调拨出 / SCRAP 报损 / COUNT_LOSS 盘亏 / INTERNAL 领用 /
   *  RETURN_SUPPLIER 退供应商 / OTHER。
   *  **SALE 不接受手工创建** —— 否则商家能凭空造销量 */
  purpose: string;
  /** SCRAP 必填：BROKEN 损坏 / EXPIRED 过期 / GIFT 赠送 / OTHER。**枚举不是自由文本** */
  reasonCode?: string;
  /**
   * 去向类型：`SUPPLIER`。**空 = 没有去向**（报损就是没有去向的那一种）。
   *
   * 与 `reasonCode` 是两个维度：那个答「为什么出」，这个答「出给谁」。
   * 合成一个的话，「这个月报损多少」与「这个月退货多少」在报表上再也分不开。
   */
  targetType?: string;
  /**
   * 去向对象编号；`SUPPLIER` 时是 `supplierNo`。`RETURN_SUPPLIER` 必填。
   *
   * **名字不用传** —— 服务端查了写快照。端上传的话，供应商改个名就能让历史单据说谎。
   */
  targetNo?: string;
  /** 业务发生时刻。**不是录入时刻** —— 昨天进的货今天补录，账要落在昨天 */
  occurredAt?: string;
  /** 备注 */
  remark?: string;
  /** 明细行。空数组会被拒 —— 一张没有行的单据落库之后没人能解释它是什么 */
  lines: StockLineReq[];
}


/** 收妥退货不代表可以再次销售，缺省禁止自动回库。 */
export interface ReceiveReturnReq {
  /** 本次退货验收号，重试必须复用。 */
  receiptNo: string;
  /** 实际收到件数和质检结论，未收到的件数不要提交。 */
  lines: { itemId: number; receivedQty: number; quality: "SALEABLE" | "UNSALEABLE" }[];
}

export interface StorePointsTypeQuery {
  /** 积分类型唯一编码 */
  typeCode: string;
}
export interface StorePointsEntriesQuery {
  /** 积分类型唯一编码 */
  typeCode: string;
  /** 上一页返回的游标，首次为零 */
  after?: number;
  /** 本次请求记录上限 */
  limit?: number;

}

export interface StorePointStatementQuery {
  /** 积分类型编码 */
  typeCode: string;
  /** 当前门店积分账单号 */
  statementNo: string;
}
export interface StorePointStatementLinesQuery extends StorePointStatementQuery {
  /** 要查询的账单修订号 */
  revision: number;
  /** 明细分页游标，首屏为0 */
  after?: number;
  /** 本页条数上限 */
  limit?: number;
}

// P1 organization request bodies and query strings; authenticated identity is never a wire field.
import type {GrantCommand} from './management-types';
import type {IssuerConfigureRequest as IssuerConfigureBody} from './stored-value-issuers';
/** Grant one resource capability; the management space travels in the body (09-API设计 §0.6). */
export interface ManagementGrantReq extends GrantCommand {
  /** Management space (09-API设计 §0.6: never in the path); omitted = the account's own space. */
  managementNo?:string;}
export type {BrandDraft as ManagementBrandCreateReq,BrandEdit as ManagementBrandEditReq,ChainChangeSubmit as ManagementChainChangeSubmitReq} from './management-types';
export interface ManagementSpaceCreateReq {
  /** Human-readable name displayed for this business resource. */
  name:string;
  /** Authority-source account used to bootstrap the management space. */
  sourceAccountNo:string}
export interface ManagementResourcesQuery {
  /** Management space (09-API设计 §0.6: never in the path); omitted = the account's own space. */
  managementNo?:string;
  /** Business resource category used to resolve resourceNo and enforce authorization. */
  resourceType?:string;
  /** Whether to query effective resources or explicit capability grants. */
  view?:'EFFECTIVE'|'GRANTS';
  /** Identity receiving the resource grant. */
  actorNo?:string;
  /** Opaque continuation cursor from the preceding page; omit for the first page. */
  cursor?:string;
  /** Maximum records per page requested or returned by the server. */
  size?:number}
export interface ManagementRevokeQuery {
  /** Management space (09-API设计 §0.6: never in the path); omitted = the account's own space. */
  managementNo?:string;
  /** Grant to revoke. */
  grantNo:string;
  /** Previously observed resource revision; stale writes are rejected. */
  expectedRevision:number;
  /** Business reason recorded for the operation, rejection or manual recovery. */
  reason:string}
export interface ManagementPageQuery {
  /** Management space (09-API设计 §0.6: never in the path); omitted = the account's own space. */
  managementNo?:string;
  /** Opaque continuation cursor from the preceding page; omit for the first page. */
  cursor?:string;
  /** Maximum records per page requested or returned by the server. */
  size?:number}
export interface ManagementStoresQuery extends ManagementPageQuery {
  /** Brand identifier; null when the scope has no brand binding. */
  brandNo?:string}
export interface ManagementMerchantsQuery {
  /** Operating entity whose payment merchants are listed. */
  entityNo:string;
  /** Management-space identifier under which the operation is authorized. */
  managementNo:string;
  /** Payment channel used by this payment-merchant capability. */
  payChannel?:string;
  /** Payment scene used to select a compatible payment merchant. */
  payScene?:string;
  /** Store identifier scoping the requested operation or returned business record. */
  storeNo?:string}
export interface ManagementBrandsQuery extends ManagementPageQuery {
  /** Management-space identifier under which the operation is authorized. */
  managementNo:string;
  /** Current server-owned lifecycle state of this resource. */
  status?:string;
  /** Search text used to match resource names. */
  keyword?:string}
export interface ManagementBrandQuery {
  /** Brand identifier; scope identifiers go in the query string or body, never the path. */
  brandNo:string}
export interface ManagementBrandAuditQuery extends ManagementPageQuery {
  /** Brand identifier; scope identifiers go in the query string or body, never the path. */
  brandNo:string}
export interface ManagementBrandStatusReq {
  /** Brand identifier; scope identifiers go in the query string or body, never the path. */
  brandNo:string;
  /** Requested lifecycle state; server checks permitted transitions. */
  targetStatus:'ACTIVE'|'INACTIVE';
  /** Previously observed resource revision; stale writes are rejected. */
  expectedRevision:number;
  /** Business reason recorded for the operation, rejection or manual recovery. */
  reason:string}
export interface ManagementStoreContextQuery {
  /** Management-space identifier under which the operation is authorized. */
  managementNo:string}
/** Store chain-change check; the store is the X-Store-No header, not a path or body field. */
export interface ManagementChainCheckReq {
  /** JOIN a chain, SWITCH to another chain, or LEAVE the current one. */
  action:'JOIN'|'LEAVE'|'SWITCH';
  /** Destination chain identifier; omitted when leaving. */
  chainNo?:string|null}
export interface ManagementBrandDecisionReq {
  /** Approval or return decision submitted for the current revision. */
  decision:'APPROVE'|'REJECT';
  /** Previously observed resource revision; stale writes are rejected. */
  expectedRevision:number;
  /** Business reason recorded for the operation, rejection or manual recovery. */
  reason:string}

export type {SvPlanCreate,SvRechargeCreate,SvReceipt,SvReceive,SvRecordsQuery} from './stored-value-types';
import type {SvSelectionSource} from './stored-value-types';
export interface SvCandidatesQuery {
  /** Store identifier scoping the requested operation or returned business record. */
  storeNo:string;
  /** Customer phone number submitted for server-authorized member lookup. */
  phone?:string;
  /** Search text used to match resource names. */
  keyword?:string}
export interface SvSelectCustomerReq {
  /** Store identifier scoping the requested operation or returned business record. */
  storeNo:string;
  /** Member or existing-account selection source to resolve into a temporary customer reference. */
  source:SvSelectionSource}
export interface SvStoreQuery {
  /** Store identifier scoping the requested operation or returned business record. */
  storeNo:string}
export interface SvPlansQuery {
  /** Store identifier scoping the requested operation or returned business record. */
  storeNo:string;
  /** Current server-owned lifecycle state of this resource. */
  status?:string;
  /** Opaque continuation cursor from the preceding page; omit for the first page. */
  cursor?:string;
  /** Maximum records per page requested or returned by the server. */
  size?:number}
export interface SvAccountsQuery {
  /** Store identifier scoping the requested operation or returned business record. */
  storeNo:string;
  /** Search text used to match resource names. */
  keyword?:string;
  /** Opaque continuation cursor from the preceding page; omit for the first page. */
  cursor?:string;
  /** Maximum records per page requested or returned by the server. */
  size?:number}
export interface SvPlanStatusReq {
  /** Store identifier scoping the requested operation or returned business record. */
  storeNo:string;
  /** Current server-owned lifecycle state of this resource. */
  status:string;
  /** Previously observed resource revision; stale writes are rejected. */
  expectedRevision:number}
export interface SvCancelReq {
  /** Previously observed resource revision; stale writes are rejected. */
  expectedRevision:number;
  /** Business reason recorded for the operation, rejection or manual recovery. */
  reason:string}

export interface ScopeCandidateQuery {
  /** Search text used to match resource names. */
  keyword?:string;
  /** Opaque continuation cursor from the preceding page; omit for the first page. */
  cursor?:string;
  /** Maximum records per page requested or returned by the server. */
  size?:number}
import type {ScopeSelectionSource} from './stored-value-types';
export interface ScopeSelectCustomerReq {
  /** Member or existing-account selection source to resolve into a temporary customer reference. */
  source:ScopeSelectionSource}
export interface ScopeMemberCreateReq {
  /** Customer phone number submitted for server-authorized member lookup. */
  phone:string;
  /** Operator-supplied audit note explaining the submitted operation. */
  remark?:string;
  /** Member tag identifiers applied when recording the selected customer. */
  tagNos?:string[]}

// P3 issuer configuration and store-scoped recharge contracts.
export type {IssuerConfigureRequest} from './stored-value-issuers';
/** Save a new configuration version of an existing issuer; the issuer number travels in the body (09-API设计 §0.6). */
export interface IssuerVersionReq extends IssuerConfigureBody {
  /** Issuer receiving the new configuration version. */
  issuerNo:string}
export interface SvIssuerManagementQuery {
  /** Management-space identifier under which the operation is authorized. */
  managementNo:string}
export interface SvIssuerEntitiesQuery {
  /** Management-space identifier under which the operation is authorized. */
  managementNo:string;
  /** Whether the issuer scope is a store or a brand. */
  scopeType:'STORE'|'BRAND';
  /** Brand or store identifier selected by scopeType. */
  scopeNo:string}
export interface SvIssuerRouteQuery {
  /** Management-space identifier under which the operation is authorized. */
  managementNo:string;
  /** Payment channel used by this payment-merchant capability. */
  payChannel?:string;
  /** Payment scene used to select a compatible payment merchant. */
  payScene?:string}
export interface SvIssuerRechargeOptionsQuery {
  /** Server-issued selected-customer reference; expires and must be reselected when stale. */
  customerRef:string;
  /** Whether the issuer scope is a store or a brand. */
  scopeType?:'STORE';
  /** Opaque continuation cursor from the preceding page; omit for the first page. */
  cursor?:string;
  /** Maximum records per page requested or returned by the server. */
  size?:number}

import type {SvPolicyRules,SvPolicyTarget,SvActivityDefinition} from './stored-value-governance';
export interface SvGovernanceManagement {
/** Management-space identifier under which the operation is authorized. */
managementNo:string}
export interface SvGovernancePolicyQuery {
/** Management-space identifier under which the operation is authorized. */
managementNo:string;
/** ISO currency code determining the interpretation of monetary amounts. */
currency:CurrencyCode;
/** Whether the governance policy applies to a space, brand stores or a single store. */
targetType?:SvPolicyTarget;
/** Business identifier selected by the policy's targetType. */
targetNo?:string}
export interface SvGovernancePolicyCreate {
/** Management-space identifier under which the operation is authorized. */
managementNo:string;
/** Whether the governance policy applies to a space, brand stores or a single store. */
targetType:SvPolicyTarget;
/** Business identifier selected by the policy's targetType. */
targetNo:string;
/** ISO currency code determining the interpretation of monetary amounts. */
currency:CurrencyCode;
/** Effective stored-value issuance limits and approval requirements. */
rules:SvPolicyRules}
export interface SvGovernancePolicyEdit {
/** Management-space identifier under which the operation is authorized. */
managementNo:string;
/** Proposed policy revision and its optimistic concurrency check. */
edit:{
/** Effective stored-value issuance limits and approval requirements. */
rules:SvPolicyRules;
/** Previously observed resource revision; stale writes are rejected. */
expectedRevision:number}}
export interface SvGovernanceStoreQuery {
/** Management-space identifier under which the operation is authorized. */
managementNo:string;
/** ISO currency code determining the interpretation of monetary amounts. */
currency:CurrencyCode}
export interface SvGovernanceContextQuery extends SvGovernanceStoreQuery {
/** Requested governance capability: read-only inspection or management. */
intent:'READ'|'MANAGE'}
export interface SvGovernanceScheduleQuery extends SvGovernanceStoreQuery {
/** Inclusive first business date in YYYY-MM-DD format. */
startDate:string;
/** Inclusive final business date in YYYY-MM-DD format. */
endDate:string}
export interface SvGovernancePresetQuery extends SvGovernanceStoreQuery {
/** One-based page index for the returned or requested result. */
page?:number;
/** Maximum records per page requested or returned by the server. */
size?:number}
export interface SvGovernanceActivityQuery extends SvGovernanceStoreQuery {
/** Current server-owned lifecycle state of this resource. */
status?:string;
/** One-based page index for the returned or requested result. */
page?:number;
/** Maximum records per page requested or returned by the server. */
size?:number}
export interface SvGovernanceDraft {
/** Management-space identifier under which the operation is authorized. */
managementNo:string;
/** Versioned activity definition, including schedule, scope and recharge tiers. */
definition:SvActivityDefinition;
/** Previously observed resource revision; stale writes are rejected. */
expectedRevision?:number}
export interface SvGovernanceCommand extends SvGovernanceStoreQuery {
/** Previously observed resource revision; stale writes are rejected. */
expectedRevision:number}
export interface SvGovernanceApprovalQuery {
/** Management-space identifier under which the operation is authorized. */
managementNo:string;
/** Current server-owned lifecycle state of this resource. */
status?:string;
/** Opaque continuation cursor from the preceding page; omit for the first page. */
cursor?:string;
/** Maximum records per page requested or returned by the server. */
size?:number}
export interface SvGovernanceDecision {
/** Management-space identifier under which the operation is authorized. */
managementNo:string;
/** Approval or return decision submitted for the current revision. */
decision:{
/** Approval or return decision submitted for the current revision. */
decision:'APPROVE'|'RETURN';
/** Machine-readable eligibility or rejection reason for the quote. */
reason:string;
/** Previously observed resource revision; stale writes are rejected. */
expectedRevision:number}}

export type {SvConsumptionCreate} from './stored-value-types';
export interface SvConsumptionStoreQuery {storeNo:string}
export interface SvConsumptionSubmit {orderNo:string;orderRevision:number;customerRef:string;authorizationRef:null}
export interface SvWalletRecordsQuery {issuerRef:string;accountRef:string;type:'ALL'|'RECHARGE'|'REDEMPTION'|'REFUND';startDate?:string;endDate?:string;cursor?:string;size?:number}
export interface SvBrandActivationRequest {managementNo:string;expectedRevision:number}

// P6 finance wire bodies; the API adapter consumes these exact types.
export type {SvReportQuery,SvFinanceQuery,SvGenerationRequest,SvDecisionRequest,SvResolutionRequest,SvAdjustmentRequest,SvPaymentRequest,SvReceiptRequest,SvVoidRequest} from "./stored-value-finance";
import type {SvReportQuery} from "./stored-value-finance";
export interface SvFinanceManagementQuery {
  /** Management space authorizing this financial query or command; the server verifies access. */
  managementNo:string}
/** Prepare the owner's settlement permissions for one entity (09-API设计 §0.6: entity in the body). */
export interface SvFinancePermissionReq extends SvFinanceManagementQuery {
  /** Operating entity whose settlement permissions are prepared. */
  entityNo:string}
export interface SvFinanceDirectoryQuery extends SvFinanceManagementQuery {
  /** Whether the stored-value issuer belongs to a store or a brand. */
  scopeType?:"STORE"|"BRAND"}
export interface SvFinanceCursorQuery extends SvFinanceManagementQuery {
  /** Opaque continuation cursor from the preceding page; omit for the first page. */
  cursor?:string;
  /** Maximum records requested per page; the financial reporting API accepts 1–100. */
  size?:number}
export interface SvFinanceActivityQuery extends SvReportQuery {
  /** Stored-value issuer identifier whose activity attribution is queried. */
  issuerNo:string}
export interface SvFinanceResolutionQuery extends SvFinanceManagementQuery {
  /** Original command’s idempotency key used to recover an uncertain result without repeating the operation. */
  commandKey:string}

export type {SvFinancialBrandRequest} from "./stored-value-finance";

export interface SvFinancialOriginalQuery {
  /** Management space authorizing this financial query or command; the server verifies access. */
  managementNo:string;
  /** Original command’s idempotency key used to recover an uncertain result without repeating the operation. */
  commandKey:string}
export interface SvConsumptionStoreQuery {
/** Store identifier for the service or ledger record; null when no single store applies. */
storeNo:string}
export interface SvConsumptionSubmit {
/** Original service order identifier; retries keep this same order. */
orderNo:string;
/** Previously confirmed service order revision; stale submissions are rejected. */
orderRevision:number;
/** Server-issued selected-customer reference authorizing this operation. */
customerRef:string;
/** Reserved customer authorization reference; merchant submission currently requires null. */
authorizationRef:null}
export interface SvWalletRecordsQuery {
/** Opaque server-issued issuer selection reference; never a caller-supplied issuer identifier. */
issuerRef:string;
/** Opaque account selection reference bound to the selected customer and issuer. */
accountRef:string;
/** Requested stored-value record classification; ALL disables the classification filter. */
type:'ALL'|'RECHARGE'|'REDEMPTION'|'REFUND';
/** Inclusive first business date in YYYY-MM-DD format. */
startDate?:string;
/** Inclusive final business date in YYYY-MM-DD format. */
endDate?:string;
/** Opaque continuation cursor; omit for the first page. */
cursor?:string;
/** Maximum number of records requested in this page. */
size?:number}
export interface SvBrandActivationRequest {
/** Management-space identifier under which this action is authorized. */
managementNo:string;
/** Previously observed resource revision; stale writes are rejected. */
expectedRevision:number}

// ---------------------------------------------------------------- App 外收款记录（TDD-商户App外部记账）
// 门店、主体、记账人一律由服务端取；请求体里多一个字段（含旧字段 requestId、storeNo）就是 10400。

/** 记一笔。幂等键走 Idempotency-Key 请求头，不在请求体里 */
export interface OfflineRecordCreateReq {
  /** 金额（最小单位，> 0）；TWD 必须是 100 的倍数（整元） */
  amountMinor: number;
  /** 必须等于门店市场币种（台湾 TWD） */
  currency: CurrencyCode;
  /** 现金 / 银行转账 / 外部刷卡机 / 其他 */
  method: OfflineRecordMethod;
  /** 本店子单号（GET /biz/order 的 orderNo）；不是本店的 → 10404 */
  orderNo?: string;
  /** ≤ 100 字 */
  note?: string;
  /** 实际收款时刻，ISO 8601 带偏移；不传 = 现在。不得晚于现在 +2 分钟、不得早于门店时区「今天 − 31 天」00:00 */
  receivedAt?: string;
}

/** 列表查询 */
export interface OfflineRecordListQuery {
  /** yyyy-MM-dd（门店市场），含；不传 = 今天。to − from ≤ 93 */
  from?: string;
  /** yyyy-MM-dd（门店市场），含；不传 = 今天 */
  to?: string;
  /** 收款方式筛选；不传 = 全部方式 */
  method?: OfflineRecordMethod[];
  /** 记录状态筛选；不传 = 全部状态 */
  status?: OfflineRecordStatus[];
  /** 1–32 字，命中订单号或备注 */
  q?: string;
  /** 精确匹配订单号：订单详情据此判断「已有外部記錄」 */
  orderNo?: string;
  /** 上一页返回的游标；不传 = 第一页 */
  cursor?: string;
  /** 1–50，默认 20 */
  size?: number;
}

/** 汇总查询；区间规则同列表 */
export interface OfflineRecordSummaryQuery {
  /** yyyy-MM-dd（门店市场），含；不传 = 今天，区间不超过 93 天 */
  from?: string;
  /** yyyy-MM-dd（门店市场），含；不传 = 今天 */
  to?: string;
}

/** 更正：店主 / 店长，记账后 31 天内 */
export interface OfflineRecordCorrectReq {
  /** 更正后的金额（最小单位，> 0）；TWD 必须是 100 的倍数 */
  amountMinor: number;
  /** 必须等于原记录币种 */
  currency: CurrencyCode;
  /** 更正后的收款方式 */
  method: OfflineRecordMethod;
  /** 新的实收时刻；不传 = 不改 */
  receivedAt?: string;
  /** 1–100 字 */
  reason: string;
  /** 列表里拿到的 version；不符 → 10409 */
  expectedVersion: number;
}

/** 作废：店主 / 店长，记账后 31 天内 */
export interface OfflineRecordVoidReq {
  /** 1–100 字 */
  reason: string;
  /** 列表里拿到的 version；不符 → 10409 */
  expectedVersion: number;
}

// 平台商城的请求体住在 ./mall.ts（与 commerce-mall-openapi.json 逐字一致）；转出给 OpenAPI 生成器
export type { MallQuoteRequest, MallUpgradeQuoteRequest, MallPlaceRequest, MallRefundSelection, MallRefundRequest, MallOfflineClaimRequest } from "./mall";

/** 保存门店付款方式（TDD-门店付款方式-App设置） */
export interface PayStoreMethodReq {
  /** 本次保存的幂等号，重试沿用 */
  requestNo: string;
  /** 读取时拿到的 version */
  expectedVersion: number;
  /** 要开启的产品码（至少一个，只能在可开范围内） */
  enabledProductCodes: string[];
}

export interface PayMethodChoice {
  /** 统一支付方式码 */
  paymentMethodCode: string;
  /** 此选择是否作用于测试渠道 */
  test: boolean;
}

export interface PayStoreMethodPreferencesReq {
  /** 保存请求的幂等编号 */
  requestNo: string;
  /** 最近读取的门店设置版本 */
  expectedVersion: number;
  /** 最近读取的商户及门店渠道资格版本 */
  eligibilityRevision: string;
  /** 继承商户配置或在门店自定义 */
  mode: PayStoreMethodMode;
  /** 自定义模式下启用的方式，继承模式传空 */
  enabledMethods: PayMethodChoice[];
}


export interface ScheduledReachReq {
  /** 预约投递的受众条件。 */
  audiences: AudienceItem[];
  /** 用于展示的受众说明。 */
  audienceDesc?: string;
  /** 校验消息资格的通知场景。 */
  scene: string;
  /** 通知标题。 */
  title: string;
  /** 通知正文。 */
  body: string;
  /** 门店市场时区下的预约日期和时间。 */
  localTime: string;
}

// ---------------------------------------------------------------- 编号不进路径（09-API设计 §0.6）

/** 只带门店号的查询 / 请求体：不传 = 所选门店（X-Store-No）；`default` = 主体默认店（类目、送货方式认） */
export interface StoreScopeQuery {
  /** 门店号 */
  storeNo?: string;
}

/** 设为默认店（`mSetDefaultStore`） */
export interface StoreRefReq {
  /** 要设为默认的门店号 */
  storeNo: string;
}

/** 整份替换本店经营类目（`mSaveStoreCategories`） */
export interface StoreCategoriesSaveReq extends StoreScopeQuery {
  /** 全量类目，顺序即展示顺序 */
  items: { categoryNo: string; displayName?: string; sort?: number }[];
}

/** 开 / 关线下收款与货到付款（`mSaveStorePaySetting`）；不传的开关 = 不改 */
export interface StorePaySettingReq extends StoreScopeQuery {
  /** 线下收款 */
  offlinePayEnabled?: boolean;
  /** 货到付款 */
  codEnabled?: boolean;
}

/** 一张证照的详情（`mEntity`） */
export interface EntityDetailQuery {
  /** 证照（经营主体）号 */
  entityNo: string;
}

/** 改角色（`mUpdateRole`） */
export interface RoleUpdateReq {
  /** 角色码 */
  roleCode: string;
  /** 角色名 */
  name: string;
  /** 权限点 */
  perms: string[];
}

/** 删除自定义角色（`mDeleteRole`） */
export interface RoleRefReq {
  /** 角色码 */
  roleCode: string;
}

/** 停用收款码（`mPayDisableQrCode`） */
export interface QrCodeRefReq {
  /** 收款码 */
  qrCode: string;
  /** 同时作废这张码还没付的单：已打开的付款页立即不能付 */
  voidUnpaid?: boolean;
}
