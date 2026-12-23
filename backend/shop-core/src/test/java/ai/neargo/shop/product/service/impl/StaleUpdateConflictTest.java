package ai.neargo.shop.product.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.product.assembler.StandardGoodsAssembler;
import ai.neargo.shop.product.service.CategoryService;
import ai.neargo.shop.store.entity.PrdGoods;
import ai.neargo.shop.store.entity.PrdSku;
import ai.neargo.shop.store.entity.PrdSpecDim;
import ai.neargo.shop.store.entity.PrdSpecValue;
import ai.neargo.shop.store.entity.PrdStandardGoods;
import ai.neargo.shop.store.mapper.GoodsMappers.GoodsMapper;
import ai.neargo.shop.store.mapper.GoodsMappers.SkuMapper;
import ai.neargo.shop.store.mapper.GoodsMappers.StandardGoodsMapper;
import ai.neargo.shop.store.mapper.SpecMappers.SpecDimMapper;
import ai.neargo.shop.store.mapper.SpecMappers.SpecValueMapper;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 带版本号的更新碰到 0 行（别人先改了）要报冲突，不能把没生效的结果当成功返回。 */
class StaleUpdateConflictTest {

    @Test
    void renaming_a_dimension_someone_else_just_changed_is_a_conflict() {
        SpecDimMapper dims = mock(SpecDimMapper.class);
        MerchantSpecReader reader = mock(MerchantSpecReader.class);
        PrdSpecDim mine = new PrdSpecDim();
        mine.setDimNo("SD_M_1");
        mine.setScope("MERCHANT");
        mine.setEntityNo("M1");
        mine.setVersion(3L);
        when(reader.requireMine("M1", "SD_M_1")).thenReturn(mine);
        when(reader.activeByName(anyString(), isNull(), anyString())).thenReturn(null);
        when(dims.updateById(any(PrdSpecDim.class))).thenReturn(0);
        var svc = new MerchantSpecDimServiceImpl(dims, mock(SpecValueMapper.class), reader);

        BizException e = catchThrowableOfType(BizException.class, () -> svc.rename("M1", "SD_M_1", "口味"));
        BizException e2 = catchThrowableOfType(BizException.class, () -> svc.archive("M1", "SD_M_1", false));

        assertThat(e.errorCode()).isEqualTo(ErrorCode.CONFLICT);
        assertThat(e2.errorCode()).isEqualTo(ErrorCode.CONFLICT);
    }

    @Test
    void bulk_status_change_with_a_stale_row_is_a_conflict() {
        StandardGoodsMapper mapper = mock(StandardGoodsMapper.class);
        PrdStandardGoods row = new PrdStandardGoods();
        row.setStdNo("STD1");
        row.setStatus("ACTIVE");
        when(mapper.selectList(any())).thenReturn(List.of(row));
        when(mapper.updateById(any(PrdStandardGoods.class))).thenReturn(0);
        var svc = new StandardGoodsAdminServiceImpl(mapper, mock(CategoryService.class), mock(StandardGoodsAssembler.class));

        BizException e = catchThrowableOfType(BizException.class, () -> svc.bulkStatus(List.of("STD1"), "ARCHIVED"));

        assertThat(e.errorCode()).isEqualTo(ErrorCode.CONFLICT);
    }

    /** 读出 SKU 之后有人买了预售，版本已经往前走了 */
    @Test
    void presale_settings_saved_over_a_concurrent_sale_are_a_conflict() {
        SkuMapper skus = mock(SkuMapper.class);
        PrdSku row = new PrdSku();
        row.setSkuNo("SKU1");
        row.setMarket("CN");
        when(skus.selectList(any())).thenReturn(List.of(row));
        when(skus.updateById(any(PrdSku.class))).thenReturn(0);
        var svc = new PlatformProductServiceImpl(skus, null, null, null, null, null, null, null, null);

        BizException e = catchThrowableOfType(BizException.class, () -> svc.setPresale("SKU1", 10, null, null));

        assertThat(e).isNotNull();
        assertThat(e.errorCode()).isEqualTo(ErrorCode.CONFLICT);
    }

    /** 合并规格值要改写 SKU 与商品上的编号；哪一行没改成都要整个退回，不能一半指向新编号一半指向旧编号 */
    @Test
    void merging_spec_values_over_a_concurrent_change_is_a_conflict() {
        PrdSku sku = new PrdSku();
        sku.setSkuNo("SKU1");
        sku.setOptionValueNos("[\"SV_OLD\"]");
        PrdGoods goods = new PrdGoods();
        goods.setGoodsNo("G1");
        goods.setParams("[{\"valueNo\":\"SV_OLD\",\"code\":\"OLD\"}]");

        assertThat(mergeWith(sku, 0, goods, 1).errorCode()).isEqualTo(ErrorCode.CONFLICT);
        sku.setOptionValueNos("[\"SV_OLD\"]");
        assertThat(mergeWith(sku, 1, goods, 0).errorCode()).isEqualTo(ErrorCode.CONFLICT);
    }

    private static BizException mergeWith(PrdSku sku, int skuRows, PrdGoods goods, int goodsRows) {
        SpecValueMapper values = mock(SpecValueMapper.class);
        when(values.selectOne(any())).thenReturn(value("SV_NEW", "NEW"));
        when(values.selectList(any())).thenReturn(List.of(value("SV_OLD", "OLD")));
        SkuMapper skus = mock(SkuMapper.class);
        when(skus.selectList(any())).thenReturn(List.of(sku));
        when(skus.updateById(any(PrdSku.class))).thenReturn(skuRows);
        GoodsMapper goodsMapper = mock(GoodsMapper.class);
        when(goodsMapper.selectList(any())).thenReturn(List.of(goods));
        when(goodsMapper.updateById(any(PrdGoods.class))).thenReturn(goodsRows);
        var svc = new SpecLibraryServiceImpl(null, values, null, null, null, skus, goodsMapper, null, null, null);
        return catchThrowableOfType(BizException.class, () -> svc.mergeValues("SV_NEW", List.of("SV_OLD")));
    }

    private static PrdSpecValue value(String no, String code) {
        PrdSpecValue v = new PrdSpecValue();
        v.setValueNo(no);
        v.setDimNo("SD_1");
        v.setCode(code);
        v.setLabel(code);
        return v;
    }
}
