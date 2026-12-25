package ai.neargo.shop.merchant.service.impl;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.merchant.service.PayMerchantMirror;
import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.merchant.dto.StoreProfileVO;
import ai.neargo.shop.merchant.entity.MchEntity;
import ai.neargo.shop.merchant.entity.MchStore;
import ai.neargo.shop.merchant.entity.MchServiceArea;
import ai.neargo.shop.merchant.entity.MchStoreAudit;
import ai.neargo.shop.merchant.mapper.MerchantMappers.MchEntityMapper;
import ai.neargo.shop.merchant.mapper.MerchantMappers.MchStoreMapper;
import ai.neargo.shop.merchant.service.MerchantStoreService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import ai.neargo.shop.merchant.service.MerchantStoreCreation;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import ai.neargo.shop.spi.approval.ApprovalPort;
import ai.neargo.shop.auth.SecurityUtils;

/** {@link MerchantStoreService} 实现。 */
@Service
public class MerchantStoreServiceImpl implements MerchantStoreService {

    /** 值域见 {@link ai.neargo.shop.common.ServiceScopes} —— 这里只是本类默认值的别名 */
    private static final String COMMUNITY = ai.neargo.shop.common.ServiceScopes.COMMUNITY;

    /** 配送半径默认 3km：「先跑起来再说」，而不是 0（那等于谁都送不到）。 */
    private static final int DEFAULT_RADIUS_M = 3000;

    private ai.neargo.shop.spi.user.StoreOwnershipWritePort ownership;
    @Autowired
    public void setOwnership(ai.neargo.shop.spi.user.StoreOwnershipWritePort ownership) { this.ownership=ownership; }
    private void lockOwnership(String entity,String store) {
        if(store==null || store.isBlank()) ownership.lockEntityAndCheck("MAIN",entity);
        else ownership.lockAndCheck("MAIN",entity,store);
    }

    private final MerchantStoreCreation commerce;

    /** 建店后发门店代码（19 号方案 §2.4）；测试里直接 new 的实例可以没有，补偿任务兜底 */
    private ai.neargo.shop.merchant.service.StoreLoginCodes storeLoginCodes;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setStoreLoginCodes(ai.neargo.shop.merchant.service.StoreLoginCodes codes) { this.storeLoginCodes = codes; }
    private void issueLoginCode(String storeNo) {
        if (storeLoginCodes != null) storeLoginCodes.ensure(storeNo);
    }
    private final MchStoreMapper storeMapper;
    private final PayMerchantMirror payMirror;
    private final MchEntityMapper merchantMapper;
    private final ObjectMapper json;
    private final ai.neargo.shop.merchant.mapper.MerchantMappers.StoreAuditMapper storeAuditMapper;
    /** 敏感词表从平台参数取 —— 运营加词不该等发版 */
    private final ai.neargo.shop.spi.platform.SettingPort settingPort;
    /** 平台禁售词（V312）。与商品标题共用一份词表，但命中的处置不同，见 screen() */
    private final ai.neargo.shop.spi.platform.BannedWordPort bannedWords;
    /** 经营范围的值域与启用白名单归 platform 管，本域只问「这个值能不能用」 */
    private final ai.neargo.shop.spi.platform.MasterDataPort masterDataPort;
    /** 覆盖项要显示成人能读的名字 —— 端上只拿到 330106 的话要么显示数字要么再查一次 */
    private final ai.neargo.shop.spi.user.CommunityQueryPort communityNamePort;
    private final ai.neargo.shop.merchant.mapper.MerchantMappers.ServiceAreaMapper serviceAreaMapper;


    /** 多边形范围的 S2 网格派生行：唯一写入方（ADR-034） */
    private final ai.neargo.shop.merchant.reach.ServiceAreaCells serviceAreaCells;
    private final ai.neargo.shop.geo.ReachGeoProps geoProps;

    public MerchantStoreServiceImpl(MerchantStoreCreation commerce, MchStoreMapper storeMapper, MchEntityMapper merchantMapper,
                                    ObjectMapper json,
                                    ai.neargo.shop.merchant.mapper.MerchantMappers.StoreAuditMapper storeAuditMapper,
                                    ai.neargo.shop.spi.platform.SettingPort settingPort,
                                    ai.neargo.shop.spi.platform.BannedWordPort bannedWords,
                                    ai.neargo.shop.spi.platform.MasterDataPort masterDataPort,
                                    ai.neargo.shop.merchant.reach.ServiceAreaCells serviceAreaCells,
                                    ai.neargo.shop.geo.ReachGeoProps geoProps,
                                    ai.neargo.shop.spi.user.CommunityQueryPort communityNamePort,
                                    ai.neargo.shop.merchant.mapper.MerchantMappers.ServiceAreaMapper serviceAreaMapper,
                                    PayMerchantMirror payMirror) {
        this.payMirror = payMirror;
        this.commerce = commerce;
        this.communityNamePort = communityNamePort;
        this.serviceAreaMapper = serviceAreaMapper;
        this.storeMapper = storeMapper;
        this.merchantMapper = merchantMapper;
        this.json = json;
        this.storeAuditMapper = storeAuditMapper;
        this.settingPort = settingPort;
        this.bannedWords = bannedWords;
        this.masterDataPort = masterDataPort;
        this.serviceAreaCells = serviceAreaCells;
        this.geoProps = geoProps;
    }

    @Override
    public StoreProfileVO profile(String merchantNo) {
        return profile(merchantNo, null);
    }

