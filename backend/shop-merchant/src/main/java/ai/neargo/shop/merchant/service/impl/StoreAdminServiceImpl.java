package ai.neargo.shop.merchant.service.impl;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.merchant.service.PayMerchantMirror;
import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.merchant.dto.StoreVO;
import ai.neargo.shop.merchant.paymerchant.CollectingMerchants;
import ai.neargo.shop.spi.pay.CollectingAccountPort;
import ai.neargo.shop.merchant.mapper.MerchantMappers.MchStoreMapper;
import ai.neargo.shop.merchant.paymerchant.entity.MchPaymentMerchant;
import ai.neargo.shop.merchant.StoreSlugs;
import ai.neargo.shop.merchant.entity.MchStore;
import ai.neargo.shop.merchant.service.StoreAdminService;
import ai.neargo.shop.merchant.service.StoreCategoryService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ai.neargo.shop.merchant.service.MerchantStoreCreation;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 门店管理。写侧此前完全空白 —— 表、实体、门店号生成规则都齐了，
 * 但除了「激活时建一家默认店」没有任何代码能再建第二家。
 */
@Service
public class StoreAdminServiceImpl implements StoreAdminService {

    private static final org.slf4j.Logger log =
            org.slf4j.LoggerFactory.getLogger(StoreAdminServiceImpl.class);

    private final MerchantStoreCreation commerce;
    private final StoreCategoryService categories;
    private final MchStoreMapper storeMapper;

    /** 建店后发门店代码（19 号方案 §2.4）；测试里直接 new 的实例可以没有，补偿任务兜底 */
    private ai.neargo.shop.merchant.service.StoreLoginCodes storeLoginCodes;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setStoreLoginCodes(ai.neargo.shop.merchant.service.StoreLoginCodes codes) { this.storeLoginCodes = codes; }
    private void issueLoginCode(String storeNo) {
        if (storeLoginCodes != null) storeLoginCodes.ensure(storeNo);
    }
    private final PayMerchantMirror payMirror;
    private ai.neargo.shop.spi.user.StoreOwnershipWritePort ownership;
    @org.springframework.beans.factory.annotation.Autowired
    public void setOwnership(ai.neargo.shop.spi.user.StoreOwnershipWritePort ownership) {this.ownership=ownership;}
    private final StoreRoleGrants roleGrants;
    private final CollectingMerchants collectingMerchants;
    /** 门店能否收款以支付服务为准（TDD-门店收款就绪改问near-pay） */
    private final CollectingAccountPort collectingAccounts;
    private final ai.neargo.shop.merchant.mapper.MerchantMappers.MchEntityMapper entityMapper;

    /**
     * 门店额度的来源（V150 起）。
     *
     * <p>此前是一个全局配置 `shop.store.max-per-entity` —— 对所有商家同一个数，
     * 运营调一次影响所有人。现在按主体的订阅档位给（FREE 1 / PRO 3 / CHAIN 10）。
     * 那个配置仍然存在，但降级为**订阅行还不存在时的兜底**，判断在
     * {@link ai.neargo.shop.merchant.service.MerchantPlanService} 里。
     */
    private final ai.neargo.shop.merchant.service.MerchantPlanService planService;

    /** 对外链接（V357）：域名只在这一层读配置，端上不拼 */
    private final ai.neargo.shop.merchant.service.StoreLinkService storeLinkService;


    private final ai.neargo.shop.merchant.mapper.MerchantMappers.ServiceAreaMapper serviceAreaMapper;

    public StoreAdminServiceImpl(MerchantStoreCreation commerce, StoreCategoryService categories,
                                 MchStoreMapper storeMapper, StoreRoleGrants roleGrants,
                                 CollectingMerchants collectingMerchants,
                                 CollectingAccountPort collectingAccounts,
                                 ai.neargo.shop.merchant.service.MerchantPlanService planService,
                                 ai.neargo.shop.merchant.mapper.MerchantMappers.MchEntityMapper entityMapper,
                                 ai.neargo.shop.merchant.service.StoreLinkService storeLinkService,
                                 ai.neargo.shop.merchant.mapper.MerchantMappers.ServiceAreaMapper serviceAreaMapper,
                                 PayMerchantMirror payMirror) {
        this.payMirror = payMirror;
        this.categories = categories;
        this.commerce = commerce;
        this.serviceAreaMapper = serviceAreaMapper;
        this.entityMapper = entityMapper;
        this.storeMapper = storeMapper;
        this.roleGrants = roleGrants;
        this.collectingMerchants = collectingMerchants;
        this.collectingAccounts = collectingAccounts;
        this.planService = planService;
        this.storeLinkService = storeLinkService;
    }

