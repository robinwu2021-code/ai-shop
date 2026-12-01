package ai.neargo.shop.product.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.PayModes;
import ai.neargo.shop.product.assembler.GoodsDetailAssembler;
import ai.neargo.shop.product.dto.GoodsVO;
import ai.neargo.shop.product.service.MerchantGoodsQueryService;
import ai.neargo.shop.product.service.MerchantGoodsSettingsService;
import ai.neargo.shop.store.entity.PrdGoods;
import ai.neargo.shop.store.mapper.GoodsMappers.GoodsMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Service
public class MerchantGoodsSettingsServiceImpl implements MerchantGoodsSettingsService {

    /** 只有生鲜有截单 */
    private static final String FRESH = "FRESH";

    private final GoodsWriteSupport writes;
    private final GoodsMapper goods;
    private final GoodsDetailAssembler assembler;
    private final MerchantGoodsQueryService query;
    private final ObjectMapper json;

    public MerchantGoodsSettingsServiceImpl(GoodsWriteSupport writes, GoodsMapper goods, GoodsDetailAssembler assembler,
                                            MerchantGoodsQueryService query, ObjectMapper json) {
        this.writes = writes;
        this.goods = goods;
        this.assembler = assembler;
        this.query = query;
        this.json = json;
    }

    @Override
    public List<String> payModes(String merchantNo, String goodsNo) {
        return normalize(assembler.strings(writes.mine(merchantNo, goodsNo, false).getPayModes()));
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER)
    public List<String> setPayModes(String merchantNo, String goodsNo, List<String> payModes) {
        writes.lockOwnership(merchantNo, BizContext.current().currentStoreNo());
        if (payModes == null || payModes.stream().anyMatch(m -> !PayModes.isValid(m))) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        PrdGoods g = writes.mine(merchantNo, goodsNo, false);
        List<String> modes = normalize(payModes);
        String value = json.writeValueAsString(modes);
        // 只写这一列：整行 updateById 会带上版本号与别的字段，和并发的编辑互相踩
        int rows = DataScopeContext.executeWithoutScope(() -> goods.update(null, Wrappers.<PrdGoods>lambdaUpdate()
                .set(PrdGoods::getPayModes, value)
                .eq(PrdGoods::getGoodsNo, g.getGoodsNo()).eq(PrdGoods::getEntityNo, merchantNo)));
        if (rows != 1) {
            throw new IllegalStateException("商品 " + goodsNo + " 支付方式没写进库（影响 " + rows + " 行）");
        }
        return modes;
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER)
    public GoodsVO savePresaleCutoff(String merchantNo, String goodsNo, Long cutoffAt, String arrivalDesc) {
        String storeNo = BizContext.current().currentStoreNo();
        writes.lockOwnership(merchantNo, storeNo);
        PrdGoods g = writes.mine(merchantNo, goodsNo, false);
        // 别的品类改它是无声的一次写入：进了库而没有任何链路会读
        if (!FRESH.equals(g.getType())) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        if (cutoffAt != null) {
            g.setCutoffAt(cutoffAt);
        }
        if (arrivalDesc != null) {
            g.setArrivalDesc(arrivalDesc.isBlank() ? null : arrivalDesc);
        }
        // 不动审核状态、不下架：改的是「今天几点前下单」，不是商品本身，重审会停一天生意
        writes.update(g);
        return query.detail(merchantNo, goodsNo, storeNo);
    }

    /** 恒含 ONLINE、去重、按取值域固定顺序：同一个集合两次写出来的字节一样 */
    private static List<String> normalize(List<String> modes) {
        List<String> out = new ArrayList<>();
        out.add(PayModes.ONLINE);
        if (modes != null && modes.contains(PayModes.OFFLINE)) {
            out.add(PayModes.OFFLINE);
        }
        return out;
    }
}
