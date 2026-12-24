package ai.neargo.shop.auth;

import java.util.List;
import java.util.Map;

/**
 * 运营端权限码与角色定义。
 *
 * <p>放在 auth 而不是 platform 域：权限码是**授权词表**，各域的运营面都要引用它
 * （商品审核在 product、订单查询在 trade）。留在 platform 域的话，这两个域为了写一个
 * 常量就得依赖整个平台域——S7 拆 OpsController 时这一点立刻暴露出来。
 *
 * <h2>2026-08-12：从 16 个粗码细化到 68 个</h2>
 *
 * <p>原来 16 个码盖 154 个端点，粗到<b>「只读商家档案」与「封禁商家」同一个权限</b>、
 * 「看结算单」与「标记已打款」同一个权限。后者不是粒度问题，是内控问题：
 * 财务里最该分离的制单与付款共用一把钥匙。
 *
 * <p>细码不是新设计的 —— <b>ops-web 的 {@code uiPermCode} 一直维护着一份与界面功能
 * 一一对应的码表，后端从来没采纳它</b>。这次采纳，另加了 24 个「后端有能力、
 * 界面没有入口」的码（保证金、进项发票、行业开关…）。
 *
 * <p>归属关系登记在 {@code scripts/perm-endpoint-map.mjs}，
 * 由 {@code packages/shared/tests/ops-perm-matrix.test.ts} 钉住：
 * 每个端点都要有归属、不能有死规则、<b>角色×端点可访问矩阵必须与基线逐格相同</b>。
 * 最后一条是这次改造能安全做的全部理由 —— 判紧了有人报错（看得见），
 * 判松了没人报错（看不见），所以等价性必须由机器验证，不能靠人比对 154 行。
 *
 * <h2>两条贯穿全表的规矩</h2>
 *
 * <p><b>① 读写分开。</b>不是洁癖，是实测过的代价：读写合一时，只要有任何一个角色
 * 需要看而不需要改，它就会被迫多拿一份写权限，或者干脆做不了本职工作 ——
 * 合并期的 {@code community:view} 让 BD 打开审核抽屉时「覆盖小区」一个选项都没有，
 * 而通过前又强制要求选一个，<b>招商的日常流程被自己的权限卡死</b>，
 * 页面上还看不出是权限问题（列表就是空的）。
 *
 * <p><b>② 只配后端真有的码。</b>
 * （<b>2026-08-13 落地三域</b>：履约调度四个 {@code fulfillment:*} 码全部给社区运营
 * —— 矩阵 §2.3 把「履约调度」写在那个岗位名下；风控六个 {@code risk:*} 给风控；
 * 增长四个 {@code growth:*} 给活动运营，其中只读那个另给 BD。
 * 在此之前这三域后端一个端点都没有，那几个角色的清单短得不正常 —— 那是如实反映。）
 * <b>凭空映射到一个语义相近的现有码，会让权限表看着是满的而实际什么都点不动</b>；
 * 更坏的是可能顺手给出远超职责的权限（风控要封禁，就把商家治理给它，于是风控还能批入驻）。
 *
 * <p><b>角色划分对着矩阵 §2.3 的运营岗位来。没有「运营」这种大角色</b> ——
 * 一个能审商家又能改价又能退款的角色，出事时无法定位是谁的职责。
 */
public final class Perms {
    public static final String PRINT_READ="ops:print:read";
    public static final String PRINT_RESOLVE="ops:print:resolve";

    /** 查看平台默认税配置。 */
    public static final String PRICING_TAX_READ = "pricing:tax:read";
    /** 维护平台默认税率及价税模式，不涉及商家审批。 */
    public static final String PRICING_TAX_UPDATE = "pricing:tax:update";

    /** Shared pricing configuration: read, draft edit and publication are independent grants. */
    public static final String PRICING_TEMPLATE_READ = "pricing:template:read";
    public static final String PRICING_TEMPLATE_UPDATE = "pricing:template:update";
    public static final String PRICING_TEMPLATE_PUBLISH = "pricing:template:publish";


    // ── 售后 ────────────────────────────────────────────────────────────────
    public static final String AFTERSALE_TICKET_READ = "aftersale:ticket:read";

    /**
     * 裁决售后（可触发退款）。
     *
     * <p><b>细化前它挂在 {@code order:view} 下</b> —— 一个「看单」的码，
     * 11 个角色里 7 个持有。也就是说风控、社区运营、活动运营都能批退款。
     * 拆出来是为了让这件事能被单独收回。
     */
    public static final String AFTERSALE_TICKET_HANDLE = "aftersale:ticket:handle";

    public static final String AFTERSALE_REFUND_READ = "aftersale:refund:read";

    /** 极速退阈值配置。同上，细化前也在 {@code order:view} 下。 */
    public static final String AFTERSALE_REFUND_APPROVE = "aftersale:refund:approve";

    // ── 社区与网点 ──────────────────────────────────────────────────────────
    public static final String COMMUNITY_READ = "community:community:read";
    public static final String COMMUNITY_UPDATE = "community:community:update";
    public static final String COMMUNITY_PICKUP_READ = "community:pickup:read";
    public static final String COMMUNITY_PICKUP_UPDATE = "community:pickup:update";

    /** 行政区划主数据。读它是「选覆盖社区」的前置，与改社区分开 —— 见类注释规矩 ①。 */
    public static final String COMMUNITY_REGION_READ = "community:region:read";

    /**
     * 裁决商家补录的村级区划。
     *
     * <p><b>与 read 分开</b>：读区划是所有运营挑覆盖范围时的前置（几乎人人有），
     * 而通过一条补录会让它对**全平台商家**可见 —— 一个错别字污染的是共享的那棵树。
     * 两者的出错后果不在一个量级。
     */
    public static final String COMMUNITY_REGION_UPDATE = "community:region:update";

    // ── 内容与素材 ──────────────────────────────────────────────────────────
    public static final String CONTENT_MATERIAL_READ = "content:material:read";

    /**
     * 种草内容审核。<b>不复用评价裁决的码</b>：那个给客服（裁决差评要看聊天记录与订单），
     * 内容审核在矩阵里归审核员，且它还管着榜单与素材 —— <b>客服不该能改首页榜单</b>。
     */
    public static final String CONTENT_MATERIAL_AUDIT = "content:material:audit";
    public static final String CONTENT_MATERIAL_UPDATE = "content:material:update";

    // ── 经营看板 ────────────────────────────────────────────────────────────
    public static final String DASHBOARD_OVERVIEW_READ = "dashboard:overview:read";

    // ── 履约调度与物流（P-5.1 / P-5.2）──────────────────────────────────────

    /**
     * 到货批次与跨自提点分拣汇总。<b>只读</b>。
     *
     * <p>批次推进（发车/到货/签收）此前共用这个码，于是「能看批次」就「能签收」——
     * 只读角色也能改订单的履约状态。现在推进判 {@link #FULFILLMENT_RULE_UPDATE}：
     * 不新增码，种子里持本码的角色（超管、社区运营）本就同时持那个写码。
     * ops-web 的发车按钮（{@code app/fulfillment/page.tsx} 的 {@code canDispatch}）同步改判写码，
     * 不留「看得见、点下去 403」的按钮。
     */
    public static final String FULFILLMENT_BATCH_READ = "fulfillment:batch:read";

    /** 核销监控与逾期看板。<b>只读</b> —— 平台不核销（核销要扫码、要在现场、要按点收敛）。 */
    public static final String FULFILLMENT_REDEEM_READ = "fulfillment:redeem:read";

    /** 快递运单、运费模板、运力档案的只读面。 */
    public static final String FULFILLMENT_LOGISTICS_READ = "fulfillment:logistics:read";

