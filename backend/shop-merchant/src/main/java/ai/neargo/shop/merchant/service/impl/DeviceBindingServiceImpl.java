package ai.neargo.shop.merchant.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.merchant.entity.MchDeviceBinding;
import ai.neargo.shop.merchant.entity.MchStore;
import ai.neargo.shop.merchant.mapper.MerchantMappers.DeviceBindingMapper;
import ai.neargo.shop.merchant.mapper.MerchantMappers.MchStoreMapper;
import ai.neargo.shop.merchant.service.DeviceBindingService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 设备改绑。读写都解除数据域：设备行与目标门店都可能不在请求进来时的那个主体下（切店本来就是换主体）。
 */
@Service
public class DeviceBindingServiceImpl implements DeviceBindingService {

    private final DeviceBindingMapper bindings;
    private final MchStoreMapper stores;

    public DeviceBindingServiceImpl(DeviceBindingMapper bindings, MchStoreMapper stores) {
        this.bindings = bindings;
        this.stores = stores;
    }

    private static String actor(LoginUser user) {
        return user.subjectKind().name() + ":" + user.userNo();
    }

    /** 同键重放返回同一密钥的时限（19 号方案 A3） */
    static final Duration REPLAY = Duration.ofMinutes(10);
    private static final SecureRandom RANDOM = new SecureRandom();
    /** 本实例刚签发的密钥原文，只为同键重放；不落库、不进日志，10 分钟后丢弃 */
    private final Map<String, Issued> recent = new ConcurrentHashMap<>();

    private record Issued(String token, long expiresAt) {}

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public String bind(LoginUser user, String deviceId, String requestKey, String entityNo, String storeNo,
                       boolean issueSecret) {
        return DataScopeContext.executeWithoutScope(() -> {
            MchStore store = stores.selectOne(Wrappers.<MchStore>lambdaQuery()
                    .eq(MchStore::getStoreNo, storeNo).eq(MchStore::getEntityNo, entityNo).last("LIMIT 1"));
            // 只能切到营业中的门店（09-API设计 §4：lifecycle=ACTIVE，现由 mch_store.status 表达）
            if (store == null || !MchStore.ACTIVE.equals(store.getStatus())) throw BizException.of(ErrorCode.CONFLICT);
            MchDeviceBinding row = locked(user.tenantNo(), deviceId);
            if (row != null && requestKey.equals(row.getRequestKey()) && !storeNo.equals(row.getStoreNo()))
                throw BizException.of(ErrorCode.CONFLICT);
            String replayKey = user.tenantNo() + "|" + deviceId + "|" + requestKey + "|" + storeNo;
            if (row != null && requestKey.equals(row.getRequestKey()) && MchDeviceBinding.BOUND.equals(row.getStatus())) {
                // 同键同店重放：不换密钥。原文还在（10 分钟内、本实例签发、库里仍是它）就原样给回
                Issued again = recent.get(replayKey);
                boolean live = again != null && again.expiresAt() > System.currentTimeMillis()
                        && sha256(again.token()).equals(row.getDeviceSecretHash());
                return live ? again.token() : null;
            }
            boolean fresh = row == null;
            // 没权签发的人对同一家店重绑：原密钥照留，不然别人都不能再用门店代码登录
            boolean keep = !issueSecret && !fresh && MchDeviceBinding.BOUND.equals(row.getStatus())
                    && storeNo.equals(row.getStoreNo()) && entityNo.equals(row.getEntityNo());
            if (fresh) {
                row = new MchDeviceBinding();
                row.setTenantNo(user.tenantNo());
                row.setDeviceId(deviceId);
            }
            row.setActorNo(actor(user));
            row.setEntityNo(entityNo);
            row.setStoreNo(storeNo);
            row.setStatus(MchDeviceBinding.BOUND);
            row.setRequestKey(requestKey);
            row.setBoundAt(LocalDateTime.now());
            // 有权就换新密钥，旧的立即作废；没权又换了店（或已解绑）时清空，这台设备暂时不能用门店代码登录
            String token = issueSecret ? newToken() : null;
            if (!keep) {
                row.setDeviceSecretHash(token == null ? null : sha256(token));
                row.setSecretIssuedAt(token == null ? null : LocalDateTime.now());
                row.setSecretIssuedBy(token == null ? null : actor(user));
            }
            if (fresh) bindings.insert(row);
            else bindings.update(null, Wrappers.<MchDeviceBinding>lambdaUpdate()
                    .eq(MchDeviceBinding::getId, row.getId())
                    .set(MchDeviceBinding::getActorNo, row.getActorNo())
                    .set(MchDeviceBinding::getEntityNo, entityNo)
                    .set(MchDeviceBinding::getStoreNo, storeNo)
                    .set(MchDeviceBinding::getStatus, MchDeviceBinding.BOUND)
                    .set(MchDeviceBinding::getRequestKey, requestKey)
                    .set(MchDeviceBinding::getBoundAt, row.getBoundAt())
                    .set(MchDeviceBinding::getDeviceSecretHash, row.getDeviceSecretHash())
                    .set(MchDeviceBinding::getSecretIssuedAt, row.getSecretIssuedAt())
                    .set(MchDeviceBinding::getSecretIssuedBy, row.getSecretIssuedBy()));
            if (token != null) {
                long now = System.currentTimeMillis();
                recent.values().removeIf(i -> i.expiresAt() <= now);
                recent.put(replayKey, new Issued(token, now + REPLAY.toMillis()));
            }
            return token;
        });
    }

