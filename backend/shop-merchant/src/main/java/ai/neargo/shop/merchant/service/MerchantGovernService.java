package ai.neargo.shop.merchant.service;

import java.util.List;

/**
 * 商家治理（P-11.1）：档案查询、经营状态处置、认证标、违规记录。
 *
 * <p><b>这里的「状态」是经营状态，不是审核状态。</b>
 * 审核在申请单上（{@code mch_entity_apply}），两张表两件事 ——
 * 一家已在经营、又提交了第二张执照的商家，在合成一个字段的模型里无法表达。
 */
public interface MerchantGovernService {

    /**
     * 平台侧商家列表。跨商家，按社区/状态/关键词筛。
     *
     * <p><b>返回分页对象而不是裸数组</b>：运营端所有列表页都按 {@code {records,total}} 渲染，
     * 给一个数组的话页面会当成「空页」—— 接口 200、数据 38 条、页面显示「暂无数据」。
     */
    ai.neargo.shop.common.PageData<MerchantProfileVO> list(String status, String communityNo,
                                                           String keyword, String tier,
                                                           Boolean showArchived,
                                                           long page, long size);

    MerchantProfileVO detail(String merchantNo);

    /**
     * 改经营状态。ACTIVE ⇄ SUSPENDED / FROZEN。
     *
     * @param remark 处置说明。**封禁必填** —— 商家会看到它，「已读不处理」不是一种结果
     */
    MerchantProfileVO setStatus(String merchantNo, String status, String remark, String operatorNo);

    /**
     * 认证标（P-11.1.2）。
     *
     * <p>只给**正常经营中**的商家，且毁约次数未达上限 ——
     * 认证标是平台的背书，挂在正在毁约的商家身上，赔的是平台的信用。
     */
    MerchantProfileVO setVerified(String merchantNo, boolean verified, String operatorNo);

    /**
     * 归档：盖上归档时间，从运营端默认列表移走；与封禁正交，商家照常营业。
     * 幂等，已归档的再归档只刷新时间。商家不存在报 NOT_FOUND。
     *
     * @return 归档时间（epoch 毫秒）
     */
    long archive(String merchantNo);

    /** 恢复：清空归档时间。商家不存在报 NOT_FOUND。 */
    void unarchive(String merchantNo);

    /**
     * 违规记录列表，三个条件都可空、同时给就取交集。
     *
     * @param merchantNo 不传就是全平台
     * @param type       违规类型
     * @param keyword    违规单号 / 商家编号 / 商家名 / 事实说明，包含即命中
     */
    List<ViolationVO> violations(String merchantNo, String type, String keyword);

    /**
     * 记一条违规处置。
     *
     * <p>副作用是**处置的一部分**，不是可选项：
     * {@code BREACH} 累加 {@code breachCount}（毁约次数在报价卡上公示，ADR-003）；
     * {@code SUSPEND} 真的把商家推到 SUSPENDED；{@code STORE_OFFLINE} 真的把门店
     * 压到 SUSPENDED 并撤下该店货架 —— 只记录不执行的处置等于没处置。
     *
     * @param storeNo 门店级处置（{@code STORE_OFFLINE}）必填，其余动作必须为空 ——
     *                「对着门店记一条主体级违规」会让申诉时说不清处置对象是谁
     */
    ViolationVO recordViolation(String merchantNo, String storeNo, String type, String action,
                                String detail, String operatorNo);

    // ---------------------------------------------------------------- 门店档案（P-11.2.1）

    /**
     * 跨主体门店检索。传 {@code merchantNo} 就是「该主体的全部门店」（含停用的 ——
     * 治理视角更不能看不见）。**只读**：门店资料、价格、库存运营一律不改，
     * 平台的边界是「裁、定、兜」，不替商家运营。
     */
    /**
     * 跨主体门店检索（P-11.2.1b）。
     *
     * @param communityNo 按<b>社区</b>筛。社区覆盖挂在主体上（{@code mch_entity_community}），
     *                    所以这一维筛的是「覆盖该社区的主体」名下的门店 ——
     *                    BD 的问题是「这个片区有哪些店」，而片区是他跑的单位
     */
    default ai.neargo.shop.common.PageData<StoreGovernVO> searchStores(String merchantNo, String status,
                                                               String businessMode, String communityNo,
                                                               String keyword,
                                                               long page, long size) {
        return searchStores(merchantNo, null, new StoreStateFilter(status, null, null, null), businessMode,
                communityNo, keyword, page, size);
    }

