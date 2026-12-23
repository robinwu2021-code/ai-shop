package ai.neargo.shop.trade.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

import ai.neargo.shop.trade.policy.OnlinePricing;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

/** 主库与交易库分开时，线上下单两边都在事务里：订单要么整张落下，要么一样不留（零售核心链路验证 D29）。 */
class OnlineCheckoutTransactionsTest {
    private final List<String> ended = new ArrayList<>();
    private final Database platform = new Database("主库");
    private final Database trade = new Database("交易库");
    private final OnlineCheckout checkout = new OnlineCheckout("TWD");

    @BeforeEach
    void split() {
        checkout.orders.setTransactionManagers(platform, trade);
        checkout.coupons.put(OnlineCheckout.SHOP_COUPON, new OnlineCheckout.Coupon("E1", "CASH", 500, 0));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    /** 冻结券范围要求交易库事务已开；主库最后提交，交易库失败时主库还能回滚 */
    @Test
    void theOrderIsWrittenInsideBothTransactions() {
        var open = new ArrayList<String>();
        doAnswer(a -> open.add(open())).when(checkout.couponPort).markUsed(any(), any(), any(), any());

        place();

        assertThat(open).containsExactly("主库 交易库");
        assertThat(ended).containsExactly("交易库提交", "主库提交");
    }

    @Test
    void aFailureAfterTheRowsAreWrittenRollsBothBack() {
        doAnswer(a -> {
            throw new IllegalStateException("券被别人用掉了");
        }).when(checkout.couponPort).markUsed(any(), any(), any(), any());

        assertThatThrownBy(this::place).hasMessage("券被别人用掉了");

        assertThat(checkout.payments).isNotEmpty();
        assertThat(ended).containsExactly("交易库回滚", "主库回滚");
    }

    /** 代客下单先开交易库事务：建单加入它，由它决定提交还是回滚 */
    @Test
    void theCallersTradeTransactionDecidesTheOrder() {
        new TransactionTemplate(trade).executeWithoutResult(s -> {
            place();
            assertThat(ended).doesNotContain("交易库提交");
            s.setRollbackOnly();
        });
        assertThat(ended).last().isEqualTo("交易库回滚");
    }

    /** 只比不用的那一遍算价不在任何一边的事务里，它出错不会把整单标成只能回滚 */
    @Test
    void theComparisonRunsOutsideBothTransactions() {
        var open = new ArrayList<String>();
        when(checkout.grades.gradeDiscount(any(), any(), any())).thenAnswer(a -> {
            open.add(open());
            return Optional.empty();
        });
        checkout.pricing(OnlinePricing.COMPARE);

        place();

        assertThat(open).isNotEmpty().containsOnly("");
        assertThat(ended).containsExactly("交易库提交", "主库提交");
    }

    private void place() {
        checkout.placed(checkout.cart(OnlineCheckout.SHOP_COUPON, null, null, "A*1"));
    }

    private String open() {
        return (platform.open ? "主库 " : "") + (trade.open ? "交易库" : "");
    }

    /** 只记开着没有、怎么结束的 */
    private final class Database extends AbstractPlatformTransactionManager {
        private final String name;
        private boolean open;

        Database(String name) {
            this.name = name;
        }

        @Override
        protected Object doGetTransaction() {
            return this;
        }

        @Override
        protected boolean isExistingTransaction(Object transaction) {
            return open;
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
            open = true;
        }

        @Override
        protected Object doSuspend(Object transaction) {
            open = false;
            return this;
        }

        @Override
        protected void doResume(Object transaction, Object suspended) {
            open = true;
        }

        @Override
        protected void doSetRollbackOnly(DefaultTransactionStatus status) {
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
            ended.add(name + "提交");
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
            ended.add(name + "回滚");
        }

        @Override
        protected void doCleanupAfterCompletion(Object transaction) {
            open = false;
        }
    }
}
