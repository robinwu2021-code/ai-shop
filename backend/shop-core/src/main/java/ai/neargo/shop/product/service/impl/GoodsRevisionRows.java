package ai.neargo.shop.product.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.product.mapper.GoodsRevisionSqlMapper;
import ai.neargo.shop.product.policy.RevisionStates;
import ai.neargo.shop.store.entity.PrdGoods;
import ai.neargo.shop.store.entity.PrdGoodsRevision;
import ai.neargo.shop.store.mapper.GoodsMappers.GoodsMapper;
import ai.neargo.shop.store.mapper.GoodsMappers.GoodsRevisionMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.List;
import org.springframework.stereotype.Component;

/** 商品修订行的读写（门店交易库生成的 Mapper）；业务口径在 {@link GoodsRevisionServiceImpl}。 */
@Component
public class GoodsRevisionRows {

    private final GoodsRevisionMapper revisions;
    private final GoodsRevisionSqlMapper sql;
    private final GoodsMapper goods;

    public GoodsRevisionRows(GoodsRevisionMapper revisions, GoodsRevisionSqlMapper sql, GoodsMapper goods) {
        this.revisions = revisions;
        this.sql = sql;
        this.goods = goods;
    }

    /** 某状态最新的一版 */
    public PrdGoodsRevision latest(String goodsNo, List<String> statuses) {
        return DataScopeContext.executeWithoutScope(() -> revisions.selectOne(Wrappers.<PrdGoodsRevision>lambdaQuery()
                .eq(PrdGoodsRevision::getGoodsNo, goodsNo).in(PrdGoodsRevision::getStatus, statuses)
                .orderByDesc(PrdGoodsRevision::getRevisionNo).last("limit 1")));
    }

    public PrdGoodsRevision latest(String goodsNo, String status) {
        return latest(goodsNo, List.of(status));
    }

    /** 指定修订号；没有返回 null */
    public PrdGoodsRevision find(String goodsNo, int revisionNo) {
        return DataScopeContext.executeWithoutScope(() -> revisions.selectOne(Wrappers.<PrdGoodsRevision>lambdaQuery()
                .eq(PrdGoodsRevision::getGoodsNo, goodsNo).eq(PrdGoodsRevision::getRevisionNo, revisionNo)
                .last("limit 1")));
    }

    public PrdGoodsRevision require(String goodsNo, int revisionNo) {
        PrdGoodsRevision r = find(goodsNo, revisionNo);
        if (r == null) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        return r;
    }

    public List<PrdGoodsRevision> all(String goodsNo) {
        return DataScopeContext.executeWithoutScope(() -> revisions.selectList(Wrappers.<PrdGoodsRevision>lambdaQuery()
                .eq(PrdGoodsRevision::getGoodsNo, goodsNo).orderByDesc(PrdGoodsRevision::getRevisionNo)));
    }

    /** 新起一版：修订号接着最大的（含逻辑删的行），基线 = 当前线上那一版 */
    public PrdGoodsRevision insertNext(String goodsNo, String entityNo, String status, String payload,
                                       String summary, String source, Long baseGoodsVersion) {
        PrdGoodsRevision row = new PrdGoodsRevision();
        row.setGoodsNo(goodsNo);
        row.setEntityNo(entityNo);
        row.setRevisionNo(DataScopeContext.executeWithoutScope(() -> sql.nextRevisionNo(goodsNo)));
        PrdGoodsRevision online = latest(goodsNo, RevisionStates.ONLINE);
        row.setBaseRevision(online == null ? null : online.getRevisionNo());
        row.setBaseGoodsVersion(baseGoodsVersion);
        row.setPayload(payload);
        row.setChangeSummary(summary);
        row.setEntrySource(source == null ? RevisionStates.SRC_MANUAL : source);
        row.setStatus(status);
        DataScopeContext.executeWithoutScope(() -> revisions.insert(row));
        return row;
    }

    public void insert(PrdGoodsRevision row) {
        DataScopeContext.executeWithoutScope(() -> revisions.insert(row));
    }

    public int nextRevisionNo(String goodsNo) {
        return DataScopeContext.executeWithoutScope(() -> sql.nextRevisionNo(goodsNo));
    }

    public void update(PrdGoodsRevision row) {
        DataScopeContext.executeWithoutScope(() -> revisions.updateById(row));
    }

    /** 修订只给商品的主人看；不是自己的按 404 */
    public void requireMine(String merchantNo, String goodsNo) {
        long n = DataScopeContext.executeWithoutScope(() -> goods.selectCount(Wrappers.<PrdGoods>lambdaQuery()
                .eq(PrdGoods::getGoodsNo, goodsNo).eq(PrdGoods::getEntityNo, merchantNo)));
        if (n == 0) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
    }
}
