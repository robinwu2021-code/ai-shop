package ai.neargo.shop.product.service.impl;

import static ai.neargo.shop.product.policy.GoodsKinds.AUDITING;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.product.dto.GoodsVO;
import ai.neargo.shop.product.dto.OpsGoodsListVO;
import ai.neargo.shop.product.dto.PublishPreviewVO;
import ai.neargo.shop.product.policy.RevisionStates;
import ai.neargo.shop.product.service.GoodsRevisionService;
import ai.neargo.shop.product.service.OpsGoodsQueryService;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.store.entity.PrdGoods;
import ai.neargo.shop.store.entity.PrdGoodsRevision;
import ai.neargo.shop.store.mapper.GoodsMappers.GoodsMapper;
import ai.neargo.shop.store.mapper.GoodsMappers.GoodsRevisionMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import java.util.List;
import org.springframework.stereotype.Service;

/** 运营端读商品。商品行与修订行的查询都不豁免数据域：运营的可见范围由数据域定，B 端路径上传漏一次参数就会把全平台开出去。 */
@Service
public class OpsGoodsQueryServiceImpl implements OpsGoodsQueryService {

    private final GoodsMapper goods;
    private final GoodsRevisionMapper revisionRows;
    private final MerchantGoodsFilters filters;
    private final GoodsDetailReader reader;
    private final OpsGoodsListAssembler listRows;
    private final PublishPreviewBuilder previews;
    private final GoodsRevisionService revisions;
    private final MerchantQueryPort merchants;

    public OpsGoodsQueryServiceImpl(GoodsMapper goods, GoodsRevisionMapper revisionRows, MerchantGoodsFilters filters,
                                    GoodsDetailReader reader, OpsGoodsListAssembler listRows,
                                    PublishPreviewBuilder previews, GoodsRevisionService revisions,
                                    MerchantQueryPort merchants) {
        this.goods = goods;
        this.revisionRows = revisionRows;
        this.filters = filters;
        this.reader = reader;
        this.listRows = listRows;
        this.previews = previews;
        this.revisions = revisions;
        this.merchants = merchants;
    }

    @Override
    public PageData<GoodsVO> auditQueue(long page, long size) {
        List<String> submitted = revisionRows.selectList(Wrappers.<PrdGoodsRevision>lambdaQuery()
                        .select(PrdGoodsRevision::getGoodsNo).eq(PrdGoodsRevision::getStatus, RevisionStates.SUBMITTED))
                .stream().map(PrdGoodsRevision::getGoodsNo).toList();
        LambdaQueryWrapper<PrdGoods> w = Wrappers.lambdaQuery();
        if (submitted.isEmpty()) {
            w.eq(PrdGoods::getAuditStatus, AUDITING);
        } else {
            w.and(x -> x.eq(PrdGoods::getAuditStatus, AUDITING).or().in(PrdGoods::getGoodsNo, submitted));
        }
        w.orderByDesc(PrdGoods::getId);
        Page<PrdGoods> p = goods.selectPage(Page.of(page, size), w);
        return PageData.of(reader.readAll(p.getRecords(), null, false), p.getTotal(), page, size);
    }

    @Override
    public PageData<OpsGoodsListVO> listForOps(String merchantNo, String categoryNo, String keyword, String status,
                                               String storeNo, long page, long size) {
        String entityNo = merchantNo;
        if (storeNo != null && !storeNo.isBlank()) {
            entityNo = merchants.entityOfStores(List.of(storeNo)).get(storeNo);
            if (entityNo == null) {
                throw BizException.of(ErrorCode.NOT_FOUND);
            }
        }
        LambdaQueryWrapper<PrdGoods> w = Wrappers.<PrdGoods>lambdaQuery()
                .eq(entityNo != null && !entityNo.isBlank(), PrdGoods::getEntityNo, entityNo)
                .eq(categoryNo != null && !categoryNo.isBlank(), PrdGoods::getCategoryNo, categoryNo)
                .like(keyword != null && !keyword.isBlank(), PrdGoods::getTitle, keyword);
        filters.status(w, status);
        w.orderByDesc(PrdGoods::getId);
        Page<PrdGoods> p = goods.selectPage(Page.of(page, size), w);
        if (p.getRecords().isEmpty()) {
            return PageData.empty(page, size);
        }
        return PageData.of(listRows.rows(p.getRecords(), storeNo), p.getTotal(), page, size);
    }

    @Override
    public GoodsVO detailForOps(String goodsNo) {
        return reader.read(inScope(goodsNo), null);
    }

    @Override
    public PublishPreviewVO draftPreviewForOps(String goodsNo) {
        PrdGoods live = inScope(goodsNo);
        PrdGoodsRevision draft = revisions.submittedDraft(live.getGoodsNo());
        return draft == null ? null : previews.build(live, draft);
    }

    private PrdGoods inScope(String goodsNo) {
        PrdGoods g = goods.selectOne(Wrappers.<PrdGoods>lambdaQuery().eq(PrdGoods::getGoodsNo, goodsNo).last("limit 1"));
        if (g == null) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        return g;
    }
}
