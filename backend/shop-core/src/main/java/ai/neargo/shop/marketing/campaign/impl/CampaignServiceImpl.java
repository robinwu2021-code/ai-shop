package ai.neargo.shop.marketing.campaign.impl;

import ai.neargo.shop.numbering.DocumentType;
import ai.neargo.shop.numbering.CoreMarketingDocumentNumbers;
import ai.neargo.shop.spi.product.ProductScopeFactsPort;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.marketing.campaign.CampaignService;
import ai.neargo.shop.marketing.campaign.dto.CampaignVO;
import ai.neargo.shop.marketing.campaign.CampaignJson;
import ai.neargo.shop.marketing.campaign.entity.MktCampaign;
import ai.neargo.shop.marketing.campaign.mapper.CampaignMappers.CampaignMapper;
import ai.neargo.shop.promotion.dto.CouponVOs.CouponSaveCmd;
import ai.neargo.shop.promotion.entity.PmtCoupon;
import ai.neargo.shop.promotion.service.CouponTemplateService;
import ai.neargo.common.data.scope.DataScopeContext;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

@Service
public class CampaignServiceImpl implements CampaignService {
    private CoreMarketingDocumentNumbers documentNumbers;
    @org.springframework.beans.factory.annotation.Autowired
    public void setDocumentNumbers(CoreMarketingDocumentNumbers documentNumbers) {
        this.documentNumbers = documentNumbers;
    }

    /**
     * 参与商品归属校验（见 {@link #assertGoodsOwned}）。setter 注入：直接 new 本类的切片测试里没有它时不校验，
     * 运行时它恒在（{@code ProductScopeFactsPortImpl} 是 shop-core 的组件）。
     */
    private ProductScopeFactsPort productFacts;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setProductFacts(ProductScopeFactsPort productFacts) {
        this.productFacts = productFacts;
    }

    private static final String DRAFT = "DRAFT";
    private static final String RUNNING = "RUNNING";
    private static final String PAUSED = "PAUSED";
    private static final String ENDED = "ENDED";

    private static final Set<String> TYPES = Set.of("COUPON", "FULL_CUT", "FLASH", "BUY_GIFT");

    private final CampaignMapper campaignMapper;
    private final CouponTemplateService coupons;
    /** 限时特价的多规格校验要知道商品有几个 SKU。marketing → product 走 Port */
    private final ai.neargo.shop.spi.product.GoodsQueryPort goodsPort;
    private final ObjectMapper json;

    public CampaignServiceImpl(CampaignMapper campaignMapper, CouponTemplateService coupons,
                               ai.neargo.shop.spi.product.GoodsQueryPort goodsPort, ObjectMapper json) {
        this.campaignMapper = campaignMapper;
        this.coupons = coupons;
        this.goodsPort = goodsPort;
        this.json = json;
    }

    @Override
    public List<CampaignVO> list(String merchantNo) {
        return DataScopeContext.executeWithoutScope(() ->
                        documentNumbers.load(DocumentType.MARKETING_ACTIVITY, "CORE_LEGACY", "MKT_CAMPAIGN", campaignMapper.selectList(Wrappers.<MktCampaign>lambdaQuery()
                                .eq(MktCampaign::getEntityNo, merchantNo)
                                .orderByDesc(MktCampaign::getId)), MktCampaign::getCampaignNo, MktCampaign::setDocumentNo))
                .stream().map(this::toVO).toList();
    }

    @Override
    public CampaignVO save(String merchantNo, SaveCommand cmd) {
        return documentNumbers.transaction(java.util.Map.of(DocumentType.MARKETING_ACTIVITY, 1, DocumentType.MARKETING_COUPON_TEMPLATE, 1), () -> saveNumbered(merchantNo, cmd));
    }

