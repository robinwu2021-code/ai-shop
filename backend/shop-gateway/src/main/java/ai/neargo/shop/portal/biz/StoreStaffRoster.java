package ai.neargo.shop.portal.biz;

import ai.neargo.shop.auth.BizIdentityResolver;
import ai.neargo.shop.merchant.dto.StaffVO;
import ai.neargo.shop.merchant.service.MerchantStaffService;
import ai.neargo.shop.merchant.service.PosStaffPinService;
import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;

/**
 * 门店员工名册（手持收银机，TDD-手持收银机离线同步-第一批 AC3/AC4）。
 *
 * <p><b>不下发任何 PIN 资料</b>（D2）：只说「已设 / 要设」。4 位数字的哈希在设备上必被穷举，
 * 何况服务端哈希带 pepper，设备本来也校验不了；离线校验资料由设备在员工在线登录成功后自建。
 *
 * <p>权限码与本人登录时 {@code /biz/context} 同源（{@link BizIdentityResolver}），
 * 自定义角色与单独授权都算在内 —— 只按预置角色表算会让「只有自定义角色的人」在收银机上什么都点不了。
 */
@Component
public class StoreStaffRoster {
    private final MerchantStaffService staff;
    private final PosStaffPinService pins;
    private final BizIdentityResolver identities;

    public StoreStaffRoster(MerchantStaffService staff, PosStaffPinService pins, BizIdentityResolver identities) {
        this.staff = staff;
        this.pins = pins;
        this.identities = identities;
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Member(String staffId, String staffNo, String name, String roleId, List<String> roles,
                         List<String> permissions, String status, boolean owner, boolean pinSet, boolean mustSetPin) {}

    public record Roster(String rosterVersion, long issuedAt, List<Member> staff) {}

    public Roster roster(String tenantNo, String entityNo, String storeNo) {
        var storePins = pins.storePins(tenantNo, entityNo, storeNo);
        List<Member> members = staff.list(entityNo).stream()
                .filter(s -> s.isOwner() || roles(s, storeNo).size() > 0)
                .map(s -> member(s, storeNo, storePins))
                .sorted(Comparator.comparing(Member::owner).reversed().thenComparing(Member::staffId))
                .toList();
        return new Roster(version(members), System.currentTimeMillis(), members);
    }

    private Member member(StaffVO s, String storeNo, PosStaffPinService.StorePins storePins) {
        List<String> roles = s.isOwner() ? List.of("OWNER") : roles(s, storeNo);
        boolean active = "ACTIVE".equals(s.status());
        List<String> perms = !active ? List.of() : s.isOwner() ? List.of("*")
                : identities.resolve(s.mchAccountNo(), storeNo).effectivePerms().stream().sorted().toList();
        boolean pinSet = storePins.configuredAccounts().contains(s.mchAccountNo());
        return new Member(s.mchAccountNo(), s.employeeCode(), s.displayName(), roles.get(0), roles, perms,
                s.status(), s.isOwner(), pinSet, storePins.required() && active && !pinSet);
    }

    private static List<String> roles(StaffVO s, String storeNo) {
        return s.roles() == null ? List.of() : s.roles().stream()
                .filter(r -> storeNo.equals(r.storeNo())).map(StaffVO.StoreRoleVO::role)
                .filter(Objects::nonNull).distinct().sorted().toList();
    }

    /** 内容摘要：名册不变则版本不变，端上可据此跳过重建。 */
    private static String version(List<Member> members) {
        try {
            var md = MessageDigest.getInstance("SHA-256");
            for (Member m : members) {
                md.update(String.join("\u0001", m.staffId(), String.valueOf(m.staffNo()), String.valueOf(m.name()),
                        String.join(",", m.roles()), String.join(",", m.permissions()), m.status(),
                        String.valueOf(m.pinSet()), String.valueOf(m.mustSetPin())).getBytes(StandardCharsets.UTF_8));
                md.update((byte) 0);
            }
            return HexFormat.of().formatHex(md.digest()).substring(0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
