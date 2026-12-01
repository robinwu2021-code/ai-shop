package ai.neargo.shop.merchant.service.impl;

import ai.neargo.shop.store.entity.PrdStoreCategory;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * 门店经营货架 = {@code prd_store_category} 里门店通用（catalog_no 为空）且映射到平台类目的行；
 * 目录专用分类由目录服务管理，不在这里。列名对照：platform_category_no = 平台类目，category_no = 行号。
 */
public final class StoreShelves {

    private StoreShelves() {
    }

    public static LambdaQueryWrapper<PrdStoreCategory> of(String storeNo) {
        return Wrappers.<PrdStoreCategory>lambdaQuery()
                .eq(PrdStoreCategory::getTenantNo, "MAIN")
                .eq(PrdStoreCategory::getStoreNo, storeNo)
                .and(q -> q.isNull(PrdStoreCategory::getCatalogNo).or().eq(PrdStoreCategory::getCatalogNo, ""))
                .ne(PrdStoreCategory::getPlatformCategoryNo, "");
    }

    /** 门店号与平台类目共同确定行号，避免并发首次设置产生重复货架 */
    public static String rowNo(String storeNo, String platformCategoryNo) {
        return UUID.nameUUIDFromBytes((storeNo + "\0" + platformCategoryNo).getBytes(StandardCharsets.UTF_8))
                .toString().replace("-", "");
    }
}
