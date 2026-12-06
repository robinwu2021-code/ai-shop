// 端点 → 细粒度权限码的**登记表**。权限码细化改造（阶段 A）的输入。
//
// 原则：**权限码对应界面功能**，而不是对应「一整个域」。
// 现状是 16 个码盖 147 个端点，粗到「只读商家档案」与「封禁商家」同码。
//
// 三条写在前面的取舍：
//
// 1. **读写分开**。GET 给 `:read` 码，写给动作码。
//    这不是洁癖 —— `Perms.COMMUNITY_VIEW` 的注释记着实测过的代价：
//    读写合一时，只要有任何一个角色需要看而不需要改，它就会被迫多拿一份写权限，
//    或者干脆做不了本职工作（BD 打开审核抽屉，覆盖小区一个选项都没有）。
//
// 2. **码名取自 ops-web 的 `uiPermCode`**（64 个，与菜单项一一对应）。
//    那份码表一直在维护，后端从来没采纳它。另起一套等于再造翻译层。
//
// 3. **没有菜单项的端点也要有码**，码名按它实际干的事起。
//    这类有 28 条（保证金、支付额度、准入策略、进项发票、经营模式…）——
//    **后端有能力、ops-web 没有入口**，是「有能力没有消费方」的又一批，
//    见文件末尾的 NO_UI 清单。给它们编码不是为了配菜单，是为了别再共用一把大钥匙。
//
// 规则按**从具体到一般**匹配，第一条命中的生效。
// 顺序敏感 —— 所以下面每一组内部都是「特例在前、兜底在后」。

