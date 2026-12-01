package ai.neargo.shop.product.service.impl;

import static ai.neargo.shop.product.policy.RevisionStates.DRAFT;
import static ai.neargo.shop.product.policy.RevisionStates.DISCARDED;
import static ai.neargo.shop.product.policy.RevisionStates.DRAFT_STATES;
import static ai.neargo.shop.product.policy.RevisionStates.EDITING;
import static ai.neargo.shop.product.policy.RevisionStates.ONLINE;
import static ai.neargo.shop.product.policy.RevisionStates.REJECTED;
import static ai.neargo.shop.product.policy.RevisionStates.SRC_MANUAL;
import static ai.neargo.shop.product.policy.RevisionStates.SUBMITTED;
import static ai.neargo.shop.product.policy.RevisionStates.SUPERSEDED;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.product.dto.GoodsRevisionVO;
import ai.neargo.shop.product.service.GoodsRevisionService;
import ai.neargo.shop.store.entity.PrdGoodsRevision;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.stereotype.Service;

/**
 * 商品修订（门店交易库生成的 Mapper）。一件商品同时最多一份草稿（EDITING / SUBMITTED），
 * 线上一版 ONLINE；发布时旧线上转 SUPERSEDED。旧链路的「保存即一版」用 DRAFT 状态。
 */
@Service
public class GoodsRevisionServiceImpl implements GoodsRevisionService {

    private final GoodsRevisionRows rows;

    public GoodsRevisionServiceImpl(GoodsRevisionRows rows) {
        this.rows = rows;
    }

    @Override
    public void recordSave(String goodsNo, String entityNo, String payload, String changeSummary, String entrySource) {
        PrdGoodsRevision pending = rows.latest(goodsNo, DRAFT);
        if (pending == null) {
            rows.insertNext(goodsNo, entityNo, DRAFT, payload, changeSummary, entrySource, null);
            return;
        }
        // 审核前连改几次是同一版：覆盖待审那一版，不叠出一串没人审过的版本
        pending.setPayload(payload);
        pending.setChangeSummary(changeSummary);
        pending.setEntrySource(entrySource == null ? SRC_MANUAL : entrySource);
        rows.update(pending);
    }

    @Override
    public void recordPublished(String goodsNo, String publishedBy) {
        PrdGoodsRevision pending = rows.latest(goodsNo, DRAFT);
        if (pending != null) {
            goOnline(pending, publishedBy); // 没有待审版本（免审、老数据）就不记，不凭空造一版
        }
    }

    @Override
    public void recordRejected(String goodsNo, String reason) {
        PrdGoodsRevision pending = rows.latest(goodsNo, DRAFT);
        if (pending != null) {
            pending.setStatus(REJECTED);
            pending.setRejectReason(reason);
            rows.update(pending);
        }
    }

    @Override
    public List<GoodsRevisionVO> list(String merchantNo, String goodsNo) {
        rows.requireMine(merchantNo, goodsNo);
        return rows.all(goodsNo).stream().map(r -> GoodsRevisionViews.brief(r).withoutDiffs()).toList();
    }

    @Override
    public GoodsRevisionVO detail(String merchantNo, String goodsNo, int revisionNo) {
        rows.requireMine(merchantNo, goodsNo);
        PrdGoodsRevision r = rows.require(goodsNo, revisionNo);
        PrdGoodsRevision base = r.getBaseRevision() == null ? null : rows.require(goodsNo, r.getBaseRevision());
        return GoodsRevisionViews.detail(r, base, rows.latest(goodsNo, ONLINE));
    }

    @Override
    public GoodsRevisionVO fork(String merchantNo, String goodsNo, int revisionNo) {
        rows.requireMine(merchantNo, goodsNo);
        PrdGoodsRevision src = rows.require(goodsNo, revisionNo);
        if (ONLINE.equals(src.getStatus())) {
            throw BizException.of(ErrorCode.BAD_REQUEST); // 取回线上那一版 = 什么都不做，不如拒
        }
        recordSave(goodsNo, src.getEntityNo(), src.getPayload(), "取回 v" + revisionNo, src.getEntrySource());
        return GoodsRevisionViews.brief(rows.latest(goodsNo, DRAFT)).withoutDiffs();
    }

