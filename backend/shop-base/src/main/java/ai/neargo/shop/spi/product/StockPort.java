package ai.neargo.shop.spi.product;

import java.util.List;

/**
 * trade → product：库存锁定与释放。
 *
 * <p>为什么锁定/释放/扣减三个动作都在 product 而不是 trade：库存是商品域的状态，
 * 交易域只是它的一个使用者。放到 trade 里，将来「后台调整库存」「盘点」这些非交易场景
 * 就要反向依赖交易模块。
 */
public interface StockPort {
    enum RestoreResult { COMPLETED, PENDING }

    /** The purpose key belongs to the destination inventory ledger, rather than a caller Boolean. */
    default RestoreResult restoreOriginal(String purposeNo, String originalLockNo, List<SkuQty> items) {
        throw new UnsupportedOperationException("original stock restore unavailable");
    }

    /**
     * 线上单退款、退货归还：把这张商家订单付款时扣的那几件，还到原来扣的地方（TDD-退款后归还补全 §2.8）。
     *
     * <p>一次合并付款里可能有几家店的订单、同一个 SKU，锁行都挂在同一个锁定单号下，所以要带上商家订单号，
     * 不能还到别家那一行。库存在进销存服务上时服务自己按原单认行，不用它。
     *
     * <p>还不回去就抛错，只撤回这一次归还，不影响外层事务。<b>重复调用由调用方避免</b>：
     * 归还与「已归还」的标记放在同一个事务里提交。
     *
     * @param originalLockNo 下单时 {@link #lock} 用的锁定单号（合并付款单号）
     * @param fulfillmentRef 商家订单号
     */
    default RestoreResult restoreOriginal(String purposeNo, String originalLockNo, String fulfillmentRef,
                                          List<SkuQty> items) {
        return restoreOriginal(purposeNo, originalLockNo, items);
    }

    /** Complete frozen-original returns are checked by the physical owner in the same mutation transaction. */
    default RestoreResult restoreOriginal(String purposeNo, StockDispositionPort.Original original,
            String confirmationOperationNo, List<SkuQty> items) {
        throw new UnsupportedOperationException("checked original stock restore unavailable");
    }

    /** Records goods physically received for a V2 return; quality is independent of refund settlement. */
    default void receiveReturn(String receiptNo, String afterSaleNo, String originalOrderNo,
                               String fulfillmentRef, List<ReturnLine> lines) {
        throw new UnsupportedOperationException("return receipt unavailable");
    }

    /** Inventory-side acknowledgement of a physical return receipt; independent from cash refund. */
    default String returnReceiptStatus(String receiptNo) { return "NOT_TRACKED"; }

    enum ReturnQuality { SALEABLE, UNSALEABLE }

    record ReturnLine(String skuNo, int qty, ReturnQuality quality) { }

    /**
     * 锁定库存（下单时）。全部成功或全部失败，不允许部分锁定 ——
     * 部分锁定意味着用户看到「购物车里 3 件商品成功了 2 件」，这种订单没法结算也没法退。
     *
     * @param lockNo 锁定单号（= 订单号），释放与确认都用它
     * @return 库存不足的 SKU；空列表表示全部锁定成功
     */
    List<String> lock(String lockNo, List<SkuQty> items);

    /**
     * 线上单锁库存：比 {@link #lock} 多一道，不超过门店定的「线上放多少」。柜台单用 {@link #lock} ——
     * 那条规则本来就是给到店顾客留货，不能反过来拦柜台（TDD-进销存为准时线上额度拦单）。
     *
     * <p>以平台库存为准时没有这条规则，两者相同。释放、确认都照旧用同一个单号。
     */
    default List<String> lockOnline(String lockNo, List<SkuQty> items) {
        return lock(lockNo, items);
    }

    /** A rolled-back shortage is distinct from an unknown reservation outcome. */
    class ShortageException extends RuntimeException {
        public ShortageException() {
            super("stock shortage");
        }
    }

    /** Frozen SKU ownership lets a remote source reject a reserve that arrives after cancellation. */
    default void release(String lockNo, List<SkuQty> originalNeeds) {
        release(lockNo);
    }

    /** 释放（超时未支付、下单失败回滚）。幂等：重复释放不会把库存加两次。 */
    void release(String lockNo);