    private CampaignVO saveNumbered(String merchantNo, SaveCommand cmd) {
        if (cmd.name() == null || cmd.name().isBlank() || !TYPES.contains(cmd.type())) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        /*
         * 时间区间必须成立。结束早于开始的活动会「永远不生效」——
         * 而商家看到的是一个状态正常、却一单都没优惠到的活动，只会以为是系统没生效。
         */
        if (cmd.endAt() <= cmd.startAt()) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        assertFlashSingleSku(cmd);
        assertStoreScopeAllowed(cmd);

        boolean isNew = cmd.campaignNo() == null || cmd.campaignNo().isBlank();
        MktCampaign c;
        if (isNew) {
            c = new MktCampaign();
            c.setCampaignNo(BizKey.next(BizKey.CAMPAIGN));
            c.setEntityNo(merchantNo);
            c.setType(cmd.type());
            c.setStatus(DRAFT);
            c.setTakenCount(0);
            c.setUsedCount(0);
        } else {
            c = mine(merchantNo, cmd.campaignNo());
            if (ENDED.equals(c.getStatus())) {
                // 已结束的活动改不动：它的数据是历史，改了会让已发生的优惠对不上账
                throw BizException.of(ErrorCode.CONFLICT);
            }
            if (!c.getType().equals(cmd.type())) {
                /*
                 * 类型创建后不可改 —— 改类型等于换一套优惠语义（满减变秒杀），
                 * 而已发出去的券、已参与的订单都是按原语义算的。
                 */
                throw BizException.of(ErrorCode.CONFLICT);
            }
        }

        assertGoodsOwned(c.getTenantNo(), merchantNo, cmd.goodsNos());
        c.setName(cmd.name().trim());
        c.setStartAt(cmd.startAt());
        c.setEndAt(cmd.endAt());
        c.setThresholdMinor(cmd.thresholdMinor());
        c.setDiscountMinor(cmd.discountMinor());
        c.setFlashPriceMinor(cmd.flashPriceMinor());
        c.setBuyN(cmd.buyN());
        c.setGiftM(cmd.giftM());
        c.setGoodsNos(writeJson(cmd.goodsNos()));
        c.setTotalCount(cmd.totalCount());
        // 空串归一成 null：库里「全主体」只有一种表示，读侧才不用判两种「空」
        c.setStoreNo(cmd.storeNo() == null || cmd.storeNo().isBlank() ? null : cmd.storeNo());

        DataScopeContext.executeWithoutScope(() -> {
            if (isNew) {
                documentNumbers.bind(DocumentType.MARKETING_ACTIVITY, "CORE_LEGACY", "MKT_CAMPAIGN", c, c.getCampaignNo(), campaignMapper::insert, MktCampaign::setDocumentNo);
            } else {
                campaignMapper.updateById(c);
            }
            return null;
        });
        syncCoupon(c);
        return toVO(c);
    }

    /**
     * 只有满减能限定门店。
     *
     * <p>判据是「这个活动在哪一刻生效」：满减在**算价**时生效，
     * 那一刻顾客已经选好自提点，货从哪家店出是确定的（V16 起下单按自提点选店）。
     * 限时特价与买赠改的是**商品页的展示**，而浏览商品时自提点还没选 ——
     * 页面无从知道该按哪家店的活动算，于是页面价与下单价会打架。
     *
     * <p>店铺券走的是券的核销链路，门店限定该在券侧做，这里一并挡住。
     */
    private void assertStoreScopeAllowed(SaveCommand cmd) {
        if (cmd.storeNo() == null || cmd.storeNo().isBlank()) {
            return;
        }
        if (!MktCampaign.FULL_CUT.equals(cmd.type())) {
            throw BizException.of(ErrorCode.CAMPAIGN_STORE_UNSUPPORTED);
        }
    }

    /**
     * 参与商品必须是**这家商家自己的货**。
     *
     * <p>此前 goodsNos 照单全收：A 店建一个 ¥0.01 的限时特价、把 B 店的货号填进去，
     * 算价按货号反查活动、不看活动是谁建的 —— B 的货在全平台按 A 定的价卖，B 毫不知情。
     * 与统一模型同一个判据（{@code ProductScopeFactsPort.goodsOwned}，ActivityVersionServiceImpl 的权益商品校验），
     * 不是本店的货一律当不存在（NOT_FOUND）：区分「不存在」与「不是你的」就是一个货号归属探测器。
     */
    private void assertGoodsOwned(String tenantNo, String merchantNo, List<String> goodsNos) {
        if (productFacts == null || goodsNos == null || goodsNos.isEmpty()) {
            return;
        }
        Set<String> nos = new LinkedHashSet<>();
        goodsNos.stream().filter(no -> no != null && !no.isBlank()).forEach(nos::add);
        if (!nos.isEmpty() && !productFacts.goodsOwned(tenantOf(tenantNo), merchantNo, nos)) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
    }

