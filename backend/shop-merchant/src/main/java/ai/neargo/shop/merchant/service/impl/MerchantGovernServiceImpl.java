package ai.neargo.shop.merchant.service.impl;

import ai.neargo.shop.common.PageBounds;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.merchant.service.PayMerchantMirror;
import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.Keywords;
import ai.neargo.shop.merchant.entity.MchEntity;
import ai.neargo.shop.merchant.paymerchant.entity.MchPaymentMerchant;
import ai.neargo.shop.merchant.entity.MchStore;
import ai.neargo.shop.merchant.entity.MchQualification;
import ai.neargo.shop.merchant.violation.MchViolation;
import ai.neargo.shop.merchant.mapper.MerchantMappers.MchEntityMapper;
import ai.neargo.shop.merchant.paymerchant.CollectingMerchants;
import ai.neargo.shop.merchant.dictionary.DictionaryCatalog;
import ai.neargo.shop.merchant.violation.ViolationLedger;
import ai.neargo.shop.merchant.entity.MchServiceArea;
import ai.neargo.shop.merchant.service.MerchantGovernService;
import ai.neargo.shop.spi.platform.MerchantApplyQueryPort;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

@Service
public class MerchantGovernServiceImpl implements MerchantGovernService {
    private ai.neargo.shop.merchant.service.EntityRegistrationProjection registrationProjection;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    public void setRegistrationProjection(ai.neargo.shop.merchant.service.EntityRegistrationProjection projection){this.registrationProjection=projection;}

    private static final String ACTIVE = "ACTIVE";
    private static final String SUSPENDED = "SUSPENDED";
    private static final String FROZEN = "FROZEN";

    /**
     * 毁约次数上限：达到就不能再拿认证标。
     * 与 ops-web 的 {@code MAX_MERCHANT_BREACH} 同值 —— 两处都判是有意的：
     * 端上判是为了把按钮灰掉，后端判是防线。
     */
    private static final int MAX_BREACH = 3;

    /** 经营状态的合法迁移。封禁是处罚、冻结是风控，两者都只能先回到 ACTIVE。 */
    private static final Map<String, Set<String>> TRANSITIONS = Map.of(
            ACTIVE, Set.of(SUSPENDED, FROZEN),
            SUSPENDED, Set.of(ACTIVE),
            FROZEN, Set.of(ACTIVE));

    private final MchEntityMapper merchantMapper;
    /** 类目授权码一码一行（mch_category_license） */
    @org.springframework.beans.factory.annotation.Autowired
    private CategoryLicenseStore categoryLicenses;
    private final PayMerchantMirror payMirror;
    private final ai.neargo.shop.merchant.mapper.MerchantMappers.QualificationMapper qualificationMapper;
    /*
     * 扫码数在埋点域，惰性取：门店详情不该因为那个域没装配而整页 500 ——
     * 少一列是「少一列」，起不来是「这页没了」。（社区名用已注入的 communityNamePort。）
     */
    private final org.springframework.beans.factory.ObjectProvider<
            ai.neargo.shop.spi.marketing.StoreVisitQueryPort> visitQueryPort;
    private final CollectingMerchants collectingMerchants;
    private final ViolationLedger violations;
    private final MerchantApplyQueryPort applyPort;
    private final ObjectMapper json;
    /** 门槛码字典：商家侧「我传这张证能换来什么」靠它 */
    private final DictionaryCatalog dictionary;
    private final ai.neargo.shop.merchant.mapper.MerchantMappers.StoreAuditMapper storeAuditMapper;
    /** 通过审核时要把内容写回门面表 */
    private final ai.neargo.shop.merchant.mapper.MerchantMappers.MchStoreMapper storeProfileMapper;
    /** 覆盖项审核：裁决要落到这张表上（ADR-013 阶段三） */
    private final ai.neargo.shop.merchant.mapper.MerchantMappers.ServiceAreaMapper serviceAreaMapper;
    /** 待审覆盖项的展示名 —— 让运营对着「DISTRICT:330106」裁决等于让他去别处查一次 */
    private final ai.neargo.shop.spi.user.CommunityQueryPort communityNamePort;
    /**
     * 投影结果走可见性的唯一出口，别在治理侧另算一份。
     *
     * <p><b>延迟取（ObjectProvider）而不是直接注入</b>：{@code MerchantPortImpl} 本来就依赖
     * 这个治理服务，直接注入会绕成环 —— Spring 起不来，症状是整个上下文加载失败，
     * 一屏堆栈里真正的那句话在最底下。同 {@code MerchantStoreServiceImpl} 里的 storeShelfPort。
     */
    private final org.springframework.beans.factory.ObjectProvider<
            ai.neargo.shop.spi.user.MerchantQueryPort> merchantQueryPort;
    private final ai.neargo.shop.spi.platform.MasterDataPort masterDataPort;
    /** 自营结算敞口 —— 金额口径归结算域，商家域只负责「谁是无照的」 */
    private final ai.neargo.shop.spi.settle.SelfOperatedExposurePort exposurePort;
    /**
     * 门店强制下线要真的撤下货架（product 域的事，走 Port）—— 只改 status 是「处置完了还在卖」。
     *
     * <p><b>用 ObjectProvider 延迟解析而不是直接注入</b>：直接注入会形成构造期的环
     * （{@code MerchantPortImpl → 本类 → StoreShelfPort → MerchantGoodsService
     * → GoodsService → MerchantPortImpl}），整个上下文起不来。
     *
     * <p>不把撤货架挪到 Controller 去编排来绕开这个环：那样它就从
     * <b>处置的一部分</b>变成了「调用方记得调就调」的可选步骤，
     * 而漏掉一次的症状是「处置完了还在卖」—— 与压根没做一模一样，且没有任何报错。
     */
    private final org.springframework.beans.factory.ObjectProvider<ai.neargo.shop.spi.product.StoreShelfPort> shelfPort;

    public MerchantGovernServiceImpl(MchEntityMapper merchantMapper,
                                     CollectingMerchants collectingMerchants,
                                     ViolationLedger violations,
                                     MerchantApplyQueryPort applyPort,
                                     ai.neargo.shop.merchant.mapper.MerchantMappers.StoreAuditMapper storeAuditMapper,
                                     ai.neargo.shop.merchant.mapper.MerchantMappers.MchStoreMapper storeProfileMapper,
                                     ObjectMapper json,
            ai.neargo.shop.merchant.mapper.MerchantMappers.QualificationMapper qualificationMapper,
            ai.neargo.shop.merchant.mapper.MerchantMappers.ServiceAreaMapper serviceAreaMapper,
            ai.neargo.shop.spi.user.CommunityQueryPort communityNamePort,
            org.springframework.beans.factory.ObjectProvider<
                    ai.neargo.shop.spi.user.MerchantQueryPort> merchantQueryPort,
            ai.neargo.shop.spi.platform.MasterDataPort masterDataPort,
            ai.neargo.shop.spi.settle.SelfOperatedExposurePort exposurePort,
            org.springframework.beans.factory.ObjectProvider<ai.neargo.shop.spi.product.StoreShelfPort> shelfPort,
            DictionaryCatalog dictionary,
            org.springframework.beans.factory.ObjectProvider<
                    ai.neargo.shop.spi.marketing.StoreVisitQueryPort> visitQueryPort,
                    PayMerchantMirror payMirror) {
        this.payMirror = payMirror;
        this.visitQueryPort = visitQueryPort;
        this.dictionary = dictionary;
        this.serviceAreaMapper = serviceAreaMapper;
        this.communityNamePort = communityNamePort;
        this.merchantQueryPort = merchantQueryPort;
        this.masterDataPort = masterDataPort;
        this.exposurePort = exposurePort;
        this.shelfPort = shelfPort;
        this.qualificationMapper = qualificationMapper;
        this.merchantMapper = merchantMapper;
        this.collectingMerchants = collectingMerchants;
        this.violations = violations;
        this.applyPort = applyPort;
        this.json = json;
        this.storeAuditMapper = storeAuditMapper;
        this.storeProfileMapper = storeProfileMapper;
    }

