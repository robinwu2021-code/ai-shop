package ai.neargo.shop.idem.port;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.idem.SysIdempotent;
import ai.neargo.shop.idem.SysIdempotentMapper;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import tools.jackson.databind.ObjectMapper;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * 幂等执行器：{@code Idempotency-Key} 命中就返回首次结果，否则执行并记账。
 *
 * <p>统一防重端口 {@link RequestIdempotencyPort} 的唯一实现，回执表 {@code sys_idempotent}。
 * 调用方只依赖端口（守卫 {@code RequestIdempotencyPortGuardTest}）；回执不清理，见端口第 8 条。
 *
 * <p>用法（下单/支付/退款/核销必接）：
 * <pre>{@code
 * return idempotency.execute(key, "POST /mp/order", userNo, OrderVO.class, () -> doCreate(cmd));
 * }</pre>
 *
 * <p><b>并发靠唯一索引</b>：两个请求同时进来，先插成功的执行业务，
 * 后插的撞 {@link DuplicateKeyException} → 回查首次结果。
 * 若首次还没执行完，后者拿到的是空结果 —— 此时宁可让它重试，也不能放它进去执行第二遍。
 */
@Component
public class RequestIdempotencyPortImpl implements RequestIdempotencyPort {

    /** 24h：足够覆盖用户手滑重提交与端侧重试，又不会让表无限膨胀。 */
    private static final int TTL_HOURS = 24;

    private final SysIdempotentMapper mapper;
    private final ObjectMapper json;

    public RequestIdempotencyPortImpl(SysIdempotentMapper mapper, ObjectMapper json) {
        this.mapper = mapper;
        this.json = json;
    }

    @Override
    public <T> T execute(String idemKey, String endpoint, String userNo, Class<T> type, Supplier<T> action) {
        return execute(idemKey, endpoint, userNo, null, type, action);
    }

    /** Preserve old callers while allowing checkout to reject changed content under an existing key. */
    @Override
    public <T> T execute(String idemKey, String endpoint, String userNo, String requestHash,
                         Class<T> type, Supplier<T> action) {
        if (idemKey == null || idemKey.isBlank()) {
            return action.get();   // 未带 key 的调用不做幂等，由调用方（前端）负责
        }
        SysIdempotent row = new SysIdempotent();
        row.setIdemKey(idemKey);
        row.setEndpoint(endpoint);
        row.setUserNo(userNo);
        row.setRequestHash(requestHash);
        row.setCreatedAt(LocalDateTime.now());
        row.setExpireAt(LocalDateTime.now().plusHours(TTL_HOURS));
        try {
            mapper.insert(row);
        } catch (DuplicateKeyException e) {
            return replay(idemKey, endpoint, userNo, requestHash, type);
        }

        T result = action.get();
        row.setResultJson(toJson(result));
        mapper.updateById(row);
        return result;
    }

    /**
     * Reads a completed non-null receipt without claiming work, locking, or invoking a command.
     * Recovery must not depend on mutable drafts or remote services still accepting the original command.
     * A concurrent first attempt may still be absent; callers must retain transactional execute afterwards.
     */
    @Override
    public <T> Optional<T> findCompleted(String idemKey, String endpoint, String userNo, String requestHash,
            Class<T> type) {
        if (idemKey == null || idemKey.isBlank()) return Optional.empty();
        SysIdempotent existing = mapper.selectOne(Wrappers.<SysIdempotent>lambdaQuery()
                .eq(SysIdempotent::getIdemKey, idemKey).eq(SysIdempotent::getEndpoint, endpoint));
        if (existing == null) return Optional.empty();
        T value = completedResult(existing, userNo, requestHash, type);
        if (value == null) throw new IllegalStateException("completed receipt must be non-null");
        return Optional.of(value);
    }

    /** 只删本人未完成的占位；已完成的回执与别人的占位都不动。 */
    @Override
    public void releasePending(String idemKey, String endpoint, String userNo) {
        if (idemKey == null || idemKey.isBlank()) return;
        mapper.delete(Wrappers.<SysIdempotent>lambdaQuery()
                .eq(SysIdempotent::getIdemKey, idemKey)
                .eq(SysIdempotent::getEndpoint, endpoint)
                .eq(userNo != null, SysIdempotent::getUserNo, userNo)
                .isNull(userNo == null, SysIdempotent::getUserNo)
                .isNull(SysIdempotent::getResultJson));
    }

    private <T> T replay(String idemKey, String endpoint, String userNo, String requestHash, Class<T> type) {
        SysIdempotent existing = mapper.selectOne(Wrappers.<SysIdempotent>lambdaQuery()
                .eq(SysIdempotent::getIdemKey, idemKey)
                .eq(SysIdempotent::getEndpoint, endpoint).last("FOR UPDATE"));
        if (existing == null) {
            throw new ConcurrentRequestException();
        }
        return completedResult(existing, userNo, requestHash, type);
    }

    private <T> T completedResult(SysIdempotent existing, String userNo, String requestHash, Class<T> type) {
        if (!Objects.equals(existing.getUserNo(), userNo)) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        if (existing.getRequestHash() != null && !Objects.equals(existing.getRequestHash(), requestHash)) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        if (existing.getResultJson() == null) {
            // 首次请求仍在执行中：告诉调用方稍后重试，绝不放行第二次执行
            throw new ConcurrentRequestException();
        }
        try {
            return json.readValue(existing.getResultJson(), type);
        } catch (Exception e) {
            throw new IllegalStateException("idempotent result deserialize failed", e);
        }
    }

    private String toJson(Object result) {
        try {
            return result == null ? "null" : json.writeValueAsString(result);
        } catch (Exception e) {
            throw new IllegalStateException("idempotent result serialize failed", e);
        }
    }
}
