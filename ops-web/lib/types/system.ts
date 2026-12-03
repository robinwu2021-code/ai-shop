// 系统配置域（矩阵 P-17.1）。
import type { ThemeKey } from "@/lib/stores/theme";

/** 全局外观与语言（P-17.1.1 / 17.1.2）。 */
export interface AppearanceConfig {
  /** C 端默认皮肤下发（C-TH-05）。取值必须是 `C_END_THEMES` 之一（不含运营端专有的 business），与 packages/shared 的 SKINS 同源 */
  defaultSkin: ThemeKey;
  /** 节日皮肤：留空表示不启用 */
  festivalSkin?: ThemeKey;
  /** 节日皮肤生效开始时间。启用节日皮肤时必填 */
  festivalFrom?: string;
  /** 节日皮肤生效结束时间 */
  festivalTo?: string;
  /** 语言回落规则（R9）：缺译时回落到哪个语言 */
  fallbackLang: string;
  /** 最后修改时间 */
  updatedAt: string;
  /** 最后修改人（STAFF 账号） */
  updatedBy: string;
}

/** 市场与货币（P-17.1.3）。 */
export interface MarketConfig {
  /** 市场编码，如 `CN` / `SG` */
  code: string;
  /** 市场展示名 */
  name: string;
  /** 结算与展示货币，如 `CNY` */
  currency: string;
  /** 时区标识，如 `Asia/Shanghai`。截单时间按它切分自然日 */
  timezone: string;
  /**
   * 对基准货币的汇率。
   * ⚠️ 基准货币（CNY）恒为 1 且**不可改** —— 改了整套价格换算的原点就没了。
   */
  rate: number;
  /** 是否开放该市场。关掉后该市场的商品不再售卖 */
  enabled: boolean;
}

/** 可供建店选择的行业、子业态与经营类型映射 */
export interface StoreIndustry {
  /** 行业码 */
  industryCode: string;
  /** 子业态码，与行业码共同标识一条配置 */
  subIndustryCode: string;
  /** 对应的门店经营类型码；恒等于行业码（经营类型即行业，子行业挂在它下面） */
  businessTypeCode: string;
  /** 简体中文名称 */
  nameZh: string;
  /** 繁体中文名称 */
  nameTw: string;
  /** 英文名称；未配置时为空 */
  nameEn?: string | null;
  /** 展示顺序，数值越小越靠前 */
  sort: number;
  /** 是否允许建店时选择此项 */
  enabled: boolean;
  /** 当前配置版本，修改时带回 expectedVersion */
  version: number;
}

/** 只保存子行业：经营类型由所属上级决定，不另填 */
export interface SaveStoreIndustry extends Omit<StoreIndustry, "version" | "businessTypeCode"> {
  /** 新增时为 null；修改时为当前配置版本 */
  expectedVersion: number | null;
  /** 本次配置变更的审计原因 */
  reason: string;
}

export const BASE_CURRENCY = "CNY";

/** 规则文案（P-17.1.4）。这三条是 C 端要展示给用户看的，不能为空。 */
export interface RuleTexts {
  /** 退款规则文案，C 端售后页展示 */
  refund: string;
  /** 自提规则文案，C 端下单与取货页展示 */
  pickup: string;
  /** 称重差价规则文案，生鲜订单展示 */
  weighDiff: string;
  /** 最后修改时间 */
  updatedAt: string;
  /** 最后修改人（STAFF 账号） */
  updatedBy: string;
}

/** 开关与灰度（P-17.1.5）。 */
export interface FeatureFlag {
  /** 开关标识，代码里读的就是它 */
  key: string;
  /** 开关展示名 */
  name: string;
  /** 总开关。关掉时 `rolloutPercent` 不生效 */
  enabled: boolean;
  /** 灰度比例 0–100 */
  rolloutPercent: number;
  /** 最后修改时间 */
  updatedAt: string;
}

/**
 * 行业主数据（后端 `sys_industry`）。**已接真后端。**
 *
 * <p>它不是一张普通的字典表：**行业决定商家能不能以小微主体进件** ——
 * 微信的小微白名单按行业给，判错一次商家就是进件被拒，而那时他已经开完店、上完架。
 */