    @Override
    public boolean verifySecret(String tenantNo, String deviceId, String deviceToken, String storeNo) {
        if (deviceId == null || deviceId.isBlank() || deviceToken == null || deviceToken.isBlank()) return false;
        MchDeviceBinding row = DataScopeContext.executeWithoutScope(() -> bindings.selectOne(
                Wrappers.<MchDeviceBinding>lambdaQuery().eq(MchDeviceBinding::getTenantNo, tenantNo)
                        .eq(MchDeviceBinding::getDeviceId, deviceId).last("LIMIT 1")));
        return row != null && MchDeviceBinding.BOUND.equals(row.getStatus()) && storeNo.equals(row.getStoreNo())
                && row.getDeviceSecretHash() != null
                && MessageDigest.isEqual(row.getDeviceSecretHash().getBytes(StandardCharsets.US_ASCII),
                        sha256(deviceToken).getBytes(StandardCharsets.US_ASCII));
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public boolean revoke(String tenantNo, String deviceId, String actorNo) {
        return DataScopeContext.executeWithoutScope(() -> {
            MchDeviceBinding row = locked(tenantNo, deviceId);
            if (row == null || !MchDeviceBinding.BOUND.equals(row.getStatus())) return false;
            release(row, actorNo);
            return true;
        });
    }

    private void release(MchDeviceBinding row, String actorNo) {
        // 显式置空：updateById 默认跳过 null 字段
        bindings.update(null, Wrappers.<MchDeviceBinding>lambdaUpdate()
                .eq(MchDeviceBinding::getId, row.getId())
                .set(MchDeviceBinding::getStatus, MchDeviceBinding.UNBOUND)
                .set(MchDeviceBinding::getEntityNo, null)
                .set(MchDeviceBinding::getStoreNo, null)
                .set(MchDeviceBinding::getDeviceSecretHash, null)
                .set(MchDeviceBinding::getSecretIssuedAt, null)
                .set(MchDeviceBinding::getSecretIssuedBy, null)
                .set(MchDeviceBinding::getActorNo, actorNo));
    }

    private static String newToken() {
        byte[] raw = new byte[32];
        RANDOM.nextBytes(raw);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
    }

    static String sha256(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public void unbind(LoginUser user, String deviceId, Predicate<String> mayRelease) {
        DataScopeContext.executeWithoutScope(() -> {
            MchDeviceBinding row = locked(user.tenantNo(), deviceId);
            if (row == null || !MchDeviceBinding.BOUND.equals(row.getStatus())) return null;
            if (!mayRelease.test(row.getStoreNo())) throw BizException.of(ErrorCode.FORBIDDEN);
            // 解绑即清空设备密钥：这台设备立刻不能再用门店代码登录（§5.3）
            release(row, actor(user));
            return null;
        });
    }

    @Override
    public boolean boundTo(String tenantNo, String deviceId, String storeNo) {
        if (deviceId == null || deviceId.isBlank()) return false;
        return DataScopeContext.executeWithoutScope(() -> bindings.selectCount(Wrappers.<MchDeviceBinding>lambdaQuery()
                .eq(MchDeviceBinding::getTenantNo, tenantNo).eq(MchDeviceBinding::getDeviceId, deviceId)
                .eq(MchDeviceBinding::getStatus, MchDeviceBinding.BOUND).eq(MchDeviceBinding::getStoreNo, storeNo)) > 0);
    }

    private MchDeviceBinding locked(String tenantNo, String deviceId) {
        return bindings.selectOne(Wrappers.<MchDeviceBinding>lambdaQuery()
                .eq(MchDeviceBinding::getTenantNo, tenantNo).eq(MchDeviceBinding::getDeviceId, deviceId)
                .last("LIMIT 1 FOR UPDATE"));
    }
}
