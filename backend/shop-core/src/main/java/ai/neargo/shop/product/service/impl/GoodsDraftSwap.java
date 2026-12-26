package ai.neargo.shop.product.service.impl;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.pricing.TaxClass;
import ai.neargo.shop.product.dto.GoodsVO;
import ai.neargo.shop.product.service.GoodsRevisionService;
import ai.neargo.shop.product.service.MerchantGoodsService.SaveCommand;
import ai.neargo.shop.store.entity.PrdGoods;
import ai.neargo.shop.store.entity.PrdGoodsRevision;
import org.springframework.stereotype.Component;

/** 草稿换版：草稿标为上线，再把草稿原样走一遍保存全链路（换版模式）。免审发布与运营过审共用。 */
@Component
public class GoodsDraftSwap {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(GoodsDraftSwap.class);

    private final GoodsRevisionService revisions;
    private final GoodsSaveEngine engine;
    private final GoodsCommands commands;

    public GoodsDraftSwap(GoodsRevisionService revisions, GoodsSaveEngine engine, GoodsCommands commands) {
        this.revisions = revisions;
        this.engine = engine;
        this.commands = commands;
    }

    /** @param taxPreset 换版这一刻的门店预设税别，给草稿里新加的规格用 */
    public GoodsVO swap(PrdGoods live, PrdGoodsRevision draft, String publishedBy, TaxClass taxPreset) {
        SaveCommand cmd = commands.parse(draft.getPayload());
        if (cmd == null) {
            log.warn("[换版] 草稿 payload 解析失败：goods={}", draft.getGoodsNo());
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        revisions.publishDraft(draft, publishedBy);
        return engine.save(live.getEntityNo(), cmd, true, taxPreset);
    }
}