    @Override
    public StoreProfileVO profile(String merchantNo, String storeNo) {
        MchStore store = row(merchantNo, storeNo);
        MchEntity merchant = merchant(merchantNo);
        return new StoreProfileVO(
                // 过期即空：两条读路径（B 端这里、C 端 storeFront）走同一个判断
                store == null ? "" : store.effectiveAnnouncement(),
                store == null ? null : store.getAnnouncementUntil(),
                store == null ? List.of() : readList(store.getAnnouncementRecent()),
                pendingNotice(merchantNo, store == null ? null : store.getStoreNo()),
                store == null ? "" : nz(store.getOpenHours()),
                store == null ? "" : nz(store.getAddress()),
                store == null ? "" : nz(store.getAddressDetail()),
                // 主推商品已删（Q3）：C 端没有读方，B 端字段保留、恒为空
                List.of(),
                merchant == null || merchant.getServiceScope() == null
                        ? COMMUNITY : merchant.getServiceScope(),
                // 覆盖只在门店上（主体层不再有覆盖）：回显这家店自己的小区行
                store == null ? List.of() : communitiesOf(merchantNo, store.getStoreNo()),
                merchant == null ? null : merchant.getServiceCityCode(),
                merchant == null || merchant.getFulfillmentReach() == null
                        ? PICKUP : merchant.getFulfillmentReach(),
                // 经营范围是门店级的（V381）：回显这家店自己的那一份
                store == null ? List.of() : areasOf(merchantNo, store.getStoreNo()),
                store == null ? null : store.getLatE6(),
                store == null ? null : store.getLngE6(),
                store == null ? "" : nz(store.getBannerUrl()),
                store == null ? null : store.getName(),
                store == null ? null : store.getSlug(),
                store == null ? null : store.getStatus(),
                store == null ? null : Boolean.TRUE.equals(store.getIsDefault()),
                store == null ? null : Boolean.TRUE.equals(store.getPlanSuspended()),
                store == null ? null : store.getContactName(),
                store == null ? null : store.getContactPhone(),
                store == null ? null : store.state(),
                store == null ? null : store.getLoginCode(),
                store == null ? null : store.getPublicPhone());
    }