    /** 确认扣减（支付成功）。锁定转实扣，此后不再释放。 */
    void confirm(String lockNo);

    /** Payment-time transition selected by the order's immutable lifecycle snapshot. */
    default void confirm(String lockNo, int lifecycleVersion) { confirm(lockNo); }

    /** Idempotently repairs a paid allocation before processing a durable handoff event. */
    default void allocatePaid(String lockNo) { }

    /** Physical stock issue after an explicit merchant handoff/delivery action. */
    default void issue(String fulfillmentRef) { }
    default void issue(String fulfillmentRef, String orderNo) { issue(fulfillmentRef); }

    /** Release paid but unissued stock for one merchant sub-order after a successful pre-handoff refund. */
    default void releaseAllocated(String fulfillmentRef) { }
    default void releaseAllocated(String fulfillmentRef, String orderNo) { releaseAllocated(fulfillmentRef); }
    /** Monotone cumulative original quantities; implementations must never release unrelated child units. */
    default void releaseAllocatedTo(String fulfillmentRef, String orderNo, List<SkuQty> cumulativeTargets) {
        throw new UnsupportedOperationException("partial original allocation release unavailable");
    }

    /**
     * 柜台门店订单退款（按行退成的几件，或整单退完时剩下的）：把建单时锁、付清时扣的那几件还到原来扣的地方。
     *
     * <p>与 {@link #restoreOriginal(String, String, String, List)} 同一条规则：按原单的锁行归还，还不回去就抛错，
     * 由调用方转人工；重复调用由调用方避免。不同的只有一点：没扣过库存的门店单（没有锁行）不归还，也不算失败。
     *
     * @param originalLockNo 建单时 {@link #lock} 用的锁定单号（门店订单号）
     */
    void restoreSale(String restoreNo, String originalLockNo, List<SkuQty> items);

    /** Persisted original order prevents a tracked return from bypassing its owner's permanent claims. */
    default RestoreResult restore(String restoreNo, String originalOrderNo, List<SkuQty> items) {
        throw new UnsupportedOperationException("SOURCE_AWARE_RETURN_UNAVAILABLE");
    }

    /**
     * 把库存<b>设成这个数</b>（商家在商品页手改）。
     *
     * <h2>为什么它要进 Port，而不是商品域自己 update</h2>
     * 商家有两个改库存的入口：商品页的「改库存」与库存页的「改数」。
     * 前者原本直接 {@code updateById} 改 {@code prd_sku.stock}，后者走进销存的盘点单 ——
     * <b>两个都在 B 端、都归商家、都叫「改库存」，却写进两本互不知道的账</b>。
     * 搬运之后同一件货就有了两个数、两个改法，而改任一个另一个都不知道。
     *
     * <p>收进 Port 之后，真相源在哪它就落到哪：{@code PLATFORM} 走原来那条，
     * {@code DUAL} 两边都记，{@code INVENTORY} 落成一张盘点单。
     * <b>入口可以有两个，账只能有一本。</b>
     *
     * @param reason 变更原因（枚举，见 {@code InvEnums.CountReason}）。
     *               <b>不是自由文本</b> —— 自由文本汇总不出「这个月因为什么改了多少」
     */
    void setOnHand(String skuNo, String storeNo, int onHand, String reason);

    /** 建商品时设初始库存。与 {@link #setOnHand} 的差别：库存服务上还没有这件货时不报错，否则商品建不出来 */
    default void seedOnHand(String skuNo, String storeNo, int onHand, String reason) {
        setOnHand(skuNo, storeNo, onHand, reason);
    }

    /**
     * 让这家店开始有这个 SKU 的门店库存：还没有的从 0 开始，已经有的一个数都不动。
     *
     * <p>{@link #setOnHand} 只改已有的库存；商品域要先把库存开出来（建品、给一家店第一次设库存），就调这个，
     * 不自己往 {@code prd_store_sku} 写数量。库存以进销存服务为准时也要开：商品页按店看库存、线上放多少货都认这一行。
     *
     * @param storeNo 门店号；空串 = 主体池（不分店的那一档）
     */
    default void startStoreStock(String entityNo, String storeNo, String skuNo) {
        throw new UnsupportedOperationException("store stock unavailable");
    }

