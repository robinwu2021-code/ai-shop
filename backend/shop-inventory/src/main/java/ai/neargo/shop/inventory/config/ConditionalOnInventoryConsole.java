package ai.neargo.shop.inventory.config;

import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.core.type.AnnotatedTypeMetadata;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 内嵌或远程形态都要的进销存入口（商家后台、运营库存查询、餐饮库存投影）：
 * {@link InventoryDeployment} 不为 {@code OFF} 时装配。远程形态下这些 bean 只经客户端转发，
 * 领域服务以 {@code @Lazy} 注入、从不解析（TDD §2.24）。
 */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Conditional(ConditionalOnInventoryConsole.OnConsole.class)
public @interface ConditionalOnInventoryConsole {

    final class OnConsole implements Condition {
        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            return InventoryDeployment.of(context.getEnvironment()) != InventoryDeployment.OFF;
        }
    }
}
