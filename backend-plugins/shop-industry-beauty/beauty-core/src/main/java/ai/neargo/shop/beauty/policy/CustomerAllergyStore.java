package ai.neargo.shop.beauty.policy;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.beauty.BeautyTenant;
import ai.neargo.shop.beauty.entity.BtyCustomerAllergy;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.policy.ReceptionIdentity.VerifiedIdentity;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;

import org.springframework.dao.DuplicateKeyException;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;

/**
 * 过敏提醒（{@code bty_customer_allergy}）的唯一读写处（TDD-美业过敏提醒 §2.1）。权限由调用方先核对；
 * {@link #settle}、{@link #claimed}、{@link #save}、{@link #erase} 要在行业事务里调。
 *
 * <p>传进来的顾客是单据上记着的那一位；散客被认领了就按那个账号存取，认领前写在散客号下的也认得。
 */
public final class CustomerAllergyStore {
    private static final String USER = "USER";
    private static final String GUEST = "GUEST";
    private static final String PURPOSE = "allergy";

    private final BeautyMappers.CustomerAllergyMapper rows;
    private final GuestRegistrationStore guests;
    private final GuestCredentialCrypto crypto;

    public CustomerAllergyStore(BeautyMappers.CustomerAllergyMapper rows, GuestRegistrationStore guests,
            GuestCredentialCrypto crypto) {
        this.rows = rows;
        this.guests = guests;
        this.crypto = crypto;
    }

    /** @param text 解不开为空 */
    public record Entry(String text, long revision, Instant updatedAt, String updatedBy) {
        @Override public String toString() { return "Entry[REDACTED]"; }
    }

    /** 这些顾客的提醒；没有的不在里面。查询次数与人数无关。 */
    public Map<VerifiedIdentity, Entry> find(String entity, String store, Collection<VerifiedIdentity> customers) {
        if (customers.isEmpty()) return Map.of();
        var owners = guests.owners(entity, store, customers.stream().filter(who -> GUEST.equals(who.kind()))
                .map(VerifiedIdentity::reference).distinct().toList());
        var refs = new HashSet<String>(owners.values());
        customers.forEach(who -> refs.add(who.reference()));
        var found = new HashMap<VerifiedIdentity, BtyCustomerAllergy>();
        DataScopeContext.executeWithoutScope(() -> rows.selectList(Wrappers.<BtyCustomerAllergy>lambdaQuery()
                        .eq(BtyCustomerAllergy::getTenantNo, BeautyTenant.NO)
                        .eq(BtyCustomerAllergy::getEntityNo, entity)
                        .in(BtyCustomerAllergy::getIdentityRef, refs)))
                .forEach(row -> found.put(who(row), row));
        var result = new HashMap<VerifiedIdentity, Entry>();
        for (var who : customers) {
            var owner = GUEST.equals(who.kind()) ? owners.get(who.reference()) : null;
            var row = owner == null ? null : found.get(new VerifiedIdentity(USER, owner));
            if (row == null) row = found.get(who);
            if (row != null) result.put(who, entry(row));
        }
        return result;
    }

    /** 锁住散客登记，定下现在该写在谁名下；认领过的先把散客号下的并过去。 */
    public VerifiedIdentity settle(String entity, String store, VerifiedIdentity who) {
        if (!GUEST.equals(who.kind())) return who;
        String owner = guests.lockedOwner(entity, store, who.reference());
        if (owner == null) return who;
        claimed(entity, who.reference(), owner);
        return new VerifiedIdentity(USER, owner);
    }

    /** 散客认成了账号：只有一边有就归到账号，两边都有而且不同就都留着，账号的在前。登记行要已锁住。 */
    public void claimed(String entity, String guestNo, String userNo) {
        var guest = rows.lock(entity, GUEST, guestNo);
        if (guest == null) return;
        String text = text(guest);
        var user = rows.lock(entity, USER, userNo);
        if (user == null) {
            guest.setIdentityKind(USER);
            guest.setIdentityRef(userNo);
            write(guest, text);
            return;
        }
        String known = text(user);
        if (!known.equals(text)) write(user, known + "\n" + text);
        rows.erase(guest.getId());
    }

    /** {@code expected} 为 0 是第一次填；与现在的版本不符 409。 */
    public Entry save(String entity, VerifiedIdentity who, String text, long expected) {
        var row = rows.lock(entity, who.kind(), who.reference());
        requireRevision(row, expected);
        if (row != null) {
            write(row, text);
            return entry(row);
        }
        row = new BtyCustomerAllergy();
        row.setTenantNo(BeautyTenant.NO);
        row.setEntityNo(entity);
        row.setIdentityKind(who.kind());
        row.setIdentityRef(who.reference());
        row.setContentCipher(cipher(row, text));
        row.setVersion(1L);
        try {
            rows.insert(row);
        } catch (DuplicateKeyException raced) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        return entry(row);
    }

    public void erase(String entity, VerifiedIdentity who, long expected) {
        var row = rows.lock(entity, who.kind(), who.reference());
        requireRevision(row, expected);
        rows.erase(row.getId());
    }

    private static void requireRevision(BtyCustomerAllergy row, long expected) {
        if ((row == null ? 0 : row.getVersion()) != expected) throw BizException.of(ErrorCode.CONFLICT);
    }

    private void write(BtyCustomerAllergy row, String text) {
        row.setContentCipher(cipher(row, text));
        try {
            if (rows.updateById(row) != 1) throw BizException.of(ErrorCode.CONFLICT);
        } catch (DuplicateKeyException raced) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    private Entry entry(BtyCustomerAllergy row) {
        String text;
        try {
            text = text(row);
        } catch (BizException unreadable) {
            text = null;
        }
        return new Entry(text, row.getVersion(), row.getUpdatedAt().toInstant(ZoneOffset.UTC), row.getUpdatedBy());
    }

    /** 密文绑着主体与身份，换了归属要重新加密；不分门店。 */
    private String cipher(BtyCustomerAllergy row, String text) {
        return crypto.encrypt(BeautyTenant.NO, row.getEntityNo(), row.getIdentityKind(), row.getIdentityRef(), PURPOSE,
                text);
    }

    private String text(BtyCustomerAllergy row) {
        return crypto.decrypt(BeautyTenant.NO, row.getEntityNo(), row.getIdentityKind(), row.getIdentityRef(), PURPOSE,
                row.getContentCipher());
    }

    private static VerifiedIdentity who(BtyCustomerAllergy row) {
        return new VerifiedIdentity(row.getIdentityKind(), row.getIdentityRef());
    }
}
