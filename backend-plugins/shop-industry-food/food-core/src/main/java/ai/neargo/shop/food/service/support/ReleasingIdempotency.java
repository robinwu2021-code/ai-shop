package ai.neargo.shop.food.service.support;

import ai.neargo.shop.idem.SysIdempotent;
import ai.neargo.shop.idem.SysIdempotentMapper;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 餐饮写命令的回执包装：本请求的业务步骤失败时，删掉本请求自己插的占位行（结果为空的那行）。
 *
 * <p>回执表 {@code sys_idempotent} 在平台库（用户 11-25 决定不随业务库搬），与餐饮的行业、交易事务不同库：
 * 占位行先自动提交，业务回滚后若留着它，同键重试会一直得到「请求处理中」直到 24 小时过期。
 * 只在业务步骤本身抛出时释放；回执端口自己抛的（别人的请求正在处理、请求体不同、换了人）不碰别人的占位。
 */
public final class ReleasingIdempotency implements RequestIdempotencyPort {
    private static final Logger log = LoggerFactory.getLogger(ReleasingIdempotency.class);

    private final RequestIdempotencyPort delegate;
    private final SysIdempotentMapper receipts;

    private ReleasingIdempotency(RequestIdempotencyPort delegate, SysIdempotentMapper receipts) {
        this.delegate = delegate;
        this.receipts = receipts;
    }

    /** 没有回执表 Mapper（单元测试的替身端口）时原样返回。 */
    public static RequestIdempotencyPort wrap(RequestIdempotencyPort delegate, SysIdempotentMapper receipts) {
        if (delegate == null || receipts == null || delegate instanceof ReleasingIdempotency) return delegate;
        return new ReleasingIdempotency(delegate, receipts);
    }

    @Override
    public <T> T execute(String idemKey, String endpoint, String userNo, Class<T> type, Supplier<T> action) {
        return execute(idemKey, endpoint, userNo, null, type, action);
    }

    @Override
    public <T> T execute(String idemKey, String endpoint, String userNo, String requestHash,
            Class<T> type, Supplier<T> action) {
        var failed = new AtomicBoolean();
        try {
            return delegate.execute(idemKey, endpoint, userNo, requestHash, type, () -> {
                try {
                    return action.get();
                } catch (RuntimeException | Error failure) {
                    failed.set(true);
                    throw failure;
                }
            });
        } catch (RuntimeException | Error failure) {
            if (failed.get()) release(idemKey, endpoint, failure);
            throw failure;
        }
    }

    @Override
    public <T> Optional<T> findCompleted(String idemKey, String endpoint, String userNo, String requestHash,
            Class<T> type) {
        return delegate.findCompleted(idemKey, endpoint, userNo, requestHash, type);
    }

    private void release(String idemKey, String endpoint, Throwable cause) {
        if (idemKey == null || idemKey.isBlank()) return;
        try {
            receipts.delete(Wrappers.<SysIdempotent>lambdaQuery()
                    .eq(SysIdempotent::getIdemKey, idemKey)
                    .eq(SysIdempotent::getEndpoint, endpoint)
                    .isNull(SysIdempotent::getResultJson));
        } catch (RuntimeException releaseFailed) {
            // 释放失败只是退回原来的行为（等过期）；不能盖掉业务的原始异常。
            cause.addSuppressed(releaseFailed);
            log.warn("food receipt release failed: endpoint={}", endpoint, releaseFailed);
        }
    }
}
