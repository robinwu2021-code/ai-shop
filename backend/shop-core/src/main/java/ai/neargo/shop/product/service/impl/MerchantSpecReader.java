package ai.neargo.shop.product.service.impl;

import static ai.neargo.shop.product.policy.SpecDimRules.ACTIVE;
import static ai.neargo.shop.product.policy.SpecDimRules.MERCHANT;
import static ai.neargo.shop.product.policy.SpecDimRules.PLATFORM;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.store.entity.PrdGoods;
import ai.neargo.shop.store.entity.PrdSpecDim;
import ai.neargo.shop.store.entity.PrdSpecValue;
import ai.neargo.shop.store.mapper.GoodsMappers.GoodsMapper;
import ai.neargo.shop.store.mapper.SpecMappers.SpecDimMapper;
import ai.neargo.shop.store.mapper.SpecMappers.SpecValueMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/** 商家自建规格的共用读取与守卫，读门店交易库生成的 Mapper（规格维度、规格值、商品）。 */
@Component
public class MerchantSpecReader {

    /** 只找 "name":"X" 一段：spec_groups 的历史形状不止一种，整份反序列化会因一件老商品对不上而整体失败 */
    private static final Pattern SPEC_GROUP_NAME = Pattern.compile("\"name\"\\s*:\\s*\"([^\"]+)\"");

    private final SpecDimMapper dims;
    private final SpecValueMapper values;
    private final GoodsMapper goods;

    public MerchantSpecReader(SpecDimMapper dims, SpecValueMapper values, GoodsMapper goods) {
        this.dims = dims;
        this.values = values;
        this.goods = goods;
    }

    /** 维度下这家商家能用的值：平台值 + 自己的值，按 sort */
    public List<PrdSpecValue> valuesOf(String merchantNo, String dimNo) {
        return DataScopeContext.executeWithoutScope(() -> values.selectList(Wrappers.<PrdSpecValue>lambdaQuery()
                .eq(PrdSpecValue::getDimNo, dimNo)
                .eq(PrdSpecValue::getStatus, ACTIVE)
                .and(q -> q.eq(PrdSpecValue::getScope, PLATFORM)
                        .or(o -> o.eq(PrdSpecValue::getScope, MERCHANT).eq(PrdSpecValue::getEntityNo, merchantNo)))
                .orderByAsc(PrdSpecValue::getSort)));
    }

    /** 一批维度的可用值（同 {@link #valuesOf}，一次查完），维度号 → 值 */
    public Map<String, List<PrdSpecValue>> valuesOf(String merchantNo, java.util.Collection<String> dimNos) {
        if (dimNos.isEmpty()) {
            return Map.of();
        }
        return DataScopeContext.executeWithoutScope(() -> values.selectList(Wrappers.<PrdSpecValue>lambdaQuery()
                        .in(PrdSpecValue::getDimNo, dimNos)
                        .eq(PrdSpecValue::getStatus, ACTIVE)
                        .and(q -> q.eq(PrdSpecValue::getScope, PLATFORM)
                                .or(o -> o.eq(PrdSpecValue::getScope, MERCHANT).eq(PrdSpecValue::getEntityNo, merchantNo)))
                        .orderByAsc(PrdSpecValue::getSort)))
                .stream().collect(java.util.stream.Collectors.groupingBy(PrdSpecValue::getDimNo));
    }

    /** 只能动自己建的：平台维度与别家自建的都不是他的东西 */
    public PrdSpecDim requireMine(String merchantNo, String dimNo) {
        PrdSpecDim dim = DataScopeContext.executeWithoutScope(() -> dims.selectOne(Wrappers.<PrdSpecDim>lambdaQuery()
                .eq(PrdSpecDim::getDimNo, dimNo).last("limit 1")));
        if (dim == null || !MERCHANT.equals(dim.getScope()) || !merchantNo.equals(dim.getEntityNo())) {
            throw BizException.of(ErrorCode.FORBIDDEN);
        }
        return dim;
    }

    /** 启用中的维度（按名，限定范围与主体；平台维度 entityNo 传 null） */
    public PrdSpecDim activeByName(String scope, String entityNo, String name) {
        return DataScopeContext.executeWithoutScope(() -> dims.selectOne(Wrappers.<PrdSpecDim>lambdaQuery()
                .eq(PrdSpecDim::getScope, scope)
                .eq(entityNo != null, PrdSpecDim::getEntityNo, entityNo)
                .eq(PrdSpecDim::getName, name)
                .eq(PrdSpecDim::getStatus, ACTIVE).last("limit 1")));
    }

    /**
     * 「这个维度用在几件商品上」，按规格组名统计：存量商品的 spec_groups 里只有 name 与 options，
     * 按 templateNo 统计会漏掉商家最在意的历史商品。改名后老商品仍记旧名，与商品存快照的语义一致。
     */
    public Map<String, Integer> usageByDimName(String merchantNo) {
        Map<String, Integer> out = new HashMap<>();
        List<PrdGoods> rows = DataScopeContext.executeWithoutScope(() -> goods.selectList(Wrappers.<PrdGoods>lambdaQuery()
                .select(PrdGoods::getSpecGroups)
                .eq(PrdGoods::getEntityNo, merchantNo)
                .isNotNull(PrdGoods::getSpecGroups)));
        for (PrdGoods g : rows) {
            String raw = g.getSpecGroups();
            if (raw == null || raw.length() < 4) {
                continue;
            }
            Matcher m = SPEC_GROUP_NAME.matcher(raw);
            Set<String> names = new LinkedHashSet<>();
            while (m.find()) {
                names.add(m.group(1));
            }
            names.forEach(n -> out.merge(n, 1, Integer::sum));
        }
        return out;
    }

    /** 在售商品的规格组或参数里还引用着这个维度时，不许停用 */
    public void requireDimNotInUse(String dimNo) {
        String quoted = "\"" + dimNo + "\"";
        Long inGoods = DataScopeContext.executeWithoutScope(() -> goods.selectCount(Wrappers.<PrdGoods>lambdaQuery()
                .eq(PrdGoods::getOnSale, 1)
                .and(w -> w.like(PrdGoods::getSpecGroups, quoted).or().like(PrdGoods::getParams, quoted))));
        if (inGoods != null && inGoods > 0) {
            throw BizException.of(ErrorCode.SPEC_IN_USE, inGoods);
        }
    }
}
