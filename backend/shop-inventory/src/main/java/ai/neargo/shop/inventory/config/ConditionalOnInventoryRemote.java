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

/** 只在远程形态装配（没开内嵌、配了服务地址，TDD §2.24）。 */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Conditional(ConditionalOnInventoryRemote.OnRemote.class)
public @interface ConditionalOnInventoryRemote {

    final class OnRemote implements Condition {
        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            return InventoryDeployment.of(context.getEnvironment()) == InventoryDeployment.REMOTE;
        }
    }
}