export interface Industry {
  /** 行业码，入驻申请回传的就是它 */
  industry: string;
  /** 展示名。三端都取服务端的，不各自维护翻译 */
  name: string;
  /** 排序 */
  sort: number;
  /** 是否启用。关掉后入驻表单里不再出现这个行业 */
  enabled: boolean;
  /** 微信是否允许该行业以小微进件 */
  wechatMicroAllowed: boolean;
  /** 支付宝是否允许 */
  alipayMicroAllowed: boolean;
  /**
   * 是否**强制开启积分**（商家不可自行关闭）。
   * 它是 `mch_entity.points_forced` 的来源 —— 高毛利行业平台会要求让利。
   */
  pointsForced: boolean;
  /** 备注：为什么这么配。改白名单是会被商家追问的操作 */
  remark?: string;
}

/**
 * 授权码字典（运营视图）。
 *
 * ⚠️ 与 `AuthCode`（给商家发证时的可选项，见 types/merchant.ts）**是两个口径**：
 * 那个只给启用的，这个含停用的并带影响面计数。合并的话，停用过的码就再也
 * 恢复不了 —— 页面上根本看不见它。
 */
/**
 * 测试号固定验证码白名单的一条（TDD-测试号固定验证码）。
 *
 * 命中的号请求验证码时**不发真实短信**，码恒为 `code`。唯一用途是苹果审核 ——
 * 审核员在美国，收不到中国短信，而 App 的登录是手机号 + 验证码。
 *
 * **这里的每一行都是一把能登进那个手机号账号的钥匙。** 真正拦住「拿它登进别人的店」
 * 的不是权限码，是后端那条「拒绝录入已存在账号的手机号」—— 页面上要把这件事说清楚，
 * 否则运营会以为它只是一个普通的配置项。
 */
export interface OtpTestPhone {
  /** 库内自增 id。启停与删除按它定位（手机号会被改，id 不会） */
  id: number;
  /** 11 位大陆手机号 */
  phone: string;
  /** 固定验证码。**明文显示** —— 不显示的话就没法填进苹果审核资料，而那是这张表的全部意义 */
  code: string;
  /** 启用中。**停用即时生效**，不等缓存过期、不等重启 */
  enabled: boolean;
  /** 这一条为什么存在。空 = 没写（不是「没有原因」） */
  remark?: string;
}

/**
 * 测试身份白名单（TDD-测试身份白名单登录）。名单里的手机号 / 邮箱用服务器配置里的
 * **统一验证码与统一密码**登录注册 —— 码与密码只在服务器配置，这里不显示。
 */
/** 测试身份类型 */
export type TestIdentityType = "PHONE" | "EMAIL";

export interface TestIdentity {
  /** 库内自增 id，启停与删除按它定位 */
  id: number;
  /** 手机号或邮箱 */
  identityType: TestIdentityType;
  /** 规范化后的值：手机号带国码去空格，邮箱小写 */
  identityValue: string;
  /** 启用中；停用即时生效 */
  enabled: boolean;
  /** 为什么加这一条；空 = 没写 */
  remark?: string;
}

export interface TestIdentityList {
  /** 服务器总开关 `shop.auth.test-identity.enabled`。关着时名单在也不生效 */
  switchOn: boolean;
  /** 名单，含停用的 */
  items: TestIdentity[];
}

export interface AuthCodeAdmin {
  /** 授权码，如 `FRESH_VEG`。**建成之后不可改** —— 改它等于换一张证 */
  code: string;
  /** 展示名，运营给商家发证时看到的就是它 */
  name: string;
  /** 需要的资质证件名。空 = 无证件要求（不是「漏填」） */
  requiredQualification?: string;
  /** 列表里的排序权重，小的在前。同值按 code 兜底，保证顺序稳定 */
  sort: number;
  /** 是否可发放。停用**不撤销**存量商家已持有的授权 */
  enabled: boolean;
  /** 持有该码的商家数 —— 停之前要知道影响面 */
  merchantCount: number;
  /** 引用该码的在用类目数。> 0 时停用会被拒（那些类目会变成永远拒绝所有人） */
  categoryCount: number;
}

/**
 * 经营范围档位的启用状态（ADR-009 三档）。
 *
 * 档位本身是枚举，永远是那三个；这里配的是**这一期开放哪几档**。
 * 一期自营模式关掉了 PLATFORM —— 没有虚拟商品/卡券/自营快递品支撑它。
 */