    /**
     * 按门店状态三维筛（09-API设计 §7）；{@code state} 各项为空 = 不按这一维筛。
     *
     * @param chainNo 只看这个连锁生效中的成员门店（n_base 四域 WP7）；为空不按连锁筛
     */
    ai.neargo.shop.common.PageData<StoreGovernVO> searchStores(String merchantNo, String chainNo, StoreStateFilter state,
                                                               String businessMode, String communityNo,
                                                               String keyword,
                                                               long page, long size);

    /**
     * @param lifecycle       PENDING_OPEN / ACTIVE / DISABLED / CLOSED
     * @param businessState   OPEN / PAUSED
     * @param offline         true = 只看被强制下线的；false = 只看没下线的
     * @param acceptingOrders true / false = 按能否接单筛
     */
    record StoreStateFilter(String lifecycle, String businessState, Boolean offline, Boolean acceptingOrders) {
    }

    /** 门店详情：门面 + 配送规则 + 经营模式 + 收款商户号。 */

    /**
     * 解除门店强制下线：<b>只清 {@code offline_violation_no}</b>，并恢复被平台压下的货架行。
     * 生命周期、营业状态不动（TDD-门店状态三维拆分 AC4）。
     * <b>只有平台能做</b> —— 商家侧的启停对下线门店一律拒绝（70021）。
     */
    StoreGovernVO restoreStore(String storeNo, String operatorNo);

    /**
     * 运营停业 / 恢复营业（O-D2-10/11）：{@code PAUSED} 写 {@code pause_reason=OPS}；
     * {@code OPEN} 恢复任何原因的停业（主体冻结中的店不能恢复：主体解冻会一起恢复）。原因必填，留痕。
     */
    StoreGovernVO setBusinessState(String storeNo, String state, String reason, String operatorNo);

    /**
     * 关店（O-D2-14）：生命周期写 {@code CLOSED}，终态。前置检查未完成订单与售后（{@code OpenOrderPort}），
     * 不过返回 70111 + 检查项清单。门店号不复用（唯一键本来如此）。
     */
    StoreGovernVO closeStore(String storeNo, String reason, String operatorNo);

    /** 关店前置检查的一项：{@code type} = OPEN_ORDERS / OPEN_AFTER_SALES，{@code count} 件数 */
    record CloseBlocker(String type, long count) {
    }

    // ---------------------------------------------------------------- 进件看板（运营端·只读 + 人工回查）

    /**
     * 跨商家的进件（收款开户）看板。读 {@code mch_payment_merchant}，<b>不碰通道</b> ——
     * 通道接通与否看板都能用（stub 下照样显示 APPLYING/REJECTED/ACTIVE）。
     *
     * <p>运营在这里一眼看清「谁卡在收款上」：入驻审核过了能上架，但进件没走完就收不了钱，
     * 而商家不自己点「刷新」进件状态就不会推进（今天没有回调、没有轮询触达商家侧）。
     * 看板 + 人工回查（{@code MerchantPaymentService.refresh}）补的正是这个盲区。
     *
     * @param status     APPLYING / REJECTED / ACTIVE / NONE / FROZEN；空=全部。支持逗号分隔多态并取
     * @param payChannel WECHAT / ALIPAY；空=全部
     * @param keyword    店名 / 主体号 / 收款号
     */
    ai.neargo.shop.common.PageData<OnboardingRowVO> onboardingBoard(String status, String payChannel,
                                                                    String keyword, long page, long size);

    /**
     * @param storeNo         为哪家门店进的件；空串=主体级默认号
     * @param ageMs           从提交进件到现在的停留时长（毫秒）；null=还没提交过（占位 APPLYING）
     * @param canReceiveMoney {@code applyStatus == ACTIVE}
     */
    record OnboardingRowVO(String merchantNo, String merchantName, String storeNo,
                           String payChannel, String applyStatus, String rejectReason,
                           String settleAccountType, String settleAccountMasked,
                           String subMchid, String payMerchantNo,
                           Long appliedAt, Long ageMs, boolean canReceiveMoney) {
    }

