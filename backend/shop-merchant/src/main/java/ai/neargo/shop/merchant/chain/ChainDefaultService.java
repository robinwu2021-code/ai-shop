package ai.neargo.shop.merchant.chain;

/**
 * 开通连锁版时的默认品牌与连锁（n_base 四域 05 §4.2，TDD AC11）。
 *
 * <p>集团还没有连锁时，建一个品牌（名 = 集团名；集团已有在用品牌就用它）与一个连锁（用该品牌、主体 = 开通的主体），
 * 并把该主体能入连锁的门店作为直营成员加入（准入与 {@code /biz/store/chain-changes} 同一口径）。集团已有连锁就什么都不做。
 * 可重复执行，套餐开通在哪儿调都安全。
 */
public interface ChainDefaultService {

    /** @return 集团的连锁号（新建的或已有的第一个） */
    String ensureDefault(String entityNo);
}
