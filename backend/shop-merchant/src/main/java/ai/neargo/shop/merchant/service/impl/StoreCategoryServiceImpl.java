package ai.neargo.shop.merchant.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.merchant.entity.MchEntity;
import ai.neargo.shop.merchant.entity.MchStore;
import ai.neargo.shop.merchant.mapper.MerchantMappers.MchEntityMapper;
import ai.neargo.shop.merchant.mapper.MerchantMappers.MchStoreMapper;
import ai.neargo.shop.merchant.service.StoreCategoryService;
import ai.neargo.shop.spi.platform.PlatformSwitchPort;
import ai.neargo.shop.spi.product.CategoryUsagePort;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.store.entity.PrdStoreCategory;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 门店经营类目（{@code prd_store_category} 门店通用、映射平台类目的那些行，门店交易库生成的 Mapper）。
 * 声明语义不是覆盖语义：底下还有商品的类目撤不掉；非自营门店加有资质门槛的类目要有授权（闸开关关着时只记不拦）。
 */
@Service
public class StoreCategoryServiceImpl implements StoreCategoryService {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(StoreCategoryServiceImpl.class);
    /** 与 {@code SysConfig.CATEGORY_GATE_ENFORCE} 同值；常量在平台域，这里不跨域引它 */
    private static final String SWITCH_CATEGORY_GATE = "category.gate.enforce";

    private final StoreShelfWrites shelves;
    private final CategoryUsagePort categoryPort;
    private final MerchantQueryPort merchantPort;
    private final PlatformSwitchPort switchPort;
    /** 读门店的经营模式：自营门店加经营类目不判资质 */
    private final MchStoreMapper storeMapper;
    private final MchEntityMapper entityMapper;

    public StoreCategoryServiceImpl(StoreShelfWrites shelves, CategoryUsagePort categoryPort,
                                    MerchantQueryPort merchantPort, PlatformSwitchPort switchPort,
                                    MchStoreMapper storeMapper, MchEntityMapper entityMapper) {
        this.shelves = shelves;
        this.categoryPort = categoryPort;
        this.merchantPort = merchantPort;
        this.switchPort = switchPort;
        this.storeMapper = storeMapper;
        this.entityMapper = entityMapper;
    }

    @Override
    public List<StoreCategoryVO> list(String merchantNo, String storeNo) {
        return describe(merchantNo, shelves.list(merchantNo, storeNo));
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER)
    public List<StoreCategoryVO> replace(String merchantNo, String storeNo, List<Item> items) {
        if (storeNo == null || storeNo.isBlank()) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        List<Item> want = items == null ? List.of() : items;
        boolean selfOperated = isSelfOperated(merchantNo, storeNo);
        want.forEach(it -> requireSelectable(merchantNo, it.categoryNo(), selfOperated));
        Set<String> keep = new LinkedHashSet<>(want.stream().map(Item::categoryNo).toList());
        if (keep.size() != want.size()) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        List<PrdStoreCategory> existing = shelves.list(merchantNo, storeNo);
        for (PrdStoreCategory row : existing) {
            if (keep.contains(row.getPlatformCategoryNo())) {
                continue;
            }
            // 底下还有商品的类目撤不掉：撤了的话这些商品在这家店就没有货架可挂
            if (categoryPort.countGoodsInCategory(merchantNo, row.getPlatformCategoryNo()) > 0) {
                throw BizException.of(ErrorCode.STORE_CATEGORY_IN_USE);
            }
            shelves.remove(row);
        }
        List<PrdStoreCategory> saved = new ArrayList<>();
        for (int i = 0; i < want.size(); i++) {
            saved.add(write(merchantNo, storeNo, want.get(i), i, existing));
        }
        saved.sort(Comparator.comparing(PrdStoreCategory::getSortNo));
        // 当前事务的普通读可能仍停在并发首次插入前：返回逐项写入或锁定确认过的货架
        return describe(merchantNo, saved);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER)
    public void initForNewStore(String merchantNo, String storeNo, List<String> categoryNos, String copyFromStoreNo) {
        List<String> nos = categoryNos == null ? List.of() : categoryNos;
        if (nos.isEmpty() && copyFromStoreNo != null && !copyFromStoreNo.isBlank()) {
            nos = shelves.list(merchantNo, copyFromStoreNo).stream().map(PrdStoreCategory::getPlatformCategoryNo).toList();
        }
        if (nos.isEmpty()) {
            return;
        }
        List<Item> items = new ArrayList<>();
        for (int i = 0; i < nos.size(); i++) {
            items.add(new Item(nos.get(i), null, i));
        }
        replace(merchantNo, storeNo, items);
    }