    @Override
    public List<StoreVO> list(String merchantNo) {
        List<MchStore> stores = stores(merchantNo);
        Set<String> payReady = activePayMerchantNos(merchantNo);
        Map<String, Long> staffCount = roleGrants.ofStores(stores.stream().map(MchStore::getStoreNo).toList())
                .stream().collect(Collectors.groupingBy(StoreRoleGrants.StoreRole::storeNo, Collectors.counting()));
        return stores.stream().map(s -> toVO(s, payReady, staffCount)).toList();
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public StoreVO create(String merchantNo, String name, String address) {
        return create(merchantNo, new CreateCommand(name, address, null, null, null));
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public StoreVO create(String merchantNo, CreateCommand cmd) {
        ownership.lockEntityAndCheck("MAIN",merchantNo);
        String name = cmd.name();
        var actor = commerce.actor(null);
        if (name == null || name.isBlank()) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        /*
         * 超额直接拒。**不要"建了再说、超了不给用"** ——
         * 那样商家会看到一家建出来却打不开的店，比拒绝更难解释。
         *
         * 额度来自**这个主体的订阅档位**（V150），不再是全局配置。
         * planService 会锁住订阅行 —— 并发建店时「各自数一下都合法」会双双通过。
         *
         * **只数 ACTIVE**：商家自己停掉一家再开一家是合理的。
         * 这对存量是零行为变化 —— 默认店不能停用（见 setStatus），
         * 而单店商家的唯一一家就是默认店，所以他的 ACTIVE 数恒等于总数。
         */
        MchStore s = new MchStore();
        commerce.prepare(s, actor, cmd.businessTypeCode());
        s.setStoreNo(BizKey.next(BizKey.STORE));
        var replay = commerce.reserveBranch(actor, merchantNo, cmd, s.getStoreNo());
        if (replay.isPresent()) {
            MchStore original = DataScopeContext.executeWithoutScope(() -> storeMapper.selectOne(
                    Wrappers.<MchStore>lambdaQuery()
                            .eq(MchStore::getEntityNo, merchantNo)
                            .eq(MchStore::getStoreNo, replay.get())
                            .last("for share")));
            if (original == null) throw BizException.of(ErrorCode.CONFLICT);
            return toVO(original, activePayMerchantNos(merchantNo), staffCountOf(original.getStoreNo()));
        }
        planService.requireStoreQuota(merchantNo,
                () -> (int) stores(merchantNo, actor != null).stream()
                        .filter(MchStore::countsTowardQuota).count());
        // 数完之后才读列表：第一家店要自动成为默认店，这个判断不能用加锁前的快照
        List<MchStore> existing = stores(merchantNo, actor != null);
        s.setEntityNo(merchantNo);
        s.setName(name);
        s.setAddress(cmd.address());
        // 第一家店自动成为默认店；之后新建的都不是 —— 默认标的转移是显式动作
        s.setIsDefault(existing.isEmpty());
        s.setStatus(MchStore.ACTIVE);
        payMirror.changed(merchantNo); // 收款商户双写（I4 S4）：提交后同步新表
        DataScopeContext.executeWithoutScope(() -> storeMapper.insert(s));
        issueLoginCode(s.getStoreNo());
        commerce.inserted(s, actor);
        inheritServiceAreas(merchantNo, existing, s.getStoreNo());
        if (cmd.categoryNos() != null) {
            String copyFrom = existing.isEmpty() ? null : existing.getFirst().getStoreNo();
            categories.initForNewStore(merchantNo, s.getStoreNo(), cmd.categoryNos(), copyFrom);
        }
        return toVO(s, activePayMerchantNos(merchantNo), Map.of());
    }

    /**
     * 新店<b>照抄默认店的经营范围</b>（V381 起范围是门店级的）。
     *
     * <p>不抄的话新店是空范围：只做自提的店对谁都不可见，商家看到「建店成功、上架成功、零订单」。
     * 照抄与「新店继承主体经营类目」同一个取舍 —— 先给一份能用的，店主再在这家店上改；
     * 改的只是这家店，不会影响默认店（那正是这次要修的「改一家、全变」）。
     */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private ai.neargo.shop.merchant.reach.ServiceAreaCells serviceAreaCells;

    private void inheritServiceAreas(String merchantNo, List<MchStore> existing, String newStoreNo) {
        String from = existing.stream()
                .filter(x -> Boolean.TRUE.equals(x.getIsDefault())).map(MchStore::getStoreNo)
                .findFirst()
                .orElse(existing.isEmpty() ? null : existing.get(0).getStoreNo());
        if (from == null) {
            return;
        }
        var rows = DataScopeContext.executeWithoutScope(() -> serviceAreaMapper.selectList(
                com.baomidou.mybatisplus.core.toolkit.Wrappers
                        .<ai.neargo.shop.merchant.entity.MchServiceArea>lambdaQuery()
                        .eq(ai.neargo.shop.merchant.entity.MchServiceArea::getEntityNo, merchantNo)
                        .eq(ai.neargo.shop.merchant.entity.MchServiceArea::getStoreNo, from)
                        // 只抄基础覆盖面：各方式的收窄、自提点是那家店自己的履约设置，不跟着抄
                        .eq(ai.neargo.shop.merchant.entity.MchServiceArea::getChannel, ai.neargo.shop.merchant.entity.MchServiceArea.BASE_CHANNEL)
                        .ne(ai.neargo.shop.merchant.entity.MchServiceArea::getLevel, ai.neargo.shop.merchant.entity.MchServiceArea.LEVEL_PICKUP_POINT)));
        for (var a : rows) {
            var copy = new ai.neargo.shop.merchant.entity.MchServiceArea();
            copy.setAreaNo(BizKey.next(BizKey.SERVICE_AREA));
            copy.setEntityNo(merchantNo);
            copy.setStoreNo(newStoreNo);
            copy.setLevel(a.getLevel());
            copy.setRefCode(a.getRefCode());
            copy.setSource(a.getSource());
            copy.setStatus(a.getStatus());
            copy.setMode(a.getMode());
            // 多边形连几何一起抄，并按新行重建网格（此前漏抄几何，新店的多边形范围是坏的）
            copy.setGeometry(a.getGeometry());
            DataScopeContext.executeWithoutScope(() -> serviceAreaMapper.insert(copy));
            if (ai.neargo.shop.merchant.entity.MchServiceArea.LEVEL_POLYGON.equals(copy.getLevel()) && copy.getGeometry() != null && serviceAreaCells != null) {
                serviceAreaCells.rebuild(copy);
            }
        }
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public StoreVO rename(String merchantNo, String storeNo, String name, String address) {
        MchStore s = require(merchantNo, storeNo);
        if (name != null && !name.isBlank()) {
            s.setName(name);
        }
        if (address != null) {
            s.setAddress(address);
        }
        DataScopeContext.executeWithoutScope(() -> storeMapper.updateById(s));
        return toVO(s, activePayMerchantNos(merchantNo), staffCountOf(storeNo));
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public StoreVO setSlug(String merchantNo, String storeNo, String rawSlug) {
        MchStore s = require(merchantNo, storeNo);
        String slug = StoreSlugs.normalize(rawSlug);
        StoreSlugs.require(slug);

        if (slug != null) {
            /*
             * 先查是为了给出人话错误（「这个代码被占用了，换一个」）；
             * **真正兜底的是 uk_mch_store_slug** —— 先查后写必然有竞态。
             * 排除自己：把代码改成原来那个值不该被当成撞车。
             */
            MchStore taken = DataScopeContext.executeWithoutScope(() ->
                    storeMapper.selectOne(Wrappers.<MchStore>lambdaQuery()
                            .eq(MchStore::getSlug, slug).last("limit 1")));
            if (taken != null && !storeNo.equals(taken.getStoreNo())) {
                throw BizException.of(ErrorCode.STORE_SLUG_TAKEN);
            }
        }

        /*
         * **清空必须走 UpdateWrapper 显式 set，不能用 updateById。**
         * MyBatis-Plus 默认跳过 null 字段，于是「把代码删掉」那一句 set 根本不会生成 ——
         * 店主点了保存、接口返回成功、页面回读还是老代码，没有任何报错。
         * （同一个坑记在 [[mybatis-plus-skips-nulls]]：insert 也跳，
         * 「这列没有默认值」往往就是传进来是 null。）
         */
        DataScopeContext.executeWithoutScope(() -> storeMapper.update(null,
                Wrappers.<MchStore>lambdaUpdate()
                        .set(MchStore::getSlug, slug)
                        // 不带实体的 update 不走自动填充：不手动推 updated_at，门店同步（StoreSyncPublisher 按 updated_at 扫）
                        // 看不到这次改动，near-pay 的立牌码就拿不到 store_code（2026-11-07 台北早餐）
                        .set(MchStore::getUpdatedAt, java.time.LocalDateTime.now())
                        .eq(MchStore::getId, s.getId())));
        s.setSlug(slug);
        return toVO(s, activePayMerchantNos(merchantNo), staffCountOf(storeNo));
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public StoreVO setStatus(String merchantNo, String storeNo, boolean active) {
        MchStore s = require(merchantNo, storeNo);
        /*
         * 平台强制下线（SUSPENDED）商家不能自救：解除只能由平台做（V96）。
         * 不拦的话，处置就是「商家点两下启用」能绕开的东西。
         */
        if (MchStore.PENDING_OPEN.equals(s.getStatus()) || MchStore.CLOSED.equals(s.getStatus())
                || "PENDING".equals(s.getOperationalReview())
                || "REJECTED".equals(s.getOperationalReview())) {
            // 待开业走开业审核；已关店是终态 —— 都不是商家启停能改的
            throw BizException.of(ErrorCode.CONFLICT);
        }
        if (s.getOfflineViolationNo() != null && !s.getOfflineViolationNo().isBlank()) {
            throw BizException.of(ErrorCode.STORE_SUSPENDED_BY_PLATFORM);
        }
        /*
         * 套餐只读的店不能靠「启用」解开（TDD-门店状态三维拆分 AC2）：解法是补缴 / 升档，
         * 恢复由套餐域清 plan_suspended。这里放行的话启用成功了店还是不接单，商家只会更困惑。
         */
        if (active && Boolean.TRUE.equals(s.getPlanSuspended())) {
            var plan = planService.current(merchantNo);
            long counted = stores(merchantNo, false).stream().filter(MchStore::countsTowardQuota).count();
            throw BizException.of(ErrorCode.STORE_QUOTA_EXCEEDED, counted, plan.storeQuota(), plan.planCode());
        }
        /*
         * 默认店不能停用：主体必须恰好有一家默认店，停掉之后
         * 「这个主体的店在哪」没有答案 —— 下单兜底、门店码、分享都依赖它。
         */
        if (!active && Boolean.TRUE.equals(s.getIsDefault())) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        // 只动生命周期（ACTIVE ⇄ DISABLED）；营业、下线、套餐只读各有各的主人
        s.setStatus(active ? MchStore.ACTIVE : MchStore.DISABLED);
        DataScopeContext.executeWithoutScope(() -> storeMapper.updateById(s));
        s.setAcceptingOrders(null); // 生成列随这次写变了：交给 StoreState 按同一定义重算
        /*
         * 门店状态只写这一行。买家侧在查询时只认能接单的门店（accepting_orders，方案-商品可见性改查询时关联 R2），
         * 停用的店它的货当场不可见、恢复当场可见 —— 不再有「池里还留着」这回事。
         *
         * 平台强制下线另走 {@code StoreShelfPort.platformOffline} 压店级货架，那是真源。
         */
        return toVO(s, activePayMerchantNos(merchantNo), staffCountOf(storeNo));
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public StoreVO setDefault(String merchantNo, String storeNo) {
        MchStore target = require(merchantNo, storeNo);
        // 停用的店不能当默认店：默认店是「找不到具体门店时去哪」的答案，
        // 而这个答案不能是一家已经关门的店
        if (!target.state().acceptingOrders()) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        DataScopeContext.executeWithoutScope(() -> {
            /*
             * 先摘旧默认、再挂新默认：uk_store_default_entity（生成列 default_entity_no）保证一主体至多一个默认店，
             * 顺序反过来那一瞬间就是两个默认店，唯一键直接拒。
             */
            List<MchStore> all = stores(merchantNo);
            for (MchStore s : all) {
                if (Boolean.TRUE.equals(s.getIsDefault()) && !s.getStoreNo().equals(storeNo)) {
                    s.setIsDefault(false);
                    storeMapper.updateById(s);
                }
            }
            for (MchStore s : all) {
                if (!Boolean.TRUE.equals(s.getIsDefault()) && s.getStoreNo().equals(storeNo)) {
                    s.setIsDefault(true);
                    storeMapper.updateById(s);
                }
            }
            return null;
        });
        target.setIsDefault(true);
        payMirror.changed(merchantNo); // 收款商户双写（I4 S4）：提交后同步新表
        return toVO(target, activePayMerchantNos(merchantNo), staffCountOf(storeNo));
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public StoreVO setPayment(String merchantNo, String storeNo, String payMerchantNo) {
        MchStore s = require(merchantNo, storeNo);

        if (payMerchantNo != null && !payMerchantNo.isBlank()) {
            /*
             * 只在**本主体已 ACTIVE 的收款号**里挑。
             *   别的主体的号 → 钱会打到别人的执照名下
             *   还没开好的号 → 换过去之后下一单就收不了款
             * 两种都不是「配置错了」能形容的后果，所以拦在这里而不是提示一下。
             */
            if (!activePayMerchantNos(merchantNo).contains(payMerchantNo)) {
                throw BizException.of(ErrorCode.BAD_REQUEST);
            }
            /*
             * 还要是**这家店能用的号**：主体级号（store_no 为空串）给哪家店都行；
             * 某家门店单独进件的号是那家店的结算账户，绑给别的店 = 这家店的钱进了那家店的户（F03 · Review R03）。
             */
            String dedicatedTo = DataScopeContext.executeWithoutScope(() ->
                            collectingMerchants.byPayMerchantNo(merchantNo, payMerchantNo))
                    .stream()
                    .map(p -> p.getStoreNo() == null ? MchPaymentMerchant.ENTITY_LEVEL : p.getStoreNo())
                    .findFirst()
                    .orElse(MchPaymentMerchant.ENTITY_LEVEL);
            if (!dedicatedTo.equals(MchPaymentMerchant.ENTITY_LEVEL) && !dedicatedTo.equals(storeNo)) {
                throw BizException.of(ErrorCode.BAD_REQUEST);
            }
            s.setPayMerchantNo(payMerchantNo);
        } else {
            // 传空是合法操作：回到「用主体的默认收款号」，不是清空错误
            s.setPayMerchantNo(null);
        }
        // 留痕：它改变的是钱的去向，出问题时要能回答「什么时候换的」
        s.setPaymentChangedAt(System.currentTimeMillis());
        payMirror.changed(merchantNo); // 收款商户双写（I4 S4）：提交后同步新表
        DataScopeContext.executeWithoutScope(() -> storeMapper.updateById(s));
        return toVO(s, activePayMerchantNos(merchantNo), staffCountOf(storeNo));
    }

    // ------------------------------------------------------------------ 内部

    @Override
    public List<MchStore> listForSelection(String entityNo) {
        return stores(entityNo);
    }

    private List<MchStore> stores(String merchantNo) {
        return stores(merchantNo, false);
    }

    private List<MchStore> stores(String merchantNo, boolean current) {
        return DataScopeContext.executeWithoutScope(() ->
                storeMapper.selectList(Wrappers.<MchStore>lambdaQuery()
                        .eq(MchStore::getEntityNo, merchantNo)
                        .orderByDesc(MchStore::getIsDefault)
                        .orderByAsc(MchStore::getId).last(current, "for share")));
    }

    /** 越权保护：门店号对不上主体一律 404，**不要 403** —— 403 等于确认这个号存在。 */
    private MchStore require(String merchantNo, String storeNo) {
        // 别家的门店号一律 404：先按本主体名下判存在，再加锁核对归属 —— 否则锁检查的 CONFLICT 会确认这个号存在
        if (stores(merchantNo).stream().noneMatch(s -> s.getStoreNo().equals(storeNo))) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        ownership.lockAndCheck("MAIN",merchantNo,storeNo);
        return stores(merchantNo).stream()
                .filter(s -> s.getStoreNo().equals(storeNo))
                .findFirst()
                .orElseThrow(() -> BizException.of(ErrorCode.NOT_FOUND));
    }

    private Set<String> activePayMerchantNos(String merchantNo) {
        return collectingAccounts.livePayMerchantNos(merchantNo);
    }

    private Map<String, Long> staffCountOf(String storeNo) {
        return roleGrants.ofStores(List.of(storeNo))
                .stream().collect(Collectors.groupingBy(StoreRoleGrants.StoreRole::storeNo, Collectors.counting()));
    }

    private StoreVO toVO(MchStore s, Set<String> activePay, Map<String, Long> staffCount) {
        /*
         * payReady 的口径：
         *   挂了收款号 → 那个号得是 ACTIVE
         *   没挂       → 主体有任意一个 ACTIVE 的号就行（用默认那个）
         * 端上照这个布尔显示，别自己去比 —— 比错的表现是"显示能收钱但收不了"。
         */
        boolean payReady = s.getPayMerchantNo() == null || s.getPayMerchantNo().isBlank()
                ? !activePay.isEmpty()
                : activePay.contains(s.getPayMerchantNo());
        return new StoreVO(s.getStoreNo(), s.getName(), s.getAddress(),
                Boolean.TRUE.equals(s.getIsDefault()), s.getStatus(),
                s.getPayMerchantNo(), payReady,
                staffCount.getOrDefault(s.getStoreNo(), 0L).intValue(),
                Boolean.TRUE.equals(s.getPlanSuspended()),
                s.getRating() == null ? 0 : s.getRating(),
                s.getRatingCount() == null ? 0 : s.getRatingCount(),
                s.getBusinessMode(),
                entitySelfOperated(s.getEntityNo()),
                s.getSlug(),
                /*
                 * 链接里用门店代码，没设过就回落店铺码 —— 与 StoreCodeService.linkCodeOf
                 * 同一个口径。这里不调它是为了少一次查库：这一行本来就在手上。
                 */
                storeLinkService.linkOf(
                        s.getSlug() != null && !s.getSlug().isBlank() ? s.getSlug() : s.getStoreCode(),
                        null),
                // 经营市场由调用方按主体补（StoreVO#withMarket）；这里带门店自己的经营类型与建店选的行业码（V643）
                null, null, null, null, s.getIndustryCode(), s.getSubIndustryCode(), s.getBusinessTypeCode(),
                s.getIndustryText(), s.getSubIndustryText(), s.state(), s.getLoginCode());
    }

    /** 主体是不是平台自营（V329）。与 StoreCategoryServiceImpl 免资质同一个判据 */
    private boolean entitySelfOperated(String entityNo) {
        if (entityNo == null || entityNo.isBlank()) {
            return false;
        }
        var e = DataScopeContext.executeWithoutScope(() -> entityMapper.selectOne(
                Wrappers.<ai.neargo.shop.merchant.entity.MchEntity>lambdaQuery()
                        .eq(ai.neargo.shop.merchant.entity.MchEntity::getEntityNo, entityNo)
                        .last("limit 1")));
        return e != null && Integer.valueOf(1).equals(e.getSelfOperated());
    }
}
