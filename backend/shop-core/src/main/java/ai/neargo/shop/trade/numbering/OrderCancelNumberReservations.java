package ai.neargo.shop.trade.numbering;

import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.numbering.DocumentType;
import ai.neargo.shop.numbering.store.DocumentNumberCoordinator;
import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.order.mapper.PaymentMapper;
import ai.neargo.shop.trade.order.mapper.StoreOrderMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.aopalliance.intercept.MethodInterceptor;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.Role;
import org.springframework.aop.support.DefaultPointcutAdvisor;
import org.springframework.aop.support.StaticMethodMatcherPointcut;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.Ordered;
import org.springframework.stereotype.Component;
import java.lang.reflect.Method;
import java.util.Map;

/** 顾客取消已付的单要建售后单：事务外先按子单数预留售后单号。售后改为直接取号后删掉（TDD-号码生成换CosId 第 3 步）。 */
@Component
@Role(BeanDefinition.ROLE_INFRASTRUCTURE)
public class OrderCancelNumberReservations extends DefaultPointcutAdvisor {
    public OrderCancelNumberReservations(@Qualifier("coreDocumentNumberCoordinator") DocumentNumberCoordinator numbers,
            PaymentMapper payments, StoreOrderMapper children) {
        setOrder(Ordered.HIGHEST_PRECEDENCE + 1);
        setPointcut(new StaticMethodMatcherPointcut() {
            @Override public boolean matches(Method method, Class<?> targetClass) {
                return targetClass.getSimpleName().equals("OrderServiceImpl") && method.getName().equals("cancel");
            }
        });
        setAdvice((MethodInterceptor) invocation -> {
            int count = cancellationBudget((String) invocation.getArguments()[0], payments, children);
            try {
                return numbers.withReservation(Map.of(DocumentType.AFTER_SALE, count), () -> {
                    try { return invocation.proceed(); }
                    catch (RuntimeException | Error failure) { throw failure; }
                    catch (Throwable failure) { throw new InvocationFailure(failure); }
                });
            } catch (InvocationFailure failure) { throw failure.getCause(); }
        });
    }
    private static int cancellationBudget(String no, PaymentMapper payments, StoreOrderMapper children) {
        String buyer = SecurityUtils.currentUserNo();
        OrdSubOrder child = children.selectOne(Wrappers.<OrdSubOrder>lambdaQuery()
                .eq(OrdSubOrder::getStoreOrderNo, no).eq(OrdSubOrder::getUserNo, buyer).last("limit 1"));
        String main = child == null ? no : child.getPayGroupNo();
        OrdOrder payment = payments.selectOne(Wrappers.<OrdOrder>lambdaQuery()
                .eq(OrdOrder::getPayGroupNo, main).eq(OrdOrder::getUserNo, buyer).last("limit 1"));
        if (payment == null) return 0;
        return Math.toIntExact(children.selectCount(Wrappers.<OrdSubOrder>lambdaQuery()
                .eq(OrdSubOrder::getPayGroupNo, main).eq(OrdSubOrder::getUserNo, buyer)));
    }
    private static class InvocationFailure extends RuntimeException {
        InvocationFailure(Throwable cause) { super(cause); }
    }
}