    @Override
    public Snapshot onlineSnapshot(String goodsNo) {
        return GoodsRevisionViews.snap(rows.latest(goodsNo, ONLINE));
    }

    @Override
    public Snapshot pendingBaseSnapshot(String goodsNo) {
        PrdGoodsRevision d = draft(goodsNo);
        PrdGoodsRevision p = d != null ? d : rows.latest(goodsNo, DRAFT);
        return p == null || p.getBaseRevision() == null ? null : GoodsRevisionViews.snap(rows.find(goodsNo, p.getBaseRevision()));
    }

    @Override
    public PrdGoodsRevision draft(String goodsNo) {
        return rows.latest(goodsNo, DRAFT_STATES);
    }

    @Override
    public PrdGoodsRevision submittedDraft(String goodsNo) {
        return rows.latest(goodsNo, SUBMITTED);
    }

    @Override
    public void saveDraft(String goodsNo, String entityNo, Long baseGoodsVersion, String payload,
                          String changeSummary, String entrySource) {
        PrdGoodsRevision d = draft(goodsNo);
        if (d == null) {
            rows.insertNext(goodsNo, entityNo, EDITING, payload, changeSummary, entrySource, baseGoodsVersion);
            return;
        }
        // 内容没变不动它：待审的草稿原样再存一次，不该把它从审核队列里撤下来
        if (payload.equals(d.getPayload())) {
            return;
        }
        d.setPayload(payload);
        d.setStatus(EDITING);
        d.setChangeSummary(changeSummary);
        d.setEntrySource(entrySource == null ? SRC_MANUAL : entrySource);
        rows.update(d);
    }

    @Override
    public void updateDraft(PrdGoodsRevision draft) {
        rows.update(draft);
    }

    @Override
    public void publishDraft(PrdGoodsRevision draft, String publishedBy) {
        goOnline(draft, publishedBy);
    }

    @Override
    public void rejectDraft(PrdGoodsRevision draft, String reason) {
        draft.setStatus(REJECTED);
        draft.setRejectReason(reason);
        rows.update(draft);
        // 驳回后原样起一份编辑中的草稿：商家照着驳回理由改，不必从头再录
        PrdGoodsRevision next = new PrdGoodsRevision();
        next.setGoodsNo(draft.getGoodsNo());
        next.setEntityNo(draft.getEntityNo());
        next.setRevisionNo(rows.nextRevisionNo(draft.getGoodsNo()));
        next.setBaseRevision(draft.getBaseRevision());
        next.setBaseGoodsVersion(draft.getBaseGoodsVersion());
        next.setPayload(draft.getPayload());
        next.setChangeSummary(draft.getChangeSummary());
        next.setEntrySource(draft.getEntrySource());
        next.setStatus(EDITING);
        rows.insert(next);
    }

    @Override
    public void discardDraft(String goodsNo) {
        PrdGoodsRevision d = draft(goodsNo);
        if (d != null) {
            d.setStatus(DISCARDED);
            rows.update(d);
        }
    }

    @Override
    public void withdrawSubmitted(String goodsNo) {
        PrdGoodsRevision d = submittedDraft(goodsNo);
        if (d != null) {
            d.setStatus(EDITING);
            rows.update(d);
        }
    }

    /** 这一版上线：原线上那一版转 SUPERSEDED */
    private void goOnline(PrdGoodsRevision r, String publishedBy) {
        PrdGoodsRevision online = rows.latest(r.getGoodsNo(), ONLINE);
        if (online != null) {
            online.setStatus(SUPERSEDED);
            rows.update(online);
        }
        r.setStatus(ONLINE);
        r.setPublishedBy(publishedBy);
        r.setPublishedAt(LocalDateTime.now());
        rows.update(r);
    }
}