    /**
     * 履约与物流的**规则写**：逾期处置、运费模板与超区、运力启停、换运单号，
     * 以及批次推进（发车/到货/签收）。
     *
     * <p>四件事共用一个码是 ops-web 的既有口径（三个 tab 的 {@code canEdit} 都是它）。
     * 它们的共同点是「配错了订单发不出去 / 客诉」，而读它们的人（客服、财务）
     * 都不该能改 —— 该分的那一刀已经分在读写之间了。
     */
    public static final String FULFILLMENT_RULE_UPDATE = "fulfillment:rule:update";
    /**
     * 物流重放：重新订阅（可点名渠道）/ 重新换微信 token（TDD-物流模块 O3）。
     * 单独一个码而不并进 {@link #FULFILLMENT_RULE_UPDATE}：重放会真去调渠道、消耗快递100 每单每月 4 次的订阅额度
     */
    public static final String FULFILLMENT_LOGISTICS_REPLAY = "fulfillment:logistics:replay";

    // ── 结算与资金 ──────────────────────────────────────────────────────────
    public static final String ENT_EXCEPTION_READ = "ops:pay:ent:read";
    public static final String ENT_EXCEPTION_RECOVER = "ops:pay:ent:recover";
    public static final String ENT_EXCEPTION_VERIFY = "ops:pay:ent:verify";
    /** Freezing restricts new use; read or recovery permission alone must not authorize it. */
    public static final String ENT_FREEZE = "ops:pay:ent:freeze";
    public static final String FINANCE_SETTLE_READ = "finance:settle:read";

    /** 对账确认（制单）。与下面的付款分开 —— 这是这次细化最主要的收益之一。 */
    public static final String FINANCE_SETTLE_EXECUTE = "finance:settle:execute";

    /**
     * <b>登记付款。</b>它不划转资金，但它是财务在网银付款的依据。
     *
     * <p>细化前它与「看结算单」同码。制单与付款不分离是内控问题，不是粒度问题 ——
     * 一个人既能确认这笔该付、又能标记已付，中间没有第二双眼睛。
     */
    public static final String FINANCE_PAYOUT_EXECUTE = "finance:payout:execute";

    /*
     * 支付运营端（/pay-ops/v1，TDD-支付服务-I5接入层 S9）。码一开始就是细的：看与动分开，复核单列 ——
     * 复核要两个不同的人先后通过（RefundService#review），所以授给一个人也执行不了。
     */
    /** 平台客户数据；新增能力不默认授给既有岗位。 */
    public static final String CUSTOMER_USER_READ = "customer:user:read";
    public static final String PAY_MERCHANT_VIEW = "pay:merchant:view";
    public static final String PAY_ONBOARDING_VIEW = "pay:onboarding:view";
    public static final String PAY_CHANNEL_VIEW = "pay:channel:view";
    public static final String PAY_ORDER_VIEW = "pay:order:view";
    public static final String PAY_ORDER_MANAGE = "pay:order:manage";
    public static final String PAY_REFUND_VIEW = "pay:refund:view";
    public static final String PAY_REFUND_REVIEW = "pay:refund:review";
    public static final String PAY_LOG_VIEW = "pay:log:view";
    public static final String PAY_NOTIFY_RESEND = "pay:notify:resend";
    public static final String PAY_QR_MANAGE = "pay:qr:manage";
    /**
     * 支付运营 · 接入方与密钥（开发计划 M5b，pay-guard TDD §2.8.3）。看接入方与授权、看密钥指纹是一档；
     * 吊销接入方密钥单列 —— 吊了接入方立即调不通，影响面是对方整条业务线。
     */
    public static final String PAY_APP_MANAGE = "pay:app:manage";
    public static final String PAY_APP_CREDENTIAL_REVOKE = "pay:app-credential:revoke";
    /*
     * 支付中心原生页（TDD-支付中心运营页面 P1）：与 near-pay /pay-ops/v2 守卫同名的码。
     * near-pay 按宿主下发的 perms 判权（AiShopOpsSessionFilter → /ops/auth/me），所以码名必须一字不差。
     * 这里只登记；角色授予由统一网关的权限种子落库（TDD-支付中心菜单整合 G2/G3）。
     */
    public static final String PAY_STORE_VIEW = "pay:store:view";
    public static final String PAY_STORE_MANAGE = "pay:store:manage";
    public static final String PAY_STORE_APPROVE = "pay:store:approve";
    public static final String PAY_COLLECTION_POLICY_VIEW = "pay:collection-policy:view";
    public static final String PAY_COLLECTION_POLICY_MANAGE = "pay:collection-policy:manage";
    public static final String PAY_MERCHANT_MANAGE = "pay:merchant:manage";
    public static final String PAY_MERCHANT_APPROVE = "pay:merchant:approve";
    public static final String PAY_ONBOARDING_MANAGE = "pay:onboarding:manage";
    public static final String PAY_ONBOARDING_APPROVE = "pay:onboarding:approve";
    public static final String PAY_ORDER_COMPENSATE = "pay:order:compensate";
    public static final String PAY_APPROVAL_VIEW = "pay:approval:view";
    public static final String PAY_APPROVAL_REVIEW = "pay:approval:review";
    public static final String PAY_APPROVAL_DISPATCH = "pay:approval:dispatch";
    public static final String PAY_CHANNEL_MANAGE = "pay:channel:manage";
    public static final String PAY_PRODUCT_VIEW = "pay:product:view";
    public static final String PAY_PRODUCT_MANAGE = "pay:product:manage";
    public static final String PAY_COLLECTION_ENTRY_VIEW = "pay:collection-entry:view";
    public static final String PAY_COLLECTION_ENTRY_MANAGE = "pay:collection-entry:manage";
    public static final String PAY_DATA_SCOPE_VIEW = "pay:data-scope:view";
    public static final String PAY_DATA_SCOPE_MANAGE = "pay:data-scope:manage";
    public static final String PAY_DATA_SCOPE_APPROVE = "pay:data-scope:approve";
    // P2：终端、接入应用、追踪、告警、审批流程
    public static final String PAY_TERMINAL_VIEW = "pay:terminal:view";
    public static final String PAY_TERMINAL_MANAGE = "pay:terminal:manage";
    public static final String PAY_TERMINAL_VERIFY = "pay:terminal:verify";
    /** 刷卡终端登记（制单）：登记、改资料、起草执行配置；启用要另一人用 {@link #PAY_TERMINAL_VERIFY} 核验（near-pay 刷卡终端一期）。 */
    public static final String PAY_TERMINAL_REGISTER = "pay:terminal:register";
    public static final String PAY_APP_VIEW = "pay:app:view";
    public static final String PAY_APP_APPROVE = "pay:app:approve";
    public static final String PAY_CREDENTIAL_MANAGE = "pay:credential:manage";
    public static final String PAY_TRACE_VIEW = "pay:trace:view";
    public static final String PAY_ALERT_RULE_VIEW = "pay:alert-rule:view";
    public static final String PAY_ALERT_RULE_MANAGE = "pay:alert-rule:manage";
    public static final String PAY_ALERT_RULE_APPROVE = "pay:alert-rule:approve";
    public static final String PAY_ALERT_EVENT_VIEW = "pay:alert-event:view";
    public static final String PAY_ALERT_EVENT_HANDLE = "pay:alert-event:handle";
    public static final String PAY_APPROVAL_FLOW_VIEW = "pay:approval-flow:view";
    // P3a：交易流水、资金流水、结算、提现、出款、对账差异、储值、渠道成本、佣金（near-pay docs/api/handbook/08）
    public static final String PAY_FUND_ACCOUNT_VIEW = "pay:fund-account:view";
    public static final String PAY_SETTLEMENT_VIEW = "pay:settlement:view";
    public static final String PAY_WITHDRAWAL_VIEW = "pay:withdrawal:view";
    public static final String PAY_WITHDRAWAL_REVIEW = "pay:withdrawal:review";
    public static final String PAY_WITHDRAWAL_MANAGE = "pay:withdrawal:manage";
    public static final String PAY_PAYOUT_VIEW = "pay:payout:view";
    public static final String PAY_PAYOUT_MANAGE = "pay:payout:manage";
    public static final String PAY_RECON_DIFF_VIEW = "pay:recon-diff:view";
    public static final String PAY_RECON_DIFF_MANAGE = "pay:recon-diff:manage";
    public static final String PAY_STORED_VALUE_VIEW = "pay:stored-value:view";
    public static final String PAY_CHANNEL_COST_VIEW = "pay:channel-cost:view";
    public static final String PAY_CHANNEL_COST_MANAGE = "pay:channel-cost:manage";
    public static final String PAY_FEE_PLAN_VIEW = "pay:fee-plan:view";
    public static final String PAY_FEE_PLAN_MANAGE = "pay:fee-plan:manage";
    /** near-pay 佣金规则发布的审批人（OpsKit 派待办用，运营端没有对应接口；方案-第一批审批工作流 T4）。 */
    public static final String PAY_FEE_PLAN_APPROVE = "pay:fee-plan:approve";
    /** 渠道账户（商户「渠道账户」）与门店渠道绑定：查看 / 登记与维护 / 驳回核验与换绑执行分开授权（near-pay 同名码，TDD-支付中心运营页面 §2.11） */
    public static final String PAY_CHANNEL_ACCOUNT_VIEW = "pay:channel-account:view";
    public static final String PAY_CHANNEL_ACCOUNT_MANAGE = "pay:channel-account:manage";
    public static final String PAY_CHANNEL_ACCOUNT_APPROVE = "pay:channel-account:approve";
    public static final String PAY_STORE_BINDING_VIEW = "pay:store-binding:view";
    public static final String PAY_STORE_BINDING_MANAGE = "pay:store-binding:manage";
    public static final String PAY_STORE_BINDING_APPROVE = "pay:store-binding:approve";
    /**
     * near-pay 运营端（/pay-ops/v2）用到、此前只能靠 near-pay 自己的映射（SY03）授予的码
     * （TDD-支付运营端经网关转发与权限下沉 §9）。权限在 near-pay 内判，这里登记是为了能在 ai-shop 角色里授予。
     */
    public static final String PAY_AUDIT_VIEW = "pay:audit:view";
    public static final String PAY_CHANNEL_ACCOUNT_TRANSFER = "pay:channel-account:transfer";
    public static final String PAY_CHANNEL_ACCOUNT_TRANSFER_APPROVE = "pay:channel-account:transfer:approve";
    public static final String PAY_CREDENTIAL_VIEW = "pay:credential:view";
    public static final String PAY_CREDENTIAL_APPROVE = "pay:credential:approve";
    public static final String PAY_MEMBER_VIEW = "pay:member:view";
    public static final String PAY_MEMBER_MANAGE = "pay:member:manage";
    /** near-pay 收单第一阶段：退款复核队列、复核规则、员工终端密码；结果推送放弃后的重投 */
    public static final String PAY_REFUND_REVIEW_VIEW = "pay:refund-review:view";
    public static final String PAY_REFUND_REVIEW_APPROVE = "pay:refund-review:approve";
    public static final String PAY_REFUND_RULE_VIEW = "pay:refund-rule:view";
    public static final String PAY_REFUND_RULE_MANAGE = "pay:refund-rule:manage";
    public static final String PAY_OUTBOX_VIEW = "pay:outbox:view";
    public static final String PAY_OUTBOX_RETRY = "pay:outbox:retry";
    /** near-pay 风控：收款限制、争议案件（V784 登记，V788 授给风控，争议查看另给财务、客服） */
    public static final String PAY_RESTRICTION_VIEW = "pay:restriction:view";
    public static final String PAY_RESTRICTION_MANAGE = "pay:restriction:manage";
    public static final String PAY_DISPUTE_VIEW = "pay:dispute:view";
    public static final String PAY_DISPUTE_MANAGE = "pay:dispute:manage";
    /** near-pay 资金结算六页：资金查询、结算规则、结算与应收处理（V785 登记，V788 授给财务；查看结算记录用 PAY_SETTLEMENT_VIEW） */
    public static final String PAY_FUNDS_VIEW = "pay:funds:view";
    public static final String PAY_SETTLE_RULE_VIEW = "pay:settle-rule:view";
    public static final String PAY_SETTLEMENT_MANAGE = "pay:settlement:manage";
    public static final String PAY_MERCHANT_REPAIR = "pay:merchant:repair";
    public static final String PAY_MERCHANT_REPAIR_APPROVE = "pay:merchant:repair:approve";
    /** 台湾 P0 O1：主体审核里看门店照片与敏感字段（明文、证件）；查看记审计。只授超管（V742）。 */
    public static final String PAY_MERCHANT_VIEW_SENSITIVE = "pay:merchant:view-sensitive";
    public static final String PAY_PERMISSION_VIEW = "pay:permission:view";
    public static final String PAY_PERMISSION_MANAGE = "pay:permission:manage";
    public static final String PAY_PERMISSION_APPROVE = "pay:permission:approve";
    /**
     * 平台证书与密钥（渠道平台证书、收款商户调渠道的密钥…，{@code sec_key} 中非接入方的那些）。
     * 看 / 吊销 / 启用三档分开：启用另由密钥模块强制「启用人 ≠ 录入人」，授给一个人也启用不了自己录的版本。
     */
    public static final String SEC_KEY_VIEW = "sec:key:view";
    public static final String SEC_KEY_WRITE = "sec:key:write";
    public static final String SEC_KEY_ENABLE = "sec:key:enable";