    /** 背景图地址的上限：与列宽（V368，VARCHAR(512)）一致，超了是端上传错了东西 */
    private static final int BANNER_URL_MAX = 512;

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public StoreProfileVO saveBanner(String merchantNo, String storeNo, String bannerUrl) {
        lockOwnership(merchantNo, storeNo);
        MchStore store = row(merchantNo, storeNo);
        if (store == null) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        String url = bannerUrl == null ? "" : bannerUrl.trim();
        // 只收 http(s)：别的值（本地临时路径、emoji、半截地址）写进去，买家那边是一张裂图
        if (!url.isEmpty() && (url.length() > BANNER_URL_MAX
                || !(url.startsWith("https://") || url.startsWith("http://")))) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        // 清掉写空串而不是 null：updateById 跳过 null 字段，写 null 等于没清
        store.setBannerUrl(url);
        DataScopeContext.executeWithoutScope(() -> storeMapper.updateById(store));
        return profile(merchantNo, storeNo);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public StoreProfileVO saveAnnouncement(String merchantNo, String storeNo, String announcement, Long until,
                                           List<String> alsoStoreNos) {
        lockOwnership(merchantNo, storeNo);
        MchStore store = row(merchantNo, storeNo);
        if (store == null) {
            // 还没建过门店就改公告：这条路只在异常状态下走得到，直接拒比默默建一行安全
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        /*
         * 机审同 save()：命中转人审并**保留旧公告** —— 清空的话店铺页会突然变白，
         * 而店主以为自己改坏了，只会反复再改一遍。
         */
        List<String> hits = screen(announcement);
        if (!hits.isEmpty()) {
            submitForAudit(merchantNo, store.getStoreNo(), MchStoreAudit.NOTICE, announcement, hits, until);
            return profile(merchantNo, storeNo);
        }
        applyAnnouncement(store, announcement, until);
        /*
         * 顺带发给别的店。**逐店写，不是一条 UPDATE 扫全主体** ——
         * 「常用」是每家店各自的（各店发的话本来就不一样），一把梭会把三家店的常用抹成同一份。
         */
        for (MchStore other : alsoStores(merchantNo, storeNo, alsoStoreNos)) {
            applyAnnouncement(other, announcement, until);
        }
        return profile(merchantNo, storeNo);
    }

    /** 写一家店的公告：正文、有效期、常用三样一起，别处不动 */
    private void applyAnnouncement(MchStore store, String announcement, Long until) {
        lockOwnership(store.getEntityNo(), store.getStoreNo());
        stampAnnouncedAt(store, announcement);
        store.setAnnouncement(announcement);
        store.setAnnouncementUntil(until);
        store.setAnnouncementRecent(writeJson(pushRecent(store.getAnnouncementRecent(), announcement)));
        DataScopeContext.executeWithoutScope(() -> storeMapper.updateById(store));
    }

    /**
     * 「同时发到」的目标店。
     *
     * <p><b>从库里查一遍，不信端上给的号</b>：端上传来的可能是别家主体的门店号 ——
     * 那会把一句公告写到别人店里，而两边都不会报错。当前店与重复项也在这里滤掉。
     */
    private List<MchStore> alsoStores(String merchantNo, String storeNo, List<String> asked) {
        if (asked == null || asked.isEmpty()) {
            return List.of();
        }
        java.util.Set<String> want = new java.util.LinkedHashSet<>(asked);
        want.remove(storeNo);
        if (want.isEmpty()) {
            return List.of();
        }
        return DataScopeContext.executeWithoutScope(() -> storeMapper.selectList(
                Wrappers.<MchStore>lambdaQuery()
                        .eq(MchStore::getEntityNo, merchantNo)
                        .in(MchStore::getStoreNo, want)));
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public StoreProfileVO dropRecentAnnouncement(String merchantNo, String storeNo, String text) {
        lockOwnership(merchantNo, storeNo);
        MchStore store = row(merchantNo, storeNo);
        if (store == null || text == null || text.isBlank()) {
            return profile(merchantNo, storeNo);
        }
        List<String> kept = readList(store.getAnnouncementRecent()).stream()
                .filter(x -> !text.equals(x)).toList();
        store.setAnnouncementRecent(writeJson(kept));
        MchStore toSave = store;
        DataScopeContext.executeWithoutScope(() -> storeMapper.updateById(toSave));
        return profile(merchantNo, storeNo);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public StoreProfileVO save(String merchantNo, SaveCommand cmd) {
        return save(merchantNo, null, cmd);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public StoreProfileVO save(String merchantNo, String storeNo, SaveCommand cmd) {
        lockOwnership(merchantNo, storeNo);
        /*
         * 先过值域与一期启用白名单，再谈默认值。
         *
         * 此前这里是「为空给默认、非空原样存」—— 传 "ABC" 能写进库，
         * 之后按范围查商品会静默漏掉这家店：商家看到的是保存成功、商品在架、订单为零。
         * 与下面那条社区必填校验同一个形状的故障，只是那条已经拦了，这条没有。
         */
        masterDataPort.assertServiceScopeAllowed(cmd.serviceScope());
        String reach = cmd.fulfillmentReach() == null || cmd.fulfillmentReach().isBlank()
                ? PICKUP : cmd.fulfillmentReach();
        /*
         * 「这家店对谁都不可见」这条硬规则要在**写入口**拦 —— 它没有任何报错，
         * 商家看到的是保存成功、商品在架、订单为零，自己永远查不出来。
         *
         * 新旧两个入口的表达方式不同，但拦的是同一件事：
         *   新（传了 serviceAreas）：PICKUP 且把覆盖项清空 —— 自提没有落点
         *   旧（只传 serviceScope）：scope=COMMUNITY 却一个社区都没配
         *
         * serviceAreas 为 null 表示「这次不改覆盖项」（老版本 b-app 不传这个字段），
         * 那就走旧校验；传了空列表才是明确的「清空」。
         */
        if (cmd.serviceAreas() != null) {
            if (PICKUP.equals(reach) && cmd.serviceAreas().isEmpty()) {
                throw BizException.of(ErrorCode.BAD_REQUEST);
            }
        } else if (cmd.serviceScope() != null && COMMUNITY.equals(cmd.serviceScope())
                && (cmd.serviceCommunityNos() == null || cmd.serviceCommunityNos().isEmpty())) {
            // 只有**老入口明确传了 scope** 才走这条。两个字段都没传 = 这次不改覆盖范围，
            // 没什么可校验的 —— 拿默认值去拦，会让「只改一句公告」的保存被拒
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }

        MchStore store = row(merchantNo, storeNo);
        if (store == null) {
            commerce.requireExplicitCreation();
            store = new MchStore();
            store.setCommerceModel("LEGACY");
            store.setEntityNo(merchantNo);
        }
        /*
         * 公告过机审。**命中不是拒绝，是转人审** —— 词表总会误伤
         * （「最低价」可能出现在「不是最低价也保证新鲜」里），人审是纠偏的那一层。
         *
         * 没命中就直接生效：公告是店主自发的时效内容（「今日到货」），
         * 全部先审后发要等几小时，那等于这个功能没用。
         */
        List<String> hits = screen(cmd.announcement());
        if (!hits.isEmpty()) {
            submitForAudit(merchantNo, store.getStoreNo(), MchStoreAudit.NOTICE, cmd.announcement(), hits,
                    cmd.announcementUntil());
            // 命中期间**保留旧公告**：把它清空的话，店铺页会突然变白，
            // 而店主以为自己"改坏了"，只会反复再改一遍
        } else {
            stampAnnouncedAt(store, cmd.announcement());
            store.setAnnouncement(cmd.announcement());
            /*
             * 有效期跟着公告走：**换了内容就换有效期**，包括「这次没给 = 长期」。
             * 不这么做的话，上一条「今天有效」的到期时间会跟着新公告一起留下来，
             * 于是他刚发的长期公告在今晚零点悄悄消失。
             */
            store.setAnnouncementUntil(cmd.announcementUntil());
            store.setAnnouncementRecent(writeJson(pushRecent(store.getAnnouncementRecent(), cmd.announcement())));
        }
        store.setOpenHours(cmd.openHours());
        store.setAddress(cmd.address());
        /*
         * 门牌号 **null = 这次不改**（老版本端上不传这个字段），空串才是「清掉」。
         * 不分开的话，老 App 保存一次公告就会把商家填的门牌号抹掉，且那一下看不出来。
         */
        if (cmd.addressDetail() != null) {
            store.setAddressDetail(cmd.addressDetail().isBlank() ? null : cmd.addressDetail().trim());
        }
        // 坐标两个都给才写：只来一半是端上的 bug，写进去会得到一个在赤道或本初子午线上的门店
        if (cmd.latE6() != null && cmd.lngE6() != null) {
            store.setLatE6(cmd.latE6());
            store.setLngE6(cmd.lngE6());
        }
        MchStore toSave = store;
        boolean created = toSave.getId() == null;
        DataScopeContext.executeWithoutScope(() ->
                toSave.getId() == null ? storeMapper.insert(toSave) : storeMapper.updateById(toSave));
        if (created) issueLoginCode(toSave.getStoreNo());
                payMirror.changed(merchantNo); // 收款商户双写（I4 S4）：提交后同步新表

        MchEntity merchant = merchant(merchantNo);
        if (merchant != null) {
            /*
             * **service_scope 只在老入口写。**
             *
             * ADR-013 阶段二之后它是冻结的回滚锚点（迁移当时的快照），不做双写 ——
             * 双写在本仓库有前科：「少一个入口、少一条分支」，漏了之后
             * 「设置里改了、详情页还是老的」，且不报错。
             * 代价是回滚会丢掉切换之后的编辑，但不会产生错误的可见性 —— 这个方向是对的。
             */
            if (cmd.serviceScope() != null && !cmd.serviceScope().isBlank()) {
                merchant.setServiceScope(cmd.serviceScope());
            }
            merchant.setServiceCityCode(cmd.serviceCityCode());
            merchant.setFulfillmentReach(reach);
            /*
             * **不再往主体表回写地址与营业时间**（V42 已删那两列）。
             * 之前的双写是在给「两张表都有」这处重复打补丁 —— 而双写永远有漏的一天
             * （少一个入口、少一条分支），漏了之后症状是「设置里改了、详情页还是老的」，
             * 且不报错。现在门面表是唯一权威，C 端商家详情也从那里读。
             */
            DataScopeContext.executeWithoutScope(() -> merchantMapper.updateById(merchant));
        }
        /*
         * **经营范围写到这家店上，不是写到主体上**（V381）。
         * 此前这里按主体写，一个主体所有门店共用一份 —— 店主在虹选粮油改范围，
         * 虹选鲜果跟着变。门店号与回显同一个判据：传了用传的，没传取默认店。
         */
        // 只在真要写范围时才解析门店：只改公告/营业时间的保存不该因为「找不到门店」被拒
        String sNo = cmd.serviceAreas() != null || cmd.serviceCommunityNos() != null
                ? areaStoreNo(merchantNo, storeNo) : null;
        syncCommunities(merchantNo, sNo, cmd.serviceCommunityNos());
        syncAreas(merchantNo, sNo, cmd.serviceAreas());
        return profile(merchantNo, storeNo);
    }

    /**
     * 门店号：传了用传的，没传取默认店（与 {@link #row} 同一个判据）。
     *
     * <p>查不到门店时<b>拒绝</b>，不往下写一条 store_no 为空的范围 ——
     * 那种行不属于任何门店、对谁都不可见，而商家看到的是「保存成功」。
     */
    private String areaStoreNo(String merchantNo, String storeNo) {
        MchStore s = row(merchantNo, storeNo);
        if (s == null) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        return s.getStoreNo();
    }

    private static final String PICKUP = "PICKUP";
    private static final String AREA_COMMUNITY = "COMMUNITY";
    private static final String AREA_STREET = "STREET";

    /**
     * 覆盖项：**全量替换**，勾选面板上的就是最终结果。
     *
     * <p>与 {@link #syncCommunities} 不同，这里可以放心「先删再插」——
     * {@code mch_service_area} 走<b>物理删除</b>，没有墓碑行占着唯一索引位
     * （ADR-013 阶段二特意这么设计的，见 {@code MchServiceArea} 的说明）。
     * 那正是本仓库在另外四张表上打了四个 revive 补丁的那个坑。
     *
     * <p>{@code null} 表示端上这次不改覆盖项（老版本 b-app 就不会传）——
     * 与空列表要分开：空列表是「清空」，而清空对 PICKUP 商家意味着从 C 端消失。
     */
    private void syncAreas(String merchantNo, String storeNo, List<AreaCommand> areas) {
        if (areas == null) {
            return;
        }
        replaceAreas(merchantNo, storeNo, areas, null);
    }

    /**
     * 替换**这家店**的覆盖项。{@code onlyLevel} 非空时**只替换那一层** ——
     * 老入口（只管社区）不该顺手把商家在新界面上勾的「西湖区」抹掉。
     *
     * <p>读、删、插都带上 {@code storeNo}（V381）：别的门店那一份一行都不碰。
     */
    private void replaceAreas(String merchantNo, String storeNo, List<AreaCommand> areas, String onlyLevel) {
        lockOwnership(merchantNo, storeNo);
        List<MchServiceArea> current = DataScopeContext.executeWithoutScope(() ->
                serviceAreaMapper.selectList(Wrappers.<MchServiceArea>lambdaQuery()
                        .eq(MchServiceArea::getEntityNo, merchantNo)
                        .eq(MchServiceArea::getStoreNo, storeNo)
                        // 只动基础覆盖面：各方式的收窄拷贝、自提点行不在这里整体替换
                        .eq(MchServiceArea::getChannel, MchServiceArea.BASE_CHANNEL)
                        .ne(MchServiceArea::getLevel, MchServiceArea.LEVEL_PICKUP_POINT)
                        .eq(onlyLevel != null, MchServiceArea::getLevel, onlyLevel)));
        /*
         * 这里是全量删重插（唯一键在 entity+level+ref 上，改动最少的写法）。
         * 曾经要在这里保住旧的审核状态（PENDING/REJECTED 不能被删重插抹掉）——
         * 现在所有粒度都自选即生效，新插入的一律是 ACTIVE，不再需要记这份旧状态。
         */
        /*
         * **同一条范围沿用原来的 area_no**（2026-09-28 修）。
         *
         * 审核单（mch_store_audit.target_no）按 area_no 指回这里的行；旧库里收窄子集也按它引用。
         * 此前每次保存都换一批新号 —— 店主改一句地址、App 把范围原样带回来，
         * 子集引用就全部落空，那家店与主体足迹取交后变成空集：**从买家端整家消失，保存提示成功**。
         * 删重插的写法不变，只是把号接回去。
         */
        java.util.Map<String, String> keptNo = new java.util.HashMap<>();
        java.util.Map<String, MchServiceArea> oldByNo = new java.util.HashMap<>();
        for (MchServiceArea old : current) {
            keptNo.put(old.getLevel() + "|" + old.getRefCode(), old.getAreaNo());
            oldByNo.put(old.getAreaNo(), old);
            DataScopeContext.executeWithoutScope(() -> serviceAreaMapper.hardDeleteById(old.getId()));
        }
        java.util.Set<String> gone = new java.util.HashSet<>(keptNo.values());
        java.util.Map<MchServiceArea, ai.neargo.shop.geo.GeoPolygon> toIndex = new java.util.LinkedHashMap<>();
        boolean unlimitedSeen = false;
        for (AreaCommand a : normalize(areas)) {
            if (a == null || a.level() == null) {
                continue;
            }
            /*
             * POLYGON / UNLIMITED 的 refCode 由**服务端**定（ADR-034），端上传什么都不作数：
             *   POLYGON   → 几何指纹。几何不变则 level|refCode 不变，于是下面「沿用原 area_no」
             *               自动生效、子集引用不会落空；几何改了就是新项、重算网格。
             *   UNLIMITED → 恒为 `*`，一店一条（唯一键保证）。
             */
            String level = a.level();
            String refCode = a.refCode();
            ai.neargo.shop.geo.GeoPolygon polygon = null;
            if (MchServiceArea.LEVEL_POLYGON.equals(level)) {
                try {
                    polygon = ai.neargo.shop.geo.GeoPolygon.parse(a.geometry(), geoProps.getPolygonMaxVertices());
                } catch (IllegalArgumentException e) {
                    throw BizException.of(ErrorCode.SERVICE_AREA_POLYGON_INVALID, e.getMessage());
                }
                refCode = polygon.fingerprint();
            } else if (MchServiceArea.LEVEL_UNLIMITED.equals(level)) {
                if (MchServiceArea.MODE_EXCLUDE.equals(a.mode())) {
                    // 「排除全部」没有意义，而写进去的后果是整店对谁都不可见、且看不出原因
                    throw BizException.of(ErrorCode.BAD_REQUEST);
                }
                if (unlimitedSeen) {
                    continue;   // 端上重复传了，取第一条
                }
                unlimitedSeen = true;
                refCode = MchServiceArea.UNLIMITED_REF;
            } else if (refCode == null || refCode.isBlank()) {
                continue;
            }
            MchServiceArea row = new MchServiceArea();
            String kept = keptNo.get(level + "|" + refCode);
            gone.remove(kept);
            row.setAreaNo(kept != null ? kept : BizKey.next(BizKey.SERVICE_AREA));
            row.setEntityNo(merchantNo);
            row.setStoreNo(storeNo);
            row.setLevel(level);
            row.setRefCode(refCode);
            row.setGeometry(polygon == null ? null : polygon.normalizedJson());
            row.setSource("SELF");
            /*
             * **所有粒度自选即生效**（2026-08-24 起，取代 ADR-013 §4.2 的区/市送审规则）。
             *
             * 旧规则是「小区/村/街道自助，区/市/省要运营审」，理由是「一家菜摊声称
             * 覆盖整个西湖区，得有履约能力佐证」——这道闸现在拿掉了：拿掉之后，
             * 商家勾一个省会立刻对省内所有买家可见，履约能力不再有人工兜底核实，
             * 这是产品侧权衡后的决定，不是这段代码本身能挽回的取舍。
             *
             * 拿掉旧 PENDING 记录里可能还没处理完的那批：这次保存起，一律按 ACTIVE 写，
             * 旧的待审队列（MchStoreAudit，kind=SERVICE_AREA）不会再收到新记录；
             * 已经在队列里的历史记录不受影响，运营该怎么处理还怎么处理。
             */
            row.setStatus(MchServiceArea.ACTIVE);
            /*
             * 空按 INCLUDE。**不能不写** —— 保存是全量删重插，端上不回传 mode 的话
             * 商家勾好的排除项会在他下一次改任何一项范围时被静默抹掉，
             * 而他看到的是「保存成功」，货悄悄回到了他明确排除掉的那栋楼里。
             */
            row.setMode(MchServiceArea.MODE_EXCLUDE.equals(a.mode())
                    ? MchServiceArea.MODE_EXCLUDE : MchServiceArea.MODE_INCLUDE);
            DataScopeContext.executeWithoutScope(() -> serviceAreaMapper.insert(row));
            if (polygon != null) {
                toIndex.put(row, polygon);
            }
        }
        // 多边形的 S2 网格：删重插之后按当前几何重建（派生数据，唯一写入方是 ServiceAreaCells）
        toIndex.forEach(serviceAreaCells::rebuild);
        /*
         * **删掉的范围项，各方式里对应的收窄拷贝一起删**。
         * 不删的话子集指向一个不存在的 area_no：线上两家店界面显示「仅 1 项」，
         * 那一项早已不在 —— 此前展示的旧规则还把这种「空子集」算成了全国可见。
         * 删掉之后那一路的子集可能变空，按统一规则就是「这一路哪儿都不送」，与界面一致。
         */
        if (!gone.isEmpty()) {
            // 收窄子集是基础行的拷贝（同层级、同对象）：基础行没了，各方式里对应的拷贝和它们的网格一起删
            java.util.Set<String> copies = new java.util.HashSet<>();
            for (String no : gone) {
                MchServiceArea base = oldByNo.get(no);
                if (base == null) {
                    continue;
                }
                for (MchServiceArea copy : DataScopeContext.executeWithoutScope(() -> serviceAreaMapper.selectList(
                        Wrappers.<MchServiceArea>lambdaQuery()
                                .eq(MchServiceArea::getStoreNo, storeNo)
                                .ne(MchServiceArea::getChannel, MchServiceArea.BASE_CHANNEL)
                                .ne(MchServiceArea::getLevel, MchServiceArea.LEVEL_PICKUP_POINT)
                                .eq(MchServiceArea::getLevel, base.getLevel())
                                .eq(MchServiceArea::getRefCode, base.getRefCode())))) {
                    copies.add(copy.getAreaNo());
                    DataScopeContext.executeWithoutScope(() -> serviceAreaMapper.hardDeleteById(copy.getId()));
                }
            }
            if (!copies.isEmpty()) {
                serviceAreaCells.purge(copies);
            }
            // 多边形项被删（或几何改了 = 指纹变 = 旧项消失）时网格一起清：
            // 不清的话旧网格还会让消费者命中一片已经不存在的范围，而界面上那条早就没了
            serviceAreaCells.purge(gone);
        }

    }



    /**
     * 这家店有没有一条公告正卡在人审里。
     *
     * <p><b>不下发的后果是「说了发布其实没发布」</b>：命中敏感词时后端保留旧公告，
     * 而端上拿到的仍是旧资料 —— 它照样弹「已发布」，输入框还原成上一条。
     * 商家只会以为自己手滑，再改一遍、再送审一次，队列里堆出一串同样的单子。
     *
     * <p>只看最近一条：同一家店重复提交时，人审看的是最后那条，
     * 商家要知道的也是「我最后发的那句在等」。
     */
    private StoreProfileVO.NoticePending pendingNotice(String merchantNo, String storeNo) {
        if (merchantNo == null) {
            return null;
        }
        var q = Wrappers.<MchStoreAudit>lambdaQuery()
                .eq(MchStoreAudit::getEntityNo, merchantNo)
                .eq(MchStoreAudit::getKind, MchStoreAudit.NOTICE)
                .eq(MchStoreAudit::getStatus, MchStoreAudit.PENDING);
        if (storeNo != null && !storeNo.isBlank()) {
            // 存量单没有门店号：它属于哪家说不清，一并显示给这家店也好过瞒着
            q.and(w -> w.isNull(MchStoreAudit::getStoreNo).or().eq(MchStoreAudit::getStoreNo, storeNo));
        }
        q.orderByDesc(MchStoreAudit::getSubmittedAt).last("limit 1");
        MchStoreAudit a = DataScopeContext.executeWithoutScope(() -> storeAuditMapper.selectOne(q));
        return a == null ? null : new StoreProfileVO.NoticePending(a.getContent(), a.getSubmittedAt());
    }

    /**
     * 记下「这句公告是什么时候发的」。
     *
     * <p><b>正文没变就不动它</b>：店主改有效期、改营业时间、换收款号都会走到写库这一步，
     * 顺手刷新时间的话，一句三周前的公告会在买家那边显示成「刚刚更新」——
     * 比不显示时间更糟，因为那是**假的新鲜**。
     *
     * <p>清空公告也不记：那一刻没有公告，时间无处可挂；下次再发时自然会重记。
     */
    private void stampAnnouncedAt(MchStore store, String next) {
        String now = next == null ? "" : next.trim();
        if (now.isEmpty() || now.equals(nz(store.getAnnouncement()).trim())) {
            return;
        }
        store.setAnnouncementAt(System.currentTimeMillis());
    }

    /**
     * 常用公告最多留几条。
     *
     * <p>原先是 5：那时列表只进不出，留多了就是一排删不掉的旧句子。
     * 现在能一条条删，多留几条的成本降下来了 —— 8 条大致覆盖一个店主的全部轮换
     * （到货、售罄、放假、活动各两句），再多这一排要开始滚动。
     */
    private static final int RECENT_MAX = 8;

    /**
     * 把这次用的公告推进「常用」：去重、移到最前、截到 5 条。
     *
     * <p>空公告不进列表 —— 清空公告是个动作，不是一句「常用语」。
     */
    private List<String> pushRecent(String rawJson, String announcement) {
        String now = announcement == null ? "" : announcement.trim();
        List<String> kept = new java.util.ArrayList<>();
        if (!now.isEmpty()) {
            kept.add(now);
        }
        for (String old : readList(rawJson)) {
            if (kept.size() >= RECENT_MAX) {
                break;
            }
            if (old != null && !old.isBlank() && !old.equals(now)) {
                kept.add(old);
            }
        }
        return kept;
    }

    /**
     * 父子归一：**同时勾了「浙江省」和「西湖区」时只留省**。
     *
     * <p>为什么必须在服务端也做一遍（端上已经做了一次）：
     * 老版本的 b-app 会原样回传它那份集合，而覆盖展开走的是国标码前缀 ——
     * 留着子项不会算错范围，但会在运营的待审队列里多出一条永远无意义的
     * 「整个西湖区」（省已经盖住它了），运营点通过或驳回都不改变任何事实。
     *
     * <p>只归一区划之间的父子。聚落（COMMUNITY）在这里留着：
     * 它的归属是 {@code cmt_community.region_code}，这一层拿不到，
     * 而多留一条聚落覆盖项与父项同时存在时，展开结果仍然正确（并集）。
     */
    private static List<AreaCommand> normalize(List<AreaCommand> areas) {
        /*
         * **归一只在同一个 mode 内做。**
         *
         * 「框西湖区，排除文新街道」正是这个功能存在的理由 —— 而排除项的国标码
         * 天然以纳入项为前缀。跨 mode 归一会把它当成冗余子项丢掉，
         * 于是商家勾了排除、保存成功、范围里也确实不见了那一条，货照送。
         */
        java.util.function.Function<AreaCommand, String> modeOf = a ->
                MchServiceArea.MODE_EXCLUDE.equals(a.mode())
                        ? MchServiceArea.MODE_EXCLUDE : MchServiceArea.MODE_INCLUDE;
        /*
         * 参与「前缀即子集」归一的只有**行政区划码**。POLYGON 的 refCode 是几何指纹、
         * UNLIMITED 的是 `*` —— 它们不是区划码，不该被当成谁的父级或子级（ADR-034）。
         * 定长指纹与 `*` 实际不会互为前缀，但把它们显式挡在外面比依赖这个巧合可靠。
         */
        List<AreaCommand> regions = areas.stream()
                .filter(a -> a != null && a.level() != null && a.refCode() != null && !a.refCode().isBlank())
                .filter(a -> !AREA_COMMUNITY.equals(a.level()))
                .filter(a -> !MchServiceArea.LEVEL_POLYGON.equals(a.level())
                        && !MchServiceArea.LEVEL_UNLIMITED.equals(a.level()))
                .toList();
        return areas.stream()
                .filter(a -> a == null || a.refCode() == null || AREA_COMMUNITY.equals(a.level())
                        || MchServiceArea.LEVEL_POLYGON.equals(a.level())
                        || MchServiceArea.LEVEL_UNLIMITED.equals(a.level())
                        || regions.stream().noneMatch(
                                p -> modeOf.apply(p).equals(modeOf.apply(a))
                                        && !p.refCode().equals(a.refCode())
                                        && a.refCode().startsWith(p.refCode())))
                .toList();
    }

    /** 回显覆盖项，名字由后端补 —— 端上只拿到 330106 的话要么显示数字要么再查一次 */
    private List<StoreProfileVO.ServiceAreaVO> areasOf(String merchantNo, String storeNo) {
        return DataScopeContext.executeWithoutScope(() ->
                        serviceAreaMapper.selectList(Wrappers.<MchServiceArea>lambdaQuery()
                                .eq(MchServiceArea::getEntityNo, merchantNo)
                                .eq(MchServiceArea::getStoreNo, storeNo)
                                .eq(MchServiceArea::getChannel, MchServiceArea.BASE_CHANNEL)
                                .ne(MchServiceArea::getLevel, MchServiceArea.LEVEL_PICKUP_POINT)))
                .stream()
                .map(a -> new StoreProfileVO.ServiceAreaVO(
                        a.getLevel(), a.getRefCode(), areaNameOf(a), a.getStatus(), a.getAreaNo(),
                        a.getMode() == null ? MchServiceArea.MODE_INCLUDE : a.getMode(),
                        // 多边形要带几何回去，端上才画得出那片范围；其余粒度库里就是 null
                        a.getGeometry()))
                .toList();
    }

    private String areaNameOf(MchServiceArea a) {
        if (AREA_COMMUNITY.equals(a.getLevel())) {
            return communityNamePort.communityName(a.getRefCode());
        }
        // 区划给整条路径：「浙江省 / 杭州市 / 西湖区」比光一个「西湖区」更不容易选错
        return masterDataPort.regionPathName(a.getRefCode());
    }

    /**
     * 覆盖社区：全量替换而不是追加 —— 勾选面板上的就是最终结果，追加会留下取消不掉的旧勾选。
     *
     * <p><b>按差集增删，不能"先全删再全插"</b>：{@code mch_entity_community} 是逻辑删除
     * （{@code deleted} 标记位），而唯一键 {@code uk_merchant_community(entity_no, community_no)}
     * <b>不含 deleted</b> —— 删掉的行还占着索引位，再插同一个社区就撞键。
     *
     * <p>这个坑最常见的触发场景恰恰是最普通的操作：<b>改公告但不动经营范围</b>。
     * 先前只有入驻审核会调它、一家店只调一次，所以一直没现形。
     */
    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public void syncCommunities(String merchantNo, List<String> communityNos) {
        ownership.lockEntityAndCheck("MAIN", merchantNo);
        if (communityNos == null) {
            return;
        }
        // 入驻/激活这条老入口没有门店上下文：镜像进默认店（激活时 ensureDefaultStore 已先建好）
        syncCommunities(merchantNo, areaStoreNo(merchantNo, null), communityNos);
    }

    /**
     * 服务小区 = 这家门店基础覆盖面上的小区行（主体层不再有覆盖，原 mch_entity_community 退役）。
     * 只替换小区这一层，别的层级不动。
     */
    private void syncCommunities(String merchantNo, String storeNo, List<String> communityNos) {
        lockOwnership(merchantNo, storeNo);
        if (communityNos == null) {
            return;
        }
        mirrorCommunitiesToAreas(merchantNo, storeNo, communityNos);
    }

    private void mirrorCommunitiesToAreas(String merchantNo, String storeNo, List<String> communityNos) {
        replaceAreas(merchantNo, storeNo,
                communityNos.stream().map(c -> new AreaCommand(AREA_COMMUNITY, c)).toList(),
                AREA_COMMUNITY);
    }

    /** 门店基础覆盖面上纳入的小区 */
    private List<String> communitiesOf(String merchantNo, String storeNo) {
        return DataScopeContext.executeWithoutScope(() ->
                serviceAreaMapper.selectList(Wrappers.<MchServiceArea>lambdaQuery()
                        .eq(MchServiceArea::getEntityNo, merchantNo)
                        .eq(MchServiceArea::getStoreNo, storeNo)
                        .eq(MchServiceArea::getChannel, MchServiceArea.BASE_CHANNEL)
                        .eq(MchServiceArea::getLevel, AREA_COMMUNITY)
                        .eq(MchServiceArea::getMode, MchServiceArea.MODE_INCLUDE)
                        .orderByAsc(MchServiceArea::getId))).stream()
                .map(MchServiceArea::getRefCode).toList();
    }

    @Override
    public DeliveryRuleVO deliveryRule(String merchantNo, String storeNo) {
        MchStore st = storeOf(merchantNo, storeNo);
        // 没配过时返回**默认值**：端上拿 null 会渲染出四个空框，店主以为功能坏了
        if (st == null) {
            return new DeliveryRuleVO(DEFAULT_RADIUS_M, 0L, 0L, 0L);
        }
        return new DeliveryRuleVO(
                st.getDeliveryRadiusM() == null ? DEFAULT_RADIUS_M : st.getDeliveryRadiusM(),
                nz(st.getDeliveryMinOrderMinor()), nz(st.getDeliveryFeeMinor()),
                nz(st.getDeliveryFreeThresholdMinor()));
    }

    @Override
    @org.springframework.transaction.annotation.Transactional
    public DeliveryRuleVO saveDeliveryRule(String merchantNo, String storeNo, DeliveryRuleVO rule) {
        lockOwnership(merchantNo, storeNo);
        if (rule == null || rule.radius() <= 0
                || rule.minOrderMinor() < 0 || rule.feeMinor() < 0 || rule.freeThresholdMinor() < 0) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        /*
         * 免配送费门槛低于起送价是**无意义配置**：起送价 30、满 20 免运费，
         * 意味着每一单都免运费 —— 店主以为自己设了门槛，实际等于把配送费关了。
         * 门槛为 0（不免）不在此列。
         */
        if (rule.freeThresholdMinor() > 0 && rule.freeThresholdMinor() < rule.minOrderMinor()) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }

        MchStore st = storeOf(merchantNo, storeNo);
        if (st == null) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        st.setDeliveryRadiusM(rule.radius());
        st.setDeliveryMinOrderMinor(rule.minOrderMinor());
        st.setDeliveryFeeMinor(rule.feeMinor());
        st.setDeliveryFreeThresholdMinor(rule.freeThresholdMinor());
        DataScopeContext.executeWithoutScope(() -> storeMapper.updateById(st));
        return rule;
    }

    /** 指定门店；storeNo 为空时落到主体的任意一家（单店商家的常态）。 */
    private MchStore storeOf(String merchantNo, String storeNo) {
        return DataScopeContext.executeWithoutScope(() ->
                storeMapper.selectOne(Wrappers.<MchStore>lambdaQuery()
                        .eq(MchStore::getEntityNo, merchantNo)
                        .eq(storeNo != null && !storeNo.isBlank(), MchStore::getStoreNo, storeNo)
                        .last("limit 1")));
    }

    private static long nz(Long v) {
        return v == null ? 0L : v;
    }

    /**
     * 这次读写落在哪一行门店。
     *
     * <p><b>不能是「随便一行」</b>：`limit 1` 不带排序时，多门店商家的门面资料
     * 落到哪家由数据库返回顺序决定 —— 线上 M0001 有三家店，地址填在第二家，
     * 而「门店自取」读到第一家（空地址），于是提示「还没填地址」，
     * 商家反复去填也没用，因为他填的和系统读的不是同一行。
     *
     * @param storeNo 请求头 `X-Store-No` 指定的当前门店；为空时取默认店
     */
    private MchStore row(String merchantNo, String storeNo) {
        return DataScopeContext.executeWithoutScope(() ->
                storeMapper.selectOne(Wrappers.<MchStore>lambdaQuery()
                        .eq(MchStore::getEntityNo, merchantNo)
                        .eq(storeNo != null && !storeNo.isBlank(), MchStore::getStoreNo, storeNo)
                        // 没指定就按默认店；同为默认时按建店顺序，保证每次都是同一行
                        .orderByDesc(MchStore::getIsDefault)
                        .orderByAsc(MchStore::getId)
                        .last("limit 1")));
    }

    private MchEntity merchant(String merchantNo) {
        return DataScopeContext.executeWithoutScope(() ->
                merchantMapper.selectOne(Wrappers.<MchEntity>lambdaQuery()
                        .eq(MchEntity::getEntityNo, merchantNo).last("limit 1")));
    }

    private List<String> readList(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        try {
            return json.readValue(raw, new tools.jackson.core.type.TypeReference<List<String>>() {
            });
        } catch (Exception e) {
            return List.of();
        }
    }

    private String writeJson(List<String> values) {
        try {
            return json.writeValueAsString(values == null ? List.of() : values);
        } catch (Exception e) {
            return "[]";
        }
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    // ---------------------------------------------------------------- 门面内容机审

    /**
     * 敏感词表键（**旧源**）。V10 种了 8 个词，注释写着「运营要能随时加词」——
     * 而那个维护页从来没建，四年里它只能靠迁移或 DBA 改。
     *
     * <p>新源是 {@code sys_banned_word}（有理由、有缓存、有运营页，见 V312）。
     * 这里<b>两个都读</b>：直接切过去会静默丢掉这 8 个词，
     * 而「哪些词还在生效」这件事从界面上看不出来 —— 丢了也不会有人发现。
     * 等有人确认过旧表里的词都搬进新表，再把这一段删掉。
     */
    private static final String WORDS_KEY = "store.sensitive-words";
    private static final String WORDS_DEFAULT = "[]";

    /**
     * @return 命中的词；空表示放行
     *
     * <p><b>命中的后果与商品标题不同，这是有意的</b>：这里是转人审并保留旧公告，
     * 那边（{@code MerchantGoodsServiceImpl#submitForAudit}）是当场拒。
     * 公告是店主自发的时效内容（「今日到货」），全部先审后发等于这个功能没用；
     * 而商品本来就要过审，早拒一步省的是审核员的时间。
     * <b>共用一份词表，两种反应</b> —— 词表要统一，处置不该统一。
     */
    private List<String> screen(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        // 新源：运营在「禁售词」页加的词，对公告与商品标题同时生效
        java.util.Optional<ai.neargo.shop.spi.platform.BannedWordPort.Hit> hit =
                bannedWords.firstHit(text);
        if (hit.isPresent()) {
            return List.of(hit.get().word());
        }
        List<String> words;
        try {
            words = json.readValue(settingPort.get(WORDS_KEY, WORDS_DEFAULT),
                    new tools.jackson.core.type.TypeReference<List<String>>() {
                    });
        } catch (RuntimeException e) {
            /*
             * 词表坏了就**放行**，不是拦下。
             * 拦下的话一行坏 JSON 会让全平台的公告都发不出去，而症状是「保存没反应」；
             * 放行的最坏情况是漏审几条，那由人审与举报兜底。
             */
            return List.of();
        }
        return words.stream().filter(w -> w != null && !w.isBlank() && text.contains(w)).toList();
    }

    /** 审批出口（T24 · 方案-第二批审批工作流）：启用后机审命中的公告进人工审核时即送审。 */
    private ObjectProvider<ApprovalPort> approvals;

    @Autowired(required = false)
    public void setApprovals(ObjectProvider<ApprovalPort> value) {
        this.approvals = value;
    }

    private void submitForAudit(String merchantNo, String storeNo, String kind, String content,
                                List<String> hits, Long noticeUntil) {
        MchStoreAudit a = new MchStoreAudit();
        a.setAuditNo(BizKey.next(BizKey.STORE_AUDIT));
        a.setEntityNo(merchantNo);
        /*
         * 门店与有效期都要跟着单子走。
         *
         * 只记商户号的时候，通过之后按商户取第一家店写回 ——
         * 「南门店今天停电」会落到总店的公告上；而有效期没地方存，
         * 审出来的「今日到货」就一直挂着。两个错都不报错，也就都没人发现。
         */
        a.setStoreNo(storeNo);
        a.setNoticeUntil(noticeUntil);
        a.setKind(kind);
        a.setContent(content);
        a.setStatus(MchStoreAudit.PENDING);
        a.setHits(json.writeValueAsString(hits));
        a.setSubmittedAt(System.currentTimeMillis());
        DataScopeContext.executeWithoutScope(() -> storeAuditMapper.insert(a));
        var port = approvals == null ? null : approvals.getIfAvailable();
        if (MchStoreAudit.NOTICE.equals(kind) && port != null
                && port.enabled(ai.neargo.shop.merchant.service.MerchantGovernService.STORE_SIGN_APPROVAL)) {
            var saved = DataScopeContext.executeWithoutScope(() -> storeAuditMapper.selectOne(
                    Wrappers.<MchStoreAudit>lambdaQuery().eq(MchStoreAudit::getAuditNo, a.getAuditNo())));
            var user = SecurityUtils.currentUser().orElse(null);
            port.submit(ai.neargo.shop.merchant.service.MerchantGovernService.STORE_SIGN_APPROVAL, a.getAuditNo(),
                    saved == null || saved.getVersion() == null ? 0 : saved.getVersion(),
                    new ApprovalPort.Submitter(
                            user == null ? "SYSTEM" : user.userNo(), user == null ? "商家" : user.nickname()));
        }
    }
}