export interface ServiceScopeConfig {
  /** COMMUNITY / CITY / PLATFORM */
  scope: string;
  /** 这一期是否开放这一档。关掉**不影响已经是这一档的存量商家**，只是不能再选 */
  enabled: boolean;
  /** 当前在用的商家数。不带计数的开关是盲操作 */
  merchantCount: number;
}

// ── 存储空间治理（TDD-图片存储与空间回收 §L3-7）──────────────────────

/** 顶部四张卡。`abnormal` 为真时页面置顶红条并禁用批量回收。 */
export interface MediaOverview {
  /** 合计字节数 */
  totalBytes: number;
  /** 总发行量。空 = 不限量 */
  totalCount: number;
  /** 在用的字节数 */
  activeBytes: number;
  /** 在用的对象数 */
  activeCount: number;
  /** 可回收的字节数 */
  reclaimableBytes: number;
  /** 可回收的对象数 */
  reclaimableCount: number;
  /** 可回收占比 > 50%。多半是有图片列没登记进 MediaRefSource —— 先查，别照删 */
  abnormal: boolean;
}

export interface MediaStoreUsage {
  /** `_ENTITY` = 主体级（证件，以及门店维度出现之前的存量图） */
  storeNo: string;
  /** 所属商家 */
  entityNo: string;
  /** 数量 */
  count: number;
  /** 在用的字节数 */
  activeBytes: number;
  /** 可回收的字节数 */
  reclaimableBytes: number;
}

/** 待回收的一行。`reason` 是这一列的全部意义 —— 运营靠它判断「这张能不能删」。 */
export interface MediaReclaimable {
  /** 对象存储里的键。**删的就是它** —— 删错一张图，引用它的页面从此是破图 */
  assetKey: string;
  /** 上传方商家 */
  entityNo: string;
  /** 上传方门店 */
  storeNo: string;
  /** 这张图当初是为什么传的。运营靠它判断能不能删 */
  bizType: MediaBizType;
  /** 占用字节数。回收的价值全在这个数上 */
  bytes: number;
  /** 像素宽 */
  width?: number | null;
  /** 像素高 */
  height?: number | null;
  /** 上传人 */
  uploadedBy?: string | null;
  /** 上传时刻 */
  createdAt?: string | null;
  /** 被标记为可回收的时刻。**与 createdAt 分开**：刚失去引用就删，容易删掉正在编辑的东西 */
  markedAt?: string | null;
  /** 「从未被引用」或「曾被『商品 G0012 · 主图』引用，… 后失去引用」 */
  reason: string;
  /** 状态 */
  status: string;
  /**
   * 这一行的缩略图地址，由后端给：COS 下公开图是缩略图、私有图是 10 分钟签名地址；
   * 本地盘下是站内相对路径。用 `mediaThumbSrc()` 取，别自己拼。
   */
  thumbUrl?: string | null;
}

export interface MediaPurgeBatch {
  /** 批次号 */
  batchNo: string;
  /** 发起人账号 */
  operator: string;
  /** 发起时的显示名快照 —— 人离职改名之后这条记录还得说得清是谁 */
  operatorName?: string | null;
  /** 状态 */
  status: MediaPurgeStatus;
  /** 这一批有多少张 */
  totalCount: number;
  /** 这一批合计多少字节 */
  totalBytes: number;
  /** 真删掉了多少张 */
  purgedCount: number;
  /** 删失败多少张。**多半是已经不在了** —— 所以整批的结局是 PARTIAL 而不是 FAILED */
  failedCount: number;
  /** 开始时刻 */
  startedAt?: string | null;
  /** 结束时刻。空 = 还在跑 */
  finishedAt?: string | null;
  /** 上传时刻 */
  createdAt?: string | null;
}

export interface MediaBatchDetail {
  /** 批次本身 */
  batch: MediaPurgeBatch;
  /** 这一批里的每一张 */
  items: MediaReclaimable[];
}

export interface MediaScanResult {
  /** 扫到多少张 */
  total: number;
  /** 其中仍被引用的 */
  referenced: number;
  /** 本轮标记为可回收的 */
  marked: number;
  /** 本轮被救回的（重新有引用了） */
  rescued: number;
  /** 异常对象数 */
  abnormal: boolean;
}

export interface MediaPurgePreview {
  /** 数量 */
  count: number;
  /** 占用字节数 */
  bytes: number;
  /** 抽样：**先给人看几张再让他按** —— 清理不可逆 */
  sample: string[];
}