    public static final String FINANCE_INVOICE_READ = "finance:invoice:read";

    /** 进项发票核验与标记无票。标记无票 = 接受这笔支出不能税前列支，是税务判断。 */
    public static final String FINANCE_INVOICE_VERIFY = "finance:invoice:verify";

    /**
     * 代商家录入开票厂商的账号凭据（台湾发票 P1 S14 开通代办）。凭据能以商家名义开票，与核验、领号分开授；
     * 不进任何岗位码表，只有超管（"*"）持有，要给发票运营时在角色里单独勾（V745 补了功能点）。
     */
    public static final String FINANCE_INVOICE_CREDENTIAL = "finance:invoice:credential";

    public static final String FINANCE_RATE_READ = "finance:rate:read";
    public static final String FINANCE_RATE_UPDATE = "finance:rate:update";
    public static final String FINANCE_RECON_READ = "finance:recon:read";

    /** 处理支付对账差异 —— 会改账，与只读覆盖率分开。 */
    public static final String FINANCE_RECON_RESOLVE = "finance:recon:resolve";

    /**
     * 提现审批（P-12.2.1）。<b>这是运营端唯一会把钱批出去的动作</b>。
     *
     * <p><b>刻意不拆读写</b>（与 {@link #STORE_PAGE_AUDIT} 同一个例外理由）：
     * 提现队列的「读」就是审批动作的一半，没有「只看提现不审提现」的岗位。
     * 拆出的只读码会是一个没有任何角色单独持有的码 —— 那种码只增加配置负担。
     *
     * <p>⚠️ 持有它<b>不等于能打款</b>：通过后落 APPROVED，实际出款是线下动作
     * （待完成功能清单 B-12.5「一期只记账、线下结算」）。
     */
    /** 已退役（2026-10-09）：提现端点与菜单点撤掉，没有任何角色再持有它。常量留着是为了老数据可读 */
    public static final String FINANCE_WITHDRAW_APPROVE = "finance:withdraw:approve";

    // ── 团购与求团 ──────────────────────────────────────────────────────────
    public static final String GROUP_CAMPAIGN_READ = "group:campaign:read";

    /**
     * 中止违规拼团。这类「平台兜底干预」的权限容易被排在后面，因为正常流程不需要它 ——
     * 但它恰恰是<b>出事时唯一的手段</b>，而出事是迟早的。
     */
    public static final String GROUP_CAMPAIGN_AUDIT = "group:campaign:audit";

    public static final String GROUP_DEMAND_READ = "group:demand:read";

    /**
     * 平台改价与判定毁约。<b>不给客服</b>：判毁约会写进商家信用档案、影响后续准入，
     * 那是招商侧要承担后果的判断，不是接一通电话就能下的结论。
     */
    public static final String GROUP_DEMAND_ASSIGN = "group:demand:assign";

    // ── 员工与权限 ──────────────────────────────────────────────────────────
    public static final String IAM_STAFF_READ = "iam:staff:read";
    public static final String IAM_STAFF_UPDATE = "iam:staff:update";
    public static final String IAM_STAFF_API_KEY_MANAGE = "iam:staff:api-key-manage";
    public static final String IAM_ROLE_READ = "iam:role:read";

