package ai.neargo.shop.product.service.impl;

import static ai.neargo.shop.product.policy.GoodsKinds.APPROVED;
import static ai.neargo.shop.product.policy.GoodsKinds.AUDITING;
import static ai.neargo.shop.product.policy.GoodsKinds.DRAFT;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.pricing.TaxClass;
import ai.neargo.shop.product.dto.GoodsVO;
import ai.neargo.shop.product.dto.PublishPreviewVO;
import ai.neargo.shop.product.policy.RevisionStates;
import ai.neargo.shop.product.service.GoodsRevisionService;
import ai.neargo.shop.product.service.MerchantGoodsEditService;
import ai.neargo.shop.product.service.MerchantGoodsQueryService;
import ai.neargo.shop.product.service.MerchantGoodsService.SaveCommand;
import ai.neargo.shop.spi.platform.BannedWordPort;
import ai.neargo.shop.spi.platform.ProductPolicyPort;
import ai.neargo.shop.store.entity.PrdGoods;
import ai.neargo.shop.store.entity.PrdGoodsRevision;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class MerchantGoodsEditServiceImpl implements MerchantGoodsEditService {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(MerchantGoodsEditServiceImpl.class);

    private final GoodsSaveEngine engine;
    private final GoodsWriteSupport writes;
    private final GoodsSaveSupport support;
    private final GoodsDraftSwap swap;
    private final PublishPreviewBuilder previews;
    private final GoodsRevisionService revisions;
    private final ListingGate gate;
    private final SpecBaker baker;
    private final StoreShelfRows shelf;
    private final OnSaleEffects effects;
    private final ProductPolicyPort policies;
    private final BannedWordPort bannedWords;
    private final MerchantGoodsQueryService query;
    private final GoodsTaxPreset taxPresets;
    private final TransactionTemplate transactions;

    public MerchantGoodsEditServiceImpl(GoodsSaveEngine engine, GoodsWriteSupport writes, GoodsSaveSupport support,
                                        GoodsDraftSwap swap, PublishPreviewBuilder previews, GoodsRevisionService revisions,
                                        ListingGate gate, SpecBaker baker, StoreShelfRows shelf,
                                        OnSaleEffects effects, ProductPolicyPort policies, BannedWordPort bannedWords,
                                        MerchantGoodsQueryService query, GoodsTaxPreset taxPresets,
                                        @Qualifier(ModuleDataSources.PRODUCT_TX_MANAGER)
                                        PlatformTransactionManager manager) {
        this.engine = engine;
        this.writes = writes;
        this.support = support;
        this.swap = swap;
        this.previews = previews;
        this.revisions = revisions;
        this.gate = gate;
        this.baker = baker;
        this.shelf = shelf;
        this.effects = effects;
        this.policies = policies;
        this.bannedWords = bannedWords;
        this.query = query;
        this.taxPresets = taxPresets;
        this.transactions = new TransactionTemplate(manager);
    }

    @Override
    public GoodsVO save(String merchantNo, SaveCommand cmd) {
        TaxClass taxPreset = taxPresets.forSave(merchantNo, cmd);
        return transactions.execute(status -> engine.save(merchantNo, cmd, false, taxPreset));
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER)
    public GoodsVO submitForAudit(String merchantNo, String goodsNo) {
        String current = BizContext.current().currentStoreNo();
        writes.lockOwnership(merchantNo, current);
        PrdGoods g = writes.mine(merchantNo, goodsNo, true);
        // 已在审 / 已过审 / 已驳回调它什么都不做：端上重复点击是常态，报错只会让商家以为失败又点一次
        if (!DRAFT.equals(g.getAuditStatus())) {
            return query.detail(merchantNo, goodsNo, current);
        }
        requireSubmittable(g);
        if (!support.auditRequired()) {
            // 免审：提交即固化上架；固化失败、准入不过直接抛给就在屏幕前的商家
            String store = current != null && !current.isBlank() ? current : g.getStoreNo();
            gate.requireListable(merchantNo, store, g);
            baker.bakeForPublish(g);
            g.setAuditStatus(APPROVED);
            shelf.openForSale(g, store);
            g.setPendingOnSale(0);
            log.info("[免审] goods.audit=off，提交即过审上架：goods={} merchant={}", g.getGoodsNo(), merchantNo);
            writes.update(g);
            effects.apply(g, true);
        } else {
            // 提交审核就是「我要卖它」：记下意向，过审后转在售
            g.setAuditStatus(AUDITING);
            g.setPendingOnSale(1);
            writes.update(g);
        }
        return query.detail(merchantNo, goodsNo, current);
    }

    @Override
    public PublishPreviewVO publishPreview(String merchantNo, String goodsNo) {
        PrdGoods live = writes.mine(merchantNo, goodsNo, false);
        PrdGoodsRevision draft = revisions.draft(goodsNo);
        if (draft == null) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        return previews.build(live, draft);
    }

    @Override
    public GoodsVO publishDraft(String merchantNo, String goodsNo, Long confirmVersion) {
        TaxClass taxPreset = taxPresets.forGoods(goodsNo);
        return transactions.execute(status -> publish(merchantNo, goodsNo, confirmVersion, taxPreset));
    }

    private GoodsVO publish(String merchantNo, String goodsNo, Long confirmVersion, TaxClass taxPreset) {
        String current = BizContext.current().currentStoreNo();
        writes.lockOwnership(merchantNo, current);
        PrdGoods live = writes.mine(merchantNo, goodsNo, false);
        PrdGoodsRevision draft = revisions.draft(goodsNo);
        if (draft == null) {
            throw BizException.of(ErrorCode.BAD_REQUEST); // 没草稿没什么可发布：端上按钮态漏了
        }
        boolean stale = draft.getBaseGoodsVersion() != null && !draft.getBaseGoodsVersion().equals(live.getVersion());
        if (stale && !live.getVersion().equals(confirmVersion)) {
            throw BizException.of(ErrorCode.GOODS_DRAFT_STALE);
        }
        if (stale) {
            // 确认过的冲突就地重新基线：审核开时草稿还要活到过审那一刻
            draft.setBaseGoodsVersion(live.getVersion());
        }
        if (support.auditRequired()) {
            draft.setStatus(RevisionStates.SUBMITTED);
            revisions.updateDraft(draft);
            return query.detail(merchantNo, goodsNo, current);
        }
        return swap.swap(live, draft, merchantNo, taxPreset);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER)
    public GoodsVO discardDraft(String merchantNo, String goodsNo) {
        String current = BizContext.current().currentStoreNo();
        writes.lockOwnership(merchantNo, current);
        // 先核归属：草稿按 goods_no 查，不核的话拿别家的单号也放弃得掉；没有草稿时是 no-op
        PrdGoods live = writes.mine(merchantNo, goodsNo, false);
        revisions.discardDraft(live.getGoodsNo());
        return query.detail(merchantNo, goodsNo, current);
    }

    /** 拦在进审核队列之前、报错当场说清改什么：建品规则（默认都关）与禁售词（点名那个词） */
    private void requireSubmittable(PrdGoods g) {
        var policy = policies.current();
        if (policy.requireCover() && (g.getCover() == null || g.getCover().isBlank())) {
            throw BizException.of(ErrorCode.GOODS_COVER_REQUIRED);
        }
        String title = g.getTitle() == null ? "" : g.getTitle().strip();
        if (policy.titleMinLength() > 0 && title.length() < policy.titleMinLength()) {
            throw BizException.of(ErrorCode.GOODS_TITLE_TOO_SHORT, policy.titleMinLength());
        }
        if (policy.titleMaxLength() > 0 && title.length() > policy.titleMaxLength()) {
            throw BizException.of(ErrorCode.GOODS_TITLE_TOO_LONG, policy.titleMaxLength());
        }
        bannedWords.firstHit(g.getTitle()).ifPresent(hit -> {
            throw hit.reason() == null || hit.reason().isBlank()
                    ? BizException.of(ErrorCode.GOODS_TITLE_BANNED_WORD, hit.word())
                    : BizException.of(ErrorCode.GOODS_TITLE_BANNED_WORD_REASON, hit.word(), hit.reason());
        });
    }
}
