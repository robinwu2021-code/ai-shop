package ai.neargo.shop.merchant.chain;

import ai.neargo.shop.common.PageData;
import ai.neargo.shop.spi.user.StoreState;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * 运营端只读看连锁、品牌与成员门店（n_base 四域 WP7，09 §7，AC14）。
 *
 * <p>直营 / 加盟与是否清分不在这里另判：一律由 {@code StoreChainPort.Chain} 的两个方法给出，与 B 端、pocket 同一口径。
 * 查询经数据域拦截器：连锁按连锁主体、成员按门店主体裁。
 */
public interface OpsChainQueryService {

    PageData<ChainRow> chains(String keyword, String managementNo, String brandNo, String status, long page, long size);

    /** 连锁详情 + 当前结算指定；不存在或不在数据域内 → 404 */
    ChainDetail chain(String chainNo);

    /** 成员门店（生效中的），带直营 / 加盟、是否清分与门店状态 */
    List<ChainMember> stores(String chainNo);

    PageData<BrandRow> brands(String keyword, String managementNo, long page, long size);

    /** 一批门店各自所在的连锁（门店列表的 {@code chain} 块）；不在连锁的门店不出现在结果里 */
    Map<String, StoreChainRef> refsOf(Collection<String> storeNos);

    /** 连锁生效中成员的门店号（门店列表按连锁筛） */
    List<String> memberStoreNos(String chainNo);

    record BrandRef(String brandNo, String name) {
    }

    record EntityRef(String entityNo, String name) {
    }

    record ChainRow(String chainNo, String name, String managementNo, String managementName, BrandRef brand,
                    EntityRef chainEntity, String status, long storeCount, String storedValueStatus) {
    }

    /**
     * @param settlement        生效中的结算指定（连锁以谁的名义收款）
     * @param pendingSettlement 待被指定主体确认的新版本；没有为空
     */
    record ChainDetail(String chainNo, String name, String managementNo, String managementName, BrandRef brand,
                       EntityRef chainEntity, String status, long storeCount, String storedValueStatus, long version,
                       Designation settlement, Designation pendingSettlement) {
    }

    record Designation(String designationNo, String entityNo, String entityName, int versionIndex, String status,
                       Long effectiveAt) {
    }

    /**
     * @param ownership        DIRECT / FRANCHISE（按集团判）
     * @param clearingRequired 门店主体不是连锁主体
     * @param joinedAt         入连锁时刻（epoch 毫秒）
     */
    record ChainMember(String storeNo, String name, String entityNo, String entityName, String ownership,
                       boolean clearingRequired, StoreState state, Long joinedAt) {
    }

    /** @param trademarkHolderEntityNo 商标持有主体；未登记为空 */
    record BrandRow(String brandNo, String name, String managementNo, String managementName,
                    String trademarkHolderEntityNo, String status, long chainCount) {
    }

    /** 门店列表 / 详情里的连锁归属（09 §0.5 的运营端精简版） */
    record StoreChainRef(String chainNo, String name, String ownership) {
    }
}