    private PrdStoreCategory write(String merchantNo, String storeNo, Item it, int position, List<PrdStoreCategory> existing) {
        PrdStoreCategory row = existing.stream().filter(x -> x.getPlatformCategoryNo().equals(it.categoryNo()))
                .findFirst().orElse(null);
        boolean fresh = row == null;
        if (fresh) {
            row = new PrdStoreCategory();
            row.setTenantNo("MAIN");
            row.setStoreNo(storeNo);
            row.setEntityNo(merchantNo);
            row.setCategoryNo(StoreShelves.rowNo(storeNo, it.categoryNo()));
            row.setPlatformCategoryNo(it.categoryNo());
            row.setEnabled(1);
        }
        // 显示名空串归一为 null：留着空串的话「用平台名」这条判断要在三处各写一遍
        row.setName(it.displayName() == null || it.displayName().isBlank() ? null : it.displayName().trim());
        row.setSortNo(it.sort() == null ? position : it.sort());
        if (fresh) {
            shelves.insertOrRestore(row);
        } else {
            shelves.update(row);
        }
        return row;
    }

    private void requireSelectable(String merchantNo, String categoryNo, boolean selfOperated) {
        if (categoryNo == null || categoryNo.isBlank()) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        if (!categoryPort.isActive(categoryNo)) {
            throw BizException.of(ErrorCode.CATEGORY_NOT_FOUND);
        }
        String required = selfOperated ? null : categoryPort.requiredCodeOf(categoryNo);
        if (required == null || required.isBlank() || merchantPort.authorizedCategoryCodes(merchantNo).contains(required)) {
            return; // 自营、无门槛类目、已授权
        }
        if (!switchPort.bool(SWITCH_CATEGORY_GATE, false)) {
            log.warn("[类目闸] 放行未授权的货架：merchant={} category={} 需要码={}（enforce=false）",
                    merchantNo, categoryNo, required);
            return;
        }
        throw BizException.of(ErrorCode.CATEGORY_NOT_AUTHORIZED);
    }

    /** 门店要是这个主体的（否则 404）；主体是否自营 */
    private boolean isSelfOperated(String merchantNo, String storeNo) {
        MchStore store = DataScopeContext.executeWithoutScope(() -> storeMapper.selectOne(Wrappers.<MchStore>lambdaQuery()
                .select(MchStore::getEntityNo).eq(MchStore::getStoreNo, storeNo).eq(MchStore::getEntityNo, merchantNo)
                .last("limit 1")));
        if (store == null) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        MchEntity e = DataScopeContext.executeWithoutScope(() -> entityMapper.selectOne(Wrappers.<MchEntity>lambdaQuery()
                .select(MchEntity::getSelfOperated).eq(MchEntity::getEntityNo, merchantNo).last("limit 1")));
        return e != null && Integer.valueOf(1).equals(e.getSelfOperated());
    }

    /** 一次把这些类目的商品情况查完：逐个 count 是 N 次往返 */
    private List<StoreCategoryVO> describe(String merchantNo, List<PrdStoreCategory> rows) {
        Map<String, CategoryUsagePort.CategoryStat> stats = categoryPort.statsOf(merchantNo,
                rows.stream().map(PrdStoreCategory::getPlatformCategoryNo).toList());
        return rows.stream().map(r -> {
            String platform = categoryPort.nameOf(r.getPlatformCategoryNo());
            // 没有商品的类目不在 map 里：按 0 处理，而不是让它变成 null 打到端上
            var st = stats.getOrDefault(r.getPlatformCategoryNo(), new CategoryUsagePort.CategoryStat(0, 0, 0));
            // 显示名有就用它：它只是皮，平台类目不变，跨店聚合照常成立
            return new StoreCategoryVO(r.getPlatformCategoryNo(),
                    r.getName() != null && !r.getName().isBlank() ? r.getName() : platform, platform, r.getName(),
                    r.getSortNo() == null ? 0 : r.getSortNo(), st.total(), st.onSale(), st.pending());
        }).toList();
    }
}
