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
 * 进销存入口的装配条件（TDD-进销存独立服务与多业态 §2.36）：配了库存服务地址（{@link InventoryDeployment#SERVICE}）才装配。
 * 商城不再内嵌进销存，所有入口都经 {@code integration.InventoryGateway} 调服务。
 */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Conditional(ConditionalOnInventoryService.ServiceConfigured.class)
public @interface ConditionalOnInventoryService {

    final class ServiceConfigured implements Condition {
        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            return InventoryDeployment.of(context.getEnvironment()) == InventoryDeployment.SERVICE;
        }
    }
}