export interface MediaBackfillResult {
  /** 扫了多少个对象 */
  scanned: number;
  /** 补录了多少条 */
  inserted: number;
  /** 跳过多少个 */
  skipped: number;
}

/** 待回收清单的筛选。`includeQual` 默认 false —— 证件留存期是法务口径。 */
export interface MediaReclaimableQuery {
  /** 所属商家 */
  entityNo?: string;
  /** 门店号 */
  storeNo?: string;
  /** 把资质影像也算进来。**默认不算** —— 证照删了商家要重新上传，代价比省下的空间大 */
  includeQual?: boolean;
  /** true 只看「从未被引用」，false 只看「被替换掉的」，不传都要 */
  neverUsed?: boolean;
  /** 页码 */
  page?: number;
  /** 每页条数 */
  size?: number;
}

// ── 2026-08-30：从 interface 里提出来的具名类型（内联联合对工具不可见）──

/** 这张图当初是为什么传的。运营靠它判断「这张能不能删」 */
export type MediaBizType = "GOODS" | "QUAL" | "AFTERSALE";

/**
 * 清理批次的状态。**PARTIAL 不是失败** —— 部分对象删成功、部分没删掉
 * （多半是已经不在了），归进 DONE 会让人以为清干净了，归进失败会让人重跑一遍。
 */
export type MediaPurgeStatus = "QUEUED" | "RUNNING" | "DONE" | "PARTIAL";

/**
 * App 版本策略的一行（`GET /ops/app-versions`；TDD-商户App问题回报与版本 V6）。
 *
 * 没配过的平台也会列出来：`revision=0`、字段为空 —— 那就是「App 不提示」的首发状态。
 * 改「最低支持版」影响面是**全部**商户：低于它的包写请求立刻被拒（10426），所以改它要单独的
 * `system:app-version:update`，技术运维的 `system:param:update` 改不了。
 */
export interface AppVersionPolicy {
  /** 哪个 App。首期只有 MERCHANT */
  appCode: string;
  /** ANDROID / IOS */
  platform: AppVersionPlatform;
  /** 最新版；空 = 不提示更新 */
  latest: string;
  /** 最低支持版；空 = 不拦写 */
  minSupported: string;
  /** 更新说明：语言 → 条目。zh-Hant 必填，其它语言没填时回落 zh-Hant */
  notes: Partial<Record<AppVersionLang, string[]>>;
  /** 商店地址，只收 https://apps.apple.com/… 或 https://play.google.com/… */
  storeUrl: string | null;
  /** 最后修改人 */
  updatedBy: string | null;
  /** 最后修改时间（毫秒）；没配过为 null */
  updatedAt: number | null;
  /** 乐观锁版本：保存时原样带回 expectedRevision，别人先改了就 10409 */
  revision: number;
}

/** 版本策略按平台分行（sys_app_version.platform） */
export type AppVersionPlatform = "ANDROID" | "IOS";

/** 更新说明的四种语言 */
export type AppVersionLang = "zh-Hant" | "zh-Hans" | "en" | "ar";

/** 保存一行策略 */
export interface SaveAppVersionPolicy {
  /** 最新版本号 */
  latest: string;
  /** 最低支持版本；低于此版本须更新 */
  minSupported: string;
  /** 各语言的更新说明；zh-Hant 必填，其余语言回落 zh-Hant */
  notes: Partial<Record<AppVersionLang, string[]>>;
  /** 应用商店或下载链接；不提供时为 null */
  storeUrl: string | null;
  /** 当前策略版本，保存时用于乐观锁校验 */
  expectedRevision: number;
}

/** Region-specific contact recording. SMS can open only after the deployment declares a ready channel. */
export interface MarketPhonePolicy {
  /** 经营市场码 */
  market: string;
  /** 国际电话区号；未配置时为 null */
  callingPrefix: string | null;
  /** 是否只记录号码，不验证短信 */
  recordOnly: boolean;
  /** 是否开放短信验证码验证 */
  smsVerificationEnabled: boolean;
  /** 当前部署是否已配置可用短信通道，只读 */
  smsChannelReady: boolean;
  /** 当前经营市场是否开放，只读 */
  marketEnabled: boolean;
}
/** 短信路由一条：收件号码区号 → 渠道（只读；部署配置 SHOP_SMS_ROUTES） */
export interface SmsRoute {
  /** 区号，如 +886 */
  prefix: string;
  /** 渠道：mitake / ali / stub */
  channel: string;
  /** 该渠道在本部署是否可用（凭证已配或模拟模式） */
  ready: boolean;
}