    @Override
    public ai.neargo.shop.common.PageData<MerchantProfileVO> list(String status, String communityNo,
                                                                  String keyword, String tier,
                                                                  Boolean showArchived,
                                                                  long page, long size) {
        var w = Wrappers.<MchEntity>lambdaQuery();
        if (status != null && !status.isBlank()) {
            // 前端会把多个状态拼成逗号分隔（如「待审+审核中」并列取）。单值 eq 遇到 CSV
            // 会静默匹配零行 —— 运营看到空列表以为没商家。按需退化：单值走 eq，多值走 in。
            List<String> statuses = java.util.Arrays.stream(status.split(","))
                    .map(String::trim).filter(s -> !s.isBlank()).toList();
            if (statuses.size() == 1) {
                w.eq(MchEntity::getStatus, statuses.get(0));
            } else if (!statuses.isEmpty()) {
                w.in(MchEntity::getStatus, statuses);
            }
        }
        if (keyword != null && !keyword.isBlank()) {
            w.and(x -> x.like(MchEntity::getName, keyword).or().like(MchEntity::getEntityNo, keyword));
        }
        /*
         * ★ 默认滤掉已归档 —— 与券/活动/社区/运费模板同一条规矩（`.isNull(!showArchived, ...)`）。
         * 商家此前是唯一没做这一步的：归档完还留在列表里，运营会以为没归档成功。
         */
        w.isNull(!Boolean.TRUE.equals(showArchived), MchEntity::getArchivedAt);
        // 档位筛选：端上一直在发 tier，后端此前不接 —— 选了档位列表纹丝不动
        w.eq(tier != null && !tier.isBlank(), MchEntity::getTier, tier);
        w.orderByDesc(MchEntity::getId);

        /*
         * ★ **接数据域**（批②）：配了 merchant 域的运营只看得到那一家。
         * 没配的会话是 ALL（空 = 不限定），超管恒 ALL —— 存量账号零变化。
         */
        /*
         * 社区筛先换成商家号集合再交给 SQL，分页也在 SQL 里做，**只为当前页拼 VO**。
         * 此前把全部商家都拼一遍再在内存里切页：每家拼 VO 要 5 次查询，正式库 758 家 ≈ 3800 次，
         * 列表一次 6 秒多（v2 页面验证，2026-11-20）。
         */
        if (communityNo != null && !communityNo.isBlank()) {
            // 覆盖只在门店上：名下任一门店的基础覆盖面纳入了这个小区，就算这家商家覆盖它
            List<String> inCommunity = communityRows(communityNo).stream()
                    .map(ai.neargo.shop.merchant.entity.MchServiceArea::getEntityNo).distinct().toList();
            if (inCommunity.isEmpty()) {
                return ai.neargo.shop.common.PageData.of(List.of(), 0, page, size);
            }
            w.in(MchEntity::getEntityNo, inCommunity);
        }
        var result = merchantMapper.selectPage(
                com.baomidou.mybatisplus.extension.plugins.pagination.Page.of(PageBounds.page(page), size), w);
        var collecting = collectingOf(result.getRecords().stream().map(MchEntity::getEntityNo).toList());
        List<MerchantProfileVO> pageRows = result.getRecords().stream()
                .map(m -> toVO(m, settleReady(collecting, m.getEntityNo()))).toList();
        return ai.neargo.shop.common.PageData.of(pageRows, result.getTotal(), page, size);
    }

    @Override
    public MerchantProfileVO detail(String merchantNo) {
        return toVO(requireInScope(merchantNo));
    }