    /** 改角色与角色的功能点。**能改它的人能给自己提权** —— 与只读员工列表必须分开。 */
    public static final String TEMPLATE_READ = "iam:template:read";
    public static final String TEMPLATE_EDIT = "iam:template:edit";
    public static final String TEMPLATE_PUBLISH = "iam:template:publish";
    public static final String IAM_ROLE_GRANT = "iam:role:grant";

    public static final String IAM_AUDIT_READ = "iam:audit:read";

    // ── 营销 ────────────────────────────────────────────────────────────────
    public static final String MARKETING_COUPON_READ = "marketing:coupon:read";
    public static final String MARKETING_COUPON_UPDATE = "marketing:coupon:update";

    /** 手工发券 —— 直接产生对用户的负债，与改券模板分开。 */
    public static final String MARKETING_COUPON_ISSUE = "marketing:coupon:issue";

    public static final String MARKETING_CAMPAIGN_READ = "marketing:campaign:read";
    public static final String MARKETING_CAMPAIGN_UPDATE = "marketing:campaign:update";

    /** 内容位（首页楼层/轮播/频道）只读。 */
    public static final String MARKETING_SLOT_READ = "marketing:slot:read";

    /**
     * 改内容位。<b>改的是首页第一屏给谁看</b> —— 影响面比改一张券大得多，
     * 所以跟 campaign 分开：能建活动的人不一定该决定首页推谁。
     */
    public static final String MARKETING_SLOT_UPDATE = "marketing:slot:update";

    // ── 会员与人档（P8）─────────────────────────────────────────────────────
    /**
     * 跨商家看会员名单与归属。
     *
     * <p><b>看得到人，但看不到完整手机号</b> —— 运营端一律只给后四位。
     * 需要完整号的场景只有申诉处置，那条路要单独的权限码 + 二次确认 + 留痕。
     */
    public static final String MEMBER_MEMBER_READ = "member:member:read";

    /** 人档：名下有哪些会员关系、绑了哪个账号、合并过什么 */
    public static final String MEMBER_PERSON_READ = "member:person:read";

    /**
     * 人工合并人档。<b>不可逆</b>：合并之后两份会员关系归到一起，拆不回来。
     * 与只读分开，因为它会改变「这个人是谁」这件事本身。
     */
    public static final String MEMBER_PERSON_MERGE = "member:person:merge";

    /**
     * 查看完整手机号（申诉处置）。
     *
     * <p><b>单独一个码，且每次调用都写审计</b>：这是整个系统里唯一能把
     * 「后四位」还原成一个真实号码的地方。谁在什么时候看了谁的号，必须留得下来。
     */
    public static final String MEMBER_PHONE_REVEAL = "member:phone:reveal";

    // ── 商家治理 ────────────────────────────────────────────────────────────
    public static final String MERCHANT_APPLY_AUDIT = "merchant:apply:audit";
    public static final String MERCHANT_READ = "merchant:merchant:read";

    /**
     * 违规处置与封禁（含归档）。
     *
     * <p><b>细化前它与「只读商家档案」是同一个码</b>，也就是「能查商家」等于「能封店」。
     * ops-web 那份码表早就把两者分开了，后端分不开 —— 这次改造的起点就是这一条。
     */
    public static final String MERCHANT_BAN = "merchant:merchant:ban";

    /**
     * 主动触达商家（M2）。**单独一个码，不复用 {@link #MERCHANT_READ}**：
     * 它以平台的名义往商家的收件箱里写一条消息，而读档案不会在对方那里留下任何东西。
     *
     * <p>也不复用 {@link #MERCHANT_BAN}：那是封店。「你有商品还没上架」与「封店」
     * 之间隔着一整个量级，而<b>缺的正是中间这一档</b> ——
     * 把它挂在封店权限下，等于只有能封店的人才提醒得了商家。
     */
    public static final String MERCHANT_NUDGE = "merchant:merchant:nudge";

    /**
     * 门店信息全量重推到支付系统（near-pay）。**不复用 {@link #MERCHANT_BAN}**：
     * 重推不改任何数据，与封店不是一个量级；挂在封店下等于「能封店的人才能重推」，审计上也说不清凭什么推。
     * 只给超管（运维动作）。
     */
    public static final String MERCHANT_STORE_NEARPAY_SYNC = "merchant:store:nearpay-sync";

    /**
     * 为主体申请支付服务：在独立支付服务 near-pay 里建平台商户、来源链接与门店关联（TDD-运营端申请支付服务）。
     * 以平台名义替商家开通收款的第一步，单独一个码，只给超管。
     */
    public static final String MERCHANT_PAY_APPLY = "merchant:merchant:pay-apply";

    public static final String MERCHANT_CATEGORY_READ = "merchant:category:read";

    /**
     * 给某个商家授资质。类目上挂着 {@code required_code}，授资质等于放行一整类商品的准入。
     *
     * <p><b>与 {@link #PRODUCT_CATEGORY_UPDATE} 分开</b>：那个改的是「世界上有哪些资质码」，
     * 这个是「给这家店授哪几个」。第一版把两者归成一个码，自检发现它横跨了两个旧粗码 ——
     * 机械展开时会让只有其中一个的角色白拿另一半。
     */
    public static final String MERCHANT_CATEGORY_GRANT = "merchant:category:grant";

    public static final String MERCHANT_VERIFY_GRANT = "merchant:verify:grant";
    public static final String MERCHANT_MODE_READ = "merchant:mode:read";

    /** 门店经营模式切换。<b>细化前挂在结算下</b> —— 它根本不是结算。 */
    public static final String MERCHANT_MODE_UPDATE = "merchant:mode:update";

    public static final String MERCHANT_ADMISSION_READ = "merchant:admission:read";

    /** 保证金流水、支付额度、准入策略。**没有界面入口**，今天只能走接口。 */
    public static final String MERCHANT_ADMISSION_UPDATE = "merchant:admission:update";

    /** 锁路/解锁某门店的一条送货方式（方案 v4 §7.3）。投诉处置用，商家配置原样保留 */
    public static final String MERCHANT_FULFILLMENT_UPDATE = "merchant:fulfillment:update";

    /**
     * 建平台自营商家（跳过进件与审核）。
     *
     * <p><b>刻意不写进任何角色的码表</b> —— 于是只有 {@code SUPER_ADMIN}（持 {@code "*"}）
     * 能用。这不是漏配：自营主体决定资金归集路径与售后责任归属，
     * 建出来之后平台就是那批货的销售主体，不该是招商日常能点的东西。
     *
     * <p>要给别的角色，请连同「谁为这些货的售后负责」一起想清楚再加进 {@code ROLE_PERMS}。
     */
    public static final String MERCHANT_SELFOP_CREATE = "merchant:selfop:create";

    /**
     * <b>代商家提交入驻申请</b>（BD 在店里替老板填）。
     *
     * <p><b>与 {@link #MERCHANT_SELFOP_CREATE} 刻意分开</b>，虽然两个入口在界面上
     * 长得几乎一模一样。那一个回答的是「平台要不要自己下场经营」——
     * 建出来平台就是销售主体、售后进平台仲裁，所以只给超管。
     * 这一个回答的是「谁来录这家第三方的资料」，是招商日常，要给 BD。
     * 合成一个码的话，要么 BD 拿到了建平台自营主体的能力（放宽，且不报错），
     * 要么 BD 代填不了（那这一期等于没做）。
     *
     * <p>代填<b>不放宽任何一道闸</b>：证件照要、进件照走、订阅额度照吃、
     * 单子照进审核队列。它只改变「谁来填这张表」。
     */
    public static final String MERCHANT_APPLY_ONBEHALF = "merchant:apply:onbehalf";

    // ── 消息与客服 ──────────────────────────────────────────────────────────
    public static final String MESSAGE_TEMPLATE_READ = "message:template:read";
    public static final String MESSAGE_TEMPLATE_UPDATE = "message:template:update";
    public static final String MESSAGE_TICKET_READ = "message:ticket:read";

    /**
     * 回复、分派、关闭客服工单。<b>与看工单分开</b>：工单的回复内容会直接发给用户、
     * 署的是平台的名 —— 写错一句和看错一单，代价不在一个量级。
     */
    public static final String MESSAGE_TICKET_HANDLE = "message:ticket:handle";

