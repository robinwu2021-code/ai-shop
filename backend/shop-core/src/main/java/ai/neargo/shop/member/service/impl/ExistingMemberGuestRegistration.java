package ai.neargo.shop.member.service.impl;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.idem.IdempotencyScope;
import ai.neargo.shop.member.config.MemberGuestCrypto;
import ai.neargo.shop.member.entity.MbrGuestRegistration;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import ai.neargo.shop.spi.member.GuestRegistrationPort.Claim;
import ai.neargo.shop.spi.member.GuestRegistrationPort.RegisterCommand;
import ai.neargo.shop.spi.member.GuestRegistrationPort.Registration;
import ai.neargo.shop.spi.member.GuestRegistrationPort.Scope;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.BeanPropertyRowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Compatibility for the deployed member table using the primary connection for state and replay. */
@Component
@ConditionalOnProperty(name = "shop.member.guest.existing-schema")
final class ExistingMemberGuestRegistration {
    private final DataSource source;
    private final NamedParameterJdbcTemplate sql;
    private final RequestIdempotencyPort receipts;
    private final MemberGuestCrypto crypto;
    private final String table;
    private final BeanPropertyRowMapper<MbrGuestRegistration> mapper =
            new BeanPropertyRowMapper<>(MbrGuestRegistration.class);

    ExistingMemberGuestRegistration(@Qualifier("dataSource") DataSource source, RequestIdempotencyPort receipts,
            MemberGuestCrypto crypto, @Value("${shop.member.guest.existing-schema}") String schema) {
        if (!schema.matches("[A-Za-z0-9_]+")) {
            throw new IllegalArgumentException("Invalid member schema");
        }
        this.source = source;
        this.sql = new NamedParameterJdbcTemplate(source);
        this.receipts = receipts;
        this.crypto = crypto;
        this.table = "`" + schema + "`.mbr_guest_registration";
    }

    Registration register(Scope scope, RegisterCommand command, String fingerprint) {
        requireTransaction();
        var params = scope(scope);
        String endpoint = endpoint(scope, "REGISTER");
        String key = MemberGuestCrypto.hash(command.idempotencyKey());
        String actor = scope.identity().actorNo();
        var result = receipts.execute(key, endpoint, actor, fingerprint, Registered.class, () -> {
            String guestNo = BizKey.next("GUE");
            String token = MemberGuestCrypto.token();
            params.put("guest", guestNo);
            params.put("contact", crypto.encrypt(scope.identity().tenantNo(), scope.entityNo(),
                    scope.storeNo(), guestNo, "contact", command.contact()));
            params.put("name", command.displayName());
            params.put("tokenHash", MemberGuestCrypto.hash(token));
            params.put("at", now());
            one(sql.update("""
                    INSERT INTO %s (tenant_no,entity_no,store_no,guest_no,actor_no,actor_realm,actor_kind,
                        contact_cipher,display_name,claim_token_hash,state,claim_revision,deleted,version,
                        created_at,created_by,updated_at,updated_by)
                    VALUES (:tenant,:entity,:store,:guest,:actor,:realm,:kind,:contact,:name,:tokenHash,
                        'REGISTERED',0,0,1,:at,:actor,:at,:actor)
                    """.formatted(table), params));
            return new Registered(guestNo, crypto.encrypt(scope.identity().tenantNo(), scope.entityNo(),
                    scope.storeNo(), guestNo, "claim-token", token));
        });
        if (receipts.findCompleted(key, endpoint, actor, fingerprint, Registered.class)
                .filter(result::equals).isEmpty()) {
            throw new IllegalStateException("Guest registration receipt did not commit with its state");
        }
        var row = guest(scope, result.guestNo(), false);
        String token = crypto.decrypt(scope.identity().tenantNo(), scope.entityNo(), scope.storeNo(),
                row.getGuestNo(), "claim-token", result.credentialCipher());
        MemberGuestRegistrationServiceImpl.verifyToken(row, token);
        return new Registration(row.getGuestNo(), token, "REGISTERED", 1);
    }

