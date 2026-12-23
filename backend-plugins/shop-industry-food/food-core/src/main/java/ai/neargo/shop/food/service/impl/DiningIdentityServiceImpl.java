package ai.neargo.shop.food.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BaseEntity;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.CartAccess;
import ai.neargo.shop.food.dto.DiningIdentityContracts.DeviceCredentialVO;
import ai.neargo.shop.food.dto.DiningIdentityContracts.DeviceSessionReq;
import ai.neargo.shop.food.dto.DiningIdentityContracts.DeviceVO;
import ai.neargo.shop.food.dto.DiningIdentityContracts.PartyVO;
import ai.neargo.shop.food.dto.DiningIdentityContracts.RegisterDeviceReq;
import ai.neargo.shop.food.dto.DiningIdentityContracts.SessionCredentialVO;
import ai.neargo.shop.food.dto.DiningIdentityContracts.StaffPartyReq;
import ai.neargo.shop.food.dto.DiningIdentityContracts.VersionReq;
import ai.neargo.shop.food.entity.FnbCheck;
import ai.neargo.shop.food.entity.FnbGuestSession;
import ai.neargo.shop.food.entity.FnbOperationReceipt;
import ai.neargo.shop.food.entity.IndOrderDevice;
import ai.neargo.shop.food.mapper.DiningIdentityMappers.DeviceMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CheckMapper;
import ai.neargo.shop.food.mapper.FoodMappers.GuestSessionMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OperationReceiptMapper;
import ai.neargo.shop.food.policy.FoodCommandFingerprint;
import ai.neargo.shop.food.service.DiningIdentityService;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;

import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/**
 * Restaurant identities never create platform users or confer payer authority. Raw secrets are
 * returned once and only hashes persist.
 */
public class DiningIdentityServiceImpl implements DiningIdentityService {
    private static final SecureRandom RANDOM = new SecureRandom();
    private final DeviceMapper devices;
    private final OperationReceiptMapper operations;
    private final GuestSessionMapper sessions;
    private final CheckMapper checks;
    private final TransactionTemplate tx;
    private final ObjectMapper json;
    private final Clock clock;