    // ── 交易订单 ────────────────────────────────────────────────────────────
    public static final String ORDER_READ = "order:order:read";

    /**
     * 人工干预订单状态。<b>与看单分开</b>：看单客服天天做，改单是把系统的判断覆盖掉。
     * 给看单权限时顺手给了改单，等于每个客服都能把任意订单改成已完成。
     */
    public static final String ORDER_MODIFY = "order:order:modify";

    /** 代客下单与代客取消。 */
    public static final String ORDER_PROXY = "order:order:proxy";

    // ── 商品与类目 ──────────────────────────────────────────────────────────
    public static final String PRODUCT_SKU_READ = "product:sku:read";
    public static final String PRODUCT_SKU_AUDIT = "product:sku:audit";
    public static final String PRODUCT_CATEGORY_READ = "product:category:read";

    /**
     * 标准品库（TDD-标准品库）。
     *
     * <p><b>与类目分开而不是复用 {@code product:category:*}</b>：类目决定「这类货要什么资质」，
     * 标准品决定「这件货长什么样」。前者是准入门槛，后者是录入模板 ——
     * 让能改准入的人才能录标准品，会把一件运营日常挡在一个很高的门后面。
     */
    public static final String PRODUCT_STD_READ = "product:std:read";
    public static final String PRODUCT_STD_UPDATE = "product:std:update";

    /**
     * 规格库（维度 / 值 / 类目绑定）。
     *
     * <p><b>与类目分开而不是复用 {@code product:category:*}</b>：类目权限还兼着
     * 资质门槛（{@code required_code} 决定一整类商品的准入），而规格库改一条
     * <b>会影响所有商家的建品页</b>——两件事的授权范围不该绑在一起：
     * 配规格的人不必有权放宽准入，改准入的人也不必天天进规格库。
     */
    public static final String PRODUCT_SPEC_READ = "product:spec:read";
    public static final String PRODUCT_SPEC_UPDATE = "product:spec:update";

    /**
     * 主题分类（陈列）。
     *
     * <p><b>与类目、标准品都分开</b>：类目是准入门槛、标准品是录入模板，
     * 而主题只是「这周首页摆什么」—— 它是改动最频繁、后果最轻的一档，
     * 挂在类目那个高门槛下面等于让一件运营日常天天找人开权限。
     */
    public static final String PRODUCT_TOPIC_READ = "product:topic:read";
    public static final String PRODUCT_TOPIC_UPDATE = "product:topic:update";

    /**
     * 类目树与资质码字典的维护。
     *
     * <p>与审单件商品分开：类目上挂着 {@code required_code}（经营准入的判据），
     * 改它等于放宽或收紧一整类商品的准入门槛，影响面比审一件商品大一个量级。
     */
    public static final String PRODUCT_CATEGORY_UPDATE = "product:category:update";

    // ── 评价 ────────────────────────────────────────────────────────────────
    public static final String REVIEW_READ = "review:review:read";

    /**
     * 评价裁决与差评申诉。给客服 —— 裁决要看聊天记录与订单，那是客服每天在做的事。
     * 不给商品运营：他审的是商品能不能上架，而裁决差评影响的是<b>一家店的公开评分</b>。
     */
    public static final String REVIEW_AUDIT = "review:review:audit";

    public static final String REVIEW_SCORE_READ = "review:score:read";
    public static final String REVIEW_SCORE_UPDATE = "review:score:update";

    // ── 门店主页 ────────────────────────────────────────────────────────────
    /**
     * 店招公告审核。<b>整个门店主页域曾被记成「后端零实现」，而这两条一直在跑</b> ——
     * 那份三方对齐 review 的这一条是错的。
     *
     * <p>这里故意不拆读写（全表唯一的例外）：待审队列的「读」就是审核动作的一半，
     * 拆出来会得到一个只有审核员用、且必然同时持有的码。
     */
    public static final String STORE_PAGE_AUDIT = "store:page:audit";

    // ── 风控（P-16.2）────────────────────────────────────────────────────────
    /**
     * 风险事件（刷单 / 异常裂变 / 恶意退款）。
     *
     * <p><b>读写分开</b>：客服要看得到「这个用户是不是被风控标记过」才能解释一次拦截，
     * 但处置（确认/误判）只能由风控做 —— 合成一个码，要么客服处置得了，
     * 要么他连解释都做不到。
     */
    public static final String RISK_EVENT_READ = "risk:event:read";
    public static final String RISK_EVENT_HANDLE = "risk:event:handle";

    /**
     * 进销存（P-18）—— <b>平台的独立模块，所以有独立的命名空间</b>。
     *
     * <p>此前这 7 个 {@code /ops/inventory/**} 端点整体寄在别人名下：只读那几个挂
     * {@link #PRODUCT_SKU_READ}，签发/吊销凭证挂 {@link #MERCHANT_MODE_UPDATE}。
     * 两处都是**授权面比意图大**：
     * <ul>
     *   <li>授予商品运营看 SKU 的权，就一并授出了全平台库存台账与对账；</li>
     *   <li>授予商家运营改经营模式的权，就一并授出了**给外部系统开 API 钥匙**的权力 ——
     *       而 BD 恰好持有它，于是 BD 事实上能发钥匙，却<b>看不见那个页面</b>
     *       （页面按 {@code product:sku:read} 可见，他没有）。
     *       「能做但看不见」是最难查的一种错位。</li>
     * </ul>
     *
     * <p>还有一处只有独立命名空间能修好：{@code ops-web/lib/nav.ts} 的
     * {@code module} 字段是**权限码前缀**，{@code canModule} 按它过滤整段。
     * 进销存那一段此前只能填 {@code product}（因为没有 {@code inventory:} 开头的码）——
     * 填 {@code inventory} 的话 {@code canModule} 会走「这个模块不受权限约束」
     * 那条分支返回 true，<b>整个 section 对所有人可见</b>，靠叶子逐条兜底。
     * 有了这三个码，那一层空掉的闸门才补得回来。
     *
     * <p><b>读写分开</b>（权限码细化的第一条原则）：看数、看钥匙、发钥匙是三件事。
     * 「有哪些钥匙发出去过、谁在用、哪些已吊销」是审计要看的，
     * 而「再发一把」是只有超管该做的。
     */
    public static final String INVENTORY_STOCK_READ = "inventory:stock:read";
    public static final String INVENTORY_CREDENTIAL_READ = "inventory:credential:read";
    public static final String INVENTORY_CREDENTIAL_GRANT = "inventory:credential:grant";

    /**
     * 手动补投影（M2）：把平台侧有账、进销存侧没账的 SKU 搬过去。
     *
     * <p><b>单独一个码，不复用 {@link #INVENTORY_STOCK_READ}</b>：它往进销存库里
     * 写 INIT 单据。也不复用 {@link #INVENTORY_CREDENTIAL_GRANT} —— 那管的是
     * 「谁能读这些货」，是授权；这一条动的是账本身。
     *
     * <p>只给超管。它是修复动作，不是日常运营动作 ——
     * 日常状态下 {@code inv-backfill} 任务自己会搬，需要人来点的时候，
     * 说明链路已经出了别的问题（见「链路健康」那一页）。
     */
    public static final String INVENTORY_PROJECTION_REPAIR = "inventory:projection:repair";

    /** 黑名单与申诉。拉黑直接挡住一个人下单，与只读分开 */
    public static final String RISK_BLACKLIST_READ = "risk:blacklist:read";
    public static final String RISK_BLACKLIST_UPDATE = "risk:blacklist:update";

    /**
     * 拦截规则配置。<b>规则是全平台生效的</b> ——
     * 改一个阈值可能一次拦掉一批正常用户，所以写权限只给风控。
     */
    public static final String RISK_RULE_READ = "risk:rule:read";
    public static final String RISK_RULE_UPDATE = "risk:rule:update";

