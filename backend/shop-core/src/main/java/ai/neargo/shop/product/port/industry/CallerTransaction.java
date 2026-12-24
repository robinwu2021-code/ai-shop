package ai.neargo.shop.product.port.industry;

import java.util.function.Supplier;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** 加锁的读要在调用方已开的商品事务里，没有就报错：出了事务锁立刻放掉，等于没锁。 */
final class CallerTransaction {
    private final TransactionTemplate required;

    CallerTransaction(PlatformTransactionManager products) {
        required = new TransactionTemplate(products);
        required.setPropagationBehavior(TransactionDefinition.PROPAGATION_MANDATORY);
    }

    /** @param lock 这次读是否带 {@code FOR UPDATE}；不带的不要求事务 */
    <T> T read(boolean lock, Supplier<T> query) {
        return lock ? required.execute(status -> query.get()) : query.get();
    }
}
