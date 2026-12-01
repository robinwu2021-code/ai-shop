package ai.neargo.shop.product.service.impl;

import static ai.neargo.shop.product.policy.RevisionStates.DRAFT_STATES;
import static ai.neargo.shop.product.policy.RevisionStates.ONLINE;

import ai.neargo.shop.product.dto.GoodsDiffs;
import ai.neargo.shop.product.dto.GoodsRevisionVO;
import ai.neargo.shop.product.service.GoodsRevisionService.Snapshot;
import ai.neargo.shop.product.service.MerchantGoodsService.SaveCommand;
import ai.neargo.shop.store.entity.PrdGoodsRevision;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;

/** 商品修订的对外形状：列表条目、带两份差异的详情、快照。 */
final class GoodsRevisionViews {

    private GoodsRevisionViews() {
    }

    /** 两份差异：相对它的基线（这一版改了什么）、相对线上（取回它会改掉什么） */
    static GoodsRevisionVO detail(PrdGoodsRevision r, PrdGoodsRevision base, PrdGoodsRevision online) {
        SaveCommand mine = parse(r.getPayload());
        return new GoodsRevisionVO(r.getRevisionNo(), r.getStatus(), r.getEntrySource(), r.getChangeSummary(),
                r.getCreatedBy(), r.getCreatedAt(), r.getPublishedBy(), r.getPublishedAt(), r.getRejectReason(),
                GoodsDiffs.between(base == null ? null : parse(base.getPayload()), mine),
                online == null || online.getRevisionNo().equals(r.getRevisionNo()) ? List.of()
                        : GoodsDiffs.between(parse(online.getPayload()), mine),
                // 线上在售那一版取回毫无意义；当前草稿本来就在编辑，取回它也一样
                !ONLINE.equals(r.getStatus()) && !DRAFT_STATES.contains(r.getStatus()));
    }

    static GoodsRevisionVO brief(PrdGoodsRevision r) {
        return new GoodsRevisionVO(r.getRevisionNo() == null ? 0 : r.getRevisionNo(), r.getStatus(), r.getEntrySource(),
                r.getChangeSummary(), r.getCreatedBy(), r.getCreatedAt(), r.getPublishedBy(), r.getPublishedAt(),
                r.getRejectReason(), null, null, false);
    }

    static Snapshot snap(PrdGoodsRevision r) {
        return r == null ? null : new Snapshot(r.getRevisionNo(), r.getPayload(), r.getPublishedBy());
    }

    /** 老快照字段对不上时当没有：差异页少一块，好过整页打不开 */
    private static SaveCommand parse(String payload) {
        if (payload == null || payload.isBlank()) {
            return null;
        }
        try {
            return new ObjectMapper().readValue(payload, SaveCommand.class);
        } catch (Exception e) {
            return null;
        }
    }
}
