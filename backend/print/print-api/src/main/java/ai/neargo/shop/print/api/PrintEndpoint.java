package ai.neargo.shop.print.api;

import java.lang.annotation.*;

/** 标在控制器上：打印拒绝（{@code PrintFailure}）按打印中心统一的错误形状回；行业自己的打印入口也标它。 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface PrintEndpoint {}
