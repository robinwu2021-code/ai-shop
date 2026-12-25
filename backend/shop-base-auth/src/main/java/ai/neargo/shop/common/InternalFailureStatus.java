package ai.neargo.shop.common;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 标在内部接口的 Controller 上：业务拒绝（{@link BizException}）按这里的对照转成 HTTP 状态，由
 * {@link InternalFailureAdvice} 执行，不必每个 Controller 各写一份 {@code @ExceptionHandler}。
 *
 * <p>查找顺序：{@link #on} 点名的状态 → {@link #base} 那张表 → {@link #fallback}。
 *
 * <p>Controller 自己还留着 {@code @ExceptionHandler(RuntimeException.class)} 时不要标：
 * 本地处理器总是先于公共处理器，业务拒绝会被它一起接走。
 */
@Documented
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface InternalFailureStatus {

    Base base() default Base.SHARED;

    /** 个别接口的专用状态，优先于 {@link #base}。 */
    On[] on() default {};

    /** {@link Base#BASIC} 没列出的错误码给什么状态。{@link Base#SHARED} 自带默认，不看这一项。 */
    int fallback() default 500;

    /** 响应头里带不带错误码名（{@code X-Internal-Error-Code}）。 */
    boolean coded() default false;

    enum Base {
        /** 与 {@code InternalServiceResponses.invoke} 同一张表：依赖不可用等给 503，查价选项不支持给 422。 */
        SHARED,
        /** 只认参数错误 400、无权 403、不存在 404、冲突 409，其余一律 {@link InternalFailureStatus#fallback}。 */
        BASIC
    }

    @interface On {
        int status();

        ErrorCode[] codes();
    }
}
