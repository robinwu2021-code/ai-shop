package ai.neargo.shop.trade.numbering;
import ai.neargo.shop.numbering.DocumentType;
import ai.neargo.shop.numbering.store.DocumentNumberCoordinator;
import ai.neargo.shop.trade.order.mapper.*;
import ai.neargo.shop.trade.service.impl.OrderServiceImpl;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.aop.support.DefaultPointcutAdvisor;
import org.springframework.core.annotation.AnnotationAwareOrderComparator;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.*;
import java.util.*;
import java.util.function.Supplier;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class OrderCancelNumberReservationsTest {
    @Test void cancellationReservesWhenPaymentChangesFromWaitingToPaidAfterPlanning() {
        var numbers = mock(DocumentNumberCoordinator.class);
        var payments = mock(PaymentMapper.class); var children = mock(StoreOrderMapper.class);
        var child = new ai.neargo.shop.trade.entity.OrdSubOrder(); child.setPayGroupNo("MAIN");
        var payment = new ai.neargo.shop.trade.entity.OrdOrder(); payment.setPayGroupNo("MAIN"); payment.setStatus("WAIT_PAY");
        when(children.selectOne(any())).thenReturn(child); when(payments.selectOne(any())).thenReturn(payment);
        when(children.selectCount(any())).thenReturn(3L);
        when(numbers.withReservation(anyMap(), any())).thenAnswer(call -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            assertEquals(Map.of(DocumentType.AFTER_SALE, 3), call.getArgument(0));
            payment.setStatus("PAID"); // markPaid wins after the transaction-free planner read.
            return ((Supplier<?>) call.getArgument(1)).get();
        });
        var target = mock(OrderServiceImpl.class);
        when(target.cancel(anyString(), anyString())).thenAnswer(call -> {
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
            assertEquals("PAID", payment.getStatus()); return null;
        });
        var reservation = new OrderCancelNumberReservations(numbers, payments, children);
        var transaction = new DefaultPointcutAdvisor(new TransactionInterceptor(new Transactions(), new AnnotationTransactionAttributeSource()));
        var advisors = new ArrayList<>(List.of(transaction, reservation)); AnnotationAwareOrderComparator.sort(advisors);
        var proxy = new ProxyFactory(target); proxy.setProxyTargetClass(true); advisors.forEach(proxy::addAdvisor);
        try (var security = mockStatic(ai.neargo.shop.auth.SecurityUtils.class)) {
            security.when(ai.neargo.shop.auth.SecurityUtils::currentUserNo).thenReturn("U");
            ((OrderServiceImpl) proxy.getProxy()).cancel("OLD-2", "cancel");
        }
        verify(numbers).withReservation(anyMap(), any());
    }
    private static class Transactions extends AbstractPlatformTransactionManager {
        @Override protected Object doGetTransaction() { return new Object(); }
        @Override protected void doBegin(Object transaction, TransactionDefinition definition) { }
        @Override protected void doCommit(DefaultTransactionStatus status) { }
        @Override protected void doRollback(DefaultTransactionStatus status) { }
    }
}