    /** 一期只有 MAIN 租户（BaseEntity 的约定）；新建的行还没落库，租户列为空 */
    private static String tenantOf(String tenantNo) {
        return tenantNo == null || tenantNo.isBlank() ? "MAIN" : tenantNo;
    }

    /**
     * 限时特价**暂不支持多规格商品**。
     *
     * <p>`mkt_campaign` 的模型是「几个商品 + 一个活动价」，没有 SKU 维度。
     * 对多规格商品套用会把所有规格拉到同一个价 —— 实测 10 斤装（¥49.80）与
     * 20 斤装（¥95.80）会一起变成 ¥30.00，**每卖一件大规格就亏一次**。
     *
     * <p>为什么选择在创建时拒绝，而不是「只对某个规格生效」：
     * 商家选的是「这个商品」，他心里想的是哪个规格没人知道，
     * 系统替他猜一个，猜错了是拿他的钱试错。拒绝至少让他立刻知道 ——
     * 而「悄悄不生效」和「悄悄按错价卖」都是他事后才会发现的。
     *
     * <p>正式解法是给活动加 SKU 维度（改表 + 改 B 端表单），需要业务先定
     * 「商品级特价」对多规格到底是什么语义。见 docs/technical/营销枚举对账报告.md §5。
     */
    private void assertFlashSingleSku(SaveCommand cmd) {
        if (!MktCampaign.FLASH.equals(cmd.type()) || cmd.goodsNos() == null || cmd.goodsNos().isEmpty()) {
            return;
        }
        Map<String, Integer> counts = goodsPort.skuCounts(cmd.goodsNos());
        boolean multi = cmd.goodsNos().stream().anyMatch(no -> counts.getOrDefault(no, 1) > 1);
        if (multi) {
            // 专用码：通用的「请求参数有误」会让商家反复改价格与时间，
            // 而问题在于「这件商品有两个规格，而活动价只有一个」
            throw BizException.of(ErrorCode.FLASH_MULTI_SKU_UNSUPPORTED);
        }
    }

    /**
     * 「店铺券」活动 → 一张商家券，领券中心据此发放。券号由活动号推导，重复保存改的是同一张。
     *
     * <p>活动不在进行中就停发；已领的不受影响。每人限领 1 张：活动表单没有这一项。
     */
    private void syncCoupon(MktCampaign c) {
        if (!MktCampaign.COUPON.equals(c.getType())) {
            return;
        }
        coupons.syncCampaign(c.getEntityNo(), new CouponSaveCmd(CouponTemplateService.CAMPAIGN_PREFIX + c.getCampaignNo(),
                c.getName(), PmtCoupon.CASH, c.getDiscountMinor(), null, null, c.getThresholdMinor(), null,
                PmtCoupon.SCOPE_ALL, List.of(), null, PmtCoupon.ABSOLUTE, c.getStartAt(), c.getEndAt(), null,
                PmtCoupon.ISSUE_CENTER, PmtCoupon.REDEEM_ORDER, 1,
                c.getTotalCount() == null || c.getTotalCount() <= 0 ? null : c.getTotalCount(), 1, null),
                MktCampaign.RUNNING.equals(c.getStatus()));
    }

    @Override
    public CampaignVO toggle(String merchantNo, String campaignNo, boolean running) {
        return documentNumbers.transaction(java.util.Map.of(DocumentType.MARKETING_ACTIVITY, 1, DocumentType.MARKETING_COUPON_TEMPLATE, 1), () -> toggleNumbered(merchantNo, campaignNo, running));
    }

    private CampaignVO toggleNumbered(String merchantNo, String campaignNo, boolean running) {
        MktCampaign c = mine(merchantNo, campaignNo);
        /*
         * 只允许 RUNNING ↔ PAUSED，外加 DRAFT → RUNNING（第一次开跑）。
         * ENDED 不可复活：时段已经过去，复活之后「生效中但已过期」没人能解释。
         */
        if (ENDED.equals(c.getStatus())) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        c.setStatus(running ? RUNNING : PAUSED);
        DataScopeContext.executeWithoutScope(() -> campaignMapper.updateById(c));
        // 券要跟着停发：商家点了暂停，领券中心就不该再发；已领的不受影响
        syncCoupon(c);
        return toVO(c);
    }