    /**
     * 读路径专用：**接数据域**（批②）。域外的商家号查不到 → NOT_FOUND，
     * <b>不是 403</b> —— 403 等于确认「这个商家确实存在」，那本身是一条信息，
     * 而商家号可枚举。
     *
     * <p>与 {@link #require} 分成两个方法而不是加一个 boolean 参数：
     * 参数化的话，下一个人在写路径上传错一次就把处置变成了静默失败。
     */
    private MchEntity requireInScope(String merchantNo) {
        MchEntity m = merchantMapper.selectOne(Wrappers.<MchEntity>lambdaQuery()
                .eq(MchEntity::getEntityNo, merchantNo).last("limit 1"));
        if (m == null) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        return m;
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public MerchantProfileVO setStatus(String merchantNo, String status, String remark, String operatorNo) {
        MchEntity m = require(merchantNo);
        if (!TRANSITIONS.getOrDefault(m.getStatus(), Set.of()).contains(status)) {
            throw BizException.of(ErrorCode.ORDER_STATE_ILLEGAL);
        }
        // 封禁与冻结都会让商家立刻停业，没有说明的话他只看到「店没了」
        if (!ACTIVE.equals(status) && (remark == null || remark.isBlank())) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        boolean wasActive = ACTIVE.equals(m.getStatus());
        m.setStatus(status);
        DataScopeContext.executeWithoutScope(() -> merchantMapper.updateById(m));
        // 冻结 / 封禁主体 → 名下营业的门店级联停业；解冻只恢复因主体冻结停的（O-D2-15，AC6）
        if (wasActive != ACTIVE.equals(status)) {
            cascadeEntityFrozen(merchantNo, !ACTIVE.equals(status));
        }
        return toVO(m);
    }

    /**
     * 主体冻结的门店级联（TDD-门店状态三维拆分 AC6）。
     *
     * <p>冻结：只压 {@code business_state=OPEN} 的店，原因记 {@code ENTITY_FROZEN}；
     * 解冻：只恢复 {@code pause_reason=ENTITY_FROZEN} 的 —— 运营单独停的店（OPS）不跟着开，
     * 不然解冻主体等于替运营撤销了另一件处置。
     */
    private void cascadeEntityFrozen(String entityNo, boolean frozen) {
        java.time.LocalDateTime now = java.time.LocalDateTime.now();
        DataScopeContext.executeWithoutScope(() -> frozen
                ? storeProfileMapper.update(null, Wrappers.<MchStore>lambdaUpdate()
                        .set(MchStore::getBusinessState, MchStore.PAUSED)
                        .set(MchStore::getPauseReason, MchStore.PAUSE_ENTITY_FROZEN)
                        .set(MchStore::getPausedAt, now)
                        .set(MchStore::getUpdatedAt, now)
                        .setSql("version = version + 1")
                        .eq(MchStore::getEntityNo, entityNo)
                        .eq(MchStore::getBusinessState, MchStore.OPEN)
                        .ne(MchStore::getStatus, MchStore.CLOSED))
                : storeProfileMapper.update(null, Wrappers.<MchStore>lambdaUpdate()
                        .set(MchStore::getBusinessState, MchStore.OPEN)
                        .set(MchStore::getPauseReason, null)
                        .set(MchStore::getPausedAt, null)
                        .set(MchStore::getUpdatedAt, now)
                        .setSql("version = version + 1")
                        .eq(MchStore::getEntityNo, entityNo)
                        .eq(MchStore::getBusinessState, MchStore.PAUSED)
                        .eq(MchStore::getPauseReason, MchStore.PAUSE_ENTITY_FROZEN)));
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public MerchantProfileVO setVerified(String merchantNo, boolean verified, String operatorNo) {
        MchEntity m = require(merchantNo);
        if (verified) {
            // 认证标是平台的背书 —— 挂在停业或正在毁约的商家身上，赔的是平台的信用
            if (!ACTIVE.equals(m.getStatus())) {
                throw BizException.of(ErrorCode.CONFLICT);
            }
            if (nz(m.getBreachCount()) >= MAX_BREACH) {
                throw BizException.of(ErrorCode.CONFLICT);
            }
        }
        m.setVerified(verified);
        DataScopeContext.executeWithoutScope(() -> merchantMapper.updateById(m));
        return toVO(m);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public long archive(String merchantNo) {
        java.time.LocalDateTime at = java.time.LocalDateTime.now();
        markArchived(require(merchantNo), at);
        return at.atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli();
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public void unarchive(String merchantNo) {
        markArchived(require(merchantNo), null);
    }

    /** 只动归档时间（null = 恢复）；版本照常加一 */
    private void markArchived(MchEntity m, java.time.LocalDateTime at) {
        DataScopeContext.executeWithoutScope(() -> merchantMapper.update(null, Wrappers.<MchEntity>lambdaUpdate()
                .set(MchEntity::getArchivedAt, at)
                .setSql("version = version + 1")
                .eq(MchEntity::getId, m.getId())));
    }

    @Override
    public List<ViolationVO> violations(String merchantNo, String type, String keyword) {
        /*
         * **不绕过**：这是运营端的全量处置队列（merchantNo 可空 = 全平台），
         * 正是数据域该起作用的地方。这一页上有商家名、门店名与处置理由 ——
         * 跨商家的经营信息，配了商家域的人不该看到别家的。
         *
         * `merchantNo` 参数照旧：它是运营主动筛某一家，与数据域是两回事。
         */
        List<MchViolation> rows = violations.list(merchantNo);
        return rows.stream().map(v -> new ViolationVO(v.getViolationNo(), v.getEntityNo(),
                nameOf(v.getEntityNo()), v.getStoreNo(), v.getType(), v.getAction(), v.getDetail(),
                v.getOperatorNo(), v.getAt() == null ? 0L : v.getAt()))
                .filter(v -> type == null || type.isBlank() || type.equals(v.type()))
                // 商家名不在违规表上，换好名字再比
                .filter(v -> Keywords.hit(keyword, v.violationNo(), v.merchantNo(), v.merchantName(), v.detail()))
                .toList();
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public ViolationVO recordViolation(String merchantNo, String storeNo, String type, String action,
                                       String detail, String operatorNo) {
        if (detail == null || detail.isBlank()) {
            // 没有事实的处置在申诉时站不住 —— 商家问「凭什么」，运营答不上来
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        boolean storeLevel = MchViolation.STORE_OFFLINE.equals(action);
        // 门店号与动作必须成对：门店级处置没有门店号，或主体级处置带着门店号，
        // 申诉时都说不清处置对象到底是谁
        if (storeLevel == (storeNo == null || storeNo.isBlank())) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        MchEntity m = require(merchantNo);
        MchStore store = storeLevel ? requireStoreOf(merchantNo, storeNo) : null;
        if (storeLevel && (MchStore.CLOSED.equals(store.getStatus())
                || store.getOfflineViolationNo() != null && !store.getOfflineViolationNo().isBlank())) {
            /*
             * 下线是独立的一维（TDD-门店状态三维拆分 AC4）：停用、停业、套餐只读的店照样能被下线，
             * 解除时只清这一列，别的维度原样还在 —— 不再有「恢复到什么状态」的问题。
             * 已下线的店不重复下线（一店只挂一条违规号）；已关店的店没有可处置的对象。
             */
            throw BizException.of(ErrorCode.ORDER_STATE_ILLEGAL);
        }

        MchViolation v = new MchViolation();
        v.setViolationNo(BizKey.next(BizKey.VIOLATION));
        v.setEntityNo(merchantNo);
        v.setStoreNo(storeLevel ? storeNo : null);
        v.setType(type);
        v.setAction(action);
        v.setDetail(detail.trim());
        v.setOperatorNo(operatorNo);
        v.setAt(System.currentTimeMillis());
        DataScopeContext.executeWithoutScope(() -> {
            violations.record(v);
            return null;
        });

        /*
         * 副作用是**处置的一部分**，不是可选项：
         * 只记录不执行的处置等于没处置，而商家那边什么都不会发生。
         */
        boolean changed = false;
        if (MchViolation.BREACH.equals(type)) {
            // 毁约次数在报价卡上公示（ADR-003）—— 它是给买家看的信用信号
            m.setBreachCount(nz(m.getBreachCount()) + 1);
            changed = true;
        }
        boolean entitySuspended = false;
        if (MchViolation.SUSPEND.equals(action) && ACTIVE.equals(m.getStatus())) {
            m.setStatus(SUSPENDED);
            changed = true;
            entitySuspended = true;
        }
        if (changed) {
            DataScopeContext.executeWithoutScope(() -> merchantMapper.updateById(m));
        }
        if (entitySuspended) {
            cascadeEntityFrozen(merchantNo, true);
        }
        if (storeLevel) {
            // 下线挂在这条违规上（AC4）：生命周期、营业都不动，解除只清这一列
            java.time.LocalDateTime now = java.time.LocalDateTime.now();
            DataScopeContext.executeWithoutScope(() -> storeProfileMapper.update(null, Wrappers.<MchStore>lambdaUpdate()
                    .set(MchStore::getOfflineViolationNo, v.getViolationNo())
                    .set(MchStore::getUpdatedAt, now)
                    .setSql("version = version + 1")
                    .eq(MchStore::getId, store.getId())));
            /*
             * 撤货架必须跟上（TDD D3）：停业的门店在查询时已经不算服务门店，
             * 但处置要留下「平台压下的」标记，解除时才能只恢复这一批 —— 那是店级货架上的事。
             */
            shelfPort.getObject().platformOffline(merchantNo, storeNo);
        }
        return new ViolationVO(v.getViolationNo(), merchantNo, m.getName(), v.getStoreNo(),
                type, action, v.getDetail(), operatorNo, v.getAt());
    }

    // ---------------------------------------------------------------- 门店档案（P-11.2.1）

    @Override
    public ai.neargo.shop.common.PageData<StoreGovernVO> searchStores(String merchantNo, String chainNo,
                                                                      StoreStateFilter status,
                                                                      String businessMode, String communityNo,
                                                                      String keyword,
                                                                      long page, long size) {
        /*
         * 连锁维（n_base 四域 WP7）：先取连锁生效中的成员门店号再筛。空集同下面社区维 —— 直接空页，
         * 不能让它落到 in() 上被整条丢掉。
         */
        var w = Wrappers.<MchStore>lambdaQuery();
        if (chainNo != null && !chainNo.isBlank()) {
            List<String> members = chainQueries.memberStoreNos(chainNo.trim());
            if (members.isEmpty()) {
                return ai.neargo.shop.common.PageData.of(List.of(), 0, page, size);
            }
            w.in(MchStore::getStoreNo, members);
        }
        /*
         * 社区维（P-11.2.1b）：覆盖关系挂在主体上，先把该社区的主体解出来再筛门店。
         *
         * **空集必须直接返回空页**，不能让它落到 `in()` 上 —— 空 IN 在 MyBatis-Plus
         * 里会被整条丢掉，表现是「筛了一个没有商家的社区，却列出全平台的店」，
         * 而这正是筛选最不该有的坏法：看起来筛了，其实全放行。
         */
        if (communityNo != null && !communityNo.isBlank()) {
            // 按门店自己的基础覆盖面筛（主体层不再有覆盖）
            var rows = communityRows(communityNo);
            if (merchantNo != null && !merchantNo.isBlank()) {
                rows = rows.stream().filter(r -> merchantNo.equals(r.getEntityNo())).toList();
            }
            List<String> storeNos = rows.stream().map(ai.neargo.shop.merchant.entity.MchServiceArea::getStoreNo).distinct().toList();
            if (storeNos.isEmpty()) {
                return ai.neargo.shop.common.PageData.of(List.of(), 0, page, size);
            }
            var w0 = w.in(MchStore::getStoreNo, storeNos);
            return searchStoresWith(w0, merchantNo, status, businessMode, keyword, page, size);
        }
        return searchStoresWith(w, merchantNo, status,
                businessMode, keyword, page, size);
    }

    private ai.neargo.shop.common.PageData<StoreGovernVO> searchStoresWith(
            com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<MchStore> w0,
            String merchantNo, StoreStateFilter state, String businessMode, String keyword,
            long page, long size) {
        StoreStateFilter f = state == null ? new StoreStateFilter(null, null, null, null) : state;
        var w = w0
                .eq(merchantNo != null && !merchantNo.isBlank(), MchStore::getEntityNo, merchantNo)
                // 三维各筛各的（09-API设计 §7）
                .eq(f.lifecycle() != null && !f.lifecycle().isBlank(), MchStore::getStatus, f.lifecycle())
                .eq(f.businessState() != null && !f.businessState().isBlank(), MchStore::getBusinessState, f.businessState())
                .isNotNull(Boolean.TRUE.equals(f.offline()), MchStore::getOfflineViolationNo)
                .isNull(Boolean.FALSE.equals(f.offline()), MchStore::getOfflineViolationNo)
                .eq(f.acceptingOrders() != null, MchStore::getAcceptingOrders, f.acceptingOrders())
                .eq(businessMode != null && !businessMode.isBlank(), MchStore::getBusinessMode, businessMode);
        if (keyword != null && !keyword.isBlank()) {
            // 门店代码也能直接搜（19 号方案 O1）：客服拿到员工报的 8 位码就能定位门店
            w.and(q -> q.like(MchStore::getName, keyword).or().eq(MchStore::getStoreNo, keyword)
                    .or().eq(MchStore::getLoginCode, keyword));
        }
        w.orderByDesc(MchStore::getId);
        // ★ 接数据域（批②）：商家域运营只看得到那一家的门店
        var p = storeProfileMapper.selectPage(
                com.baomidou.mybatisplus.extension.plugins.pagination.Page.of(page, size), w);

        // 商家名批量拼 —— 逐行 nameOf 是 N+1
        Set<String> entityNos = p.getRecords().stream().map(MchStore::getEntityNo)
                .collect(java.util.stream.Collectors.toSet());
        // 装饰性取名：entityNos 来自上面**已接数据域**的门店查询，再裁一次只会让名字变空
        Map<String, String> names = entityNos.isEmpty() ? Map.of()
                : merchantMapper.selectList(Wrappers.<MchEntity>lambdaQuery()
                                .in(MchEntity::getEntityNo, entityNos))
                        .stream().collect(java.util.stream.Collectors.toMap(
                                MchEntity::getEntityNo, MchEntity::getName, (a, b) -> a));

        // 连锁归属一页一次取（门店号来自上面已接数据域的查询），不逐行调端口
        Map<String, ai.neargo.shop.merchant.chain.OpsChainQueryService.StoreChainRef> chains =
                chainQueries.refsOf(p.getRecords().stream().map(MchStore::getStoreNo).toList());
        List<StoreGovernVO> rows = p.getRecords().stream()
                .map(s -> toStoreGovernVO(s, names.getOrDefault(s.getEntityNo(), s.getEntityNo()),
                        chains.get(s.getStoreNo())))
                .toList();
        return ai.neargo.shop.common.PageData.of(rows, p.getTotal(), page, size);
    }

    @Override
    public StoreDetailVO storeDetail(String storeNo) {
        MchStore s = requireStoreInScope(storeNo);
        StoreGovernVO base = toStoreGovernVO(s, nameOf(s.getEntityNo()));
        return new StoreDetailVO(base,
                coverageOf(s.getEntityNo()),
                pickupNamesOf(s.getStoreNo()),
                scanCount30dOf(s.getEntityNo(), s.getStoreNo()));
    }

    /** 投影样本给几条就够 —— 给全量只是把一屏塞满，运营要的是「展开对不对」 */
    private static final int REACHABLE_SAMPLE = 8;

    /**
     * 主体的经营范围明细 + 投影结果（P-11.2.1c）。挂在**主体**上，
     * 所以同主体的门店看到同一份 —— 这不是门店属性，界面上别写成「本店覆盖」。
     *
     * <p>⚠️ <b>这里原先读的是 {@code mch_entity_community}</b>，而那张表
     * 2026-09-04 查生产是 <b>0 行</b>（经营范围早就搬到了 {@code mch_service_area}，
     * 那儿有 5 条）。于是这一栏对**平台上每一家商家**都显示「没有覆盖社区」——
     * 一句关于所有人的假话，而且它长得完全正常：没有报错、没有空白，
     * 就是一行确定的「没有」。运营据此判断「这家商家还没配范围」，
     * 而他其实配了，只是配在另一张表里。
     *
     * <p>三块分开返回的理由见 {@link CoverageVO}。
     */
    private CoverageVO coverageOf(String entityNo) {
        /*
         * **不加 executeWithoutScope**：这是运营端按数据域看的覆盖，`mch_store_service_area`
         * 按主体登记了数据域，域外的商家本来就不该在这里看到。
         */
        List<MchServiceArea> areas = serviceAreaMapper.selectList(
                Wrappers.<MchServiceArea>lambdaQuery().eq(MchServiceArea::getEntityNo, entityNo)
                        // 覆盖看基础覆盖面：各方式的收窄拷贝与自提点不是覆盖范围
                        .eq(MchServiceArea::getChannel, MchServiceArea.BASE_CHANNEL)
                        .ne(MchServiceArea::getLevel, MchServiceArea.LEVEL_PICKUP_POINT));
        List<CoverageVO.AreaItem> includes = new java.util.ArrayList<>();
        List<CoverageVO.AreaItem> excludes = new java.util.ArrayList<>();
        /*
         * 经营范围门店级之后（V381），同一条范围在几家店各一行 —— 运营这页看的是「这家主体覆盖哪儿」，
         * 按 (方向, 层级, 编码) 去重，不然一个「深圳市」会因为四家店都框了而列四遍。
         */
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (MchServiceArea a : areas) {
            if (!seen.add(a.getMode() + "|" + a.getLevel() + "|" + a.getRefCode())) {
                continue;
            }
            var item = new CoverageVO.AreaItem(a.getLevel(), a.getRefCode(),
                    areaNameOf(a), a.getStatus());
            if (MchServiceArea.MODE_EXCLUDE.equals(a.getMode())) {
                excludes.add(item);
            } else {
                includes.add(item);
            }
        }
        /*
         * 投影走**可见性的唯一出口**，不在这儿另算一遍：
         * 另算的那份迟早与真实可见性分叉，而分叉之后运营看到的数字是对的、
         * 买家看到的商品是另一回事，没有任何报错能把这两件事连起来。
         */
        List<String> reachable = merchantQueryPort.getObject().reachableCommunities(entityNo);
        return new CoverageVO(includes, excludes, reachable.size(),
                reachable.stream().limit(REACHABLE_SAMPLE)
                        .map(no -> {
                            String name = communityNamePort.communityName(no);
                            // 取不到名就给号，**不返回空** —— 空会被读成「没有这一条」
                            return name == null || name.isBlank() ? no : name;
                        })
                        .toList());
    }

    /** 覆盖项的展示名。区划给整条路径：「浙江省 / 杭州市 / 西湖区」比光一个「西湖区」更不容易看错 */
    private String areaNameOf(MchServiceArea a) {
        String name = "COMMUNITY".equals(a.getLevel())
                ? communityNamePort.communityName(a.getRefCode())
                : masterDataPort.regionPathName(a.getRefCode());
        return name == null || name.isBlank() ? a.getRefCode() : name;
    }

    /** 这家店挂靠的取货点名。空 = 没挂，不是没查到。 */
    private List<String> pickupNamesOf(String storeNo) {
        List<String> nos = serviceAreaMapper.selectList(
                        Wrappers.<ai.neargo.shop.merchant.entity.MchServiceArea>lambdaQuery()
                                .eq(ai.neargo.shop.merchant.entity.MchServiceArea::getStoreNo, storeNo)
                                .eq(ai.neargo.shop.merchant.entity.MchServiceArea::getLevel, ai.neargo.shop.merchant.entity.MchServiceArea.LEVEL_PICKUP_POINT))
                .stream().map(ai.neargo.shop.merchant.entity.MchServiceArea::getRefCode).distinct().toList();
        if (nos.isEmpty()) {
            return List.of();
        }
        Map<String, String> names = communityNamePort.pickupNames(nos);
        return nos.stream().map(no -> names.getOrDefault(no, no)).toList();
    }

    /**
     * 近 30 天扫码次数。**走获客看板同一个数据源**，不另算一份 ——
     * 两处各算一遍的话，门店档案与获客看板会给出两个不一样的扫码数，
     * 而两个看起来都是对的。
     */
    private long scanCount30dOf(String entityNo, String storeNo) {
        var port = visitQueryPort.getIfAvailable();
        if (port == null) {
            return 0L;
        }
        long to = System.currentTimeMillis();
        long from = to - 30L * 24 * 3600 * 1000;
        var counts = port.scanCountsByStore(List.of(entityNo), List.of(storeNo), from, to);
        long own = counts.byStore().getOrDefault(storeNo, 0L);
        // 历史行（store_no 为空）并入默认店，与店铺码页/获客看板同一口径
        if (Boolean.TRUE.equals(storeIsDefault(storeNo))) {
            own += counts.legacyByEntity().getOrDefault(entityNo, 0L);
        }
        return own;
    }

    private Boolean storeIsDefault(String storeNo) {
        MchStore s = storeProfileMapper.selectOne(Wrappers.<MchStore>lambdaQuery()
                .eq(MchStore::getStoreNo, storeNo).last("limit 1"));
        return s == null ? Boolean.FALSE : s.getIsDefault();
    }

    /**
     * 读路径专用：**接数据域**（批②）。域外的门店号查不到 → NOT_FOUND，不是 403 ——
     * 门店号可枚举，403 等于确认它存在。写路径见 {@link #requireStore}。
     */
    private MchStore requireStoreInScope(String storeNo) {
        MchStore s = storeProfileMapper.selectOne(Wrappers.<MchStore>lambdaQuery()
                .eq(MchStore::getStoreNo, storeNo).last("limit 1"));
        if (s == null) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        return s;
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public StoreGovernVO restoreStore(String storeNo, String operatorNo) {
        MchStore s = requireStore(storeNo);
        if (s.getOfflineViolationNo() == null || s.getOfflineViolationNo().isBlank()) {
            // 只有平台压下去的才由平台解除；没下线的店「解除」没有意义
            throw BizException.of(ErrorCode.ORDER_STATE_ILLEGAL);
        }
        // 只清下线这一维（AC4）：生命周期、营业、套餐只读原样保留
        java.time.LocalDateTime now = java.time.LocalDateTime.now();
        DataScopeContext.executeWithoutScope(() -> storeProfileMapper.update(null, Wrappers.<MchStore>lambdaUpdate()
                .set(MchStore::getOfflineViolationNo, null)
                .set(MchStore::getUpdatedAt, now)
                .setSql("version = version + 1")
                .eq(MchStore::getId, s.getId())));
        // 只回带 platform_suspended 标记的行 —— 商家在处置期间自己下架的不动
        shelfPort.getObject().platformRestore(s.getEntityNo(), storeNo);
        return toStoreGovernVO(requireStore(storeNo), nameOf(s.getEntityNo()));
    }

    /** 关店前置检查用：未完成订单与售后（交易域，延迟取 —— 理由同 shelfPort） */
    private org.springframework.beans.factory.ObjectProvider<ai.neargo.shop.spi.trade.OpenOrderPort> openOrders;

    @org.springframework.beans.factory.annotation.Autowired
    public void setOpenOrders(
            org.springframework.beans.factory.ObjectProvider<ai.neargo.shop.spi.trade.OpenOrderPort> openOrders) {
        this.openOrders = openOrders;
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public StoreGovernVO setBusinessState(String storeNo, String state, String reason, String operatorNo) {
        if (!MchStore.OPEN.equals(state) && !MchStore.PAUSED.equals(state)) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        if (reason == null || reason.isBlank()) {
            // 停业与恢复都改「能不能卖」：没有原因的处置在申诉时站不住（AC3）
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        MchStore s = requireStore(storeNo);
        if (MchStore.CLOSED.equals(s.getStatus())) {
            throw BizException.of(ErrorCode.ORDER_STATE_ILLEGAL);
        }
        boolean paused = MchStore.PAUSED.equals(s.getBusinessState());
        if (MchStore.PAUSED.equals(state) == paused) {
            return toStoreGovernVO(s, nameOf(s.getEntityNo()));   // 已经是这个状态：幂等
        }
        if (MchStore.OPEN.equals(state) && MchStore.PAUSE_ENTITY_FROZEN.equals(s.getPauseReason())) {
            // 主体冻结停的店跟着主体解冻恢复；单店恢复等于绕过了主体处置
            throw BizException.of(ErrorCode.ORDER_STATE_ILLEGAL);
        }
        java.time.LocalDateTime now = java.time.LocalDateTime.now();
        boolean pause = MchStore.PAUSED.equals(state);
        DataScopeContext.executeWithoutScope(() -> storeProfileMapper.update(null, Wrappers.<MchStore>lambdaUpdate()
                .set(MchStore::getBusinessState, state)
                .set(MchStore::getPauseReason, pause ? MchStore.PAUSE_OPS : null)
                .set(MchStore::getPausedAt, pause ? now : null)
                .set(MchStore::getUpdatedAt, now)
                .setSql("version = version + 1")
                .eq(MchStore::getId, s.getId())));
        return toStoreGovernVO(requireStore(storeNo), nameOf(s.getEntityNo()));
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public StoreGovernVO closeStore(String storeNo, String reason, String operatorNo) {
        MchStore s = requireStore(storeNo);
        if (MchStore.CLOSED.equals(s.getStatus())) {
            return toStoreGovernVO(s, nameOf(s.getEntityNo()));   // 终态：重复关幂等
        }
        if (Boolean.TRUE.equals(s.getIsDefault())) {
            // 默认店是「这个主体的店在哪」的答案：先把默认标转给别家，再关
            throw BizException.of(ErrorCode.ORDER_STATE_ILLEGAL);
        }
        /*
         * 前置检查（AC5）：未完成订单、未完成售后。未结资金暂无按门店的端口（结算按主体出账），
         * 见 TDD-门店状态三维拆分 §6 遗留项；关店只停这一家，主体的结算照常走。
         */
        var port = openOrders == null ? null : openOrders.getIfAvailable();
        if (port == null) {
            // 查不了就不关：终态动作不能在「不知道有没有单」的时候做
            throw BizException.of(ErrorCode.CHECKOUT_DEPENDENCY_UNAVAILABLE);
        }
        List<CloseBlocker> blockers = new java.util.ArrayList<>();
        long open = port.countOpenByStore(storeNo);
        if (open > 0) blockers.add(new CloseBlocker("OPEN_ORDERS", open));
        long afterSales = port.countOpenAfterSalesByStore(storeNo);
        if (afterSales > 0) blockers.add(new CloseBlocker("OPEN_AFTER_SALES", afterSales));
        if (!blockers.isEmpty()) {
            throw new ai.neargo.shop.common.BizDetailedException(ErrorCode.STORE_CLOSE_BLOCKED,
                    Map.of("blockers", blockers.stream()
                            .map(b -> Map.<String, Object>of("type", b.type(), "count", b.count())).toList()));
        }
        java.time.LocalDateTime now = java.time.LocalDateTime.now();
        DataScopeContext.executeWithoutScope(() -> storeProfileMapper.update(null, Wrappers.<MchStore>lambdaUpdate()
                .set(MchStore::getStatus, MchStore.CLOSED)
                .set(MchStore::getUpdatedAt, now)
                .setSql("version = version + 1")
                .eq(MchStore::getId, s.getId())
                .ne(MchStore::getStatus, MchStore.CLOSED)));
        return toStoreGovernVO(requireStore(storeNo), nameOf(s.getEntityNo()));
    }

    // ---------------------------------------------------------------- 进件看板（运营端·只读）

    @Override
    public ai.neargo.shop.common.PageData<OnboardingRowVO> onboardingBoard(String status, String payChannel,
                                                                            String keyword, long page, long size) {
        List<String> statuses = status == null || status.isBlank() ? List.of()
                // 与商家列表同一口径：前端可能传逗号分隔多态（如「审核中+被拒」并列取）
                : java.util.Arrays.stream(status.split(",")).map(String::trim).filter(s -> !s.isBlank()).toList();
        // 关键词按店名匹配时，主体号在另一张表 —— 先把名字命中的主体号捞出来，再并进 or
        Set<String> nameMatch = (keyword == null || keyword.isBlank()) ? Set.of()
                : merchantMapper.selectList(
                        Wrappers.<MchEntity>lambdaQuery().like(MchEntity::getName, keyword))
                .stream().map(MchEntity::getEntityNo).collect(java.util.stream.Collectors.toSet());
        /*
         * ★ **接数据域**（与本类的 list() 同一口径）：配了「只看某商家」的运营，
         * 就该只看到那一家的进件。第一版这里解了域、理由写的是「跨主体只读」——
         * 那等于让被限定的运营看到全平台的收款开户状态，而且不报错。
         */
        var p = collectingMerchants.pageForOps(statuses, payChannel, keyword, nameMatch, page, size);

        long now = System.currentTimeMillis();
        Set<String> entityNos = p.getRecords().stream().map(MchPaymentMerchant::getEntityNo)
                .collect(java.util.stream.Collectors.toSet());
        Map<String, String> names = entityNos.isEmpty() ? Map.of()
                : merchantMapper.selectList(
                        Wrappers.<MchEntity>lambdaQuery().in(MchEntity::getEntityNo, entityNos))
                .stream().collect(java.util.stream.Collectors.toMap(
                        MchEntity::getEntityNo, MchEntity::getName, (a, b) -> a));

        List<OnboardingRowVO> rows = p.getRecords().stream().map(m -> new OnboardingRowVO(
                m.getEntityNo(), names.getOrDefault(m.getEntityNo(), m.getEntityNo()),
                m.getStoreNo(), m.getPayChannel(), m.getApplyStatus(), m.getRejectReason(),
                m.getSettleAccountType(), m.getSettleAccountMasked(),
                m.getSubMchid(), m.getPayMerchantNo(), m.getAppliedAt(),
                m.getAppliedAt() == null ? null : now - m.getAppliedAt(),
                MchPaymentMerchant.ACTIVE.equals(m.getApplyStatus()))).toList();
        return ai.neargo.shop.common.PageData.of(rows, p.getTotal(), page, size);
    }

    /** 连锁服务（只读）：门店列表的连锁筛选与 {@code chain} 块。setter 注入，构造器签名不动 */
    private ai.neargo.shop.merchant.chain.OpsChainQueryService chainQueries;

    @org.springframework.beans.factory.annotation.Autowired
    public void setChainQueries(ai.neargo.shop.merchant.chain.OpsChainQueryService chainQueries) {
        this.chainQueries = chainQueries;
    }

    private StoreGovernVO toStoreGovernVO(MchStore s, String merchantName) {
        return toStoreGovernVO(s, merchantName, chainQueries.refsOf(List.of(s.getStoreNo())).get(s.getStoreNo()));
    }

    private StoreGovernVO toStoreGovernVO(MchStore s, String merchantName,
                                          ai.neargo.shop.merchant.chain.OpsChainQueryService.StoreChainRef chain) {
        return new StoreGovernVO(s.getStoreNo(), s.getName(), s.getAddress(),
                s.getEntityNo(), merchantName,
                Boolean.TRUE.equals(s.getIsDefault()), s.getStatus(), s.getBusinessMode(),
                s.getPayMerchantNo(), s.getAnnouncement(), s.getOpenHours(),
                s.getDeliveryRadiusM(), s.getDeliveryMinOrderMinor(),
                s.getDeliveryFeeMinor(), s.getDeliveryFreeThresholdMinor(),
                // 评分就在这一行上（V155 已由 recomputeRating 维护），不额外查
                s.getRating(), s.getRatingCount(),
                s.state(), s.getOfflineViolationNo(),
                s.getPausedAt() == null ? null
                        : s.getPausedAt().atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli(),
                chain, s.getLoginCode());
    }

    private MchStore requireStore(String storeNo) {
        /*
         * **不接数据域**（T2）：解除强制下线、门店级处置都走这里。
         * 接了之后「处置一家域外的店」会变成静默 NOT_FOUND —— 比明确拒绝更坏。
         * 读路径走 {@link #requireStoreInScope}。
         */
        MchStore s = DataScopeContext.executeWithoutScope(() ->
                storeProfileMapper.selectOne(Wrappers.<MchStore>lambdaQuery()
                        .eq(MchStore::getStoreNo, storeNo).last("limit 1")));
        if (s == null) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        return s;
    }

    private MchStore requireStoreOf(String merchantNo, String storeNo) {
        MchStore s = requireStore(storeNo);
        if (!merchantNo.equals(s.getEntityNo())) {
            // 门店不归这个主体：按 404 处理，别的主体有没有这家店不该被探知
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        return s;
    }

    // ───────────────────────────────────────────────────────────────────

    private MchEntity require(String merchantNo) {
        /*
         * **不接数据域**（T2）：这个方法同时被封禁/授标/记违规等写路径调用，
         * 接了之后「处置一家不在自己域内的商家」会变成静默的 NOT_FOUND ——
         * 而静默失败比明确拒绝更坏。读路径走 {@link #requireInScope}。
         */
        MchEntity m = DataScopeContext.executeWithoutScope(() ->
                merchantMapper.selectOne(Wrappers.<MchEntity>lambdaQuery()
                        .eq(MchEntity::getEntityNo, merchantNo).last("limit 1")));
        if (m == null) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        return m;
    }

    private String nameOf(String entityNo) {
        MchEntity m = DataScopeContext.executeWithoutScope(() ->
                merchantMapper.selectOne(Wrappers.<MchEntity>lambdaQuery()
                        .eq(MchEntity::getEntityNo, entityNo).last("limit 1")));
        return m == null ? entityNo : m.getName();
    }

    /** 基础覆盖面上纳入了这个小区的范围行（各门店） */
    private List<ai.neargo.shop.merchant.entity.MchServiceArea> communityRows(String communityNo) {
        return serviceAreaMapper.selectList(
                Wrappers.<ai.neargo.shop.merchant.entity.MchServiceArea>lambdaQuery()
                        .select(ai.neargo.shop.merchant.entity.MchServiceArea::getEntityNo, ai.neargo.shop.merchant.entity.MchServiceArea::getStoreNo)
                        .eq(ai.neargo.shop.merchant.entity.MchServiceArea::getChannel, ai.neargo.shop.merchant.entity.MchServiceArea.BASE_CHANNEL)
                        .eq(ai.neargo.shop.merchant.entity.MchServiceArea::getLevel, ai.neargo.shop.merchant.entity.MchServiceArea.LEVEL_COMMUNITY)
                        .eq(ai.neargo.shop.merchant.entity.MchServiceArea::getRefCode, communityNo)
                        .eq(ai.neargo.shop.merchant.entity.MchServiceArea::getMode, ai.neargo.shop.merchant.entity.MchServiceArea.MODE_INCLUDE)
                        .isNotNull(ai.neargo.shop.merchant.entity.MchServiceArea::getStoreNo));
    }

    /** 一批主体在支付服务的可收款账户；查不到的主体不在结果里 */
    private Map<String, List<MchPaymentMerchant>> collectingOf(List<String> entityNos) {
        return entityNos.isEmpty() ? Map.of()
                : DataScopeContext.executeWithoutScope(() -> collectingMerchants.activeOf(entityNos));
    }

    /** 能不能收钱；{@code null} = 支付服务此刻查不到，不能说成「没有」 */
    private static Boolean settleReady(Map<String, List<MchPaymentMerchant>> collecting, String entityNo) {
        var rows = collecting.get(entityNo);
        return rows == null ? null : !rows.isEmpty();
    }

    private MerchantProfileVO toVO(MchEntity m) {
        return toVO(m, settleReady(collectingOf(List.of(m.getEntityNo())), m.getEntityNo()));
    }

    private MerchantProfileVO toVO(MchEntity m, Boolean settleReady) {
        // 名下各门店基础覆盖面纳入的小区（主体层不再有覆盖）
        List<String> communities = DataScopeContext.executeWithoutScope(() -> serviceAreaMapper.selectList(
                        Wrappers.<ai.neargo.shop.merchant.entity.MchServiceArea>lambdaQuery()
                                .eq(ai.neargo.shop.merchant.entity.MchServiceArea::getEntityNo, m.getEntityNo())
                                .eq(ai.neargo.shop.merchant.entity.MchServiceArea::getChannel, ai.neargo.shop.merchant.entity.MchServiceArea.BASE_CHANNEL)
                                .eq(ai.neargo.shop.merchant.entity.MchServiceArea::getLevel, ai.neargo.shop.merchant.entity.MchServiceArea.LEVEL_COMMUNITY)
                                .eq(ai.neargo.shop.merchant.entity.MchServiceArea::getMode, ai.neargo.shop.merchant.entity.MchServiceArea.MODE_INCLUDE)
                                .orderByAsc(ai.neargo.shop.merchant.entity.MchServiceArea::getId)))
                .stream().map(ai.neargo.shop.merchant.entity.MchServiceArea::getRefCode).distinct().toList();

        // 只取仍然有效的：过期/吊销的资质拿来比对授权，等于让已经失效的证继续开门
        List<String> quals = DataScopeContext.executeWithoutScope(() ->
                        qualificationMapper.selectList(Wrappers.<MchQualification>lambdaQuery()
                                .eq(MchQualification::getEntityNo, m.getEntityNo())
                                .eq(MchQualification::getStatus, MchQualification.VALID)))
                .stream().map(MchQualification::getQualName).filter(Objects::nonNull).toList();

        var contact = applyPort.latestOf(m.getEntityNo());
        return new MerchantProfileVO(m.getEntityNo(), m.getName(), m.getTier(), m.getStatus(),
                communities,
                contact.map(MerchantApplyQueryPort.ApplyContact::contactName).orElse(null),
                contact.map(MerchantApplyQueryPort.ApplyContact::contactPhone).orElse(null),
                categoryLicenses.codes(m.getEntityNo()),
                Boolean.TRUE.equals(m.getVerified()), nz(m.getBreachCount()), settleReady,
                m.getJoinedAt() == null ? 0L : m.getJoinedAt(),
                contact.map(MerchantApplyQueryPort.ApplyContact::rejectReason).orElse(null),
                contact.map(MerchantApplyQueryPort.ApplyContact::asPickupPoint).orElse(false),
                /*
                 * ★ 真给归档时间。此前这里写死 null，注释说「归档用状态表达，没有独立的归档位」——
                 * 而 mch_entity **有** archived_at，归档一直在写它
                 * （{@link #archive}，平台句柄下）。恒 null 的后果是：归档写进去了，
                 * 而运营端「恢复」按钮永不出现、归档商家继续留在默认列表 ——
                 * 点了归档什么都没发生，且不报错。
                 */
                m.getArchivedAt() == null ? null : ai.neargo.shop.common.IsoTime.toIso(m.getArchivedAt()),
                // 准入档位完全由它决定 —— 看得到结果看不到原因，只会引出一通电话
                m.getLegalForm(),
                quals,
                m.getFundsMode() == null || m.getFundsMode().isBlank()
                        ? ai.neargo.shop.spi.user.MerchantQueryPort.FUNDS_AGGREGATED
                        : m.getFundsMode(),
                Integer.valueOf(1).equals(m.getIsAgriProducer()),
                Integer.valueOf(1).equals(m.getSelfOperated()));
    }

    private List<String> readList(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        try {
            return json.readValue(raw, new TypeReference<List<String>>() {
            });
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }

    // ---------------------------------------------------------------- 门店经营模式（F-6 后续）

    @Override
    @org.springframework.transaction.annotation.Transactional
    public StoreModeVO setBusinessMode(String storeNo, String mode, String operatorNo) {
        if (!MchStore.SELF_OPERATED.equals(mode) && !MchStore.THIRD_PARTY.equals(mode)) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        MchStore store = storeProfileMapper.selectOne(Wrappers.<MchStore>lambdaQuery()
                .eq(MchStore::getStoreNo, storeNo).last("LIMIT 1"));
        if (store == null) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }

        String payMerchantNo = activePayMerchantNo(store);
        /*
         * 第三方模式的硬前提：钱直接进商家账户，那个账户得存在。
         *
         * 不校验的后果不是报错，而是**静默欠款**：订单照常成交、账单照常生成，
         * 只是 payMerchantNo 为空，钱卡在平台侧下不去。等发现时已经积了一批单。
         * 自营不需要这一条 —— 自营的钱本来就先进平台。
         */
        if (MchStore.THIRD_PARTY.equals(mode) && payMerchantNo == null) {
            throw BizException.of(ErrorCode.PAY_MERCHANT_REQUIRED);
        }

        store.setBusinessMode(mode);
        store.setUpdatedBy(operatorNo);
        storeProfileMapper.updateById(store);

        // 不回改历史账单，也不需要：stl_bill.business_mode 在生成时已落快照。
        // 审计留痕在 controller 记（与本域其它运营动作一致）——「这家店什么时候
        // 从自营切成第三方的」是日后对账争议里第一个会被问到的问题。
        return new StoreModeVO(store.getStoreNo(), store.getName(), store.getEntityNo(),
                mode, payMerchantNo);
    }

    @Override
    public List<StoreModeVO> storeModes(String merchantNo) {
        return storeProfileMapper.selectList(Wrappers.<MchStore>lambdaQuery()
                        .eq(MchStore::getEntityNo, merchantNo))
                .stream()
                .map(st -> new StoreModeVO(st.getStoreNo(), st.getName(), st.getEntityNo(),
                        st.getBusinessMode(), activePayMerchantNo(st)))
                .toList();
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public MerchantProfileVO setFundsMode(String merchantNo, String mode, String operatorNo) {
        if (!ai.neargo.shop.spi.user.MerchantQueryPort.FUNDS_AGGREGATED.equals(mode)
                && !ai.neargo.shop.spi.user.MerchantQueryPort.FUNDS_DIRECT.equals(mode)) {
            // 枚举只有两个值，第三个只可能是笔误 —— 静默存下会让这家店走进一条不存在的路径
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        MchEntity m = require(merchantNo);

        /*
         * 无照主体不得走归集：平台是销售主体、按全额确认收入，
         * 而他开不出进项票 —— 那笔支出**不得在企业所得税前扣除**，走一单亏一单。
         *
         * 农业生产者例外：平台可自开农产品收购发票，成本有合法凭证。
         */
        boolean unlicensed = !masterDataPort.needLicense(m.getLegalForm());
        boolean agri = Integer.valueOf(1).equals(m.getIsAgriProducer());
        if (ai.neargo.shop.spi.user.MerchantQueryPort.FUNDS_AGGREGATED.equals(mode)
                && unlicensed && !agri) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        m.setFundsMode(mode);
        payMirror.changed(merchantNo); // 收款商户双写（I4 S4）：提交后同步新表
        DataScopeContext.executeWithoutScope(() -> merchantMapper.updateById(m));
        return toVO(m);
    }

    @Override
    public List<ModeRiskVO> modeRiskStores() {
        // 全量主体只有几百量级，一次捞出来在内存里筛 ——
        // 「哪一档免执照」由注册表决定，SQL 里写不出这个条件
        // ★ 接数据域（批②）：这是主查询 —— 商家域运营的风险清单只该有那一家
        List<MchEntity> all = merchantMapper.selectList(Wrappers.<MchEntity>lambdaQuery());
        Map<String, MchEntity> candidates = new java.util.HashMap<>();
        for (MchEntity m : all) {
            /*
             * **平台自营主体不进这张表。**它本来就该是自营 —— 列出来等于让运营
             * 把平台自己的店切成第三方，那才是错的（V329：self_operated 是第三根轴）。
             */
            if (Integer.valueOf(1).equals(m.getSelfOperated())) {
                continue;
            }
            candidates.put(m.getEntityNo(), m);
        }
        if (candidates.isEmpty()) {
            return List.of();
        }

        // 同上接数据域。两处都接才一致 —— 只接一处会得到「主体裁了、门店没裁」
        List<MchStore> selfOperated = storeProfileMapper.selectList(
                Wrappers.<MchStore>lambdaQuery()
                        .eq(MchStore::getBusinessMode, MchStore.SELF_OPERATED)
                        .in(MchStore::getEntityNo, candidates.keySet()));
        if (selfOperated.isEmpty()) {
            return List.of();
        }

        var exposure = exposurePort.selfOperatedExposure(
                selfOperated.stream().map(MchStore::getEntityNo).distinct().toList());

        // 有照主体才需要看收款号；一次批量问完，不逐店问
        List<String> licensed = selfOperated.stream().map(MchStore::getEntityNo).distinct()
                .filter(no -> masterDataPort.needLicense(candidates.get(no).getLegalForm())).toList();
        var collecting = collectingOf(licensed);
        if (!collecting.keySet().containsAll(licensed)) {
            // 查不到就当成「没有收款号」会把该处理的店从清单里抹掉
            throw BizException.of(ErrorCode.PAY_STANDALONE_UNAVAILABLE, "收款账户查询");
        }

        return selfOperated.stream()
                .map(st -> {
                    MchEntity m = candidates.get(st.getEntityNo());
                    String riskType = riskTypeOf(m, st, collecting);
                    if (riskType == null) {
                        return null;
                    }
                    // 缺省成 0 而不是跳过：**「有这家店但还没成交」也是要显示的一行** ——
                    // 它是即将发生的敞口，正好是最该在成交前处理掉的那些
                    var e = exposure.getOrDefault(st.getEntityNo(),
                            new ai.neargo.shop.spi.settle.SelfOperatedExposurePort.Exposure(0, 0));
                    return new ModeRiskVO(m.getEntityNo(), m.getName(), m.getLegalForm(),
                            st.getStoreNo(), st.getName(), st.getBusinessMode(),
                            e.billCount(), e.amountMinor(), riskType);
                })
                .filter(java.util.Objects::nonNull)
                // 敞口大的排前面 —— 这份清单的用途就是决定先处理谁
                .sorted(java.util.Comparator.comparingLong(ModeRiskVO::settledMinor).reversed())
                .toList();
    }

    /**
     * 这家自营门店属于哪一档风险，{@code null} = 不进清单
     *（TDD-门店经营模式与结算口径 §7）。
     */
    private String riskTypeOf(MchEntity entity, MchStore store,
                              Map<String, List<MchPaymentMerchant>> collecting) {
        if (!masterDataPort.needLicense(entity.getLegalForm())) {
            return UNLICENSED_SELF_OPERATED;   // 税那一档，与本次改动之前逐字一致
        }
        /*
         * 有照主体 + 自营门店：本该走第三方（佣金率 + 分账）。
         *
         * <p>**没有可用收款号的不列** —— 那种店切成第三方会被 setBusinessMode 的硬前提
         * 当场拒掉（PAY_MERCHANT_REQUIRED），列出来运营也处理不了，只会把清单稀释成噪声。
         * 等它进件拿到收款号，自然就出现在这张表上。
         */
        return CollectingMerchants.usableBy(collecting.getOrDefault(entity.getEntityNo(), List.of()), store.getStoreNo())
                .isEmpty() ? null : MODE_NOT_SET;
    }

    /** 无照主体 + 自营门店：税前扣除那一档 */
    private static final String UNLICENSED_SELF_OPERATED = "UNLICENSED_SELF_OPERATED";
    /** 有照主体 + 自营门店 + 有可用收款号：结算口径那一档，运营切一下就好 */
    private static final String MODE_NOT_SET = "MODE_NOT_SET";

    /**
     * 该店实际可用的收款号：优先本店专属号，回落到主体默认号。
     *
     * <p>回落这一步不能省 —— 不配店号就是「合并结算，走主体号」，
     * 那是正常形态而不是缺失（见 {@code MerchantPaymentService.openForStore}）。
     * 只查店号会把所有合并结算的门店误判成「没有收款账户」。
     */
    private String activePayMerchantNo(MchStore store) {
        // 带上主体：门店换了主体后，旧主体为这家店开的号不再是它的（F02 · Review R26）
        return collectingMerchants.activePayMerchantNoForStore(store.getEntityNo(), store.getStoreNo()).orElse(null);
    }

    // ---------------------------------------------------------------- 门面内容审核（P-10.1）

    @Override
    public List<StoreAuditVO> storeAudits(String status, String kind, String keyword) {
        var w = Wrappers.<ai.neargo.shop.merchant.entity.MchStoreAudit>lambdaQuery();
        if (status != null && !status.isBlank()) {
            w.eq(ai.neargo.shop.merchant.entity.MchStoreAudit::getStatus, status);
        }
        // 内容类型：BANNER / NOTICE / SERVICE_AREA
        w.eq(kind != null && !kind.isBlank(),
                ai.neargo.shop.merchant.entity.MchStoreAudit::getKind, kind);
        if (keyword != null && !keyword.isBlank()) {
            // 单号与内容都能搜：运营手上常常只有一句被投诉的原文
            w.and(x -> x.like(ai.neargo.shop.merchant.entity.MchStoreAudit::getAuditNo, keyword)
                    .or().like(ai.neargo.shop.merchant.entity.MchStoreAudit::getContent, keyword)
                    .or().like(ai.neargo.shop.merchant.entity.MchStoreAudit::getEntityNo, keyword));
        }
        w.orderByDesc(ai.neargo.shop.merchant.entity.MchStoreAudit::getId);
        return DataScopeContext.executeWithoutScope(() -> storeAuditMapper.selectList(w))
                .stream().map(this::toAuditVO).toList();
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public StoreAuditVO decideStoreAudit(String auditNo, boolean pass, String reason, String operatorNo) {
        if (!pass && (reason == null || reason.isBlank())) {
            // 驳回原因原样出现在商家 B 端 —— 不写的话商家不知道该改什么，只会原样再提一次
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        var a = DataScopeContext.executeWithoutScope(() ->
                storeAuditMapper.selectOne(Wrappers.<ai.neargo.shop.merchant.entity.MchStoreAudit>lambdaQuery()
                        .eq(ai.neargo.shop.merchant.entity.MchStoreAudit::getAuditNo, auditNo)
                        .last("limit 1")));
        if (a == null) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        // 裁完就是终态：再裁一次意味着同一条公告有两个结论
        if (!ai.neargo.shop.merchant.entity.MchStoreAudit.PENDING.equals(a.getStatus())) {
            throw BizException.of(ErrorCode.CONFLICT);
        }

        a.setStatus(pass ? ai.neargo.shop.merchant.entity.MchStoreAudit.PASSED
                : ai.neargo.shop.merchant.entity.MchStoreAudit.REJECTED);
        a.setReason(pass ? null : reason.trim());
        a.setDecidedAt(System.currentTimeMillis());
        a.setDecidedBy(operatorNo);
        DataScopeContext.executeWithoutScope(() -> storeAuditMapper.updateById(a));

        if (ai.neargo.shop.merchant.entity.MchStoreAudit.SERVICE_AREA.equals(a.getKind())) {
            decideServiceArea(a.getRefNo(), pass);
        }
        if (pass && ai.neargo.shop.merchant.entity.MchStoreAudit.NOTICE.equals(a.getKind())) {
            /*
             * 通过之后内容**这时才真正生效**。
             * 提交时不写门面表是有意的：命中期间店铺页保留旧公告 ——
             * 清空的话页面会突然变白，店主以为自己改坏了，只会反复再改一遍。
             *
             * ★ 写回哪一家、写回什么有效期，都按单子上记的来（V214）。
             * 此前这里取的是这个商户的第一家店、且只写正文：
             * 多店商家的「南门店今天停电」会落到总店，而「今日到货」审出来之后
             * 因为沿用旧有效期（多半是长期）就一直挂着。
             * 存量单没有门店号 —— 那时确实不知道是哪家，仍按默认店兜底。
             */
            var store = storeProfileMapper.selectOne(
                    Wrappers.<ai.neargo.shop.merchant.entity.MchStore>lambdaQuery()
                            .eq(ai.neargo.shop.merchant.entity.MchStore::getEntityNo, a.getEntityNo())
                            .eq(a.getStoreNo() != null && !a.getStoreNo().isBlank(),
                                    ai.neargo.shop.merchant.entity.MchStore::getStoreNo, a.getStoreNo())
                            .orderByDesc(ai.neargo.shop.merchant.entity.MchStore::getIsDefault)
                            .orderByAsc(ai.neargo.shop.merchant.entity.MchStore::getId)
                            .last("limit 1"));
            if (store != null) {
                store.setAnnouncement(a.getContent());
                store.setAnnouncementUntil(a.getNoticeUntil());
                // 生效的是**此刻**，不是提交那一刻：买家看到的「刚刚更新」要对得上店铺页真的变了的时间
                store.setAnnouncementAt(System.currentTimeMillis());
                var toSave = store;
                DataScopeContext.executeWithoutScope(() -> storeProfileMapper.updateById(toSave));
            }
        }
        return toAuditVO(a);
    }

    /**
     * 裁决落到覆盖项本身。
     *
     * <p><b>驳回是物理删除，不留 REJECTED 墓碑。</b> 这张表的唯一键在
     * (entity, level, ref) 上且**不含 deleted** —— 留墓碑的话，商家补齐材料
     * 重新勾同一个区就直接撞键，而他看到的是「系统开小差了」。
     * 本仓库已经为这个组合打过五个 revive 补丁，这里不打第六个。
     * 驳回理由留在审核单上，商家照样查得到。
     */
    private void decideServiceArea(String areaNo, boolean pass) {
        if (areaNo == null || areaNo.isBlank()) {
            return;
        }
        var row = DataScopeContext.executeWithoutScope(() -> serviceAreaMapper.selectOne(
                Wrappers.<ai.neargo.shop.merchant.entity.MchServiceArea>lambdaQuery()
                        .eq(ai.neargo.shop.merchant.entity.MchServiceArea::getAreaNo, areaNo)
                        .last("limit 1")));
        if (row == null) {
            // 商家自己已经把这条删了 —— 单据照常裁完，没有可落的行
            return;
        }
        // 这一行在各方式里的收窄拷贝（同店、同层级、同对象）跟着它一起裁
        List<ai.neargo.shop.merchant.entity.MchServiceArea> copies = DataScopeContext.executeWithoutScope(() -> serviceAreaMapper.selectList(
                Wrappers.<ai.neargo.shop.merchant.entity.MchServiceArea>lambdaQuery()
                        .eq(ai.neargo.shop.merchant.entity.MchServiceArea::getStoreNo, row.getStoreNo())
                        .ne(ai.neargo.shop.merchant.entity.MchServiceArea::getChannel, ai.neargo.shop.merchant.entity.MchServiceArea.BASE_CHANNEL)
                        .ne(ai.neargo.shop.merchant.entity.MchServiceArea::getLevel, ai.neargo.shop.merchant.entity.MchServiceArea.LEVEL_PICKUP_POINT)
                        .eq(ai.neargo.shop.merchant.entity.MchServiceArea::getLevel, row.getLevel())
                        .eq(ai.neargo.shop.merchant.entity.MchServiceArea::getRefCode, row.getRefCode())));
        if (pass) {
            row.setStatus(ai.neargo.shop.merchant.entity.MchServiceArea.ACTIVE);
            DataScopeContext.executeWithoutScope(() -> serviceAreaMapper.updateById(row));
            for (var copy : copies) {
                copy.setStatus(ai.neargo.shop.merchant.entity.MchServiceArea.ACTIVE);
                DataScopeContext.executeWithoutScope(() -> serviceAreaMapper.updateById(copy));
            }
        } else {
            // 按 id 删这一行：范围门店级之后（V381）同一条 (level, ref) 在别的门店也有，不能连带删
            DataScopeContext.executeWithoutScope(() -> serviceAreaMapper.hardDeleteById(row.getId()));
            for (var copy : copies) {
                DataScopeContext.executeWithoutScope(() -> serviceAreaMapper.hardDeleteById(copy.getId()));
            }
        }
    }

    private StoreAuditVO toAuditVO(ai.neargo.shop.merchant.entity.MchStoreAudit a) {
        return new StoreAuditVO(a.getAuditNo(), a.getEntityNo(), nameOf(a.getEntityNo()),
                storeNameOf(a), a.getKind(), a.getContent(), a.getStatus(), readList(a.getHits()),
                a.getSubmittedAt() == null ? 0L : a.getSubmittedAt(), a.getReason(),
                displayOf(a));
    }

    /**
     * 这条单子是哪家店提的。存量单（V214 之前）没记，返回 null。
     *
     * <p>多店商家只给商家名的话，运营判不了「南门店今天停电」该不该放行 ——
     * 而这条通过之后正是写回那家店。
     */
    private String storeNameOf(ai.neargo.shop.merchant.entity.MchStoreAudit a) {
        if (a.getStoreNo() == null || a.getStoreNo().isBlank()) {
            return null;
        }
        var s = DataScopeContext.executeWithoutScope(() -> storeProfileMapper.selectOne(
                Wrappers.<ai.neargo.shop.merchant.entity.MchStore>lambdaQuery()
                        .eq(ai.neargo.shop.merchant.entity.MchStore::getStoreNo, a.getStoreNo())
                        .last("limit 1")));
        return s == null ? null : s.getName();
    }

    /**
     * 覆盖项的 content 是「DISTRICT:330106」这样的机器串，运营看不出那是哪儿。
     *
     * <p>「一家菜摊能不能覆盖整个西湖区」这个判断，靠的就是这个名字 ——
     * 让运营对着一串数字裁决，等于让他去别处查一次再回来。
     */
    private String displayOf(ai.neargo.shop.merchant.entity.MchStoreAudit a) {
        if (!ai.neargo.shop.merchant.entity.MchStoreAudit.SERVICE_AREA.equals(a.getKind())
                || a.getContent() == null || !a.getContent().contains(":")) {
            return a.getContent();
        }
        String[] parts = a.getContent().split(":", 2);
        return "COMMUNITY".equals(parts[0])
                ? communityNamePort.communityName(parts[1])
                : masterDataPort.regionPathName(parts[1]);
    }
    // ---------------------------------------------------------------- 资质（P1-7）

    @Override
    public List<AuthCodeVO> authCodeCatalog() {
        return DataScopeContext.executeWithoutScope(dictionary::enabledAuthCodes)
                .stream()
                .map(c -> new AuthCodeVO(c.getCode(), c.getName(),
                        c.getRequiredQualification(), c.getQualType()))
                .toList();
    }

    @Override
    public List<QualificationVO> qualifications(String merchantNo) {
        return DataScopeContext.executeWithoutScope(() -> qualificationMapper.selectList(
                        Wrappers.<MchQualification>lambdaQuery()
                                .eq(MchQualification::getEntityNo, merchantNo)
                                .orderByAsc(MchQualification::getExpireAt)))
                .stream().map(this::toQualVO).toList();
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public QualificationVO saveQualification(String merchantNo, SaveQualificationCommand cmd,
                                             String operatorNo) {
        if (cmd.qualType() == null || cmd.qualType().isBlank()
                || cmd.qualName() == null || cmd.qualName().isBlank()) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        String registrationTenant=null;
        if(registrationProjection!=null){registrationTenant=require(merchantNo).getTenantNo();registrationProjection.lockLegacyWrite(registrationTenant,merchantNo);}
        MchQualification q;
        if (cmd.qualNo() == null || cmd.qualNo().isBlank()) {
            q = new MchQualification();
            q.setQualNo(BizKey.next(BizKey.MERCHANT) + "Q");
            q.setEntityNo(merchantNo);
        } else {
            q = DataScopeContext.executeWithoutScope(() -> qualificationMapper.selectOne(Wrappers.<MchQualification>lambdaQuery()
                    .eq(MchQualification::getEntityNo, merchantNo)
                    .eq(MchQualification::getQualNo, cmd.qualNo()).last("limit 1")));
            /*
             * 按 qualNo 取出来的行**必须属于这次的主体**：查询本身绕开了数据域，
             * 不比对 entity_no 的话，拿到别家 qualNo 的人就能改写别家的证、还顺手把它置成 VALID。
             * 不属于 → 与「不存在」同一个回答，不泄露这个号在别家存在。
             */
            if (q == null || !Objects.equals(q.getEntityNo(), merchantNo)) {
                throw BizException.of(ErrorCode.NOT_FOUND);
            }
            /*
             * 平台撤销（REVOKED）是平台的结论，不是有效期问题：原地重存既不能把它翻回 VALID，
             * 也不能改写那张被撤销的证（撤销要留痕，见 revokeQualification）。要重新登记就新建一条。
             */
            if (MchQualification.REVOKED.equals(q.getStatus())) {
                throw BizException.of(ErrorCode.CONFLICT);
            }
        }
        if(registrationProjection!=null&&("BUSINESS_LICENSE".equals(cmd.qualType())||"BUSINESS_LICENSE".equals(q.getQualType()))&&registrationProjection.managed(registrationTenant,merchantNo))throw BizException.of(ErrorCode.CONFLICT);
        q.setQualType(cmd.qualType());
        q.setQualName(cmd.qualName());
        q.setQualNumber(cmd.qualNumber());
        q.setImageUrl(cmd.imageUrl());
        q.setExpireAt(cmd.expireAt());
        /*
         * 重新登记（比如商家续了证传了新的）时状态回到 VALID —— 否则续证之后
         * 记录还挂着 EXPIRED，上架依然被拦，商家会以为「传了也没用」。
         */
        q.setStatus(cmd.expireAt() != null && cmd.expireAt() < System.currentTimeMillis()
                ? MchQualification.EXPIRED : MchQualification.VALID);
        if (q.getId() == null) {
            DataScopeContext.executeWithoutScope(() -> qualificationMapper.insert(q));
        } else {
            DataScopeContext.executeWithoutScope(() -> qualificationMapper.updateById(q));
        }
        return toQualVO(q);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public QualificationVO createQualification(String merchantNo, SaveQualificationCommand cmd,
                                               String operatorNo) {
        if (cmd.qualNo() != null && !cmd.qualNo().isBlank()) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        Long valid = DataScopeContext.executeWithoutScope(() -> qualificationMapper.selectCount(
                Wrappers.<MchQualification>lambdaQuery()
                        .eq(MchQualification::getEntityNo, merchantNo)
                        .eq(MchQualification::getQualType, cmd.qualType())
                        .eq(MchQualification::getStatus, MchQualification.VALID)));
        if (valid != null && valid > 0) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        return saveQualification(merchantNo, cmd, operatorNo);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public QualificationVO revokeQualification(String qualNo, String operatorNo) {
        MchQualification q = DataScopeContext.executeWithoutScope(() -> qualificationMapper.selectOne(
                Wrappers.<MchQualification>lambdaQuery()
                        .eq(MchQualification::getQualNo, qualNo).last("limit 1")));
        if (q == null) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        // 不物理删：撤销本身是要留痕的事实，删掉之后没人说得清「当初有没有这张证」
        q.setStatus(MchQualification.REVOKED);
        DataScopeContext.executeWithoutScope(() -> qualificationMapper.updateById(q));
        return toQualVO(q);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public java.util.Set<String> expireOverdueQualifications() {
        long now = System.currentTimeMillis();
        java.util.Set<String> affected = new java.util.LinkedHashSet<>();
        for (MchQualification q : DataScopeContext.executeWithoutScope(() -> qualificationMapper.selectList(
                Wrappers.<MchQualification>lambdaQuery()
                        .eq(MchQualification::getStatus, MchQualification.VALID)
                        // expire_at 为空 = 长期有效，**不能扫进来** ——
                        // 把「没填」当成「已过期」会把持长期执照的商家全部误伤
                        .isNotNull(MchQualification::getExpireAt)
                        .lt(MchQualification::getExpireAt, now)))) {
            q.setStatus(MchQualification.EXPIRED);
            DataScopeContext.executeWithoutScope(() -> qualificationMapper.updateById(q));
            affected.add(q.getEntityNo());
        }
        return affected;
    }

    @Override
    public boolean hasExpiredQualification(String merchantNo) {
        Long n = DataScopeContext.executeWithoutScope(() -> qualificationMapper.selectCount(
                Wrappers.<MchQualification>lambdaQuery()
                        .eq(MchQualification::getEntityNo, merchantNo)
                        .eq(MchQualification::getStatus, MchQualification.EXPIRED)));
        return n != null && n > 0;
    }

    private QualificationVO toQualVO(MchQualification q) {
        return new QualificationVO(q.getQualNo(), q.getEntityNo(), q.getQualType(),
                q.getQualName(), q.getQualNumber(), q.getImageUrl(), q.getExpireAt(), q.getStatus());
    }

}
