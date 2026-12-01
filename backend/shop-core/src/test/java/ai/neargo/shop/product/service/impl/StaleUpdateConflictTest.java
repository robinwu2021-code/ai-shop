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
import ai.neargo.shop.store.entity.PrdSpecDim;
import ai.neargo.shop.store.entity.PrdStandardGoods;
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
}