    @Override
    public String storeOf(String merchantNo, String campaignNo) {
        return mine(merchantNo, campaignNo).getStoreNo();
    }

    private MktCampaign mine(String merchantNo, String campaignNo) {
        MktCampaign c = DataScopeContext.executeWithoutScope(() ->
                documentNumbers.loadOne(DocumentType.MARKETING_ACTIVITY, "CORE_LEGACY", "MKT_CAMPAIGN", campaignMapper.selectOne(Wrappers.<MktCampaign>lambdaQuery()
                        .eq(MktCampaign::getCampaignNo, campaignNo).last("limit 1")), MktCampaign::getCampaignNo, MktCampaign::setDocumentNo));
        // 不区分「不存在」与「不是你的」：区分了就是一个活动归属探测器
        if (c == null || !merchantNo.equals(c.getEntityNo())) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        return c;
    }

    private CampaignVO toVO(MktCampaign c) {
        return new CampaignVO(c.getCampaignNo(), c.getEntityNo(), c.getType(), c.getName(),
                c.getStatus(), nz(c.getStartAt()), nz(c.getEndAt()),
                c.getThresholdMinor(), c.getDiscountMinor(), c.getFlashPriceMinor(),
                c.getBuyN(), c.getGiftM(), readList(c.getGoodsNos()),
                c.getTotalCount(), c.getTakenCount(),
                c.getUsedCount() == null ? 0 : c.getUsedCount(),
                c.getStoreNo()).withDocumentNo(c.getDocumentNo());
    }

    /**
     * 读参与商品。走 {@link CampaignJson} 而不是直接 readValue ——
     * H2 会把整个 JSON 数组再包一层字符串，直接解析会静默得到空列表，
     * 于是「参与商品」在测试环境永远是空的（本类此前就是这样）。
     */
    private List<String> readList(String raw) {
        return CampaignJson.readStringList(json, raw);
    }

    private String writeJson(List<String> v) {
        return v == null || v.isEmpty() ? null : json.writeValueAsString(v);
    }

    private static long nz(Long v) {
        return v == null ? 0L : v;
    }
    // ---------------------------------------------------------------- 平台侧（P-7.2）

    @Override
    public List<CampaignVO> opsCampaigns(String status, boolean showArchived) {
        // 不绕过：运营端的全量活动队列，理由同 OpsCouponService#list
        return documentNumbers.load(DocumentType.MARKETING_ACTIVITY, "CORE_LEGACY", "MKT_CAMPAIGN", campaignMapper.selectList(Wrappers.<MktCampaign>lambdaQuery()
                        .eq(status != null && !status.isBlank(), MktCampaign::getStatus, status)
                        // 已归档的默认不出现 —— 否则「归档」这个动作在页面上看不出效果
                        .isNull(!showArchived, MktCampaign::getArchivedAt)
                        .orderByDesc(MktCampaign::getId)), MktCampaign::getCampaignNo, MktCampaign::setDocumentNo).stream()
                .map(this::toVO).toList();
    }

    @Override
    @Transactional
    public CampaignVO opsToggle(String campaignNo, boolean running, String reason, String operatorNo) {
        if (reason == null || reason.isBlank()) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        MktCampaign c = DataScopeContext.executeWithoutScope(() ->
                documentNumbers.loadOne(DocumentType.MARKETING_ACTIVITY, "CORE_LEGACY", "MKT_CAMPAIGN", campaignMapper.selectOne(Wrappers.<MktCampaign>lambdaQuery()
                        .eq(MktCampaign::getCampaignNo, campaignNo).last("limit 1")), MktCampaign::getCampaignNo, MktCampaign::setDocumentNo));
        if (c == null) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        if ("ENDED".equals(c.getStatus())) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        c.setStatus(running ? "RUNNING" : "PAUSED");
        DataScopeContext.executeWithoutScope(() -> campaignMapper.updateById(c));
        return toVO(c);
    }

}
