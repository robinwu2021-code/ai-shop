package ai.neargo.shop.product.service.impl;

import static ai.neargo.shop.product.policy.GoodsKinds.APPROVED;
import static ai.neargo.shop.product.policy.GoodsKinds.AUDITING;
import static ai.neargo.shop.product.policy.GoodsKinds.DRAFT;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.pricing.TaxClass;
import ai.neargo.shop.product.dto.GoodsVO;
import ai.neargo.shop.product.service.GoodsRevisionService;
import ai.neargo.shop.product.service.MerchantGoodsQueryService;
import ai.neargo.shop.product.service.MerchantGoodsService.SaveCommand;
import ai.neargo.shop.store.entity.PrdGoods;
import ai.neargo.shop.store.mapper.GoodsMappers.GoodsMapper;
import org.springframework.stereotype.Component;

/**
 * 商品保存引擎（与旧 {@code MerchantGoodsServiceImpl#save} 同口径）。在售商品的修改存成草稿、线上不动；
 * 其余直接改主行并下架送审（新建与草稿态留在草稿）。{@code publishing} = 草稿换版：原样走一遍全链路，
 * 但跳过「转草稿」「置待审」「下架」「记一版」四段，最后按上架闸门判一次、固化规格、置过审。
 */
@Component
public class GoodsSaveEngine {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(GoodsSaveEngine.class);

    private final GoodsWriteSupport writes;
    private final GoodsMapper goods;
    private final GoodsCommands commands;
    private final GoodsFieldApplier applier;
    private final GoodsSaveSupport support;
    private final ListingGate gate;
    private final SpecBaker baker;
    private final GoodsSkuWriter skuWriter;
    private final StoreShelfRows shelf;
    private final OnSaleEffects effects;
    private final GoodsRevisionService revisions;
    private final MerchantGoodsQueryService query;

    public GoodsSaveEngine(GoodsWriteSupport writes, GoodsMapper goods, GoodsCommands commands, GoodsFieldApplier applier,
                           GoodsSaveSupport support, ListingGate gate, SpecBaker baker, GoodsSkuWriter skuWriter,
                           StoreShelfRows shelf, OnSaleEffects effects, GoodsRevisionService revisions,
                           MerchantGoodsQueryService query) {
        this.writes = writes;
        this.goods = goods;
        this.commands = commands;
        this.applier = applier;
        this.support = support;
        this.gate = gate;
        this.baker = baker;
        this.skuWriter = skuWriter;
        this.shelf = shelf;
        this.effects = effects;
        this.revisions = revisions;
        this.query = query;
    }

    /** @param taxPreset 新规格要带的税别，由调用方在事务开始之前读好（{@link GoodsTaxPreset}） */
    public GoodsVO save(String merchantNo, SaveCommand given, boolean publishing, TaxClass taxPreset) {
        String current = BizContext.current().currentStoreNo();
        writes.lockOwnership(merchantNo, current);
        // 没有 SKU 价格无从谈起，上架后 C 端会显示 ¥0；类目必填
        if (blank(given.title()) || given.skus() == null || given.skus().isEmpty() || blank(given.categoryNo())) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        boolean isNew = blank(given.goodsNo());
        // 先取商品行锁再读标准品、类目或草稿，避免等锁前建立旧的事务快照
        PrdGoods g = isNew ? support.newGoods(merchantNo) : writes.mine(merchantNo, given.goodsNo(), true);
        SaveCommand cmd = commands.applyStd(given);
        gate.requireInStore(merchantNo, current, blank(cmd.categoryNo()) ? g.getCategoryNo() : cmd.categoryNo());
        support.applyFreightTemplate(g, isNew, cmd.freightTemplateNo());
        if (!isNew && on(g.getOnSale()) && !publishing) {
            return saveAsDraft(g, cmd, current);
        }
        applier.apply(merchantNo, g, cmd, isNew);
        boolean stayDraft = isNew || DRAFT.equals(g.getAuditStatus());
        if (!publishing) {
            g.setAuditStatus(stayDraft ? DRAFT : AUDITING);
            g.setPendingOnSale(on(g.getOnSale()) ? 1 : 0);
            shelf.takeDown(g);
        }
        if (isNew) {
            DataScopeContext.executeWithoutScope(() -> goods.insert(g));
        } else {
            writes.update(g);
            support.writeDuration(g);
            if (!publishing) {
                // 直接改了主行 = 送审的是这一版；之前提交的草稿基于旧内容，留着会被过审原样换上来
                revisions.withdrawSubmitted(g.getGoodsNo());
            }
        }
        support.publishSkuUpserted(merchantNo, g,
                skuWriter.save(merchantNo, g.getGoodsNo(), g.getStoreNo(), cmd.skus(), cmd.specGroups(), taxPreset));
        if (!publishing) {
            revisions.recordSave(g.getGoodsNo(), g.getEntityNo(), commands.write(cmd), commands.summarize(g, cmd),
                    cmd.entrySource());
        }
        return finish(merchantNo, g, stayDraft, publishing);
    }

    private GoodsVO finish(String merchantNo, PrdGoods g, boolean stayDraft, boolean publishing) {
        if (publishing) {
            // 换版后仍在架 = 新版本此刻要对买家可见，草稿可能换了类目：照上架闸门判一次
            if (on(g.getOnSale())) {
                gate.requireListable(g.getEntityNo(), listingStore(g), g);
            }
            approve(g);
            if (on(g.getOnSale())) {
                shelf.seedIfMissing(g); // 换版不改变哪家店在卖，只把还没有门店行的播齐
            }
            effects.apply(g, on(g.getOnSale()));
        } else if (!stayDraft && !support.auditRequired()) {
            if (on(g.getPendingOnSale())) {
                gate.requireListable(merchantNo, listingStore(g), g);
                shelf.openForSale(g, listingStore(g));
            }
            log.info("[免审] goods.audit=off，保存即过审：goods={} merchant={}", g.getGoodsNo(), merchantNo);
            approve(g);
            effects.apply(g, on(g.getOnSale()));
        } else {
            // 改动后强制下架，池要跟着撤：否则改成别的东西之后旧条目还挂在买家的社区列表里
            effects.apply(g, false);
        }
        return query.detail(g.getEntityNo(), g.getGoodsNo(), BizContext.current().currentStoreNo());
    }

    /** 过审：固化规格、置 APPROVED；在不在售由门店层先定好 */
    private void approve(PrdGoods g) {
        baker.bakeForPublish(g);
        g.setAuditStatus(APPROVED);
        g.setPlatformSuspended(0);
        g.setPendingOnSale(0);
        writes.update(g);
    }

    /** 在售商品的修改：存草稿、线上不动，回的是线上版 */
    private GoodsVO saveAsDraft(PrdGoods live, SaveCommand cmd, String current) {
        writes.lockOwnership(live.getEntityNo(), live.getStoreNo());
        skuWriter.requireBarcodesFree(live, cmd.skus());
        revisions.saveDraft(live.getGoodsNo(), live.getEntityNo(), live.getVersion(), commands.write(cmd),
                commands.summarize(live, cmd), cmd.entrySource());
        return query.detail(live.getEntityNo(), live.getGoodsNo(), current);
    }

    /** 不在 B 端当前门店上下文里时（运营过审），按商品自己的归属门店判经营类目 */
    private static String listingStore(PrdGoods g) {
        String current = BizContext.current().currentStoreNo();
        return current != null && !current.isBlank() ? current : g.getStoreNo();
    }

    private static boolean on(Integer flag) {
        return Integer.valueOf(1).equals(flag);
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
