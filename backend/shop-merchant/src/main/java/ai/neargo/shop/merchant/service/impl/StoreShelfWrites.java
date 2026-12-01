package ai.neargo.shop.merchant.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.merchant.mapper.StoreCategorySqlMapper;
import ai.neargo.shop.store.entity.PrdStoreCategory;
import ai.neargo.shop.store.mapper.CatalogMappers.StoreCategoryMapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.List;
import java.util.Objects;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;

/** 门店经营货架行的读写（门店交易库生成的 Mapper + 复活旧行的特例 SQL）；调用方负责事务。 */
@Component
public class StoreShelfWrites {

    private final StoreCategoryMapper rows;
    private final StoreCategorySqlMapper sql;

    public StoreShelfWrites(StoreCategoryMapper rows, StoreCategorySqlMapper sql) {
        this.rows = rows;
        this.sql = sql;
    }

    public List<PrdStoreCategory> list(String merchantNo, String storeNo) {
        if (storeNo == null || storeNo.isBlank()) {
            return List.of();
        }
        return DataScopeContext.executeWithoutScope(() -> rows.selectList(StoreShelves.of(storeNo)
                .eq(PrdStoreCategory::getEntityNo, merchantNo).orderByAsc(PrdStoreCategory::getSortNo)));
    }

    /** 撤架：带版本号，0 行 = 别人先改了 */
    public void remove(PrdStoreCategory row) {
        int n = DataScopeContext.executeWithoutScope(() -> rows.delete(StoreShelves.of(row.getStoreNo())
                .eq(PrdStoreCategory::getEntityNo, row.getEntityNo()).eq(PrdStoreCategory::getId, row.getId())
                .eq(PrdStoreCategory::getPlatformCategoryNo, row.getPlatformCategoryNo())
                .eq(PrdStoreCategory::getVersion, row.getVersion())));
        if (n != 1) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    /** 改显示名与排序；显示名可被清空，所以显式 set */
    public void update(PrdStoreCategory row) {
        LambdaUpdateWrapper<PrdStoreCategory> w = Wrappers.<PrdStoreCategory>lambdaUpdate()
                .set(PrdStoreCategory::getName, row.getName())
                .eq(PrdStoreCategory::getTenantNo, "MAIN").eq(PrdStoreCategory::getStoreNo, row.getStoreNo())
                .eq(PrdStoreCategory::getEntityNo, row.getEntityNo()).eq(PrdStoreCategory::getId, row.getId())
                .eq(PrdStoreCategory::getPlatformCategoryNo, row.getPlatformCategoryNo());
        if (DataScopeContext.executeWithoutScope(() -> rows.update(row, w)) != 1) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    /** 新货架：撤过的那一行先复活；并发首次插入撞键时，确认对方写下的与我要的一致才算成功 */
    public void insertOrRestore(PrdStoreCategory row) {
        DataScopeContext.executeWithoutScope(() -> {
            Long removed = sql.removedShelf(row.getStoreNo(), row.getPlatformCategoryNo(), row.getEntityNo());
            if (removed != null) {
                if (sql.revive(removed, row.getStoreNo(), row.getPlatformCategoryNo(), row.getEntityNo(), row.getName(),
                        row.getSortNo()) != 1) {
                    requireReplay(row, removed);
                }
                return null;
            }
            try {
                rows.insert(row);
            } catch (DuplicateKeyException conflict) {
                requireReplay(row, null);
            }
            return null;
        });
    }

    /** InnoDB 的重复键检查看得见已提交的竞争行，RR 的旧快照看不见：锁定读沿用同一事务 */
    private void requireReplay(PrdStoreCategory row, Long restoredId) {
        PrdStoreCategory current = rows.selectOne(StoreShelves.of(row.getStoreNo())
                .eq(PrdStoreCategory::getEntityNo, row.getEntityNo())
                .eq(PrdStoreCategory::getPlatformCategoryNo, row.getPlatformCategoryNo())
                .eq(restoredId != null, PrdStoreCategory::getId, restoredId)
                .eq(restoredId == null, PrdStoreCategory::getCategoryNo, row.getCategoryNo())
                .last("FOR SHARE"));
        if (current == null || !Integer.valueOf(1).equals(current.getEnabled())
                || !Objects.equals(current.getName(), row.getName()) || !Objects.equals(current.getSortNo(), row.getSortNo())) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }
}