    /**
     * @param payMerchantNo 空 = 用主体默认收款号（不是「没配」）
     * @param status ACTIVE / READONLY（商家自助停用）/ SUSPENDED（平台强制下线）
     */
    /**
     * 门店详情（P-11.2.1c）：档案 + 三样只有详情才算的东西。
     *
     * <p><b>不把这三项塞进 {@link StoreGovernVO}</b>：列表一屏几十行，
     * 每行再去查社区/自提点/扫码数就是三次 N+1；而给它们留 null 又会让
     * 「列表不算这一项」和「这家店没有」长得一模一样。
     *
     * @param coverage    经营范围与它的**投影结果**。挂在<b>主体</b>上，同主体的门店看到同一份
     * @param pickupNames 这家店挂靠的取货点名。空 = 没挂，不是没查
     * @param scanCount30d 近 30 天店铺码扫码次数 —— 与获客看板同一个数据源，不另算一份
     */
    record StoreDetailVO(StoreGovernVO store,
                         CoverageVO coverage,
                         java.util.List<String> pickupNames,
                         long scanCount30d) {
    }

    /**
     * 一个主体的经营范围明细。
     *
     * <p><b>三块分开，缺一块都会被读反：</b>
     * <ul>
     *   <li>{@code includes} 他框了哪些地方</li>
     *   <li>{@code excludes} 他**明确排除**的地方 —— 混在上面一起列，运营会读成「他做这儿」，
     *       而事实正好相反</li>
     *   <li>{@code reachableCount} 展开之后**实际覆盖几个聚落** —— 框了什么和覆盖到什么不是一回事：
     *       框一个街道可能展开成 30 个聚落，也可能一个都没有（那个街道下还没开通任何聚落），
     *       而后者在只看「他框了什么」的界面上完全看不出来</li>
     * </ul>
     *
     * @param reachableSample 覆盖到的聚落名，最多几条。给样本是为了让运营一眼看出
     *                        「展开对不对」；只给一个数字的话，30 与 3 一样让人无从判断
     */
    record CoverageVO(java.util.List<AreaItem> includes,
                      java.util.List<AreaItem> excludes,
                      int reachableCount,
                      java.util.List<String> reachableSample) {

        /** @param name 取不到名就给号，<b>不留空</b> —— 空会被读成「没有这一条」 */
        public record AreaItem(String level, String refCode, String name, String status) {
        }
    }

    /** 门店详情（含上面那三项）。 */
    StoreDetailVO storeDetail(String storeNo);

    /**
     * @param rating      门店评分，<b>×10 的整数</b>（与主体那几列同口径）
     * @param ratingCount <b>0 = 暂无评价，不是 0 分</b> —— 新店与还没重算过的店都是这个形状。
     *                    页面按<b>条数</b>判空，别按分值：按分值判会把「没人评过」显示成「0 分」
     */
    record StoreGovernVO(String storeNo, String name, String address,
                         String merchantNo, String merchantName,
                         boolean isDefault, String status, String businessMode,
                         String payMerchantNo, String announcement, String openHours,
                         Integer deliveryRadiusM, Long deliveryMinOrderMinor,
                         Long deliveryFeeMinor, Long deliveryFreeThresholdMinor,
                         Integer rating, Integer ratingCount,
                         /** 门店状态块（09-API设计 §0.4）；{@code status} 保留一个版本，值 = state.lifecycle */
                         ai.neargo.shop.spi.user.StoreState state,
                         /** 强制下线所挂的违规号；空 = 未下线 */
                         String offlineViolationNo,
                         /** 停业时刻（epoch 毫秒）；营业时为空 */
                         Long pausedAt,
                         /** 所在连锁（09 §0.5，直营 / 加盟由 StoreChainPort.Chain 判）；不在连锁为空 */
                         ai.neargo.shop.merchant.chain.OpsChainQueryService.StoreChainRef chain,
                         /** 门店代码（19 号方案 §2）；还没发时为空 */
                         String loginCode) {
    }

    /**
     * @param status       ACTIVE / SUSPENDED / FROZEN —— **经营状态**
     * @param communityNos 服务的社区。一家店可以服务多个
     * @param contactPhone 已脱敏。完整号码属于越权边界（矩阵 §2.3 / M11）
     */
    // ---------------------------------------------------------------- 资质（P1-7）

    /** 某商家的全部资质。 */
    List<QualificationVO> qualifications(String merchantNo);

