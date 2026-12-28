package ai.neargo.shop.common;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;

/** 宿主交易域的渠道入口与网关共用构件边界，不引入可选模块的编译依赖。 */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@ConditionalOnClass(name = {BusinessModules.CHANNEL_WEB, BusinessModules.CHANNEL_CORE})
public @interface ConditionalOnSalesChannel {}