    /**
     * 此刻<b>最多还能下单多少件</b> —— 给加购、改数量做前置校验。
     *
     * <h2>必须与 {@link #lock} 用同一套规则</h2>
     * 购物车校验只是「提前告诉你」，真正的闸门是下单时的 {@link #lock}（原子、按门店）。
     * 两处规则不一致的后果分两种，都不报错：
     * <ul>
     *   <li>这里比 lock 严 → <b>误拒</b>：预售商品、别家门店有货的商品加不进购物车，
     *       而它们其实下得了单；</li>
     *   <li>这里比 lock 松 → 加购成功、结账时才说不足，等于这道校验没做。</li>
     * </ul>
     * 所以规则在实现里只写一处，照着 lock 的分支走：
     * <ul>
     *   <li>现货与预售<b>二选一、不叠加</b>（lock 先整单试现货，不够再整单试预售）；</li>
     *   <li>分店库存的 SKU <b>取各店里最能卖的那一家</b> —— 加购时还不知道由哪家店履约，
     *       取最大值是为了不误拒；它不走预售（与 lock 一致）。</li>
     * </ul>
     *
     * <h2>它不是锁</h2>
     * 返回的是一个<b>瞬时</b>的数，不占库存。两个人同时看到「还剩 1 件」都能加进购物车，
     * 这是有意的：购物车锁库存会让人把货囤在车里不买，别人买不到。
     * 谁先下单谁拿到，由 lock 的原子更新裁决。
     *
     * <p>默认实现返回 {@link Integer#MAX_VALUE}，意思是「这个真相源算不出来，不在加购时拦」——
     * 放行而不是拒绝：加购时误拒的代价（顾客以为没货走了）比晚一步在结账时拦住更大。
     *
     * @return 可下单的最大件数，不小于 0；查不到这个 SKU 时返回 0
     */
    default int sellable(String skuNo) {
        return Integer.MAX_VALUE;
    }

    /**
     * 同上，但按**这家店**算（TDD-C端商品归属门店与库存校验 AC6）。
     *
     * <p><b>不带门店那一版取的是「最能卖的那家」</b>，注释直言「加购时不知道哪家店履约」——
     * 门店化之后买家是在某一家店里加的购，那家没货就该当场说，
     * 而不是拿另一家的库存放行、到下单落店时才发现（那时人已经在结算页了）。
     *
     * @param storeNo 买家正在逛的那家店。空 = 没有门店上下文，与 {@link #sellable(String)} 等价
     */
    default int sellable(String skuNo, String storeNo) {
        return sellable(skuNo);
    }

    /** 同上，但按线上单算：与 {@link #lockOnline} 同一判据，多看一道「线上放多少」 */
    default int sellableOnline(String skuNo, String storeNo) {
        return sellable(skuNo, storeNo);
    }

    /** 这张门店订单里有预售的货还没入库，不能发货、不能交给顾客。只有以进销存服务为准时才会有 */
    default boolean awaitingArrival(String fulfillmentRef) {
        return false;
    }

    /**
     * @param storeNo 这一行在**哪家店**履约，决定扣谁的库存。可空。
     *
     * <p><b>门店放在行上而不是整次调用上</b>：一笔跨商家的订单会拆成多个子单，
     * 各自的履约门店不同，一个参数表达不了。而按商家分成 N 次调用，
     * 会让「一次把所有库存不足的 SKU 都收集齐」这个约定失效 ——
     * 第一个商家不足就抛了，用户改完再提交才发现第二个商家也不足。
     *
     * <p>空值的含义是「这一行按主体总量扣」，与单店时代逐字相同。
     * 真正决定走哪条路的是 SKU 有没有启用分店库存，见 StockPortImpl。
     */
    record SkuQty(String skuNo, int qty, String storeNo, String fulfillmentRef, int lifecycleVersion) {

        public SkuQty(String skuNo, int qty, String storeNo) { this(skuNo, qty, storeNo, null, 1); }

        /** 主体级扣减。存量调用方与单店场景用这个 */
        public SkuQty(String skuNo, int qty) {
            this(skuNo, qty, null, null, 1);
        }
    }
}