    // ── 增长与归因（P-9，V121）───────────────────────────────────────────────
    /**
     * 归因规则与链路审计。
     *
     * <p><b>读写必须分开</b>：商家质疑账单时，BD 与客服要查得到归因链路（读），
     * 但**改优先级等于改一批商家的佣金档**（ADR-004 §6）—— 那只能是增长运营的事。
     * 合成一个码，要么 BD 答不了商家的问题，要么他能顺手改掉全平台的费率归属。
     */
    public static final String GROWTH_ATTRIBUTION_READ = "growth:attribution:read";
    public static final String GROWTH_ATTRIBUTION_UPDATE = "growth:attribution:update";

    /** 裂变活动（邀请有礼 / 老带新）。奖励只能是券（ADR-004：不用现金买增长） */
    public static final String GROWTH_FISSION_READ = "growth:fission:read";
    public static final String GROWTH_FISSION_UPDATE = "growth:fission:update";

    // ── 平台配置与主数据 ────────────────────────────────────────────────────
    public static final String SYSTEM_INDUSTRY_READ = "system:industry:read";

    /**
     * 行业与服务范围开关。<b>与外观/参数配置分开</b>：它改的是「哪些行业能开小微」，
     * 改错的后果是一批商家进件被拒 —— 那是通道规则的落点，不是招商能自行判断的事。
     */
    public static final String SYSTEM_INDUSTRY_UPDATE = "system:industry:update";

    public static final String SYSTEM_THEME_READ = "system:theme:read";

    /** 皮肤与规则文案 —— 下发给 C 端的东西。 */
    public static final String SYSTEM_THEME_UPDATE = "system:theme:update";

    public static final String SYSTEM_PARAM_READ = "system:param:read";

    /**
     * 功能开关、灰度、市场与汇率。改的是<b>全平台的行为</b> ——
     * 汇率错一位、灰度开关拨错一档，是所有人立刻受影响。
     */
    public static final String SYSTEM_PARAM_UPDATE = "system:param:update";

    /**
     * 改 App 版本策略（最新版、最低支持版、更新说明、商店地址；TDD-商户App问题回报与版本 已拍板 P5）。
     *
     * <p><b>不并进 {@link #SYSTEM_PARAM_UPDATE}</b>：抬高「最低支持版本」会让低于它的所有旧包立刻停写（10426），
     * 影响面是全部商户，而 param:update 已经给了 TECH_OPS。一个角色都不配，只有超管的通配能到；
     * 要给发版负责人时，这里加人 + V639 回填 sys_role_point 两步一起做。看策略仍用 {@link #SYSTEM_PARAM_READ}。
     */
    public static final String SYSTEM_APP_VERSION_UPDATE = "system:app-version:update";

    /**
     * 在「接口资源」页停用或恢复一条链接（TDD-网关层与统一权限 §2.23）。看列表用 {@link #SYSTEM_PARAM_READ}。
     *
     * <p>不配给任何角色，只有超管的通配能到：停用一条链接会让所有人都访问不了它。
     * 要给人时，{@code ROLE_PERMS} 加人 + V680 回填 {@code sys_role_point} 两步一起做。
     */
    public static final String SYSTEM_API_RESOURCE_UPDATE = "system:api-resource:update";

    /** 存储空间统计与待回收清单，只读。 */
    /**
     * 测试号固定验证码白名单 —— <b>只读</b>（TDD-测试号固定验证码）。
     *
     * <p>连读都单独一个码、不并进 {@link #SYSTEM_PARAM_READ}：列表页会把固定验证码
     * <b>明文显示</b>出来（不显示的话运营没法把它填进苹果审核资料，而那是这张表的全部意义）。
     * 也就是说「能看这一页」等于「知道那几个号的登录码」—— 这跟看一眼汇率不是一回事。
     */
    public static final String SYSTEM_TESTPHONE_READ = "system:testphone:read";

    /**
     * 测试号固定验证码白名单 —— 增 / 改 / 删 / 启停。
     *
     * <p><b>这是全系统最危险的一个码</b>：白名单里的每一行都是一把能登进那个手机号账号的钥匙。
     * 所以它不并进 {@link #SYSTEM_PARAM_UPDATE}（那个已经给了 TECH_OPS），
     * 而是<b>一个角色都不配，只有超管的通配能到</b> —— 先例见 {@code MERCHANT_SELFOP_CREATE}。
     *
     * <p>真正拦住「拿它登进别人的店」的不是这个码，是服务层那条
     * 「拒绝录入已存在账号的手机号」（{@code OtpTestPhoneServiceImpl}）。
     * 权限码只决定谁能碰这一页；护栏决定碰了也没用。<b>两者缺一不可</b>：
     * 只有权限码的话，超管账号一旦被借用就是全平台任意账号登录。
     */
    public static final String SYSTEM_TESTPHONE_UPDATE = "system:testphone:update";

    /** Platform purchase reporting; source reads and financial actions retain their separate grants. */
    public static final String COMMERCE_PLATFORM_ORDERS_READ = "commerce:platform:orders:read";
    public static final String COMMERCE_PLATFORM_CLAIMS_READ = "commerce:platform:claims:read";
    public static final String COMMERCE_PLATFORM_CASH_READ = "commerce:platform:cash:read";

    /** Scoped channel technical evidence; no merchant funds or recipient payload. */
    public static final String SYSTEM_COMMERCE_READ = "system:commerce:read";
    /** Installed protocol metadata/status; merchant operating policy stays merchant-owned. */
    public static final String SYSTEM_COMMERCE_UPDATE = "system:commerce:update";

    public static final String SYSTEM_MEDIA_READ = "system:media:read";

    /**
     * 发起图片回收任务 —— <b>删文件，不可逆</b>。
     *
     * <p>与 {@link #SYSTEM_MEDIA_READ} 分成两个码，因为「能看」和「能删」通常不是同一个人：
     * 看清单是日常巡检，删是一次性的破坏操作。合成一个码的话，
     * 任何一个来看看占了多少空间的人手里都握着删库的按钮。
     */
    public static final String SYSTEM_MEDIA_PURGE = "system:media:purge";

    /**
     * 定时任务的**只读**面：看任务清单、看上次跑成没有、翻执行日志。
     *
     * <p><b>与「能关掉任务」分开，而且这一条最该分开</b>：
     * 排查问题的人比能停任务的人多得多 —— 一个任务出事时，
     * 先来看的往往是被它影响到的那条业务线的人，而他们不该有权把它停掉。
     */
    public static final String SYSTEM_JOB_READ = "system:job:read";

    /**
     * 开关、改 cron、立即执行。**每一样都当场改变系统的行为**：
     * 关掉关单任务，库存就从那一刻起不再释放。所以它不与只读同码。
     */
    public static final String SYSTEM_JOB_MANAGE = "system:job:manage";

    // ── 电子元器件（独立服务 elec-svc，2026-09-30）──────────────────────────
    //
    // **判权不在主系统**：elec-svc 的 ElecOpsGuard 按 ElecInternal 的同名常量判；主系统只在认令牌时
    // 按角色现算出这六个码的有无、带过去（InternalElecEndpoint）。这里再登一遍，是因为菜单种子、
    // ops-web 的 perm-map、权限矩阵的生成器都只读本文件 —— 值必须与 ElecInternal 逐字相同。

    /** 元器件询价单：看列表与详情、看报价记录 */
    public static final String ELEC_RFQ_READ = "elec:rfq:read";

    /** 元器件询价单：录入平台报价、关单、手工指派供应商 —— 报出去的价买家可以当场接受 */
    public static final String ELEC_RFQ_QUOTE = "elec:rfq:quote";

    /** 元器件供应商：列表、详情、他的库存（真名、电话、精确数量都在这里） */
    public static final String ELEC_SUPPLIER_READ = "elec:supplier:read";

    /** 元器件供应商：暂停 / 恢复 / 改资料。暂停后他的货当场不再给买家看 */
    public static final String ELEC_SUPPLIER_MANAGE = "elec:supplier:manage";

    /** 元器件料号与库存查询：每家的精确库存与电话 */
    public static final String ELEC_PART_READ = "elec:part:read";

    /** 元器件厂牌与别名维护。加一条别名会当场改认既有库存 */
    public static final String ELEC_BASE_MANAGE = "elec:base:manage";