    /** 新增或更新一条资质。{@code qualNo} 为空 = 新增。 */
    QualificationVO saveQualification(String merchantNo, SaveQualificationCommand cmd, String operatorNo);

    /**
     * 只新建一条资质：同类型已有 {@code VALID} 记录即 {@code CONFLICT}，不覆盖。
     * 迁移脚本先查后建，用它保证「已有的事实不被新建接口改写」（TDD-商户迁移同步与渠道关联 N2）。
     */
    QualificationVO createQualification(String merchantNo, SaveQualificationCommand cmd, String operatorNo);

    /** 撤销一条资质（如证件作废）。不物理删——撤销本身是要留痕的事实。 */
    QualificationVO revokeQualification(String qualNo, String operatorNo);

    /**
     * 扫描到期资质：把已过期的置 {@code EXPIRED}，并返回受影响的商家。
     *
     * <p><b>由定时任务调用，不是运营手动点。</b>这是关键——靠人记得去点，
     * 等于回到「没人知道谁过期了」的状态。
     *
     * @return 本次新判定为过期的商家编号（去重）
     */
    java.util.Set<String> expireOverdueQualifications();

    /**
     * 该商家是否存在**已过期**的资质。
     *
     * <p>上架校验用它当场拦一道——定时任务有间隔，而上架是随时发生的。
     * 两道防线针对的是不同时机：定时扫覆盖「已经在架的」，这条覆盖「正要上架的」。
     */
    boolean hasExpiredQualification(String merchantNo);

    /**
     * 门槛码字典（启用中的）。<b>商家侧要它回答「我传这张证能换来什么」</b> ——
     * 只列出码与名字的话，他仍旧不知道那张食品经营许可证能解锁哪几个类目。
     */
    List<AuthCodeVO> authCodeCatalog();

    /**
     * @param qualType 这个门槛要哪一类证；{@code null} = 无需证件（日用百货、家政）
     *
     * <p><b>这里不带类目</b>：商家域不读商品域的类目（见 {@code CategoryUsagePort} 的说明——
     * 那条边界立过一次，破了之后商品域改一列就要改两个模块）。
     * 「这个码对应哪几个类目」由应用层拼：它同时看得见两个域。
     */
    record AuthCodeVO(String code, String name, String requiredQualification, String qualType) {
    }

    record QualificationVO(String qualNo, String entityNo, String qualType, String qualName,
                           String qualNumber, String imageUrl, Long expireAt, String status) {
    }

    record SaveQualificationCommand(String qualNo, String qualType, String qualName,
                                    String qualNumber, String imageUrl, Long expireAt) {
    }

    /**
     * @param legalForm      主体档位 {@code MICRO}/{@code INDIVIDUAL}/{@code ENTERPRISE}。
     *                       <b>准入档位完全由它决定</b>——保证金、限额、禁售品类都按它取策略。
     *                       此前档案里没有它：运营看得到「这家被限额 500」，
     *                       看不到「因为它是小微」，于是只会来问为什么。
     * @param selfOperated 这个主体是不是<b>平台自己</b>（V329）。运营端靠它决定
     *        类目授权那几个勾选框要不要因为「缺证件」而禁用 —— 自营不问证件，
     *        它的证件就是平台自己的证件。<b>不能用 {@code fundsMode} 代替</b>：
     *        归集同时盖着平台自营与代销第三方，代销那一档仍然要核验
     * @param qualifications 已登记且有效的资质<b>证件名</b>（{@code mch_qualification.qual_name}）。
     *                       取名不取类型，因为 {@code sys_auth_code.required_qualification}
     *                       存的就是证件名，运营端要拿它们直接比对。
     *                       <p>
     *                       <b>此前完全没有这个字段</b>，而 ops-web 把它声明成必填数组并直接
     *                       {@code .length} —— 真接口下抛 TypeError，只因前端跑 mock 才没暴露。
     *                       「契约有、后端不发」是字段问题，不是类型问题。
     *                       <p>
     *                       ⚠️ 当前多数商家会拿到<b>空数组</b>：入驻审核通过时不会把申请单里的
     *                       资质转存进 {@code mch_qualification}，那张表实际恒空。补齐转存之前，
     *                       运营端「需资质的类目」会全部呈禁用 —— 这是正确行为，不是新缺陷。
     * @param settleAccountReady 能不能收钱；{@code null} = 支付服务此刻查不到，不等于「没有」
     * @param fundsMode      资金路径（轴②）：{@code AGGREGATED} 归集 / {@code DIRECT} 直连。
     *                       <b>与经营模式（轴③）是两件事</b> —— 这个说钱先进谁的账户，
     *                       那个说谁是销售主体。运营看不到它，就理解不了
     *                       「为什么这家店改不了归集」。
     * @param agriProducer   农业生产者。<b>无照主体走归集的唯一例外</b> ——
     *                       平台可自开农产品收购发票，成本有合法凭证
     */
    record MerchantProfileVO(String merchantNo, String name, String tier, String status,
                             List<String> communityNos, String contactName, String contactPhone,
                             List<String> categoryCodes, boolean verified, int breachCount,
                             Boolean settleAccountReady, long createdAt, String auditRemark,
                             boolean asPickupPoint, String archivedAt, String legalForm,
                             List<String> qualifications,
                             String fundsMode, boolean agriProducer,
                             boolean selfOperated) {
    }

