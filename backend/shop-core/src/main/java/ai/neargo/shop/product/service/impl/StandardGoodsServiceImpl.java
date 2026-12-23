package ai.neargo.shop.product.service.impl;

import static ai.neargo.shop.product.policy.StandardGoodsStates.ACTIVE;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.product.assembler.StandardGoodsAssembler;
import ai.neargo.shop.product.dto.SpuStdVO;
import ai.neargo.shop.product.service.StandardGoodsService;
import ai.neargo.shop.store.entity.PrdStandardGoods;
import ai.neargo.shop.store.mapper.GoodsMappers.StandardGoodsMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import java.util.List;
import org.springframework.stereotype.Service;

/** 平台标准品查询，读门店交易库生成的 {@link StandardGoodsMapper}（重构方案 S1 商品读取）。 */
@Service
public class StandardGoodsServiceImpl implements StandardGoodsService {

    /** 商家侧搜索的兜底条数：给太多在手机上翻不完，给太少常见品搜不全 */
    private static final int DEFAULT_LIMIT = 20;

    private final StandardGoodsMapper mapper;
    private final StandardGoodsAssembler assembler;

    public StandardGoodsServiceImpl(StandardGoodsMapper mapper, StandardGoodsAssembler assembler) {
        this.mapper = mapper;
        this.assembler = assembler;
    }

    @Override
    public List<SpuStdVO> search(String keyword, String categoryNo, int limit) {
        int size = limit <= 0 || limit > 50 ? DEFAULT_LIMIT : limit;
        LambdaQueryWrapper<PrdStandardGoods> w = Wrappers.<PrdStandardGoods>lambdaQuery()
                .eq(PrdStandardGoods::getStatus, ACTIVE)
                .eq(notBlank(categoryNo), PrdStandardGoods::getCategoryNo, categoryNo);
        if (notBlank(keyword)) {
            String query = keyword.trim();
            // 扫码走同一个端点：条码精确匹配，名称与别名模糊
            w.and(q -> q.like(PrdStandardGoods::getTitle, query)
                    .or().like(PrdStandardGoods::getKeywords, query)
                    .or().eq(PrdStandardGoods::getBarcode, query));
        }
        w.orderByDesc(PrdStandardGoods::getRefCount).orderByAsc(PrdStandardGoods::getId).last("limit " + size);
        return assembler.vos(DataScopeContext.executeWithoutScope(() -> mapper.selectList(w)));
    }

    @Override
    public PageData<SpuStdVO> list(String keyword, String categoryNo, String source, boolean showArchived,
                                   long page, long size) {
        LambdaQueryWrapper<PrdStandardGoods> w = Wrappers.<PrdStandardGoods>lambdaQuery()
                .eq(!showArchived, PrdStandardGoods::getStatus, ACTIVE)
                .eq(notBlank(categoryNo), PrdStandardGoods::getCategoryNo, categoryNo)
                // 按出处筛：导入的众包数据全是 ARCHIVED，要逐条过目，混在运营自录的里面没法翻
                .eq(notBlank(source), PrdStandardGoods::getSource, source);
        if (notBlank(keyword)) {
            w.and(q -> q.like(PrdStandardGoods::getTitle, keyword)
                    .or().like(PrdStandardGoods::getKeywords, keyword)
                    .or().like(PrdStandardGoods::getStdNo, keyword));
        }
        w.orderByDesc(PrdStandardGoods::getId);
        Page<PrdStandardGoods> p = DataScopeContext.executeWithoutScope(() -> mapper.selectPage(Page.of(page, size), w));
        return PageData.of(assembler.vos(p.getRecords()), p.getTotal(), page, size);
    }

    @Override
    public SpuStdVO find(String stdNo) {
        if (!notBlank(stdNo)) {
            return null;
        }
        PrdStandardGoods row = DataScopeContext.executeWithoutScope(() -> mapper.selectOne(
                Wrappers.<PrdStandardGoods>lambdaQuery().eq(PrdStandardGoods::getStdNo, stdNo).last("limit 1")));
        return row == null ? null : assembler.vos(List.of(row)).get(0);
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }
}
