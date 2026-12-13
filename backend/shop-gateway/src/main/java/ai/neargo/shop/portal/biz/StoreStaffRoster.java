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
import java.util.Map;
import java.util.Objects;

/**
 * 门店员工名册（手持收银机，TDD-手持收银机离线同步-第一批 AC3/AC4；06 号契约 §6.1、§6.6、§6.9）。
 *
 * <p><b>PIN 关着（默认）</b>：{@code staff} 为空、{@code pinEnabled=false}，设备上不留任何 PIN 资料。
 * <b>PIN 开着</b>：列本店成员；只有请求来自<b>绑在本店的设备</b>（{@code X-Device-Id}）时，才给每人的离线核验资料
 * （PBKDF2-SHA256 的 {@code pinHash/pinSalt/pinAlgo/pinIterations}）。这取代了第一批 D2「名册不下发任何 PIN 资料」：
 * 服务端的 bcrypt + pepper 仍不出库，下发的是另存的一份；穷举风险与缓解见 TDD-POS统一登录与角色权限 S-5。
 * 上线前设的 PIN 没有这份，只能在线用（{@code pinSet=true} 但无 {@code pinHash}）。
 *
 * <p>{@code staffNo} 是 {@code mch_account_no}（§6.6，与 {@code /biz/context.staffNo}、{@code X-Staff-No} 同一个号）；
 * 工号在 {@code employeeCode}。{@code staffId} 同 {@code staffNo}，留给旧版本读。
 *
 * <p>权限码与本人登录时 {@code /biz/context} 同源（{@link BizIdentityResolver}），老板为 {@code ["*"]}。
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
    public record Member(String staffId, String staffNo, String employeeCode, String name, String roleId,
                         List<String> roles, List<String> permissions, String status, boolean owner,
                         boolean pinSet, boolean mustSetPin,
                         String pinHash, String pinSalt, String pinAlgo, Integer pinIterations) {}

    /** {@code version} 与 {@code rosterVersion} 同值（后者留给旧版本），也是 ETag */
    public record Roster(String rosterVersion, String version, long issuedAt, boolean pinEnabled, List<Member> staff) {}

    /** 旧版 Pocket 读的形状（origin/v2）：没有 {@code version}、{@code pinEnabled} */
    public record LegacyRoster(String rosterVersion, long issuedAt, List<Member> staff) {}

    /**
     * 给旧版 Pocket 的名册（并存期兼容，新版 Pocket 普及后删）：不论 PIN 开关都列本店成员，
     * {@code staffNo} 是工号（v2 的含义），不带 {@code employeeCode} 与任何离线 PIN 资料。
     */
    public LegacyRoster legacyRoster(String tenantNo, String entityNo, String storeNo) {
        var storePins = pins.storePins(tenantNo, entityNo, storeNo);
        List<Member> members = staff.list(entityNo).stream()
                .filter(s -> s.isOwner() || roles(s, storeNo).size() > 0)
                .map(s -> {
                    var m = member(s, storeNo, storePins, Map.of());
                    return new Member(m.staffId(), s.employeeCode(), null, m.name(), m.roleId(), m.roles(),
                            m.permissions(), m.status(), m.owner(), m.pinSet(), m.mustSetPin(), null, null, null, null);
                })
                .sorted(Comparator.comparing(Member::owner).reversed().thenComparing(Member::staffId))
                .toList();
        return new LegacyRoster(version(members, true), System.currentTimeMillis(), members);
    }

    /** @param boundDevice 请求来自绑在本店的设备：只有这时才带离线核验资料 */
    public Roster roster(String tenantNo, String entityNo, String storeNo, boolean boundDevice) {
        boolean enabled = pins.enabled(new PosStaffPinService.Scope(tenantNo, entityNo, storeNo, null, null));
        if (!enabled) {
            String version = version(List.of(), false);
            return new Roster(version, version, System.currentTimeMillis(), false, List.of());
        }
        var storePins = pins.storePins(tenantNo, entityNo, storeNo);
        var offline = boundDevice ? pins.offlinePins(tenantNo, entityNo, storeNo) : Map.<String, PosStaffPinService.OfflinePin>of();
        List<Member> members = staff.list(entityNo).stream()
                .filter(s -> s.isOwner() || roles(s, storeNo).size() > 0)
                .map(s -> member(s, storeNo, storePins, offline))
                .sorted(Comparator.comparing(Member::owner).reversed().thenComparing(Member::staffId))
                .toList();
        String version = version(members, true);
        return new Roster(version, version, System.currentTimeMillis(), true, members);
    }

    private Member member(StaffVO s, String storeNo, PosStaffPinService.StorePins storePins,
                          Map<String, PosStaffPinService.OfflinePin> offline) {
        List<String> roles = s.isOwner() ? List.of("OWNER") : roles(s, storeNo);
        boolean active = "ACTIVE".equals(s.status());
        List<String> perms = !active ? List.of() : s.isOwner() ? List.of("*")
                : identities.resolve(s.mchAccountNo(), storeNo).effectivePerms().stream().sorted().toList();
        boolean pinSet = storePins.configuredAccounts().contains(s.mchAccountNo());
        // 停用的人不给离线资料：设备上留着等于停用了还能离线解锁
        var pin = active ? offline.get(s.mchAccountNo()) : null;
        return new Member(s.mchAccountNo(), s.mchAccountNo(), s.employeeCode(), s.displayName(), roles.get(0), roles,
                perms, s.status(), s.isOwner(), pinSet, storePins.required() && active && !pinSet,
                pin == null ? null : pin.hash(), pin == null ? null : pin.salt(),
                pin == null ? null : PosStaffPinService.OfflinePin.ALGO, pin == null ? null : pin.iterations());
    }

    private static List<String> roles(StaffVO s, String storeNo) {
        return s.roles() == null ? List.of() : s.roles().stream()
                .filter(r -> storeNo.equals(r.storeNo())).map(StaffVO.StoreRoleVO::role)
                .filter(Objects::nonNull).distinct().sorted().toList();
    }

    /** 内容摘要：名册不变则版本不变，端上可据此跳过重建。 */
    private static String version(List<Member> members, boolean enabled) {
        try {
            var md = MessageDigest.getInstance("SHA-256");
            md.update((byte) (enabled ? 1 : 0));
            for (Member m : members) {
                md.update(String.join("\u0001", m.staffId(), String.valueOf(m.employeeCode()), String.valueOf(m.name()),
                        String.join(",", m.roles()), String.join(",", m.permissions()), m.status(),
                        String.valueOf(m.pinSet()), String.valueOf(m.mustSetPin()), String.valueOf(m.pinHash()))
                        .getBytes(StandardCharsets.UTF_8));
                md.update((byte) 0);
            }
            return HexFormat.of().formatHex(md.digest()).substring(0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