    /** @param storeNo 门店级处置时的门店号，主体级处置为 null（V96） */
    record ViolationVO(String violationNo, String merchantNo, String merchantName, String storeNo,
                       String type, String action, String detail, String operator, long at) {
    }

    // ---------------------------------------------------------------- 门面内容审核（P-10.1）

    /**
     * 待人审的店招 / 公告。
     *
     * <p>队列里只有**机审命中**的内容 —— 没命中的直接生效了，不进这里。
     */
    /**
     * 设置门店经营模式（自营 / 第三方）。
     *
     * <p><b>这是补一个「下游已在依赖、上游无人能写」的缺口</b>：
     * {@code mch_store.business_mode} 早已存在，{@code SettleServiceImpl} 每单都读它
     * 决定走哪条结算状态机与开票状态——但在此之前<b>全仓库没有任何一处能写它</b>，
     * 换一家店的经营模式只能手改数据库。
     *
     * <p><b>只开在运营端，不开给商家。</b>自营意味着平台是法律上的销售主体、
     * 承担全部产品责任，这个身份不能由商家自己勾选。
     *
     * <p><b>只对新单生效。</b>{@code stl_bill.business_mode} 在生成时已落快照，
     * 所以历史账单不会被改动——这不是要额外实现的东西，而是要在这里说明的事实，
     * 否则运营会以为改了模式能一并修正历史。
     *
     * @param mode {@link ai.neargo.shop.merchant.entity.MchStore#SELF_OPERATED}
     *             / {@link ai.neargo.shop.merchant.entity.MchStore#THIRD_PARTY}
     */
    StoreModeVO setBusinessMode(String storeNo, String mode, String operatorNo);

    /** 门店经营模式一览，运营要能一眼看出哪些店是自营。 */
    List<StoreModeVO> storeModes(String merchantNo);

    /**
     * <b>无营业执照的主体 × 自营门店</b>的风险清单。
     *
     * <p><b>为什么这是一份要专门做出来的清单</b>：自营意味着平台是销售主体，
     * 要取得进项发票才能列支成本 —— 而没有执照的主体开不出票。
     * 这笔支出<b>不得在企业所得税前扣除</b>，不是「多交一点税」，
     * 是账面上凭空多出等额利润。
     *
     * <p>而这个组合<b>是默认会发生的</b>，不是谁配错了：
     * {@code mch_store.business_mode} 的默认值就是自营，且全仓没有任何一处
     * 校验「无照不得自营」。所以第一步不是拦，是<b>先看见它有多大</b>。
     *
     * <p><b>本轮刻意不加硬拦截。</b>拦了会同时打断两件事：存量商户当场停业，
     * 以及农产品供应商 —— 农户正是「无照 + 自营采购」，那是法规为农产品
     * 单开的合规路径（平台自开收购发票）。区分它们要靠农业生产者标记，
     * 而那个标记还不存在。
     */
    List<ModeRiskVO> modeRiskStores();