    /**
     * 角色 → 权限码。**对着矩阵 §2.3 的十一个岗位逐条配**。
     *
     * <p><b>本表 2026-08-12 先从 16 个粗码机械展开（阶段 A，等价，零行为变化），
     * 随后收紧了三处（阶段 B）</b>：
     *
     * <ol>
     *   <li>{@link #AFTERSALE_TICKET_HANDLE} 与 {@link #AFTERSALE_REFUND_APPROVE}
     *       原本 7 个角色都有（从 {@code order:view} 带过来的）—— 也就是风控、社区运营、
     *       活动运营都能批退款。收回到客服（裁决是它的本职）与财务（只保留极速退阈值，
     *       它承担资金后果）。<b>读没有一起收</b>：查售后单是排查恶意退款的最低限度，
     *       风险与写不在一个量级 —— 一次收两样会让人分不清是哪一样出的问题。</li>
     *   <li>{@link #MERCHANT_MODE_UPDATE} 从财务挪到 BD —— 经营模式是商家线的事，
     *       它此前落在财务手里只是因为挂在结算的粗码下。</li>
     *   <li>{@link #MERCHANT_BAN} 无需改配置：它只在 BD 手里，而商家治理本来就归 BD。
     *       细化本身就是收益 —— 从今天起它<b>能</b>被单独收回。</li>
     * </ol>
     *
     * <p><b>还有一条改配置解决不了</b>：{@link #FINANCE_SETTLE_EXECUTE}（制单）与
     * {@link #FINANCE_PAYOUT_EXECUTE}（付款）现在都在 FINANCE 一个角色上。
     * 真正的职责分离需要第二个财务岗，那是产品决定，不是权限表能单方面做的。
     * 码已经分开，等那个岗位存在时改一行就行。
     *
     * <p>阶段 A 的等价性由 {@code ops-perm-matrix.test.ts} 验证过（逐格相同）；
     * 阶段 B 让那条守卫变红，红的内容就是上面这三条 —— 审过之后更新的基线。
     *
     * <p>后端角色码与 ops-web 一致；已有的三个（BD / GOODS_OPS / SUPPORT）是历史遗留，
     * 在 ops-web 的 http 层翻译。
     *
     * <p><b>这张表现在是回落表</b>：判权的主路径是
     * {@code RolePermResolver} 读库（{@code sys_role_point → sys_function_point.perm_code}）。
     * 库里查不到这个角色时才用它 —— 「没配」与「配了零权限」必须分开，
     * 后者会让一个本该有权限的岗位静默失权。
     */
    private static final Map<String, List<String>> ROLE_PERMS = Map.ofEntries(
            Map.entry("SUPER_ADMIN", List.of("*")),

            Map.entry("BD", List.of(AFTERSALE_REFUND_READ, AFTERSALE_TICKET_READ,
                    COMMUNITY_READ,
                    DASHBOARD_OVERVIEW_READ, GROUP_DEMAND_ASSIGN, GROUP_DEMAND_READ,
                    // MERCHANT_NUDGE（M2）：链条画像指出「这家卡在哪一层」之后的那个动作。
                    // 只给 BD —— 找到人之后打电话、发消息的就是他
                    MERCHANT_NUDGE,
                    MERCHANT_APPLY_AUDIT,
                    /*
                     * 代商家进件（三期）。**BD 同时持有 APPLY_AUDIT 与 APPLY_ONBEHALF**，
                     * 也就是同一个人既能制单又能审核 —— 而制单与审核分离正是这一期的论证。
                     * 分离因此**钉在数据上而不是权限表上**：OpsServiceImpl.auditApply 里
                     * 拦「submitted_by == 当前审核人」。角色怎么配都绕不过去，
                     * 而把码从 BD 手里拿走只会让这一期没人用得了。
                     */
                    MERCHANT_APPLY_ONBEHALF,
                    MERCHANT_CATEGORY_GRANT, MERCHANT_CATEGORY_READ,
                    MERCHANT_BAN, MERCHANT_READ, MERCHANT_MODE_READ, MERCHANT_MODE_UPDATE,
                    MERCHANT_FULFILLMENT_UPDATE,
                    MERCHANT_VERIFY_GRANT, ORDER_READ, STORE_PAGE_AUDIT,
                    // 只读：商家质疑「这单是我带来的」时 BD 要查得到链路，
                    // 但改优先级 = 改一批商家的佣金档，那是增长运营的事
                    GROWTH_ATTRIBUTION_READ)),

            Map.entry("GOODS_OPS", List.of(AFTERSALE_REFUND_READ,
                    MEMBER_MEMBER_READ, MEMBER_PERSON_READ,
                    // 商品管理页按商家筛选，要读 /ops/merchants（V683，只给仅后端动作点，不给商家档案菜单）
                    MERCHANT_READ,
                    AFTERSALE_TICKET_READ, COMMUNITY_READ,
                    DASHBOARD_OVERVIEW_READ, GROUP_CAMPAIGN_AUDIT, GROUP_CAMPAIGN_READ,
                    MARKETING_CAMPAIGN_READ, MARKETING_CAMPAIGN_UPDATE, MARKETING_COUPON_ISSUE,
                    MARKETING_COUPON_READ, MARKETING_COUPON_UPDATE,
                    // 只读：首页推的是商品，商品运营要查得到「这件货为什么在第一屏」，
                    // 但配版位是内容运营的活
                    MARKETING_SLOT_READ, ORDER_READ,
                    PRODUCT_CATEGORY_READ, PRODUCT_CATEGORY_UPDATE, PRODUCT_SKU_AUDIT,
                    PRODUCT_SKU_READ, PRODUCT_SPEC_READ, PRODUCT_SPEC_UPDATE,
                    // 进销存：**保持今天的可达面不变** —— 这三页此前靠
                    // product:sku:read 可见，换命名空间时若不补这两行，
                    // 商品运营会在上线那一刻静默失去进销存，而没有任何东西会说
                    INVENTORY_STOCK_READ, INVENTORY_CREDENTIAL_READ,
                    PRODUCT_STD_READ, PRODUCT_STD_UPDATE,
                    PRODUCT_TOPIC_READ, PRODUCT_TOPIC_UPDATE)),

            Map.entry("SUPPORT", List.of(AFTERSALE_REFUND_APPROVE, AFTERSALE_REFUND_READ,
                    AFTERSALE_TICKET_HANDLE, AFTERSALE_TICKET_READ, COMMUNITY_READ,
                    DASHBOARD_OVERVIEW_READ, MESSAGE_TEMPLATE_READ, MESSAGE_TEMPLATE_UPDATE,
                    MESSAGE_TICKET_HANDLE, MESSAGE_TICKET_READ, ORDER_MODIFY, ORDER_PROXY,
                    ORDER_READ, REVIEW_AUDIT, REVIEW_READ, REVIEW_SCORE_READ,
                    REVIEW_SCORE_UPDATE,
                    // 支付运营端（V788）：回答顾客要查支付单、争议进度，只读
                    PAY_ORDER_VIEW, PAY_DISPUTE_VIEW)),

            Map.entry("CAMPAIGN_OPS", List.of(AFTERSALE_REFUND_READ,
                    AFTERSALE_TICKET_READ, COMMUNITY_READ,
                    CONTENT_MATERIAL_AUDIT, CONTENT_MATERIAL_READ, CONTENT_MATERIAL_UPDATE,
                    DASHBOARD_OVERVIEW_READ, GROUP_CAMPAIGN_AUDIT, GROUP_CAMPAIGN_READ,
                    GROWTH_ATTRIBUTION_READ, GROWTH_ATTRIBUTION_UPDATE,
                    GROWTH_FISSION_READ, GROWTH_FISSION_UPDATE,
                    MARKETING_CAMPAIGN_READ, MARKETING_CAMPAIGN_UPDATE, MARKETING_COUPON_ISSUE,
                    MARKETING_COUPON_READ, MARKETING_COUPON_UPDATE,
                    // 首页第一屏配什么，就是「内容/活动运营」这个岗位的活
                    MARKETING_SLOT_READ, MARKETING_SLOT_UPDATE, ORDER_READ)),

            /*
             * 社区运营。矩阵 §2.3 原话：「社区网格、自提点建档与启停、**履约调度**」——
             * fulfillment 码全给它（五个，含物流重放），其余角色一个都不给。
             *
             * **刻意不给客服快递只读**：他的数据边界是「按工单授权」，
             * 而 /ops/shipments 是全平台运单。要让客服查一单物流，
             * 该做的是工单里的订单维度入口，不是把全量运单表发出去。
             */
            Map.entry("COMMUNITY_OPS", List.of(AFTERSALE_REFUND_READ,
                    AFTERSALE_TICKET_READ, COMMUNITY_READ,
                    COMMUNITY_UPDATE, COMMUNITY_PICKUP_READ, COMMUNITY_PICKUP_UPDATE,
                    COMMUNITY_REGION_READ, COMMUNITY_REGION_UPDATE, DASHBOARD_OVERVIEW_READ,
                    FULFILLMENT_BATCH_READ, FULFILLMENT_LOGISTICS_READ, FULFILLMENT_LOGISTICS_REPLAY,
                    FULFILLMENT_REDEEM_READ, FULFILLMENT_RULE_UPDATE,
                    ORDER_READ,
                    SYSTEM_INDUSTRY_READ, SYSTEM_INDUSTRY_UPDATE)),

            // DASHBOARD_OVERVIEW_READ（V304）：看板上的「待审商品」是给审核员的待办卡，
            // 而他此前打开看板是 Access Denied —— 唯一该看见的人看不见
            Map.entry("AUDITOR", List.of(COMMUNITY_READ, CONTENT_MATERIAL_AUDIT,
                    DASHBOARD_OVERVIEW_READ,
                    CONTENT_MATERIAL_READ, CONTENT_MATERIAL_UPDATE, PRODUCT_SKU_AUDIT,
                    PRODUCT_SKU_READ, REVIEW_AUDIT, REVIEW_READ, REVIEW_SCORE_READ,
                    // 进销存：V261 就把三页只读授给了审核员（与超管、商品运营同一套），
                    // V271 又给了开放对接那一页。换命名空间时这两行必须跟上 ——
                    // **少一行，库里有而代码里没有**，而 OpsPermConfigFlowTest
                    // 逐条比对这两侧，差一个码就红。
                    //
                    // **不给 inventory:credential:grant** —— 审计看得到哪些钥匙发出去过、
                    // 谁在用、哪些已吊销（那正是密钥泄露时第一个要打开的页面），但不发钥匙。
                    INVENTORY_STOCK_READ, INVENTORY_CREDENTIAL_READ,
                    /*
                     * 台账与对账两页：审核员**本来就看得到**（库里 OPS_INVENTORY /
                     * __TAB_LEDGER / __TAB_RECON 三个点一直挂在 AUDITOR 名下）。
                     * 立命名空间那一笔把这三个点的 perm_code 从 product:sku:read
                     * 改成了 inventory:stock:read，而这里只补了 credential:read ——
                     * 于是库里给了、代码里没有：**菜单照常点得进去，接口 403**。
                     * 那笔的说明写的是「商品运营与审核员的可达面不变」，这一行才让它成立。
                     */
                    INVENTORY_STOCK_READ,
                    REVIEW_SCORE_UPDATE)),

            Map.entry("FINANCE", List.of(AFTERSALE_REFUND_APPROVE, AFTERSALE_REFUND_READ,
                    AFTERSALE_TICKET_READ, DASHBOARD_OVERVIEW_READ,
                    FINANCE_INVOICE_READ, FINANCE_INVOICE_VERIFY, FINANCE_PAYOUT_EXECUTE,
                    FINANCE_RATE_READ, FINANCE_RATE_UPDATE, FINANCE_RECON_READ,
                    FINANCE_RECON_RESOLVE, FINANCE_SETTLE_EXECUTE, FINANCE_SETTLE_READ,
                    // 提现审批码 2026-10-09 从角色表撤掉（提现端点与菜单点一起退役，见 V392）
                    MERCHANT_ADMISSION_READ, MERCHANT_ADMISSION_UPDATE, ORDER_READ,
                    // 支付运营端：看支付单、复核退款、看业务通知。处置异常与重推不给 —— 那是动钱 / 动外部系统
                    PAY_ORDER_VIEW, PAY_REFUND_VIEW, PAY_REFUND_REVIEW, PAY_LOG_VIEW,
                    // 资金结算六页与争议查看（V788）；PAY_SETTLEMENT_MANAGE 含作废结算单、应收收回与核销
                    PAY_FUNDS_VIEW, PAY_SETTLEMENT_VIEW, PAY_SETTLE_RULE_VIEW, PAY_SETTLEMENT_MANAGE,
                    PAY_DISPUTE_VIEW,
                    // 渠道费率页按市场列出费率，要读 /ops/markets（V683，只给仅后端动作点，不给系统设置菜单）
                    SYSTEM_PARAM_READ)),

            /*
             * 风控：矩阵给的是「刷单、异常裂变、恶意退款、黑名单」+ 拦截封禁。
             * 六个 risk:* 码随风控域落地补齐（V120）——
             * <b>在此之前这份清单短得不正常</b>：后端一个风控端点都没有，
             * 而清单里的售后裁决与极速退阈值是从 order:view 带过来的，风控本不该有。
             * 那两条现在保留，因为恶意退款画像要看得到售后单。
             */
            Map.entry("RISK", List.of(AFTERSALE_REFUND_READ, AFTERSALE_TICKET_READ,
                    DASHBOARD_OVERVIEW_READ, ORDER_READ,
                    RISK_EVENT_READ, RISK_EVENT_HANDLE, RISK_BLACKLIST_READ,
                    RISK_BLACKLIST_UPDATE, RISK_RULE_READ, RISK_RULE_UPDATE,
                    // 支付运营端（V788）：收款限制与争议案件由风控处置，支付单只读
                    PAY_RESTRICTION_VIEW, PAY_RESTRICTION_MANAGE,
                    PAY_DISPUTE_VIEW, PAY_DISPUTE_MANAGE, PAY_ORDER_VIEW)),

            /*
             * 数据分析：矩阵写明**只读脱敏**。故意不给 ORDER_READ ——
             * 那个码返回的是完整订单（金额、联系人），与「脱敏」正相反。
             * 真要做明细分析，缺的是一个脱敏读的码，不是把全量读权限发出去。
             */
            Map.entry("ANALYST", List.of(COMMUNITY_READ)),

            /*
             * 技术运维：配置、灰度、日志、存储。环境切换仍然没有端点。
             *
             * 存储回收（SYSTEM_MEDIA_PURGE）给到这个岗位而不是更广的范围：
             * 它删的是磁盘上的文件，判断依据是「这张图还有没有人引用」——
             * 这是个工程问题，不是业务问题。业务岗位需要的是看得见占用（READ），
             * 而不是握着删除按钮。
             */
            Map.entry("TECH_OPS", List.of(IAM_AUDIT_READ, SYSTEM_PARAM_READ, SYSTEM_PARAM_UPDATE,
                    SYSTEM_THEME_READ, SYSTEM_THEME_UPDATE,
                    SYSTEM_MEDIA_READ, SYSTEM_MEDIA_PURGE,
                    // 定时任务归技术运维：出事时来看的是它，能停的也该是它。
                    // **只给 TECH_OPS 与超管** —— 停一个任务的后果是业务级的
                    // （关掉关单，库存从那一刻起不再释放），不该顺手落在别的岗位手里
                    SYSTEM_JOB_READ, SYSTEM_JOB_MANAGE,
                    // 支付运营端（V788）：查看并重发没推送成功的支付结果，对照支付单
                    PAY_OUTBOX_VIEW, PAY_OUTBOX_RETRY, PAY_ORDER_VIEW)),
            // 元器件负责人角色保留供已有账号识别，但运营端元器件功能已退役。
            Map.entry("ELEC_ADMIN", List.of(DASHBOARD_OVERVIEW_READ)));

    private Perms() {
    }

    public static List<String> of(List<String> roles) {
        return roles == null ? List.of() : roles.stream()
                .flatMap(r -> ROLE_PERMS.getOrDefault(r, List.of()).stream())
                .distinct().toList();
    }
}