    Claim claim(Scope scope, String guestNo, String token, String user, String clientKey, String fingerprint) {
        requireTransaction();
        var row = guest(scope, guestNo, true);
        MemberGuestRegistrationServiceImpl.verifyToken(row, token);
        String key = MemberGuestCrypto.hash(guestNo, clientKey);
        String endpoint = endpoint(scope, "CLAIM");
        String actor = scope.identity().actorNo();
        if ("CLAIMED".equals(row.getState())) {
            return receipts.findCompleted(key, endpoint, actor, fingerprint, Claim.class)
                    .filter(value -> guestNo.equals(value.guestNo()) && user.equals(value.userNo())
                            && user.equals(row.getClaimedUserNo()) && value.revision() == row.getVersion()
                            && actor.equals(row.getClaimActorNo())
                            && scope.identity().realm().equals(row.getClaimActorRealm())
                            && scope.identity().subjectKind().equals(row.getClaimActorKind()))
                    .orElseThrow(() -> BizException.of(ErrorCode.CONFLICT));
        }
        if (!"REGISTERED".equals(row.getState()) || row.getVersion() != 1) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        var result = receipts.execute(key, endpoint, actor, fingerprint, Claim.class, () -> {
            var params = scope(scope);
            params.put("guest", guestNo);
            params.put("user", user);
            params.put("at", now());
            one(sql.update("""
                    UPDATE %s SET state='CLAIMED',claimed_user_no=:user,claimed_at=:at,
                       claim_revision=COALESCE(claim_revision,0)+1,
                       claim_actor_no=:actor,claim_actor_realm=:realm,claim_actor_kind=:kind,version=2,
                       updated_at=:at,updated_by=:actor
                    WHERE tenant_no=:tenant AND entity_no=:entity AND store_no=:store AND guest_no=:guest
                      AND state='REGISTERED' AND version=1 AND deleted=0
                    """.formatted(table), params));
            return new Claim(guestNo, user, 2);
        });
        if (!new Claim(guestNo, user, 2).equals(result)
                || receipts.findCompleted(key, endpoint, actor, fingerprint, Claim.class)
                        .filter(result::equals).isEmpty() || guest(scope, guestNo, false).getVersion() != 2) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        return result;
    }

    MbrGuestRegistration guest(Scope scope, String guestNo, boolean lock) {
        var params = scope(scope);
        params.put("guest", guestNo);
        String locking = lock ? " FOR UPDATE" : "";
        var found = sql.query("""
                SELECT * FROM %s WHERE tenant_no=:tenant AND entity_no=:entity AND store_no=:store
                  AND guest_no=:guest AND deleted=0
                """.formatted(table) + locking, params, mapper);
        if (found.size() != 1) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        var row = found.getFirst();
        if (!scope.identity().tenantNo().equals(row.getTenantNo()) || !scope.entityNo().equals(row.getEntityNo())
                || !scope.storeNo().equals(row.getStoreNo()) || !guestNo.equals(row.getGuestNo())) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        return row;
    }

    List<MbrGuestRegistration> currentClaims(String tenant, String user) {
        return claims(Map.of("tenant", tenant, "user", user), "").stream()
                .filter(row -> tenant.equals(row.getTenantNo()) && user.equals(row.getClaimedUserNo())).toList();
    }

    MbrGuestRegistration currentClaim(String tenant, String user, String entity, String store, String guest) {
        var result = claims(Map.of("tenant", tenant, "user", user, "entity", entity, "store", store, "guest", guest),
                " AND entity_no=:entity AND store_no=:store AND guest_no=:guest");
        return result.size() == 1 && tenant.equals(result.getFirst().getTenantNo())
                && user.equals(result.getFirst().getClaimedUserNo()) && entity.equals(result.getFirst().getEntityNo())
                && store.equals(result.getFirst().getStoreNo()) && guest.equals(result.getFirst().getGuestNo())
                ? result.getFirst() : null;
    }

    private List<MbrGuestRegistration> claims(Map<String, String> params, String filter) {
        return sql.query(("SELECT * FROM %s WHERE tenant_no=:tenant AND claimed_user_no=:user "
                + "AND state='CLAIMED' AND deleted=0").formatted(table) + filter
                + " ORDER BY entity_no,store_no,guest_no", params, mapper);
    }

    private static Map<String, Object> scope(Scope scope) {
        var identity = scope.identity();
        return new HashMap<>(Map.of("tenant", identity.tenantNo(), "entity", scope.entityNo(), "store", scope.storeNo(),
                "actor", identity.actorNo(), "realm", identity.realm(), "kind", identity.subjectKind()));
    }

    private static String endpoint(Scope scope, String operation) {
        var identity = scope.identity();
        return IdempotencyScope.endpoint("MEMBER_GUEST",
                IdempotencyScope.requestHash(operation, identity.tenantNo(), identity.realm(),
                        identity.subjectKind(), identity.actorNo()), scope.entityNo(), scope.storeNo());
    }

    private void requireTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.hasResource(source)) {
            throw new IllegalStateException("Member registration must use the receipt connection");
        }
    }

    private static LocalDateTime now() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }

    private static void one(int affected) {
        if (affected != 1) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    private record Registered(String guestNo, String credentialCipher) { }
}
