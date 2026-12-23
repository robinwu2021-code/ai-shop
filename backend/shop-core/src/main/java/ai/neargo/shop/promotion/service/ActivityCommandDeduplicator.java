package ai.neargo.shop.promotion.service;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.promotion.dto.ActivityActor;
import ai.neargo.shop.spi.entitlement.ContractChecks;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort.ConcurrentRequestException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Optional;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * 会员营销写命令的防重：回执走平台统一端口，这里只负责命令摘要（租户、主体、操作人、内容）与键的格式。
 *
 * <p>回执在主库。业务数据在会员营销库时，<b>会员营销库的事务必须开在 action 里面</b>：
 * action 失败，主库事务连同占位一起回滚，原键可以重试；同键并发的后来者等首次提交后拿到同一份结果。
 */
@Component
public class ActivityCommandDeduplicator {
    private final RequestIdempotencyPort idempotency;
    private final ObjectMapper json;

    public ActivityCommandDeduplicator(RequestIdempotencyPort idempotency, ObjectMapper json) {
        this.idempotency = idempotency;
        this.json = json;
    }

    /** @param resourceNo 命令作用的业务号，只校验格式，不参与判重 */
    @Transactional("transactionManager")
    public <T> T execute(ActivityActor actor, String operation, String key, Object payload,
                         String resourceNo, Class<T> type, Supplier<T> action) {
        requireId(key);
        requireId(resourceNo);
        try {
            return idempotency.execute(key, operation, actor.actorNo(), digest(actor, payload), type, action);
        } catch (ConcurrentRequestException inFlight) {
            throw BizException.of(ErrorCode.REQUEST_IN_PROGRESS);
        }
    }

    /** Read an already committed reply before remote preflight; mutable owner facts cannot invalidate a retry. */
    public <T> Optional<T> replay(ActivityActor actor, String operation, String key, Object payload, Class<T> type) {
        requireId(key);
        try {
            return idempotency.findCompleted(key, operation, actor.actorNo(), digest(actor, payload), type);
        } catch (ConcurrentRequestException inFlight) {
            throw BizException.of(ErrorCode.REQUEST_IN_PROGRESS);
        }
    }

    private String digest(ActivityActor actor, Object payload) {
        return hash(json.writeValueAsString(
                Arrays.asList(actor.tenantNo(), actor.entityNo(), actor.actorNo(), payload)));
    }

    private static void requireId(String value) {
        try {
            ContractChecks.id(value);
        } catch (IllegalArgumentException invalid) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
    }

    public static String hash(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
