package ai.neargo.shop.beauty.policy;

import java.util.Optional;
import java.util.Collection;
import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.beauty.BeautyTenant;
import ai.neargo.shop.beauty.entity.IndGuestRegistration;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 散客登记（{@code ind_guest_registration}，行业库）的唯一读写处（TDD-散客登记迁行业库 §2.2）。
 * 权限由调用方先核对；{@link #insert}、{@link #claim} 与 {@link #locked} 要在行业事务里调。
 */
public final class GuestRegistrationStore {
    private static final String CONTACT = "contact";
    private static final String CLAIM_TOKEN = "claim-token";

    private final BeautyMappers.GuestRegistrationMapper rows;
    private final GuestCredentialCrypto crypto;

    public GuestRegistrationStore(BeautyMappers.GuestRegistrationMapper rows, GuestCredentialCrypto crypto) {
        this.rows = rows;
        this.crypto = crypto;
    }

    /** 还没落库的登记：散客号、联系方式密文、令牌摘要都已定好；{@code tokenCipher} 留给同一请求重发时返回原令牌。 */
    public record Draft(IndGuestRegistration row, String token, String tokenCipher) {
        @Override public String toString() { return "Draft[REDACTED]"; }
    }

    public Draft draft(ReceptionAccess.Scope scope, String contact, String displayName) {
        String guestNo = BizKey.next("GUE");
        String token = GuestCredentialCrypto.token();
        var row = new IndGuestRegistration();
        row.setTenantNo(scope.tenantNo());
        row.setEntityNo(scope.entityNo());
        row.setStoreNo(scope.storeNo());
        row.setGuestNo(guestNo);
        row.setDisplayName(displayName);
        row.setContactCipher(crypto.encrypt(scope.tenantNo(), scope.entityNo(), scope.storeNo(), guestNo, CONTACT,
                contact));
        row.setClaimTokenHash(GuestCredentialCrypto.hash(token));
        row.setStatus(IndGuestRegistration.REGISTERED);
        row.setActorNo(scope.actorNo());
        row.setActorKind(scope.actorKind());
        row.setVersion(1L);
        row.setDeleted(0);
        return new Draft(row, token, crypto.encrypt(scope.tenantNo(), scope.entityNo(), scope.storeNo(), guestNo,
                CLAIM_TOKEN, token));
    }

    public void insert(Draft draft) { rows.insert(draft.row()); }

    /** 解出登记时给出的原令牌。 */
    public String token(ReceptionAccess.Scope scope, String guestNo, String tokenCipher) {
        return crypto.decrypt(scope.tenantNo(), scope.entityNo(), scope.storeNo(), guestNo, CLAIM_TOKEN, tokenCipher);
    }

    /** 登记请求的摘要，带密钥：不能从摘要反推手机号。 */
    public String fingerprint(ReceptionAccess.Scope scope, String contact, String displayName) {
        return crypto.requestFingerprint(scope.tenantNo(), scope.entityNo(), scope.storeNo(), "MERCHANT",
                scope.actorKind(), scope.actorNo(), contact, displayName, "true");
    }

    /** 本店的散客；没有或属于别的门店都是 404。 */
    public GuestFact get(ReceptionAccess.Scope scope, String guestNo) { return fact(row(scope, guestNo)); }

    /** 核对散客手里的令牌；对不上与不存在一样是 404。 */
    public GuestFact verify(ReceptionAccess.Scope scope, String guestNo, String token) {
        var row = row(scope, guestNo);
        requireToken(row, token);
        return fact(row);
    }

    /** 锁住登记行再读。 */
    public GuestFact locked(ReceptionAccess.Scope scope, String guestNo) { return fact(lock(scope, guestNo)); }

    /** 锁住登记行、核对令牌后认到账号；已经认到同一账号的原样返回，认到别的账号报冲突。 */
    public GuestFact claim(ReceptionAccess.Scope scope, String guestNo, String token, String userNo) {
        var row = lock(scope, guestNo);
        requireToken(row, token);
        if (IndGuestRegistration.CLAIMED.equals(row.getStatus())) {
            if (!userNo.equals(row.getClaimedUserNo())) { throw BizException.of(ErrorCode.CONFLICT); }
            return fact(row);
        }
        row.setStatus(IndGuestRegistration.CLAIMED);
        row.setClaimedUserNo(userNo);
        row.setClaimedAt(LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MILLIS));
        row.setClaimActorNo(scope.actorNo());
        row.setClaimActorKind(scope.actorKind());
        if (rows.updateById(row) != 1) { throw BizException.of(ErrorCode.CONFLICT); }
        return fact(row);
    }

    /** 这个散客现在是否认在该账号名下。 */
    public boolean claimedBy(String userNo, String entityNo, String storeNo, String guestNo) {
        return DataScopeContext.executeWithoutScope(() -> rows.selectCount(
                Wrappers.<IndGuestRegistration>lambdaQuery()
                        .eq(IndGuestRegistration::getTenantNo, BeautyTenant.NO)
                        .eq(IndGuestRegistration::getEntityNo, entityNo)
                        .eq(IndGuestRegistration::getStoreNo, storeNo)
                        .eq(IndGuestRegistration::getGuestNo, guestNo)
                        .eq(IndGuestRegistration::getStatus, IndGuestRegistration.CLAIMED)
                        .eq(IndGuestRegistration::getClaimedUserNo, userNo))) > 0;
    }

    /** 该账号认领过的全部散客。 */
    public List<IndGuestRegistration> claimedBy(String userNo) {
        return DataScopeContext.executeWithoutScope(() -> rows.selectList(
                Wrappers.<IndGuestRegistration>lambdaQuery()
                        .eq(IndGuestRegistration::getTenantNo, BeautyTenant.NO)
                        .eq(IndGuestRegistration::getClaimedUserNo, userNo)
                        .eq(IndGuestRegistration::getStatus, IndGuestRegistration.CLAIMED)
                        .orderByAsc(IndGuestRegistration::getId)));
    }

    /** 这位散客被哪个账号认领了；没认领为空。不碰称呼与电话。 */
    public Optional<String> claimedBy(String entityNo, String storeNo, String guestNo) {
        return DataScopeContext.executeWithoutScope(() -> rows.selectList(Wrappers.<IndGuestRegistration>lambdaQuery()
                        .select(IndGuestRegistration::getClaimedUserNo)
                        .eq(IndGuestRegistration::getTenantNo, BeautyTenant.NO)
                        .eq(IndGuestRegistration::getEntityNo, entityNo)
                        .eq(IndGuestRegistration::getStoreNo, storeNo)
                        .eq(IndGuestRegistration::getGuestNo, guestNo)
                        .isNotNull(IndGuestRegistration::getClaimedUserNo))).stream()
                .map(IndGuestRegistration::getClaimedUserNo).findFirst();
    }

    /** 本店这些散客里被认领了的：散客号 → 账号。 */
    public Map<String, String> owners(String entityNo, String storeNo, Collection<String> guestNos) {
        if (guestNos.isEmpty()) { return Map.of(); }
        return DataScopeContext.executeWithoutScope(() -> rows.selectList(Wrappers.<IndGuestRegistration>lambdaQuery()
                        .select(IndGuestRegistration::getGuestNo, IndGuestRegistration::getClaimedUserNo)
                        .eq(IndGuestRegistration::getTenantNo, BeautyTenant.NO)
                        .eq(IndGuestRegistration::getEntityNo, entityNo)
                        .eq(IndGuestRegistration::getStoreNo, storeNo)
                        .in(IndGuestRegistration::getGuestNo, guestNos)
                        .isNotNull(IndGuestRegistration::getClaimedUserNo))).stream()
                .collect(Collectors.toMap(IndGuestRegistration::getGuestNo, IndGuestRegistration::getClaimedUserNo));
    }

    /** 锁住登记行，返回认领的账号；没认领为空，没有这位散客 404。 */
    String lockedOwner(String entityNo, String storeNo, String guestNo) {
        return found(rows.selectScopedForUpdate(entityNo, storeNo, guestNo)).getClaimedUserNo();
    }

    /** 登记时留的称呼与电话；{@code userNo} 是认领的账号，没认领为空。只给展示用，电话出去前要遮罩。 */
    public record Registered(String guestNo, String displayName, String contact, String userNo) {
        @Override public String toString() { return "Registered[REDACTED]"; }
    }

    /** 本店的这些散客；没有的不在里面。权限由调用方先核对。 */
    public List<Registered> registered(String entityNo, String storeNo, Collection<String> guestNos) {
        if (guestNos.isEmpty()) { return List.of(); }
        return DataScopeContext.executeWithoutScope(() -> rows.selectList(Wrappers.<IndGuestRegistration>lambdaQuery()
                        .eq(IndGuestRegistration::getTenantNo, BeautyTenant.NO)
                        .eq(IndGuestRegistration::getEntityNo, entityNo)
                        .eq(IndGuestRegistration::getStoreNo, storeNo)
                        .in(IndGuestRegistration::getGuestNo, guestNos))).stream()
                .map(row -> new Registered(row.getGuestNo(), row.getDisplayName(), crypto.decrypt(BeautyTenant.NO,
                        entityNo, storeNo, row.getGuestNo(), CONTACT, row.getContactCipher()), row.getClaimedUserNo()))
                .toList();
    }

    private IndGuestRegistration row(ReceptionAccess.Scope scope, String guestNo) {
        return found(DataScopeContext.executeWithoutScope(() -> rows.selectOne(
                Wrappers.<IndGuestRegistration>lambdaQuery()
                        .eq(IndGuestRegistration::getTenantNo, scope.tenantNo())
                        .eq(IndGuestRegistration::getEntityNo, scope.entityNo())
                        .eq(IndGuestRegistration::getStoreNo, scope.storeNo())
                        .eq(IndGuestRegistration::getGuestNo, guestNo))));
    }

    private IndGuestRegistration lock(ReceptionAccess.Scope scope, String guestNo) {
        return found(rows.selectScopedForUpdate(scope.entityNo(), scope.storeNo(), guestNo));
    }

    private static IndGuestRegistration found(IndGuestRegistration row) {
        if (row == null) { throw BizException.of(ErrorCode.NOT_FOUND); }
        return row;
    }

    private static void requireToken(IndGuestRegistration row, String token) {
        if (token == null || !MessageDigest.isEqual(row.getClaimTokenHash().getBytes(StandardCharsets.US_ASCII),
                GuestCredentialCrypto.hash(token).getBytes(StandardCharsets.US_ASCII))) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
    }

    private static GuestFact fact(IndGuestRegistration row) {
        return new GuestFact(row.getGuestNo(), row.getStatus(), row.getClaimedUserNo(), row.getVersion());
    }
}