/** [方法或 *, 路径正则, 权限码, 理由（只在不显然时写）] */
export const RULES = [
  // 单个编号走查询串（09 §0.6）：/ops/customers/user/stores?userNo=、/ops/customers/operating-entity?id=
  ["GET", /^\/ops\/customers\/(?:users|user\/stores)$/, "customer:user:read"],
  ["GET", /^\/ops\/customers\/operating-entity$/, "merchant:merchant:read"],
  ["GET", /^\/ops\/customers\/operating-entities\/\{id\}$/, "merchant:merchant:read"], // near-pay 旧路径别名，切换后删
  // 连锁与品牌（n_base 四域 WP7，09 §7）：只读，与门店档案同一读码；单个连锁的编号走查询串
  ["GET", /^\/ops\/(?:chains|chain|chain\/stores|brands)$/, "merchant:merchant:read"],
  ["GET", /^\/ops\/customers\/members(?:\/\{personNo\})?$/, "member:member:read"],
  ["GET", /^\/ops\/platform-mall\/orders$/, "commerce:platform:orders:read"],
  ["GET", /^\/ops\/platform-mall\/claims$/, "commerce:platform:claims:read"],
  ["GET", /^\/ops\/platform-mall\/cash$/, "commerce:platform:cash:read"],
  ["GET", /^\/ops\/stores\/\{storeNo\}\/operational-review$/, "merchant:merchant:read"],
  ["POST", /^\/ops\/stores\/\{storeNo\}\/operational-review\/(?:submit|decide)$/, "merchant:apply:audit"],
  ["GET", /^\/ops\/biz-mall\/offline\/orders\/\{orderNo\}\/receipt-documentation$/, "commerce:mall:order:read"],
  ["POST", /^\/ops\/biz-mall\/offline\/orders\/\{orderNo\}\/receipt-documentation$/, "commerce:mall:offline:confirm"],
  // 主体购买沿用真实Controller权限；复合授权仍由运行时同时校验，表册不改变授权。
  ["GET", /^\/ops\/merchant-plan-purchases\/\{entityNo\}(?:\/\{orderNo\}(?:\/(?:cash-receipts|cash-refunds|refund-review|evidence\/url))?|\/offers)?$/, "merchant:merchant:read"],
  ["GET", /^\/ops\/merchant-plan-purchases\/\{entityNo\}\/assistance-context$/, "commerce:mall:assisted:purchase", "同时要求merchant:merchant:ban"],
  ["POST", /^\/ops\/merchant-plan-purchases\/\{entityNo\}\/\{orderNo\}\/refund-review$/, "commerce:refund:review", "同时要求merchant:merchant:ban"],
  ["POST", /^\/ops\/merchant-plan-purchases\/\{entityNo\}\/assisted$/, "commerce:mall:assisted:purchase", "同时要求merchant:merchant:ban"],
  ["PUT", /^\/ops\/merchant-plan-purchases\/\{entityNo\}\/offers$/, "system:param:update"],
  ["POST", /^\/ops\/merchant-plan-purchases\/\{entityNo\}\/\{orderNo\}\/cash-refunds(?:\/\{refundNo\}\/(?:payout|recover))?$/, "commerce:mall:offline:refund:confirm", "同时要求merchant:merchant:ban"],
  ["POST", /^\/ops\/merchant-plan-purchases\/\{entityNo\}\/\{orderNo\}\/confirm$/, "commerce:mall:offline:confirm", "同时要求merchant:merchant:ban"],
  ["POST", /^\/ops\/merchant-plan-purchases\/\{entityNo\}\/\{orderNo\}\/decline$/, "commerce:mall:offline:review", "同时要求merchant:merchant:ban"],
  ["POST", /^\/ops\/merchant-plan-purchases\/\{entityNo\}\/\{orderNo\}\/cancel$/, "commerce:mall:offline:void", "同时要求merchant:merchant:ban"],
  ["POST", /^\/ops\/merchant-plan-purchases\/\{entityNo\}\/\{orderNo\}\/(?:recover|evidence(?:\/content)?)$/, "merchant:merchant:ban", "同时要求核款/作废/退款三者之一；恢复原动作及私有证据，不是独立资金授权"],
  ["GET", /^\/ops\/biz-mall\/offline\/orders\/\{orderNo\}\/(?:actions\/\{actionNo\}|cash-receipts|cash-refunds)$/, "commerce:mall:order:read"],
  ["POST", /^\/ops\/biz-mall\/offline\/orders\/\{orderNo\}\/recover$/, "commerce:mall:order:read"],
  ["POST", /^\/ops\/biz-mall\/offline\/orders\/\{orderNo\}\/cash-refunds(?:\/\{refundNo\}\/(?:payout|recover))?$/, "commerce:mall:offline:refund:confirm"],
  ["POST", /^\/ops\/order-payment-resolutions\/\{payNo\}\/\{paymentNo\}\/refund$/, "pay:order:manage"],
  // 套餐商城（可移植 commerce starter）。码就是控制器 context.operator(...) 里写的那个，
  // 已是细码，由 V625/V627 播种、只授给 SUPER_ADMIN；改这里须与控制器同改。
  // 商城分类（控制器 context.operator 里的码）
  ["GET", /^\/ops\/biz-mall\/categories$/, "commerce:catalog:read"],
  ["*", /^\/ops\/biz-mall\/categories(\/\{categoryCode\})?$/, "commerce:catalog:edit"],
  ["GET", /^\/ops\/(business-types|business-ends(\/deployment-options)?|industry-plans|biz-mall\/(catalog|products|sku-versions\/\{versionNo\}))$/, "commerce:catalog:read"],
  ["*", /^\/ops\/(business-types(\/\{typeCode\})?|business-ends|industry-plans\/\{planNo\}\/versions|biz-mall\/products(\/\{productNo\}(\/skus)?)?)$/, "commerce:catalog:edit"],
  ["POST", /^\/ops\/(business-types\/\{typeCode\}\/plan-publications|biz-mall\/sku-versions\/\{versionNo\}\/publish|industry-plans\/\{planNo\}\/off-sale|biz-mall\/skus\/\{skuNo\}\/off-sale)$/, "commerce:catalog:publish"],
  ["GET", /^\/ops\/biz-mall\/orders(\/\{orderNo\})?$/, "commerce:mall:order:read"],
  ["POST", /^\/ops\/biz-mall\/orders\/\{orderNo\}\/shipments$/, "commerce:mall:shipment:write"],
  ["POST", /^\/ops\/biz-mall\/orders\/\{orderNo\}\/refunds\/\{refundNo\}\/(review-quotes|approve|reject)$/, "commerce:refund:review"],
  ["GET", /^\/ops\/stores\/\{storeNo\}\/subscription$/, "commerce:subscription:read"],
  ["POST", /^\/ops\/stores\/\{storeNo\}\/subscription\/grants$/, "commerce:subscription:grant"],
  ["POST", /^\/ops\/stores\/\{storeNo\}\/subscription\/sources\/\{sourceNo\}\/revoke$/, "commerce:subscription:revoke"],
  ["*", /^\/ops\/biz-mall\/offline\/profile$/, "commerce:collection:profile:read", "GET 读、PUT 写（commerce:collection:profile:write）"],
  ["GET", /^\/ops\/biz-mall\/offline\/claims$/, "commerce:mall:offline:review"],
  ["POST", /^\/ops\/biz-mall\/offline\/(quotes|orders|orders\/\{orderNo\}\/instructions)$/, "commerce:mall:assisted:purchase"],
  ["GET", /^\/ops\/biz-mall\/offline\/orders\/\{orderNo\}\/(instructions|claims)$/, "commerce:mall:order:read"],
  ["*", /^\/ops\/biz-mall\/offline\/orders\/\{orderNo\}\/evidence(\/content|\/url)?$/, "commerce:mall:offline:evidence"],
  ["POST", /^\/ops\/biz-mall\/offline\/orders\/\{orderNo\}\/claims\/\{claimNo\}\/decline$/, "commerce:mall:offline:review"],
  ["GET", /^\/ops\/biz-mall\/offline\/collectors$/, "commerce:mall:offline:confirm"],
  ["POST", /^\/ops\/biz-mall\/offline\/orders\/\{orderNo\}\/confirmations$/, "commerce:mall:offline:confirm"],
  ["POST", /^\/ops\/biz-mall\/offline\/orders\/\{orderNo\}\/voids$/, "commerce:mall:offline:void"],
  ["POST", /^\/ops\/biz-mall\/offline\/orders\/\{orderNo\}\/refunds\/\{refundNo\}\/payouts$/, "commerce:mall:offline:refund:confirm"],
  // Exact original commerce OPS grants; merchant operating policy remains outside OPS authority.
  ["GET", /^\/ops\/x\/commerce\/support\/health$/, "system:commerce:read"],
  ["GET", /^\/ops\/x\/commerce\/support\/operations\/[^/]+$/, "system:commerce:read"],
  ["PUT", /^\/ops\/x\/commerce\/product-profiles\/[^/]+$/, "system:commerce:update"],
  ["GET", /^\/ops\/print\/(?:health|incidents|operations\/[^/]+)$/, "ops:print:read"],
  ["POST", /^\/ops\/print\/reconciliations$/, "ops:print:resolve"],
  ["GET", /^\/ops\/pay\/entitlement-(?:dead-letters|exceptions(?:\/[^/]+(?:\/actions)?)?|reconciliations(?:\/[^/]+(?:\/differences)?)?)$/, "ops:pay:ent:read"],
  ["GET", /^\/ops\/pay\/entitlements\/[^/]+\/lifecycle$/, "ops:pay:ent:read"],
  ["POST", /^\/ops\/pay\/entitlements\/[^/]+\/freeze$/, "ops:pay:ent:freeze"],
  ["POST", /^\/ops\/pay\/entitlement-exceptions\/[^/]+\/(?:retry-event|retry-grant)$/, "ops:pay:ent:recover"],
  ["POST", /^\/ops\/pay\/entitlement-exceptions\/[^/]+\/query-source$/, "ops:pay:ent:verify"],
  ["POST", /^\/ops\/pay\/entitlement-reconciliations$/, "ops:pay:ent:verify"],
  ["GET", /^\/ops\/points\/(?:earning-context|earning-rules|earning-rule-history|order-earning)$/, "finance:settle:read"],
  ["POST", /^\/ops\/points\/earning-preview$/, "finance:settle:read"],
  ["POST", /^\/ops\/points\/(?:earning-rules|type-name)$/, "finance:settle:execute"],

  ["GET", /^\/ops\/pricing-tax-settings$/, "pricing:tax:read"],
  ["PUT", /^\/ops\/pricing-tax-settings$/, "pricing:tax:update"],
  ["GET", /^\/ops\/pricing-templates\/[^/]+\/(?:draft|revisions\/[^/]+)$/, "pricing:template:read"],
  ["POST", /^\/ops\/pricing-templates\/[^/]+\/preview$/, "pricing:template:read"],
  ["POST", /^\/ops\/pricing-templates\/[^/]+\/publish$/, "pricing:template:publish"],
  ["PUT", /^\/ops\/pricing-templates\/[^/]+\/draft$/, "pricing:template:update"],
  ["POST", /^\/ops\/pricing-templates(?:\/seed-import)?$/, "pricing:template:update"],
  ["GET", /^\/ops\/points\/accounts$/, "finance:settle:read"],
  ["GET", /^\/ops\/points\/stats-period$/, "finance:settle:read"],
  ["GET", /^\/ops\/points\/transactions$/, "finance:settle:read"],
  ["GET", /^\/ops\/points\/transactions\/\{voucherNo\}$/, "finance:settle:read"],
  ["GET", /^\/ops\/points\/adjustments$/, "finance:settle:read"],
  ["POST", /^\/ops\/points\/adjustments$/, "finance:settle:execute"],
  ["POST", /^\/ops\/points\/adjustment-review$/, "finance:payout:execute"],
  // 2026-10-18：与当前受保护接口逐项对齐；分操作权限用 / 标示，非运行时授权规则。
  ["GET", /^\/ops\/banned-word$/, "product:category:read"],
  ["POST", /^\/ops\/banned-word$/, "product:category:update"],
  ["POST", /^\/ops\/banned-word\/remove$/, "product:category:update"],
  ["POST", /^\/ops\/inventory\/policy$/, "system:param:update"],
  ["POST", /^\/ops\/inventory\/repair-projection$/, "inventory:projection:repair"],
  ["POST", /^\/ops\/merchant\/\{entityNo\}\/nudge$/, "merchant:merchant:nudge"],
  // 为主体申请支付服务（TDD-运营端申请支付服务，V633）
  ["POST", /^\/ops\/merchant\/\{entityNo\}\/pay-service\/apply$/, "merchant:merchant:pay-apply"],
  ["POST", /^\/ops\/merchant\/\{entityNo\}\/pay-service\/migrate$/, "merchant:merchant:pay-apply"],
  ["GET", /^\/ops\/merchant\/\{entityNo\}\/pay-service$/, "merchant:merchant:pay-apply"],
  ["POST", /^\/ops\/merchant\/\{entityNo\}\/stock-doubt$/, "inventory:stock:read"],
  ["GET", /^\/ops\/merchant\/chain$/, "merchant:merchant:read"],
  ["GET", /^\/ops\/points\/account$/, "finance:settle:read"],
  ["GET", /^\/ops\/points\/accounts$/, "finance:settle:read"],
  ["POST", /^\/ops\/points\/account-freeze$/, "finance:settle:execute"],
  ["GET", /^\/ops\/points\/agreements$/, "finance:settle:read"],
  ["GET", /^\/ops\/points\/entries$/, "finance:settle:read"],
  ["POST", /^\/ops\/points\/event-retry$/, "finance:settle:execute"],
  ["GET", /^\/ops\/points\/events$/, "finance:settle:read"],
  ["GET", /^\/ops\/points\/fallback-rule$/, "finance:settle:read"],
  ["POST", /^\/ops\/points\/fallback-rule$/, "finance:settle:execute"],
  ["GET", /^\/ops\/points\/flows$/, "finance:settle:read"],
  ["GET", /^\/ops\/points\/funds$/, "finance:settle:read"],
  ["POST", /^\/ops\/points\/funds-recovery$/, "finance:payout:execute"],
  ["GET", /^\/ops\/points\/order-integration$/, "finance:settle:read"],
  ["POST", /^\/ops\/points\/order-integration$/, "finance:settle:execute"],
  ["GET", /^\/ops\/points\/order-integration\/inspection$/, "finance:settle:read"],
  ["GET", /^\/ops\/points\/order-integration\/obligations$/, "finance:settle:read"],
  ["POST", /^\/ops\/points\/order-integration\/refunds\/\{afterSaleNo\}\/close$/, "finance:settle:execute"],
  ["POST", /^\/ops\/points\/order-integration\/refunds\/\{afterSaleNo\}\/retry$/, "finance:settle:execute"],
  ["GET", /^\/ops\/points\/order-integration\/refunds\/manual$/, "finance:settle:read"],
  ["POST", /^\/ops\/points\/plan-cancel$/, "finance:settle:execute"],
  ["POST", /^\/ops\/points\/plan-generate$/, "finance:settle:execute"],
  ["POST", /^\/ops\/points\/plan-receipt$/, "finance:settle:execute"],
  ["GET", /^\/ops\/points\/plans$/, "finance:settle:read"],
  ["POST", /^\/ops\/points\/plans$/, "finance:settle:execute"],
  ["GET", /^\/ops\/points\/position$/, "finance:settle:read"],
  ["POST", /^\/ops\/points\/receivable-recovery$/, "finance:settle:execute"],
  ["GET", /^\/ops\/points\/receivables$/, "finance:settle:read"],
  ["POST", /^\/ops\/points\/reconcile$/, "finance:recon:resolve"],
  ["GET", /^\/ops\/points\/reconciliation$/, "finance:recon:read"],
  ["GET", /^\/ops\/points\/refund$/, "finance:settle:read"],
  ["POST", /^\/ops\/points\/refund-revise$/, "finance:settle:execute"],
  ["POST", /^\/ops\/points\/request-review$/, "finance:payout:execute"],
  ["GET", /^\/ops\/points\/requests$/, "finance:settle:read"],
  ["POST", /^\/ops\/points\/requests$/, "finance:settle:execute"],
  ["POST", /^\/ops\/points\/statement-change$/, "finance:payout:execute / finance:settle:execute"],
  ["POST", /^\/ops\/points\/statement-draft$/, "finance:settle:execute"],
  ["GET", /^\/ops\/points\/statements$/, "finance:settle:read"],
  ["GET", /^\/ops\/points\/stats$/, "finance:settle:read"],
  ["GET", /^\/ops\/points\/stats-period$/, "finance:settle:read"],
  ["POST", /^\/ops\/points\/stats-rebuild$/, "finance:settle:execute"],
  ["GET", /^\/ops\/points\/switches$/, "finance:settle:read"],
  ["POST", /^\/ops\/points\/switches$/, "finance:settle:execute"],
  ["GET", /^\/ops\/points\/terms$/, "finance:settle:read"],
  ["GET", /^\/ops\/points\/transactions$/, "finance:settle:read"],
  ["GET", /^\/ops\/points\/transactions\/\{voucherNo\}$/, "finance:settle:read"],
  ["POST", /^\/ops\/points\/terms$/, "finance:settle:execute"],
  ["POST", /^\/ops\/points\/type-state$/, "finance:settle:execute"],
  ["GET", /^\/ops\/points\/types$/, "finance:settle:read"],
  ["POST", /^\/ops\/points\/types$/, "finance:settle:execute"],
  ["GET", /^\/ops\/points\/vouchers$/, "finance:settle:read"],
  ["POST", /^\/ops\/points\/withdrawal-execute$/, "finance:payout:execute"],
  ["GET", /^\/ops\/product\/\{goodsNo\}\/chain$/, "product:sku:read"],
  ["GET", /^\/ops\/product\/policy$/, "product:category:read"],
  ["POST", /^\/ops\/product\/policy$/, "product:category:update"],
  ["GET", /^\/ops\/product\/stats$/, "product:sku:read"],
  // ── 商家治理 ───────────────────────────────────────────────────────────
  ["*", /^\/ops\/merchant\/apply/, "merchant:apply:audit"],
  // 封禁 / 归档 / 记违规 = 处置。**与只读档案分开是这次改造最主要的目的之一**
  // 单个主体的读写路径不带编号（09 §0.6）：主体号走查询串 / 请求体
  ["POST", /^\/ops\/merchant\/(status|archive|unarchive|violations)$/, "merchant:merchant:ban"],
  ["POST", /^\/ops\/merchant\/verified$/, "merchant:verify:grant"],
  // 资质授予：类目上挂着 required_code，授资质等于放行一整类商品的准入。
  // 读单独一个码 —— 商家档案页要显示「这家店有哪些资质」，看不代表能授。
  //
  // **注意与 `/ops/auth-codes`（资质码字典）分开**：那是「世界上有哪些资质码」，
  // 归类目维护面；这里是「给这家店授哪几个」，归商家治理。
  // 第一版把两者归成同一个码，自检发现它**横跨 category:manage 与 merchant:audit
  // 两个粗码** —— 机械展开时会让只有其中一个粗码的角色白拿另一半，
  // 那正是这次改造要防的静默放宽。
  ["GET", /^\/ops\/merchant\/qualifications$/, "merchant:category:read"],
  ["POST", /^\/ops\/merchant\/(qualifications|qualification-creations)$/, "merchant:category:grant"],
  // 没有 GET /ops/merchant/auth-codes（只有 PUT）—— 写过一条，被死规则守卫抓出来了。
  // `GET /ops/merchants/auth-codes`（复数，发证可选项）是另一条路径，落在下面的档案只读上
  ["PUT", /^\/ops\/merchant\/auth-codes$/, "merchant:category:grant"],
  // 资质码字典本身，与类目树同一个维护面（类目上挂 required_code，改哪个都影响准入）
  ["GET", /^\/ops\/auth-codes/, "product:category:read"],
  ["*", /^\/ops\/auth-codes/, "product:category:update"],
  ["POST", /^\/ops\/auth-code\/enabled$/, "product:category:update"],
  ["POST", /^\/ops\/qualification\/revoke$/, "merchant:category:grant"],
  ["GET", /^\/ops\/merchant\/store-modes$/, "merchant:mode:read"],
  ["PUT", /^\/ops\/store\/business-mode$/, "merchant:mode:update",
    "现在挂在 settle:manage 下 —— 改门店经营模式根本不是结算"],
  // 资金路径（轴②：钱先进谁的账户）。与经营模式共用一组码 ——
  // 两者都决定钱怎么走，分成两套权限只会让配的人漏配其中一半
  ["PUT", /^\/ops\/merchant\/funds-mode$/, "merchant:mode:update"],
  // 建平台自营商家（跳过进件与审核）。**单独一个码，且不配给任何角色** ——
  // 于是只有持 "*" 的 SUPER_ADMIN 能用。不复用 merchant:admission:update：
  // 那个码 BD 手里有，而「平台成为这批货的销售主体」不该由招商日常决定
  ["GET", /^\/ops\/merchants\/admissions$/, "merchant:apply:audit", "OR merchant:apply:onbehalf / merchant:selfop:create; rows are filtered by each existing permission"],
  ["POST", /^\/ops\/merchants\/self-operated$/, "merchant:selfop:create"],
  // 代商家提交入驻申请（BD 在店里替老板填）。**与 selfop 刻意分开的另一个码**：
  // 那个回答「平台要不要自己下场经营」只给超管，这个回答「谁来替第三方录资料」要给 BD。
  // 合成一个的话，要么 BD 顺手拿到建平台自营主体的能力（放宽且不报错），
  // 要么 BD 代填不了（这一期等于没做）
  ["POST", /^\/ops\/merchants\/apply-on-behalf$/, "merchant:apply:onbehalf"],
  // 在运营端给主体开店。**两个码都放行** —— 自营与第三方两支只差订阅额度，
  // 而「开出来吃不吃额度」由主体的 self_operated 决定，不由调用者持哪个码决定。
  // 让权限码去决定业务语义，是同一个动作有两种结果的开始
  ["POST", /^\/ops\/merchant\/stores$/, "merchant:selfop:create"],
  // 进件看板与人工回查：与准入同一拨人在管（都决定这家店能不能真把生意做成），
  // 复用 merchant:admission:*，不新增权限码
  ["GET", /^\/ops\/onboarding$/, "merchant:admission:read"],
  ["GET", /^\/ops\/payment-onboardings$/, "merchant:admission:read"],
  ["POST", /^\/ops\/onboarding-documents\/recognize$/, "merchant:admission:update", "OR merchant:apply:onbehalf; independent PAY OPS document recognition"],
  ["POST", /^\/ops\/onboarding\/refresh$/, "merchant:admission:update"],
  // 店铺码印刷量登记：发码的与审店招的是同一拨 BD
  ["POST", /^\/ops\/store\/qrcode\/print$/, "store:page:audit"],
  // 发码 / 换码 / 导出（V298 一店一码）。同上，不新增权限码
  ["POST", /^\/ops\/store\/qrcode\/(issue|reissue)$/, "store:page:audit"],
  ["GET", /^\/ops\/stores\/qrcodes\/export$/, "store:page:audit"],
  ["GET", /^\/ops\/merchants\/mode-risk$/, "merchant:mode:read"],
  // 自营应付账款。**制单与付款分权**：确认对账用 settle:execute，
  // 而登记付款用 payout:execute —— 今天两个码都在 FINANCE 一个角色上
  // （Perms 的注释里记着这是「改配置解决不了」的一条），但登记表按码走，
  // 将来拆角色时不用再回来改这里。
  // 四轴对账总览。与 recon-diffs 同一个码 —— 它们是同一件事的两个视图
  ["GET", /^\/ops\/payments\/recon-axes$/, "finance:recon:read"],
  /*
   * 渠道报文（O1）。**与对账同一个码** —— 查报文与查对账差异是同一件事的两面：
   * 都是「账对不上时去找原因」。新开一个码要在五处登记，
   * 而多一个码就多一处会被落下的地方。
   */
  ["GET", /^\/ops\/channel-messages/, "finance:recon:read"],
  /*
   * 付款清单导出。**必须排在下面那条 /ops/payables 通配之前** ——
   * codeOf 是先匹配先返回，排后面的话这条会被算成 settle:read，
   * 而它的响应里带明文账号、后端判的是 payout:execute。
   * 两处不一致的后果是权限矩阵说「读就够」而实际点不动，
   * 或者更糟：将来按矩阵去拆码时把它放宽到只需 settle:read。
   */
  ["GET", /^\/ops\/payables\/payout-list$/, "finance:payout:execute"],
  /*
   * 银行流水导入（V363，TDD §10）。**与付款清单导出同一个码** ——
   * 上传流水是出款岗工作的闭环那一半（导出清单 → 网银付款 → 传回流水对账），
   * 不是新角色。而且它改的是对账的判据：能决定「银行到底划没划」的人，
   * 就是能决定付款的人。
   * 排在下面那条 /ops/payables 通配之前：通配今天是 GET，但别指望它一直是。
   */
  ["POST", /^\/ops\/payables\/bank-flows\/import$/, "finance:payout:execute"],
  ["GET", /^\/ops\/payables/, "finance:settle:read"],
  ["POST", /^\/ops\/payables\/[^/]+\/confirm$/, "finance:settle:execute"],
  ["POST", /^\/ops\/payables\/[^/]+\/paid$/, "finance:payout:execute"],
  ["POST", /^\/ops\/payables\/[^/]+\/no-invoice$/, "finance:invoice:verify"],
  /*
   * 供应商收款账户（V358，ADR-011）。**与登记付款同一个码** ——
   * 审核收款账户就是决定下一期的钱打到哪里，和把钱付出去是同一个岗位的一体两面，
   * 没有「只审账户不付款」或「只付款不审账户」的分工。
   * 新开一个码要在五处登记，而多一个码就多一处会被落下的地方。
   */
  ["*", /^\/ops\/payout-accounts/, "finance:payout:execute"],
  /*
   * 结算口径的经营统计。**与分账明细同一个码**（finance:settle:read）——
   * 两页都是「看这段时间结算了多少」，没有「能看明细不能看合计」这种岗位。
   */
  ["GET", /^\/ops\/settle-stats$/, "finance:settle:read"],
  // 进项票：它决定平台能不能付款，所以核验权与开票权同一个码
  ["GET", /^\/ops\/purchase-invoices/, "finance:invoice:read"],
  ["POST", /^\/ops\/purchase-invoices\//, "finance:invoice:verify"],
  // 买家开票申请（按订单走），与上面那张进项票是反方向的两张票
  ["GET", /^\/ops\/invoice-channel-applications(?:\/[^/]+)?$/, "finance:invoice:read"],
  ["POST", /^\/ops\/invoice-channel-applications\/[^/]+\/(reviews|account-bindings)$/, "finance:invoice:verify"],
  ["POST", /^\/ops\/invoice-channel-routes\/activations$/, "finance:invoice:verify"],
  ["GET", /^\/ops\/invoice-channel-(requests|accounts)$/, "finance:invoice:read"],
  ["POST", /^\/ops\/invoice-channel-requests\/[^/]+\/(claims|rejection)$/, "finance:invoice:verify"],
  ["POST", /^\/ops\/invoice-channel-accounts$/, "finance:invoice:verify"],
  ["POST", /^\/ops\/invoice-channel-accounts\/[^/]+\/credentials$/, "finance:invoice:credential"],
  ["GET", /^\/ops\/invoice-requests/, "finance:invoice:read"],
  ["POST", /^\/ops\/invoice-requests\//, "finance:invoice:verify"],
  // 电子发票（门店当场开立的法定发票，invoice 模块）：同一批财务人员经办，复用同一对码
  ["GET", /^\/ops\/sales-invoice/, "finance:invoice:read"],
  ["POST", /^\/ops\/sales-invoice/, "finance:invoice:verify"],
  // 积分资金看板。**是资金表不是营销表** —— 读它的是财务
  ["GET", /^\/ops\/points\/overview$/, "finance:settle:read"],
  // 类目策略：能不能当面付、发多少积分。挂**类目**码不挂规格码 ——
  // 改「这一类能不能当面付」与改规格绑定不是同一类决定
  ["GET", /^\/ops\/category-pay-modes$/, "product:category:read"],
  ["POST", /^\/ops\/category-pay-modes\//, "product:category:update"],
  // 积分端策略（哪个端不发放/不核销、线下能不能抵）。挂在结算码下而不是营销码下：
  // 关掉一个端的发放，减少的是**平台对用户的负债**，那是资金决定不是活动决定
  ["GET", /^\/ops\/merchants/, "merchant:merchant:read"],
  // 单个主体的档案、履约矩阵、人员（只读）：主体号走查询串
  ["GET", /^\/ops\/merchant(\/(fulfillment|staff))?$/, "merchant:merchant:read"],

  // 店招公告审核。**后端其实有**，而 P-10.1 在三方对齐里被记成「后端零实现」——
  // 那份 review 这一条是错的，门店主页域里审核这两条一直在跑。
  //
  // 这里**故意不拆读写**（是全表唯一的例外）：待审队列的「读」就是审核这个动作的一半，
  // 拆出来会得到一个只有审核员用、且审核员必然同时持有的码 —— 那种码只增加配置负担。
  // 对比 `GET /ops/goods/audit-queue` 归 `product:sku:read`：商品池本身是个浏览场景，
  // 有人只看不审；店招待审队列没有这种角色。
  ["*", /^\/ops\/stores\/audits?(\/|$)/, "store:page:audit"],

  // ── 门店档案（P-11.2.1，V96）────────────────────────────────────────────
  // 解除强制下线 = 处置动作的另一半，与压下（violations 里的 STORE_OFFLINE）同码
  ["POST", /^\/ops\/store\/restore$/, "merchant:merchant:ban"],
  // 门店状态三维拆分（TDD-门店状态三维拆分）：运营停业/恢复、关店同属处置动作，与强制下线同码
  ["POST", /^\/ops\/store\/(business-state|close)$/, "merchant:merchant:ban"],
  // 档案与经营数据挂商家治理的只读码：门店维度的端点按「这件事属于哪条业务线」归码，
  // 不按 URL 前缀归码（business-mode 挂 merchant:mode:* 是同一个道理）。
  // store:page:audit 不能借 —— 那是店招审核动作的钥匙，塞进只读档案等于「能查店 = 能审店」。
  // 全量同步门店到 near-pay（Perms.MERCHANT_STORE_NEARPAY_SYNC）
  ["POST", /^\/ops\/stores\/nearpay-sync$/, "merchant:store:nearpay-sync"],
  ["PUT", /^\/ops\/store\/basics$/, "store:page:audit"],
  // 必须排在 /ops/stores/audits 与 business-mode 之后：规则第一条命中生效
  ["GET", /^\/ops\/stores(\/|$)/, "merchant:merchant:read"],
  // 单店档案与经营数据：门店号走查询串（09 §0.6）
  ["GET", /^\/ops\/store(\/stats)?$/, "merchant:merchant:read"],

  // ── 增值包与门店额度（P-11.2.2~11.2.6，V150）────────────────────────────
  // 授予套餐 / 覆盖额度 = 处置面：决定一家商家能开几家店，与决定他能不能营业同一量级
  ["POST", /^\/ops\/merchant-plans\/[^/]+\/grant$/, "merchant:merchant:ban"],
  ["PUT", /^\/ops\/merchant-plans\/[^/]+\/quota$/, "merchant:merchant:ban"],
  ["GET", /^\/ops\/merchant-plans(\/|$)/, "merchant:merchant:read"],
  // **档位定义的写入刻意不与授予同码**：BD 能给某家授予套餐，但不能改「套餐是什么」——
  // 后者影响这一档之后的所有订阅，与「功能开关、灰度、汇率」同级。
  // 读反过来给 merchant:merchant:read：授予对话框要拿档位列表填下拉。
  ["PUT", /^\/ops\/plan-defs(\/|$)/, "system:param:update"],
  ["GET", /^\/ops\/plan-defs(\/|$)/, "merchant:merchant:read"],

  // ── 准入（保证金 / 支付额度 / 准入策略）· 无菜单入口 ─────────────────────
  ["GET", /^\/ops\/admission\//, "merchant:admission:read"],
  ["*", /^\/ops\/admission\//, "merchant:admission:update"],

  // ── 商品与类目 ─────────────────────────────────────────────────────────
  ["*", /^\/ops\/goods\/[^/]+\/audit$/, "product:sku:audit"],
  // 强制下架 = 撤销过审，与审核同一个动作面、同一拨人（P-3.2.3）
  ["POST", /^\/ops\/goods\/[^/]+\/force-off$/, "product:sku:audit"],
  // `(\/|$)` 而不是 `\/`：域根 `GET /ops/goods`（商品池）后面没有下一段，
  // 只写 `\/` 会漏掉它。这个形状会在每个「先有子路径、后来才补域根」的域上重演 ——
  // 而漏掉的后果不是报错，是那条端点**匹配不到任何规则**，
  // 于是权限码细化时它只能留在粗码上，没人知道它被落下了。
  ["GET", /^\/ops\/goods(\/|$)/, "product:sku:read"],
  // sku 粒度的动作（P-3.3 预售 / sku 级审核与压下架）。与 goods 级同一拨人、
  // 同一个动作面 —— ops-web 的 `product:stock:update` 一直就是映到这个码的
  // （perm-map.ts 与 NEAREST_CODE 两处都是），所以这里不新造码
  ["*", /^\/ops\/skus\/[^/]+\/(audit|force-off|presale)$/, "product:sku:audit"],
  // 同 /ops/goods 的形状：`(\/|$)` 才盖得住域根 `GET /ops/skus`。
  // 必须排在上面那条之后 —— 规则第一条命中生效，写反了 oversell 之外的写动作会被判成只读
  ["GET", /^\/ops\/skus(\/|$)/, "product:sku:read"],
  /*
   * 进销存（P-18）。**2026-08-29 换成独立命名空间 inventory:***（V272）——
   * 此前只读挂 product:sku:read、签发挂 merchant:mode:update，两处都是借来的，
   * 授权面比意图大（尤其后者：BD 持有它，于是 BD 事实上能发钥匙却看不见那一页）。
   * 理由与代价写在 Perms.java 的进销存那一段。
   *
   * 三档，读写分开：看数 / 看钥匙 / 发钥匙。
   * **顺序要紧** —— 规则第一条命中生效，credentials 那两条要排在
   * 宽的 `/ops/inventory` 之前，否则 POST 会先被下面那条 GET 之外的规则捞走。
   */
  ["GET", /^\/ops\/inventory\/credentials(\/|$)/, "inventory:credential:read"],
  ["POST", /^\/ops\/inventory\/credentials(\/|$)/, "inventory:credential:grant"],
  // 只读那几个（健康度 / 流水 / 对差 / 结存）只有 GET：**运营端不改商家的数** ——
  // 改了的话「这个数是谁改的」就多一个答案，而商家不会知道。
  ["GET", /^\/ops\/inventory(\/|$)/, "inventory:stock:read"],
  ["GET", /^\/ops\/categories/, "product:category:read"],
  ["*", /^\/ops\/categories/, "product:category:update"],
  // 规格模板（P-3.4）。**归类目维护面不归审核面**：模板按品类预置，
  // 与类目树、资质码字典是同一拨人在配。归审核码的话，只有审核员能维护模板，
  // 而审核员不碰类目结构
  ["GET", /^\/ops\/spec-templates(\/|$)/, "product:category:read"],
  ["*", /^\/ops\/spec-templates(\/|$)/, "product:category:update"],

  // 规格库（维度与取值）。**读写分开**：类目挑规格是天天要看的，
  // 而建维度、合并取值、提升为标准值会影响所有商家已建的商品 —— 那是另一件事
  ["GET", /^\/ops\/category-specs/, "product:spec:read"],
  ["GET", /^\/ops\/spec-dims/, "product:spec:read"],
  ["*", /^\/ops\/category-specs/, "product:spec:update"],
  ["*", /^\/ops\/spec-(dims|values)/, "product:spec:update"],

  // 标准品库：平台维护的「这是什么货」。改它会影响引用它的所有商家商品，
  // 所以与只读分开 —— 挑标准品建商品的人不该顺带能改标准品本身
  ["GET", /^\/ops\/spu-std/, "product:std:read"],
  ["*", /^\/ops\/spu-std/, "product:std:update"],

  // 专题（首页陈列）。摆什么货是运营日常，而它直接决定 C 端首页看到什么
  ["GET", /^\/ops\/topics/, "product:topic:read"],
  ["*", /^\/ops\/topics/, "product:topic:update"],

  // ── 交易订单 ───────────────────────────────────────────────────────────
  ["POST", /^\/ops\/orders\/[^/]+\/intervene$/, "order:order:modify"],
  ["POST", /^\/ops\/orders\/[^/]+\/proxy-cancel$/, "order:order:proxy"],
  // 代客下单（P-4.1.4）。与代客取消同一个码：客服接的是同一通电话
  ["POST", /^\/ops\/orders\/proxy$/, "order:order:proxy"],
  /*
   * 代客限额（M6）**不给 order:order:proxy**：那样客服能自己把自己的限额调上去，
   * 闸门就成了摆设。读给系统参数只读，写给系统参数可写。
   */
  ["GET", /^\/ops\/orders\/proxy-limit$/, "system:param:read"],
  ["POST", /^\/ops\/orders\/proxy-limit$/, "system:param:update"],
  ["GET", /^\/ops\/(order|orders)/, "order:order:read"],

  // ── 售后 ───────────────────────────────────────────────────────────────
  ["GET", /^\/ops\/after-sales\/fast-refund-rule$/, "aftersale:refund:read"],
  ["POST", /^\/ops\/after-sales\/fast-refund-rule$/, "aftersale:refund:approve"],
  ["POST", /^\/ops\/after-sales\/[^/]+\/decide$/, "aftersale:ticket:handle"],
  ["POST", /^\/ops\/after-sales\/[^/]+\/recover$/, "aftersale:ticket:handle"],
  ["GET", /^\/ops\/after-sales/, "aftersale:ticket:read"],

  // ── 经营看板 ───────────────────────────────────────────────────────────
  ["GET", /^\/ops\/dashboard\//, "dashboard:overview:read"],

  // ── 履约调度与物流（P-5.1 / P-5.2，V130–V135）───────────────────────────
  // 批次推进（发车/到货/签收）是写动作，判 rule:update；此前与「看批次」共用 batch:read，
  // 等于能看就能签收。ops-web 的发车按钮同步改判 rule:update（见 Perms.FULFILLMENT_BATCH_READ）
  ["POST", /^\/ops\/fulfillment\/batches\/[^/]+\/status$/, "fulfillment:rule:update"],
  ["*", /^\/ops\/fulfillment\/batches/, "fulfillment:batch:read"],
  ["GET", /^\/ops\/fulfillment\/sorting/, "fulfillment:batch:read"],
  ["GET", /^\/ops\/fulfillment\/redeem/, "fulfillment:redeem:read"],
  ["GET", /^\/ops\/fulfillment\/overdue-rule/, "fulfillment:batch:read"],
  ["POST", /^\/ops\/fulfillment\/overdue-rule/, "fulfillment:rule:update"],
  ["GET", /^\/ops\/fulfillment\/carriers/, "fulfillment:logistics:read"],
  ["*", /^\/ops\/fulfillment\/carriers/, "fulfillment:rule:update"],
  ["GET", /^\/ops\/(shipments|freight-templates)/, "fulfillment:logistics:read"],
  // 物流重放（TDD-物流模块 O3）：单独一个码 —— 会真去调渠道、消耗快递100 的订阅额度。必须排在下一条通配前面
  ["POST", /^\/ops\/shipments\/[^/]+\/replay$/, "fulfillment:logistics:replay"],
  ["*", /^\/ops\/(shipments|freight-templates)/, "fulfillment:rule:update"],
  ["GET", /^\/ops\/logistics\/channels$/, "fulfillment:logistics:read"],

  // ── 增长与归因（P-9，V121）──────────────────────────────────────────────
  // 读写分开的理由写在 Perms.GROWTH_ATTRIBUTION_READ 上：BD 要查得到链路（商家质疑账单），
  // 但改优先级 = 改一批商家的佣金档（ADR-004 §6）
  ["GET", /^\/ops\/attribution-(rule|traces)/, "growth:attribution:read"],
  ["*", /^\/ops\/attribution-rule/, "growth:attribution:update"],
  ["GET", /^\/ops\/fission-campaigns/, "growth:fission:read"],
  ["*", /^\/ops\/fission-campaigns/, "growth:fission:update"],

  // ── 风控（P-16.2，V120）─────────────────────────────────────────────────
  // 读写分开的理由写在 Perms.RISK_EVENT_READ 上：客服要看得到「这个人是不是被标记过」
  // 才解释得了一次拦截，但处置只能是风控的事。合成一个码，两头都不对。
  ["POST", /^\/ops\/risk-events\/[^/]+\/decide$/, "risk:event:handle"],
  ["GET", /^\/ops\/risk-events/, "risk:event:read"],
  // 申诉裁决与拉黑同码：两者都在改「这个人能不能下单」，分开会让配的人漏配其中一半
  ["POST", /^\/ops\/blacklists/, "risk:blacklist:update"],
  ["GET", /^\/ops\/blacklists/, "risk:blacklist:read"],
  ["GET", /^\/ops\/risk-rules/, "risk:rule:read"],
  ["*", /^\/ops\/risk-rules/, "risk:rule:update"],

  // ── 营销 ───────────────────────────────────────────────────────────────
  ["POST", /^\/ops\/coupons\/[^/]+\/issue$/, "marketing:coupon:issue"],
  ["GET", /^\/ops\/(coupons|coupon-issues)/, "marketing:coupon:read"],
  ["*", /^\/ops\/coupons/, "marketing:coupon:update"],
  ["GET", /^\/ops\/campaigns/, "marketing:campaign:read"],
  ["*", /^\/ops\/campaigns/, "marketing:campaign:update"],
  // 内容位：读写分开 —— 改的是首页第一屏给谁看，比改一张券影响面大
  ["GET", /^\/ops\/content-slots/, "marketing:slot:read"],
  ["*", /^\/ops\/content-slots/, "marketing:slot:update"],

  // 促销（活动与券的只读面 + 停投）。停投是**处置**：它当场改变 C 端看到的价格，
  // 与新建活动同码，而与只读分开
  // 平台活动与报名审核（s29 · s30）：看是 read，建与审是 update
  ["GET", /^\/ops\/promotion\/platform-activities/, "marketing:campaign:read"],
  ["*", /^\/ops\/promotion\/platform-activities/, "marketing:campaign:update"],
  ["*", /^\/ops\/promotion\/enrollments/, "marketing:campaign:update"],
  ["GET", /^\/ops\/promotion\/activities/, "marketing:campaign:read"],
  ["*", /^\/ops\/promotion\/activities/, "marketing:campaign:update"],
  ["GET", /^\/ops\/promotion\/coupons/, "marketing:coupon:read"],

  // ── 团购与求团 ─────────────────────────────────────────────────────────
  ["GET", /^\/ops\/groups/, "group:campaign:read"],
  ["*", /^\/ops\/groups/, "group:campaign:audit"],
  ["POST", /^\/ops\/quotes\/[^/]+\/(price|breach)$/, "group:demand:assign",
    "改价与判毁约都会写进商家信用档案，与只读需求单池分开"],
  ["GET", /^\/ops\/quotes/, "group:demand:read"],

  // 求团需求：看需求是 BD 日常，而**代商家报价**是替别人做决定，另算一码
  ["GET", /^\/ops\/demands$/, "group:demand:read"],
  ["POST", /^\/ops\/demands\/[^/]+\/quotes$/, "group:demand:assign"],

  // ── 结算与资金 ─────────────────────────────────────────────────────────
  ["POST", /^\/ops\/payables\/[^/]+\/paid$/, "finance:payout:execute",
    "登记付款是财务在网银付款的依据 —— 与「看结算单」同码是内控问题，不是粒度问题"],
  ["POST", /^\/ops\/payables\/[^/]+\/no-invoice$/, "finance:invoice:verify",
    "标记无票 = 接受这笔支出不能税前列支，是税务判断"],
  ["POST", /^\/ops\/payables\/[^/]+\/confirm$/, "finance:settle:execute"],
  ["GET", /^\/ops\/(settlements|split-records|payables)/, "finance:settle:read"],
  ["GET", /^\/ops\/(purchase-invoices|finance\/invoice-title)/, "finance:invoice:read"],
  ["*", /^\/ops\/(purchase-invoices|finance\/invoice-title)/, "finance:invoice:verify"],
  // 开票申请（**销项**，平台开给消费者）。与上面的 purchase-invoices（进项）
  // 复用同一对权限码 —— 经办的是同一批财务人员；但**不能合并成一条规则**：
  // 两者方向相反，将来若要分权（比如销项交给客服代办），得先分得开
  ["GET", /^\/ops\/invoice-channel-applications(?:\/[^/]+)?$/, "finance:invoice:read"],
  ["POST", /^\/ops\/invoice-channel-applications\/[^/]+\/(reviews|account-bindings)$/, "finance:invoice:verify"],
  ["POST", /^\/ops\/invoice-channel-routes\/activations$/, "finance:invoice:verify"],
  ["GET", /^\/ops\/invoice-channel-(requests|accounts)$/, "finance:invoice:read"],
  ["POST", /^\/ops\/invoice-channel-requests\/[^/]+\/(claims|rejection)$/, "finance:invoice:verify"],
  ["POST", /^\/ops\/invoice-channel-accounts$/, "finance:invoice:verify"],
  ["POST", /^\/ops\/invoice-channel-accounts\/[^/]+\/credentials$/, "finance:invoice:credential"],
  ["GET", /^\/ops\/invoice-requests/, "finance:invoice:read"],
  ["*", /^\/ops\/invoice-requests/, "finance:invoice:verify"],
  // 电子发票（销项、门店当场开立，invoice 模块）。与开票申请复用同一对码，但分开写规则：
  // 一个是平台人工开票、一个是门店自动开立，将来分权时得分得开
  ["GET", /^\/ops\/sales-invoice/, "finance:invoice:read"],
  ["*", /^\/ops\/sales-invoice/, "finance:invoice:verify"],
  /*
   * 提现审批（P-12.2.1）。**全表第三处刻意不拆读写**（前两处是 store:page:audit
   * 与 fulfillment:batch:read）：提现队列的「读」就是审批动作的一半，
   * 没有「只看提现不审提现」的岗位 —— 拆出的只读码不会有任何角色单独持有。
   *
   * ⚠️ 持有它**不等于能打款**：通过后落 APPROVED，出款是线下动作（B-12.5）。
   */
  /*
   * 商家结算发票（P-12.2.4）。**第三个方向的票**：进项是供应商开给平台
   * （purchase-invoices），销项对 C 是平台开给消费者（invoice-requests），
   * 这一条是平台开给商家。复用同一对码（经办的是同一批财务），
   * 但同样单列一条规则 —— 三者方向不同，将来要分权得先分得开。
   *
   * 个税规则跟着发票走：开票与代扣是同一个问题的两半（对外的凭证、对内的扣除），
   * 而它们在 ops-web 上就是同一个 tab。
   */
  ["GET", /^\/ops\/finance\/(invoices|tax-rule)/, "finance:invoice:read"],
  ["*", /^\/ops\/finance\/(invoices|tax-rule)/, "finance:invoice:verify"],
  // 退款回退分账（P-12.1.5 / E4）。**归结算不归售后**：这个动作动的是分账
  // （把钱从商家账户收回），不是裁决 —— 裁决在 /ops/after-sales 由售后组做
  ["GET", /^\/ops\/refund-split-backs/, "finance:settle:read"],
  ["*", /^\/ops\/refund-split-backs/, "finance:settle:execute"],
  // 关单策略（P-4.2.3）。**读写必须分开**：这个数与掉单直接因果 ——
  // 调短了会把正在付款的人关掉，而客服、数据这类角色需要看得到「现在配的是多久」
  // 才能判断一次投诉是不是撞上了它。给他们只读，不给写。
  ["GET", /^\/ops\/payments\/close-rule$/, "order:order:read"],
  ["PUT", /^\/ops\/payments\/close-rule$/, "order:order:modify"],
  // 支付对账差异（并发会话 2026-08-12 新增）。**这条是守卫抓出来的** ——
  // 它们刚落进 settle:manage，矩阵当场报 FINANCE「多出来 4 条」。
  // 处理差异会改账，与只读覆盖率分开
  // 支付运营（开发计划 M5a.2：原 /pay-ops/v1 迁到业务服务）。码一开始就是细的，登记表照抄注解
  ["GET", /^\/ops\/payments\/(orders|exceptions)(\/[^/]+)?$/, "pay:order:view"],
  ["POST", /^\/ops\/payments\/exceptions\/[^/]+\/(refund|ignore)$/, "pay:order:manage"],
  ["GET", /^\/ops\/payments\/refunds$/, "pay:refund:view"],
  ["POST", /^\/ops\/payments\/refunds\/[^/]+\/review$/, "pay:refund:review"],
  ["GET", /^\/ops\/payments\/notifies$/, "pay:log:view"],
  ["POST", /^\/ops\/payments\/notifies\/[^/]+\/resend$/, "pay:notify:resend"],
  ["PUT", /^\/ops\/payments\/qr-codes\/[^/]+\/disabled$/, "pay:qr:manage"],
  // M5b：接入与密钥。看接入方 / 授权 / 密钥指纹一档，吊销单列；平台密钥看 / 吊销 / 启用三档
  ["GET", /^\/ops\/payments\/qr-codes$/, "pay:qr:manage"],
  ["GET", /^\/ops\/payments\/apps(\/[^/]+\/(grants|credentials))?$/, "pay:app:manage"],
  ["POST", /^\/ops\/payments\/apps\/[^/]+\/credentials\/[^/]+\/[^/]+\/revoke$/, "pay:app-credential:revoke"],
  ["GET", /^\/ops\/payments\/request-logs(\/[^/]+)?$/, "pay:log:view"],
  ["GET", /^\/ops\/payments\/platform-keys(\/[^/]+\/versions)?$/, "sec:key:view"],
  ["POST", /^\/ops\/payments\/platform-keys\/[^/]+\/versions\/[^/]+\/enable$/, "sec:key:enable"],
  ["POST", /^\/ops\/payments\/platform-keys\/[^/]+\/versions\/[^/]+\/revoke$/, "sec:key:write"],
  ["GET", /^\/ops\/payments\/recon/, "finance:recon:read"],
  ["*", /^\/ops\/payments\/recon/, "finance:recon:resolve"],
  ["GET", /^\/ops\/settle\/fee-rules/, "finance:rate:read"],
  ["*", /^\/ops\/settle\/fee-rules/, "finance:rate:update"],
  // 通道费率与佣金费率是两笔钱，但**看与改的门槛相同** ——
  // 能调佣金的人就是能调通道费率的人，分成两个码只会多一层没人配的开关
  ["GET", /^\/ops\/settle\/pay-channels/, "finance:rate:read"],
  ["*", /^\/ops\/settle\/pay-channels/, "finance:rate:update"],

  // 账期批次。**看与放不是同一档**：能看结算单的人就该看得到钱卡在哪一批
  // （否则客服答不上「为什么还没到」），但放行是一次真的动钱。
  ["GET", /^\/ops\/settle-batches/, "finance:settle:read"],
  // 放款是运营端唯一让钱出去的动作，与付款清单 / 凭证回填同一个码；排在通配之前
  ["POST", /^\/ops\/settle-batches\/[^/]+\/release$/, "finance:payout:execute"],
  ["*", /^\/ops\/settle-batches/, "finance:settle:execute"],
  // 放款记录（V391）
  ["GET", /^\/ops\/payouts/, "finance:settle:read"],
  ["POST", /^\/ops\/payouts\/[^/]+\/(paid|fail)$/, "finance:payout:execute"],
  // 商家欠款。抵扣动的是商家的**本金**（保证金），比放行更重一档 ——
  // 用 payout:execute 而不是 settle:execute
  ["GET", /^\/ops\/debts/, "finance:settle:read"],
  ["*", /^\/ops\/debts/, "finance:payout:execute"],

  // ── 评价 ───────────────────────────────────────────────────────────────
  ["GET", /^\/ops\/review-score-config/, "review:score:read"],
  ["POST", /^\/ops\/review-score-config/, "review:score:update"],
  ["GET", /^\/ops\/(reviews|review-appeals)/, "review:review:read"],
  ["*", /^\/ops\/(reviews|review-appeals)/, "review:review:audit"],

  // ── 消息与客服 ─────────────────────────────────────────────────────────
  // 发送记录与测试发送**复用模板的两个码**：维护消息模板的与看发送记录的是同一批人，
  // 多一个码只增加配置负担。测试发送归 update 而不是 read —— 它真的会发出去。
  ["GET", /^\/ops\/notify-logs$/, "message:template:read"],
  ["*", /^\/ops\/notify-logs/, "message:template:update"],
  // 通道体检：只回「配了没有」（envVar + present），从不回密钥本身，所以是读权限。
  // 改微信模板号是**写**：两端不同值时一条也发不出去，等同于关掉这条通道
  ["GET", /^\/ops\/notify-channels/, "message:template:read"],
  ["*", /^\/ops\/notify-channels/, "message:template:update"],
  // 运营自己的收件箱（/ops/message*）**不在这里登记**：它免鉴权，
  // 理由写在 gen-perm-endpoint-matrix.mjs 的 PUBLIC 里。
  //
  // 这里曾经有一条 `["*", /^\\/ops\\/message/, "message:template:read"]`，
  // 用意是「别在权限码细化时被落下」—— 但那条**永远匹配不到**：
  // 归属检查与死规则检查都先排除 PUBLIC 端点。
  // 没挂注解的端点本来就不参与「换注解」，它的归属由 PUBLIC 那份清单负责。
  // 站内信的**平台侧**记录（发送记录页第二个 tab）——与上一条不是一回事：
  // 那个是「我的收件箱」，这个是运营在查「平台发给谁了」
  ["GET", /^\/ops\/inapp-messages/, "message:template:read"],
  ["GET", /^\/ops\/(msg-templates|notify-quota)/, "message:template:read"],
  ["*", /^\/ops\/(msg-templates|notify-quota)/, "message:template:update"],
  // 营销广播推送任务（N6）：管触达模板/渠道的同一批运营发广播
  ["GET", /^\/ops\/push-tasks/, "message:template:read"],
  ["*", /^\/ops\/push-tasks/, "message:template:update"],
  // 场景×通道触达配置（哪个事件走哪些通道，运营可配 —— 设计：多渠道推送与运营端触达配置）
  ["GET", /^\/ops\/scene-channel/, "message:template:read"],
  ["*", /^\/ops\/scene-channel/, "message:template:update"],
  ["GET", /^\/ops\/tickets/, "message:ticket:read"],
  ["*", /^\/ops\/tickets/, "message:ticket:handle"],

  // FAQ（帮助中心）。**读写分开**：客服要能查着答，而改/发布是内容动作 ——
  // ops-web 的码表只有 message:faq:update，这里补一个 read：
  // 没有它的话，只想查 FAQ 的客服要被迫拿改的权限
  ["GET", /^\/ops\/faqs/, "message:faq:read"],
  ["*", /^\/ops\/faqs/, "message:faq:update"],

  // ── 社区与网点 ─────────────────────────────────────────────────────────
  ["GET", /^\/ops\/pickups/, "community:pickup:read"],
  ["*", /^\/ops\/pickups/, "community:pickup:update"],
  // 坐标健康度：读的是聚落/门店/地址的分母，判 community 的读码（与社区网格同一页）
  ["GET", /^\/ops\/coverage\//, "community:community:read"],
  // 固定地址库与社区同一档：它干的事就是「看/改社区主数据的上游」
  ["GET", /^\/ops\/geo\//, "community:community:read"],
  ["*", /^\/ops\/geo\//, "community:community:update"],
  ["GET", /^\/ops\/communities/, "community:community:read"],
  ["*", /^\/ops\/communities/, "community:community:update"],
  ["GET", /^\/ops\/regions/, "community:region:read",
    "行政区划是主数据，读它是选覆盖社区的前置 —— 与「改社区」分开"],
  ["*", /^\/ops\/regions/, "community:region:update",
    "裁决商家补录的村：通过一条会让它对全平台商家可见，一个错别字污染的是共享的那棵树 —— "
    + "与「读区划」（几乎人人有）的出错后果不在一个量级"],

  // ── 内容与素材 ─────────────────────────────────────────────────────────
  ["GET", /^\/ops\/materials/, "content:material:read"],
  ["*", /^\/ops\/materials/, "content:material:update"],
  // 兜底那条是 `*`，所以每个子资源的 GET 都要在它之前显式列出来 ——
  // 第一版漏了 questions / rankings，两条读落进了 update 码
  ["GET", /^\/ops\/contents\//, "content:material:read"],
  ["POST", /^\/ops\/contents\/posts/, "content:material:audit"],
  ["*", /^\/ops\/contents\//, "content:material:update"],

  // ── 员工与权限 ─────────────────────────────────────────────────────────
  ["GET", /^\/ops\/perm\//, "iam:role:read"],
  ["*", /^\/ops\/perm\//, "iam:role:grant"],
  ["*", /^\/ops\/biz-roles?(?:\/|$)/, "iam:role:grant"],
  ["*", /^\/ops\/staffs\/\{staffNo\}\/api-keys(?:\/|$)/, "iam:staff:api-key-manage"],
  ["GET", /^\/ops\/staffs/, "iam:staff:read"],
  ["*", /^\/ops\/staffs/, "iam:staff:update"],
  // 单个员工的启停 / 角色 / 数据域 / 免二次验证：员工号在请求体（09 §0.6）
  ["POST", /^\/ops\/staff\/(enabled|roles|scope|second-factor-exempt)$/, "iam:staff:update"],
  ["GET", /^\/ops\/audit-log/, "iam:audit:read"],

  // 与 Controller 现有权限一致；电话策略读取另允许代申请，运行时复合授权保持不变。
  ["GET", /^\/ops\/market-phone-policies$/, "system:param:read"],
  ["POST", /^\/ops\/market-phone-policies\/\{market\}$/, "system:param:update"],
  ["GET", /^\/ops\/store-industries$/, "commerce:catalog:read"],
  ["POST", /^\/ops\/store-industries$/, "commerce:catalog:edit"],

  // ── 平台配置与主数据 ───────────────────────────────────────────────────
  ["GET", /^\/ops\/(industries|service-scopes)/, "system:industry:read"],
  ["*", /^\/ops\/(industries|service-scopes?)(\/|$)/, "system:industry:update",
    "改的是「哪些行业能开小微」，改错一批商家进件被拒 —— 与外观配置不是一回事"],
  ["GET", /^\/ops\/(appearance|rule-texts)/, "system:theme:read"],
  ["*", /^\/ops\/(appearance|rule-texts)/, "system:theme:update"],
  ["GET", /^\/ops\/(feature-flags|markets)/, "system:param:read"],
  ["*", /^\/ops\/(feature-flags|markets)/, "system:param:update"],
  // ── 定时任务（P-17.1「运行配置」）─────────────────────────────────────
  // **读与管分开，而且这一处最该分开**：一个任务出事时，先来看的往往是
  // 被它影响到的那条业务线的人，而他们不该有权把它停掉 ——
  // 关掉关单任务，库存就从那一刻起不再释放
  ["GET", /^\/ops\/jobs/, "system:job:read"],
  ["*", /^\/ops\/jobs/, "system:job:manage"],

  // ── 存储空间治理（P-17.1「运行配置」）─────────────────────────────────
  // **读与删分开，而 purge/preview 归在删那边**：它不删东西，但它是删除流程的第一步，
  // 而「能看占用」的人比「能删」的人多得多 —— 把预览给了只读的人，
  // 下一步他就会问为什么点了没反应
  ["GET", /^\/ops\/media\//, "system:media:read"],
  ["*", /^\/ops\/media\/(purge|scan|backfill)/, "system:media:purge"],

  // ── 测试号固定验证码白名单（P-17.1「运行配置」）─────────────────────────
  // **读也是独立码，不并进 system:param:read** —— 与上面几组相反。
  // 别处「读码比写码宽」是因为看配置无害；这一页不是那个形状：
  // 它把固定验证码明文列出来，能看这一页就等于知道那几个号的登录码。
  // 用 param:read 的话，持有它的 TECH_OPS 立刻就拿到了那几把钥匙。
  // 测试身份白名单（TDD-测试身份白名单登录）与测试号同页、同码
  ["GET", /^\/ops\/(test-phones|test-identities)/, "system:testphone:read"],
  ["*", /^\/ops\/(test-phones|test-identities)/, "system:testphone:update"],

  // ── App 版本策略（TDD-商户App问题回报与版本 V6）──
  // 看用 param:read；改用单独的 app-version:update —— 抬高最低支持版让全部旧包停写，不随 param:update 发给技术运维
  ["GET", /^\/ops\/app-versions$/, "system:param:read"],
  ["PUT", /^\/ops\/app-versions\//, "system:app-version:update"],
  // 接口资源：看用 param:read；停用与恢复用单独的 api-resource:update，只有超管（TDD-网关层与统一权限 §2.23）
  ["GET", /^\/ops\/api-resources/, "system:param:read"],
  ["POST", /^\/ops\/api-resource\/(status|rule)$/, "system:api-resource:update"],

  // ── 会员与人档（P-13）──────────────────────────────────────────────────
  ["GET", /^\/ops\/members/, "member:member:read"],
  ["GET", /^\/ops\/persons\/[^/]+$/, "member:person:read"],
  // 看完整手机号是**单独一码**：人档能查的人多，而能看到完整号码的应当极少。
  // 它每次都会落审计，权限也该配得上那份审计
  ["POST", /^\/ops\/persons\/[^/]+\/reveal-phone$/, "member:phone:reveal"],
  // 改会员分层口径是**平台参数**：一改，全平台所有商家的「沉睡」人数跟着变。
  // 看它随 member:member:read（上面那条 GET 已覆盖）—— 运营要能回答「沉睡是怎么算的」
  ["POST", /^\/ops\/members\/level-policy$/, "system:param:update"],

  // ── 门店渠道锁（无菜单入口）─────────────────────────────────────────────
  // 锁一个渠道 = 让这家店在该渠道上立刻不可售。它与「改经营模式」同一量级，
  // 但不是同一件事：那个改的是钱怎么走，这个改的是还卖不卖
  ["POST", /^\/ops\/store\/channel\/(lock|unlock)$/, "merchant:channel:lock"],

];

/**
 * 后端有能力、ops-web 没有任何菜单入口的端点。
 *
 * **不是缺陷登记，是事实登记** —— 这些能力今天只能由超管通过接口用。
 * 放在这里是为了让「平台端没有入口」这件事有个地方能读到，
 * 而不是等某天有人问「保证金到底在哪儿加」。
 */
export const NO_UI_PREFIXES = [
  "/ops/admission/",              // 保证金、支付额度、准入策略
  "/ops/purchase-invoices",       // 进项发票核验
  "/ops/finance/invoice-title",   // 发票抬头
  "/ops/industries",              // 行业开关（能否开小微、是否强制积分）
  "/ops/service-scopes",          // 服务范围开关
  "/ops/notify-quota",            // 推送额度
  "/ops/store/business-mode",     // 经营模式切换
  "/ops/merchant/store-modes",
  // 资金路径（轴②：钱先进谁的账户）。与经营模式同一批人在配，共用同一组码 ——
  // 两者都决定钱怎么走，不该分成两套权限
  "/ops/merchant/funds-mode",
  "/ops/merchants/mode-risk",
  // 门店渠道锁：后端能锁，ops-web 没有入口
  "/ops/store/channel/lock",
];

/**
 * **界面功能没有独立端点时，映到覆盖它的那个码。**
 *
 * 这张表必须与 `ops-web/lib/perm-map.ts` 里的非恒等项逐条相同 ——
 * 它决定两件事：库里那个功能点的 `perm_code`（菜单灰不灰）、
 * 以及 `can()` 判不判得过（按钮显不显示）。
 *
 * **两边各写一套的代价当场见到过**：第一版只有 perm-map 写了，
 * 迁移按「ui 码不在 68 个细码里 → NULL + NOT_IMPLEMENTED」处理，
 * 于是「支付流水核对」在菜单上灰着、而 `can()` 判它可用 ——
 * 浏览器点开权限树的第一屏就看见了。
 *
 * 守卫：`packages/shared/tests/ops-perm-matrix.test.ts` 逐条比对。
 */
export const NEAREST_CODE = {
  "order:pay:read": "order:order:read",          // 支付流水核对：读的就是订单
  "order:pay:repair": "order:order:modify",      // 掉单补偿 / 关单策略：走订单干预
  "product:stock:update": "product:sku:audit",   // 预售额度与超卖：改的是商品
  "category:manage": "product:category:update",  // 历史遗留的 ACTION 码
  // 「开关与灰度」的写码。UI 沿用 env:switch（CRITICAL_PERMS 与角色矩阵里都用着，
  // 改名要动的地方比接一条映射多得多），后端真有的是 system:param:update。
  // 此前 perm-map 里它标着 UNIMPLEMENTED，于是那一页对所有人只读、开关拨不动。
  "system:env:switch": "system:param:update",
  // FAQ 维护没有独立端点：/ops/faqs 三条判的都是 message:ticket:handle。
  // 此前 perm-map 里它标着 UNIMPLEMENTED，而 `can()` 先查映射后判通配 ——
  // 于是**超管也看不见 FAQ 这一页**，同时库里那个功能点标着 NOT_IMPLEMENTED、
  // 二级导航把它灰掉，两边一起把一个能用的页面关在了门外（V273 一并修）。
  "message:faq:update": "message:ticket:handle",
  // 店铺码导出没有独立后端码：/ops/stores/qrcodes 与印刷量登记判的都是 store:page:audit。
  // 此前 perm-map 里它标着 UNIMPLEMENTED，而 `can()` 先查映射后判通配 ——
  // 于是「店铺码生成导出」这一页对所有人（含超管）都不可见，而后端 V292 已经做好了。
  // 发码的与审店招的本来就是同一拨 BD，复用它就不必新增权限码（V293 一并修）。
  "store:qrcode:export": "store:page:audit",
};

/** 端点 → 码；命中不了返回 null（守卫会把它报出来） */
export function codeOf(method, path) {
  for (const [m, re, code] of RULES) {
    if ((m === "*" || m === method) && re.test(path)) return code;
  }
  return null;
}