    public DiningIdentityServiceImpl(
            DeviceMapper devices,
            OperationReceiptMapper operations,
            GuestSessionMapper sessions,
            CheckMapper checks,
            PlatformTransactionManager manager,
            ObjectMapper json,
            Clock clock) {
        this.devices = devices;
        this.operations = operations;
        this.sessions = sessions;
        this.checks = checks;
        this.json = json;
        this.clock = clock;
        tx = new TransactionTemplate(manager);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    @Override
    public DeviceVO device(String e, String s, String no) {
        scope(e, s, no);
        return scoped(() -> view(deviceRow(e, s, no, false)));
    }

    @Override
    public DeviceCredentialVO registerDevice(
            String e, String s, String actor, RegisterDeviceReq req, String key) {
        scope(e, s, actor);
        if (req == null) {
            bad();
        }
        id(req.deviceNo());
        version(req.version());
        text(req.displayName(), 64);
        var raw = new AtomicReference<String>();
        DeviceVO result =
                command(
                        e,
                        s,
                        actor,
                        "REGISTER_DEVICE",
                        key,
                        req,
                        DeviceVO.class,
                        () -> {
                            var row =
                                    devices.selectOne(
                                            Wrappers.<IndOrderDevice>lambdaQuery()
                                                    .eq(IndOrderDevice::getEntityNo, e)
                                                    .eq(IndOrderDevice::getStoreNo, s)
                                                    .eq(
                                                            IndOrderDevice::getDeviceNo,
                                                            req.deviceNo())
                                                    .eq(IndOrderDevice::getDeviceType, IndOrderDevice.TYPE)
                                                    .last("FOR UPDATE"));
                            if (row == null) {
                                if (req.version() != 0) {
                                    conflict();
                                }
                                row = new IndOrderDevice();
                                init(row, actor);
                                row.setEntityNo(e);
                                row.setStoreNo(s);
                                row.setDeviceNo(req.deviceNo());
                                row.setDeviceType(IndOrderDevice.TYPE);
                                row.setGeneration(1L);
                            } else {
                                if (!req.version().equals(row.getVersion())) {
                                    conflict();
                                }
                                row.setGeneration(Math.addExact(row.getGeneration(), 1));
                            }
                            String credential = random("fd_");
                            row.setCredentialHash(hash(credential));
                            row.setDisplayName(req.displayName());
                            row.setStatus("ACTIVE");
                            if (row.getId() == null) {
                                devices.insert(row);
                            } else {
                                stamp(row, actor);
                                if (devices.updateById(row) != 1) {
                                    conflict();
                                }
                            }
                            raw.set(credential);
                            return view(row);
                        });
        return new DeviceCredentialVO(result, raw.get() != null ? raw.get() : reissue(e, s, actor, result));
    }

    /**
     * 重送登记请求：第一次的凭证只留了摘要，还不出来。这一代还没人用它建过会话，就当没送到，换一个新的，代数与版本不变。
     * 已经用过的回空；设备后来被注销或重新登记过的，这次登记作废，要用新请求键登记。
     */
    private String reissue(String e, String s, String actor, DeviceVO original) {
        return scoped(() -> tx.execute(t -> {
            var row = deviceRow(e, s, original.deviceNo(), true);
            if (!"ACTIVE".equals(row.getStatus()) || original.generation() != row.getGeneration()) conflict();
            if (sessions.selectCount(Wrappers.<FnbGuestSession>lambdaQuery()
                    .eq(FnbGuestSession::getEntityNo, e)
                    .eq(FnbGuestSession::getStoreNo, s)
                    .eq(FnbGuestSession::getDeviceNo, row.getDeviceNo())
                    .eq(FnbGuestSession::getDeviceGeneration, row.getGeneration())) > 0) return null;
            String credential = random("fd_");
            devices.update(null, Wrappers.<IndOrderDevice>lambdaUpdate()
                    .eq(IndOrderDevice::getId, row.getId())
                    .set(IndOrderDevice::getCredentialHash, hash(credential))
                    .set(IndOrderDevice::getUpdatedBy, actor));
            return credential;
        }));
    }

    @Override
    public DeviceVO revokeDevice(
            String e, String s, String actor, String no, VersionReq req, String key) {
        scope(e, s, actor);
        id(no);
        validate(req);
        return command(
                e,
                s,
                actor,
                "REVOKE_DEVICE",
                key,
                List.of(no, req),
                DeviceVO.class,
                () -> {
                    var row = deviceRow(e, s, no, true);
                    if (!req.version().equals(row.getVersion())) {
                        conflict();
                    }
                    row.setStatus("REVOKED");
                    row.setGeneration(Math.addExact(row.getGeneration(), 1));
                    stamp(row, actor);
                    if (devices.updateById(row) != 1) {
                        conflict();
                    }
                    return view(row);
                });
    }

    @Override
    public SessionCredentialVO createDeviceSession(
            String e, String s, String no, String credential, DeviceSessionReq req, String key) {
        scope(e, s, no);
        text(credential, 128);
        if (req == null) {
            bad();
        }
        lifetime(req.lifetimeSeconds());
        var raw = new AtomicReference<String>();
        PartyVO party =
                command(
                        e,
                        s,
                        no,
                        "DEVICE_SESSION",
                        key,
                        List.of(no, HexFormat.of().formatHex(hash(credential)), req),
                        PartyVO.class,
                        () -> {
                            var device = deviceRow(e, s, no, true);
                            if (!"ACTIVE".equals(device.getStatus())
                                    || !MessageDigest.isEqual(
                                            device.getCredentialHash(), hash(credential))) {
                                forbidden();
                            }
                            return create(
                                    e,
                                    s,
                                    no,
                                    null,
                                    device,
                                    device.getDisplayName(),
                                    "CART_DEVICE",
                                    req.lifetimeSeconds(),
                                    raw);
                        });
        return new SessionCredentialVO(party, raw.get());
    }

    @Override
    public SessionCredentialVO createStaffParty(
            String e, String s, String actor, StaffPartyReq req, String key) {
        scope(e, s, actor);
        if (req == null) {
            bad();
        }
        text(req.displayName(), 64);
        lifetime(req.lifetimeSeconds());
        if (req.checkNo() != null) {
            id(req.checkNo());
        }
        var raw = new AtomicReference<String>();
        PartyVO party =
                command(
                        e,
                        s,
                        actor,
                        "STAFF_PARTY",
                        key,
                        req,
                        PartyVO.class,
                        () -> {
                            if (req.checkNo() != null
                                    && checks.selectOne(
                                                    Wrappers.<FnbCheck>lambdaQuery()
                                                            .eq(FnbCheck::getEntityNo, e)
                                                            .eq(FnbCheck::getStoreNo, s)
                                                            .eq(FnbCheck::getCheckNo, req.checkNo())
                                                            .eq(FnbCheck::getStatus, "OPEN"))
                                            == null) {
                                forbidden();
                            }
                            return create(
                                    e,
                                    s,
                                    actor,
                                    req.checkNo(),
                                    null,
                                    req.displayName(),
                                    "STAFF_PARTY",
                                    req.lifetimeSeconds(),
                                    raw);
                        });
        return new SessionCredentialVO(party, raw.get());
    }

    @Override
    public PartyVO revokeParty(
            String e, String s, String actor, String no, VersionReq req, String key) {
        scope(e, s, actor);
        id(no);
        validate(req);
        return command(
                e,
                s,
                actor,
                "REVOKE_PARTY",
                key,
                List.of(no, req),
                PartyVO.class,
                () -> {
                    var session = session(no, true);
                    if (!e.equals(session.getEntityNo()) || !s.equals(session.getStoreNo())) {
                        forbidden();
                    }
                    if (session.getPartyKind() == null || !actor.equals(session.getIssuedBy())) {
                        forbidden();
                    }
                    if (!req.version().equals(session.getVersion())) {
                        conflict();
                    }
                    session.setRevokedAt(now());
                    stamp(session, actor);
                    if (sessions.updateById(session) != 1) {
                        conflict();
                    }
                    return view(session);
                });
    }

    @Override
    public PartyVO party(String e, String s, String no) {
        scope(e, s, no);
        return scoped(
                () ->
                        tx.execute(
                                t -> {
                                    var session = session(no, true);
                                    if (!e.equals(session.getEntityNo())
                                            || !s.equals(session.getStoreNo())) {
                                        forbidden();
                                    }
                                    return liveParty(session);
                                }));
    }

    @Override
    public PartyVO authenticateDeviceSession(String e, String s, CartAccess access) {
        if (access == null || access.buyerNo() != null) {
            forbidden();
        }
        scope(e, s, access.sessionNo());
        text(access.accessToken(), 128);
        return scoped(
                () ->
                        tx.execute(
                                t -> {
                                    var session = session(access.sessionNo(), true);
                                    if (!e.equals(session.getEntityNo())
                                            || !s.equals(session.getStoreNo())
                                            || !scopes(session).contains("CART_DEVICE")
                                            || !MessageDigest.isEqual(
                                                    session.getTokenHash(),
                                                    hash(access.accessToken()))) forbidden();
                                    return liveParty(session);
                                }));
    }

    @Override
    public void validateDeviceSession(String no) {
        id(no);
        scoped(
                () ->
                        tx.execute(
                                t -> {
                                    var session = session(no, true);
                                    if (!scopes(session).contains("CART_DEVICE")) {
                                        forbidden();
                                    }
                                    liveParty(session);
                                    return null;
                                }));
    }

    private PartyVO create(
            String e,
            String s,
            String actor,
            String check,
            IndOrderDevice device,
            String name,
            String scope,
            int lifetime,
            AtomicReference<String> raw) {
        String secret = random("fs_");
        var session = new FnbGuestSession();
        init(session, actor);
        session.setEntityNo(e);
        session.setStoreNo(s);
        session.setSessionNo(BizKey.next("FGSS"));
        session.setCheckNo(check);
        session.setBuyerNo(null);
        session.setDeviceNo(device == null ? null : device.getDeviceNo());
        session.setTokenHash(hash(secret));
        session.setExpiresAt(now().plusSeconds(lifetime));
        session.setScope(json.writeValueAsString(List.of(scope)));
        session.setPartyKind(device == null ? "GUEST" : "DEVICE");
        session.setDisplayName(name);
        session.setIssuedBy(actor);
        session.setDeviceGeneration(device == null ? null : device.getGeneration());
        sessions.insert(session);
        raw.set(secret);
        return view(session);
    }

    private PartyVO liveParty(FnbGuestSession session) {
        if (session.getRevokedAt() != null
                || session.getExpiresAt() == null
                || !session.getExpiresAt().isAfter(now())) {
            forbidden();
        }
        var scope = scopes(session);
        if (scope.contains("CART_DEVICE")) {
            if (session.getBuyerNo() != null
                    || session.getCheckNo() != null
                    || session.getTableNo() != null) {
                forbidden();
            }
            if (!"DEVICE".equals(session.getPartyKind())) {
                forbidden();
            }
            var device =
                    deviceRow(
                            session.getEntityNo(),
                            session.getStoreNo(),
                            session.getDeviceNo(),
                            true);
            if (!"ACTIVE".equals(device.getStatus())
                    || !Objects.equals(device.getGeneration(), session.getDeviceGeneration())) {
                forbidden();
            }
        } else if (scope.contains("STAFF_PARTY") && !"GUEST".equals(session.getPartyKind())) {
            forbidden();
        }
        return view(session);
    }

    private PartyVO view(FnbGuestSession session) {
        return new PartyVO(
                session.getPartyKind() == null ? "GUEST" : session.getPartyKind(),
                session.getEntityNo(),
                session.getStoreNo(),
                session.getSessionNo(),
                session.getDeviceNo(),
                session.getDisplayName(),
                session.getExpiresAt().toInstant(ZoneOffset.UTC),
                scopes(session),
                session.getCheckNo(),
                session.getBuyerNo(),
                session.getDeviceGeneration() == null ? 0 : session.getDeviceGeneration(),
                session.getVersion());
    }

    private DeviceVO view(IndOrderDevice device) {
        return new DeviceVO(
                device.getEntityNo(),
                device.getStoreNo(),
                device.getDeviceNo(),
                device.getDisplayName(),
                device.getStatus(),
                device.getGeneration(),
                device.getVersion());
    }

    private List<String> scopes(FnbGuestSession row) {
        var node = json.readTree(row.getScope());
        if (!node.isArray()) {
            forbidden();
        }
        var scope = new ArrayList<String>();
        for (var n : node) {
            if (!n.isString()) {
                forbidden();
            }
            scope.add(n.asString());
        }
        return List.copyOf(scope);
    }

    private IndOrderDevice deviceRow(String e, String s, String no, boolean lock) {
        var row =
                devices.selectOne(
                        Wrappers.<IndOrderDevice>lambdaQuery()
                                .eq(IndOrderDevice::getEntityNo, e)
                                .eq(IndOrderDevice::getStoreNo, s)
                                .eq(IndOrderDevice::getDeviceNo, no)
                                .eq(IndOrderDevice::getDeviceType, IndOrderDevice.TYPE)
                                .last(lock ? "FOR UPDATE" : ""));
        if (row == null) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        return row;
    }

    private FnbGuestSession session(String no, boolean lock) {
        var row =
                sessions.selectOne(
                        Wrappers.<FnbGuestSession>lambdaQuery()
                                .eq(FnbGuestSession::getSessionNo, no)
                                .last(lock ? "FOR UPDATE" : ""));
        if (row == null) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        return row;
    }

    private <T> T command(
            String e,
            String s,
            String actor,
            String action,
            String key,
            Object payload,
            Class<T> type,
            Supplier<T> work) {
        text(key, 128);
        String keyHash = FoodCommandFingerprint.hash(key),
                requestHash = FoodCommandFingerprint.hash(action, json.writeValueAsString(payload));
        return scoped(
                () -> {
                    try {
                        return tx.execute(
                                t -> {
                                    var old = operations.selectOne(Wrappers.<FnbOperationReceipt>lambdaQuery()
                                            .eq(FnbOperationReceipt::getEntityNo, e)
                                            .eq(FnbOperationReceipt::getStoreNo, s)
                                            .eq(FnbOperationReceipt::getObjectType, "IDENTITY")
                                            .eq(FnbOperationReceipt::getObjectNo, actor)
                                            .eq(FnbOperationReceipt::getAction, action)
                                            .eq(FnbOperationReceipt::getRequestNo, keyHash));
                                    if (old != null) {
                                        if (!requestHash.equals(old.getRequestHash())
                                                || old.getResultJson() == null) {
                                            conflict();
                                        }
                                        return json.readValue(old.getResultJson(), type);
                                    }
                                    var operation = new FnbOperationReceipt();
                                    init(operation, actor);
                                    operation.setEntityNo(e);
                                    operation.setStoreNo(s);
                                    operation.setOperationNo(BizKey.next("FIO"));
                                    operation.setObjectType("IDENTITY");
                                    operation.setObjectNo(actor);
                                    operation.setOperatorNo(actor);
                                    operation.setAction(action);
                                    operation.setRequestNo(keyHash);
                                    operation.setRequestHash(requestHash);
                                    operations.insert(operation);
                                    T result = work.get();
                                    operation.setResultJson(json.writeValueAsString(result));
                                    stamp(operation, actor);
                                    if (operations.updateById(operation) != 1) {
                                        conflict();
                                    }
                                    return result;
                                });
                    } catch (ConcurrencyFailureException | DuplicateKeyException failure) {
                        throw BizException.of(ErrorCode.CONFLICT);
                    }
                });
    }

    private void init(BaseEntity row, String actor) {
        row.setTenantNo("MAIN");
        row.setVersion(0L);
        row.setDeleted(0);
        row.setCreatedBy(actor);
        row.setCreatedAt(now());
        stamp(row, actor);
    }

    private void stamp(BaseEntity row, String actor) {
        row.setUpdatedBy(actor);
        row.setUpdatedAt(now());
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(
                clock.instant().truncatedTo(ChronoUnit.MILLIS), ZoneOffset.UTC);
    }

    private static String random(String prefix) {
        byte[] b = new byte[32];
        RANDOM.nextBytes(b);
        return prefix + Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    private static byte[] hash(String raw) {
        try {
            return MessageDigest.getInstance("SHA-256")
                    .digest(raw.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static <T> T scoped(Supplier<T> work) {
        return DataScopeContext.executeWithoutScope(work);
    }

    private static void scope(String e, String s, String a) {
        id(e);
        id(s);
        id(a);
    }

    private static void id(String v) {
        if (v == null || !v.matches("[A-Za-z0-9_.:-]{1,32}")) {
            bad();
        }
    }

    private static void text(String v, int max) {
        if (v == null || v.isBlank() || v.length() > max || v.chars().anyMatch(c -> c < 32)) {
            bad();
        }
    }

    private static void version(Long v) {
        if (v == null || v < 0 || v == Long.MAX_VALUE) {
            bad();
        }
    }

    private static void validate(VersionReq r) {
        if (r == null) {
            bad();
        }
        version(r.version());
        text(r.reason(), 255);
    }

    private static void lifetime(int v) {
        if (v < 60 || v > 86400) {
            bad();
        }
    }

    private static void bad() {
        throw BizException.of(ErrorCode.BAD_REQUEST);
    }

    private static void forbidden() {
        throw BizException.of(ErrorCode.FORBIDDEN);
    }

    private static void conflict() {
        throw BizException.of(ErrorCode.CONFLICT);
    }
}