/**
 * 网关接口资源的一行（`GET /ops/api-resources`；TDD-网关层与统一权限 §2.23）。
 *
 * 一行是运营端的一条链接：在哪（本进程入口还是哪个微服务）、要什么权限。权限要求由代码或清单决定，
 * 初始值；
 * 页面上能做两件事：停用与恢复，以及在库里调整某条本系统入口的规则（网关按调整后的判，业务代码不动）。
 */
export interface ApiResource {
  /** 行号，改状态时用 */
  id: number;
  /** 端：ops 运营端主链 / pay-ops 支付运营面 / biz 商户端 / mp 消费者端 */
  endCode: string;
  /** HTTP 方法；`*` 表示不限 */
  method: string;
  /** 地址模式，如 `/ops/payments/refunds/{payRefundNo}/review` */
  pattern: string;
  /** 来源：SCAN 启动扫描到的本进程入口 / MANUAL 录入的微服务链接 */
  source: ApiResourceSource;
  /** 位置：LOCAL 或目标服务名 */
  location: string;
  /** 微服务链接的内部地址；本进程入口为 null */
  targetPath: string | null;
  /** 权限要求的类别 */
  access: ApiResourceAccess;
  /** 权限码的与或式，给人读；access=POINT 时有值 */
  ruleText: string | null;
  /** 商户端入口在门店准入表里落在哪一类（如 ACCOUNT、BOOTSTRAP、DENY）；这一步排在按角色判权之前。别的端为空 */
  admission?: string | null;
  /** 本进程入口的类与方法，排查用 */
  handler: string | null;
  /** 启用 / 停用 */
  status: ApiResourceStatus;
  /** true = 最近一次启动扫描里已经没有这条链接 */
  stale: boolean;
  /** true = 这一行不能停用（不带权限码的入口，或本页自己的接口） */
  locked: boolean;
  /** true = 可以在库里调整规则（本系统入口里除登录、当前用户、菜单这类会话外壳与本页自己的接口） */
  adjustable?: boolean;
  /** 最近一次写入这一行的应用版本 */
  appVersion: string | null;
  /** 最近一次人工修改的人；没人改过为 null */
  updatedBy: string | null;
  /** 最后更新时间（ISO 字符串） */
  updatedAt: string | null;
  /** 在库里调整后的类别；没调整过为 null（此时按入口注解上的规则判） */
  adjustedAccess?: ApiResourceAdjustableAccess | null;
  /** 调整后的权限式；adjustedAccess=POINT 时有值 */
  adjustedRule?: string | null;
  /** 调整人；没调整过为 null */
  adjustedBy?: string | null;
  /** 调整时间（ISO 字符串） */
  adjustedAt?: string | null;
}

/** 可以在库里调整成的类别（不能调成公开） */
export type ApiResourceAdjustableAccess = "LOGIN" | "POINT" | "DEFER";

/** 接口资源的来源 */
export type ApiResourceSource = "SCAN" | "MANUAL";

/** 权限要求的类别：PUBLIC 公开 / LOGIN 登录即可 / POINT 需功能点 / DEFER 留给入口方法判 */
export type ApiResourceAccess = "PUBLIC" | "LOGIN" | "POINT" | "DEFER";

/** 接口资源的状态 */
export type ApiResourceStatus = "ENABLED" | "DISABLED";

/** 接口资源列表的筛选 */
export interface ApiResourceQuery {
  /** 端；不传 = 全部 */
  endCode?: string;
  /** 关键字：匹配地址或权限码 */
  keyword?: string;
  /** 来源；不传 = 全部 */
  source?: string;
  /** 状态；不传 = 全部 */
  status?: string;
  /** 页码，从 1 起 */
  page?: number;
  /** 每页条数 */
  size?: number;
}

/** 接口资源的汇总（`GET /ops/api-resources/summary`） */
export interface ApiResourceSummary {
  /** 总条数 */
  total: number;
  /** 已停用的条数 */
  disabled: number;
  /** 已过期的条数 */
  stale: number;
  /** 录入的微服务链接条数 */
  manual: number;
  /** 当前部署的提前判权档位：off / observe / enforce */
  precheck: string;
  /** 当前部署是否打开了微服务链接转发 */
  proxy: boolean;
}
