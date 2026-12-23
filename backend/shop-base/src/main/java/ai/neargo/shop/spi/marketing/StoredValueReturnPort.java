package ai.neargo.shop.spi.marketing;

/** trade → storedvalue：退款时把用掉的余额加回去。 */
public interface StoredValueReturnPort {

    /**
     * 把 {@code paymentNo} 扣掉的原样加回原来的批次。整笔只退一次，重复调用不会多加；
     * 这笔还没扣完时抛异常，调用方稍后再来。
     */
    void returnPayment(String paymentNo, String operatorNo);
}
