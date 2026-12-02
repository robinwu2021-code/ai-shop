package ai.neargo.shop.spi.org;

import java.util.Objects;
import java.util.Optional;

/**
 * 门店所属连锁（n_base 四域 05 §2、09 §0.5 {@code ChainRef}）。商户域实现，商品、库存、目录判「是不是连锁门店」只调它。
 *
 * <p>连锁标记 = 门店有一条生效中的连锁成员行（{@code mch_chain_store}），且连锁在用。连锁与品牌是两个实体：
 * 连锁用一个品牌（{@code mch_chain.brand_no}），连锁主体 {@code mch_chain.entity_no} 收以连锁名义的钱。
 * 不在连锁里的门店没有品牌。
 */
public interface StoreChainPort {

    /** 没有生效中的连锁返回空 */
    Optional<Chain> chainOf(String tenantNo, String storeNo);

    /** 直营 / 加盟：按集团判，不存列 */
    enum Ownership { DIRECT, FRANCHISE }

    /**
     * @param chainNo 连锁号（存量迁移的连锁号 = 原品牌号，储值 / 会员 / 营销库里存的值不变）
     * @param brandNo 连锁使用的品牌
     * @param managementNo 连锁所属商户集团号
     * @param chainEntityNo 连锁主体（以连锁名义收款结算）
     * @param storeEntityNo 这家门店的主体
     * @param storeManagementNo 门店主体所属集团；主体尚未回填集团时为空
     * @param revision 连锁门店范围版本，调用方冻结用
     */
    record Chain(String chainNo, String brandNo, String managementNo, String chainEntityNo, String storeEntityNo,
                 String storeManagementNo, long revision) {

        /** 直营：门店主体属于连锁所在集团（门店主体就是连锁主体时也算，哪怕主体还没回填集团） */
        public Ownership ownership() {
            boolean sameGroup = storeManagementNo != null && storeManagementNo.equals(managementNo);
            return sameGroup || Objects.equals(chainEntityNo, storeEntityNo) ? Ownership.DIRECT : Ownership.FRANCHISE;
        }

        /** 门店主体不是连锁主体：连锁的钱跨店流动要清分 */
        public boolean clearingRequired() {
            return !Objects.equals(chainEntityNo, storeEntityNo);
        }

        public boolean direct() {
            return ownership() == Ownership.DIRECT;
        }

        public boolean franchised() {
            return ownership() == Ownership.FRANCHISE;
        }

        public ScopeRef scope() {
            return new ScopeRef(ScopeType.GROUP, chainNo);
        }
    }
}