    /**
     * 设置主体的<b>资金路径</b>（轴②：钱先进谁的账户）。
     *
     * <p><b>能走哪条由商户类型决定，不是平台自选</b>（ADR-017 §3.2）：
     * 自然人开不出票 → 平台按全额确认收入而成本不可税前扣除 → 禁归集；
     * 自产农产品例外（{@code is_agri_producer=1}），平台可自开农产品收购发票。
     *
     * <p><b>只拦新写入，不回溯存量。</b>库里 99 家无照主体现在都是归集（默认值），
     * 全量拦截会让他们当场停业 —— 而项目尚未上生产，这批是测试数据。
     * 存量的处置走第五步的经营资格分类（{@code GRANDFATHERED} 人工核）。
     *
     * @param mode {@code AGGREGATED} / {@code DIRECT}
     */
    MerchantProfileVO setFundsMode(String merchantNo, String mode, String operatorNo);

    /**
     * @param legalForm     主体档位。无执照的那一档 —— 取值随主体模型改造变化，
     *                      判据统一走 {@code sys_legal_form.need_license}，不在代码里写死取值
     * @param settledBills  该主体已产生的<b>自营</b>结算单数。
     *                      0 表示「查过了，没有」—— 与「还没查」要在界面上区分开
     * @param settledMinor  累计商家实得（分）。<b>这就是不可税前扣除的成本规模</b>
     */
    /**
     * 经营模式风险的一行。
     *
     * @param riskType 这一行在说哪种问题（TDD-门店经营模式与结算口径 §7）：
     *                 <ul>
     *                   <li>{@code UNLICENSED_SELF_OPERATED} 无照主体 + 自营门店 ——
     *                       <b>税</b>：平台是销售主体要取得进项票，而无照主体开不出，成本不可税前扣除</li>
     *                   <li>{@code MODE_NOT_SET} 有照主体 + 自营门店 + 有可用收款号 ——
     *                       <b>结算口径</b>：本该按第三方算（佣金率 + 分账），现在按自营算。
     *                       它不是配错了，是 {@code business_mode} 的建表默认值 + 入驻不写它的必然结果</li>
     *                 </ul>
     *                 <b>两档要分开标</b>：处理方式不同 —— 前者要农业生产者标记或换档位，
     *                 后者只要运营在「门店经营模式」里切一下。混成一张无差别的表，
     *                 运营就只能逐行去猜这一行为什么在这儿
     */
    record ModeRiskVO(String merchantNo, String merchantName, String legalForm,
                      String storeNo, String storeName, String businessMode,
                      long settledBills, long settledMinor, String riskType) {
    }

    /**
     * @param payMerchantNo 该店的收款号；<b>为空是第三方模式的硬阻塞</b>——
     *                      钱直接进商家账户的前提是那个账户存在
     */
    record StoreModeVO(String storeNo, String storeName, String merchantNo,
                       String businessMode, String payMerchantNo) {
    }

    /**
     * 店招/公告待审列表。
     *
     * @param kind    BANNER / NOTICE / SERVICE_AREA；空=全部
     * @param keyword 商家名 / 门店名 / 单号
     */
    List<StoreAuditVO> storeAudits(String status, String kind, String keyword);

    /**
     * 裁决。
     *
     * <p>通过 → 内容**这时才真正生效**（写进门面表）；
     * 驳回 → 必须写原因，它原样出现在商家 B 端，商家据此改。
     */
    StoreAuditVO decideStoreAudit(String auditNo, boolean pass, String reason, String operatorNo);

    /** 审批类型（T24 · 方案-第二批审批工作流）：机审命中的店招 / 公告进人工审核时送审，运营端「裁决」改到审批中心。 */
    String STORE_SIGN_APPROVAL = "shop.store_sign";

    /**
     * @param hits    机审命中的词。人审要看到「机器为什么标它」——
     *                否则只能凭感觉判，同一类内容两个人两个结论
     * @param storeName 这条内容发给哪家店（V214 起随单记）。多店商家看商家名判断不了
     *                  「南门店今天停电」该不该放行；存量单没有门店号，为 null
     * @param display 人话版的 content。kind=SERVICE_AREA 时是「浙江省 / 杭州市 / 西湖区」，
     *                其余 kind 与 content 相同。
     *                <b>读的时候拼，不在提交时定死</b>：区划改名之后，
     *                单据要显示当前的名字 —— 而运营是照着这个名字做判断的
     */
    record StoreAuditVO(String auditNo, String merchantNo, String merchantName, String storeName,
                        String kind, String content, String status, List<String> hits, long submittedAt,
                        String reason, String display) {
    }
}
