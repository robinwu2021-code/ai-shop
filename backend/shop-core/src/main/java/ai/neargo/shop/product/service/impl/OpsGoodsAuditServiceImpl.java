package ai.neargo.shop.product.service.impl;

import static ai.neargo.shop.product.policy.GoodsKinds.APPROVED;
import static ai.neargo.shop.product.policy.GoodsKinds.AUDITING;
import static ai.neargo.shop.product.policy.GoodsKinds.DRAFT;
import static ai.neargo.shop.product.policy.GoodsKinds.REJECTED;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.pricing.TaxClass;
import ai.neargo.shop.product.dto.GoodsVO;
import ai.neargo.shop.product.policy.RevisionStates;
import ai.neargo.shop.product.service.GoodsRevisionService;
import ai.neargo.shop.product.service.MerchantGoodsService.SaveCommand;
import ai.neargo.shop.product.service.OpsGoodsAuditService;
import ai.neargo.shop.store.entity.PrdGoods;
import ai.neargo.shop.store.entity.PrdGoodsRevision;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 平台审核（与旧 {@code MerchantGoodsServiceImpl#audit} 同口径）。 */
@Service
public class OpsGoodsAuditServiceImpl implements OpsGoodsAuditService {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(OpsGoodsAuditServiceImpl.class);
    /** 过审换版的发布人是平台审核，不是商家：历史里要分得开 */
    private static final String PLATFORM_AUDIT = "PLATFORM_AUDIT";

    private final GoodsWriteSupport writes;
    private final GoodsRevisionService revisions;
    private final GoodsDraftSwap swap;
    private final GoodsCommands commands;
    private final ListingGate gate;
    private final SpecBaker baker;
    private final StoreShelfRows shelf;
    private final OnSaleEffects effects;
    private final GoodsDetailReader reader;
    private final GoodsTaxPreset taxPresets;
    private final TransactionTemplate transactions;

    public OpsGoodsAuditServiceImpl(GoodsWriteSupport writes, GoodsRevisionService revisions, GoodsDraftSwap swap,
                                    GoodsCommands commands, ListingGate gate, SpecBaker baker,
                                    StoreShelfRows shelf, OnSaleEffects effects, GoodsDetailReader reader,
                                    GoodsTaxPreset taxPresets,
                                    @Qualifier(ModuleDataSources.PRODUCT_TX_MANAGER)
                                    PlatformTransactionManager manager) {
        this.writes = writes;
        this.revisions = revisions;
        this.swap = swap;
        this.commands = commands;
        this.gate = gate;
        this.baker = baker;
        this.shelf = shelf;
        this.effects = effects;
        this.reader = reader;
        this.taxPresets = taxPresets;
        this.transactions = new TransactionTemplate(manager);
    }

    @Override
    public GoodsVO audit(String goodsNo, boolean approved, String reason) {
        TaxClass taxPreset = approved ? taxPresets.forGoods(goodsNo) : null;
        return transactions.execute(status -> decide(goodsNo, approved, reason, taxPreset));
    }

    private GoodsVO decide(String goodsNo, boolean approved, String reason, TaxClass taxPreset) {
        if (!approved && (reason == null || reason.isBlank())) {
            throw BizException.of(ErrorCode.BAD_REQUEST); // 不写理由的驳回等于让商家猜着改
        }
        PrdGoods g = writes.lockByNo(goodsNo);
        PrdGoodsRevision submitted = revisions.submittedDraft(g.getGoodsNo());
        if (submitted == null && !AUDITING.equals(g.getAuditStatus()) && !DRAFT.equals(g.getAuditStatus())) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        if (!approved && submitted != null) {
            // 驳回的是在售商品的草稿：那一版留在历史里，内容复制成一份编辑中的新草稿；线上照卖
            revisions.rejectDraft(submitted, reason.trim());
            g.setAuditStatus(APPROVED);
            g.setAuditReason(reason.trim());
            writes.update(g);
            return reader.read(g, BizContext.current().currentStoreNo());
        }
        g.setAuditStatus(approved ? APPROVED : REJECTED);
        // 原因落在商品行上，是商家能看到的那半边；过审清空，旧原因留着会被当成「还有问题没改完」
        g.setAuditReason(approved ? null : reason.trim());
        if (!approved) {
            shelf.takeDown(g); // 驳回同时下架：结论要落到买家看得见的地方
            revisions.recordRejected(goodsNo, reason.trim());
        } else if (submitted != null) {
            return approveDraft(g, submitted, taxPreset);
        } else if (Integer.valueOf(1).equals(g.getPendingOnSale())) {
            listIfPossible(g);
        }
        if (approved) {
            g.setPlatformSuspended(0); // 过审就是平台放行，包括没有上架意向、过审后仍停售的
        }
        // 用完清零：留着的话下一次审核会把一个过期的意向再兑现一遍
        g.setPendingOnSale(0);
        writes.update(g);
        effects.apply(g, Integer.valueOf(1).equals(g.getOnSale()));
        return reader.read(g, BizContext.current().currentStoreNo());
    }

    /** 过审在售商品的草稿：换得上就换版；换不上（闸门或规格）旧版继续卖、草稿退回编辑态 */
    private GoodsVO approveDraft(PrdGoods g, PrdGoodsRevision submitted, TaxClass taxPreset) {
        String blocker = swapBlocker(g, submitted);
        if (blocker != null) {
            log.warn("[换版] 过审换版被拦，旧版继续卖、草稿退回编辑态：goods={} reason={}", g.getGoodsNo(), blocker);
            submitted.setStatus(RevisionStates.EDITING);
            revisions.updateDraft(submitted);
            writes.update(g);
            return reader.read(g, BizContext.current().currentStoreNo());
        }
        // 先落下 APPROVED + 清空原因；换版内部按编号重读商品行，读到的就是这一版
        writes.update(g);
        return swap.swap(g, submitted, PLATFORM_AUDIT, taxPreset);
    }

    /** 过审兑现上架意向；闸门或规格不过就保持下架待商家处理，不让整次审核失败 */
    private void listIfPossible(PrdGoods g) {
        try {
            gate.requireListable(g.getEntityNo(), listingStore(g), g);
            baker.bakeForPublish(g);
            shelf.openForSale(g, listingStore(g));
        } catch (BizException e) {
            log.warn("[上架烘焙] 过审商品的规格解析失败，保持下架待商家处理：goods={} msg={}", g.getGoodsNo(), e.getMessage());
        }
    }

    /** 换版会不会被拦：在售时按上架闸门判一次，规格固化有认不出的选项；返回拦的原因，不拦返回 null */
    private String swapBlocker(PrdGoods live, PrdGoodsRevision draft) {
        SaveCommand cmd = commands.parse(draft.getPayload());
        if (cmd == null) {
            return "草稿解析失败";
        }
        String categoryNo = cmd.stdNo() == null || cmd.stdNo().isBlank() ? cmd.categoryNo() : commands.applyStd(cmd).categoryNo();
        if (Integer.valueOf(1).equals(live.getOnSale())) {
            try {
                gate.requireListable(live.getEntityNo(), listingStore(live), categoryNo,
                        cmd.skus().stream().map(s -> s.skuNo()).toList());
            } catch (BizException e) {
                return e.getMessage();
            }
        }
        String groups = commands.specGroupsJson(cmd.specGroups());
        BakedSpecs baked = groups.isBlank() ? null : baker.bake(live.getEntityNo(), categoryNo, groups);
        return baked != null && !baked.unresolved().isEmpty() ? String.join("、", baked.unresolved()) : null;
    }

    private static String listingStore(PrdGoods g) {
        String current = BizContext.current().currentStoreNo();
        return current != null && !current.isBlank() ? current : g.getStoreNo();
    }
}
