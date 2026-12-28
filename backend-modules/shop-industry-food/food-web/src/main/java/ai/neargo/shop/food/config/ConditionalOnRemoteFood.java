package ai.neargo.shop.food.config;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingClass;

/** 只有缺少本地实现的餐饮入口才需要远程客户端和请求签名。 */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@ConditionalOnMissingClass("ai.neargo.shop.food.config.FoodAutoConfiguration")
public @interface ConditionalOnRemoteFood {
}
