package ai.neargo.shop.member.port;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.member.mapper.MemberMappers.MemberMapper;
import ai.neargo.shop.spi.store.StoreSnapshotSource;
import ai.neargo.shop.spi.user.PersonPort;
import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.stereotype.Component;

import java.time.ZoneId;
import java.util.List;

/**
 * 收银机离线快照 · 会员（TDD-手持收银机离线同步-第一批 AC8）。
 *
 * <p>手机号<b>明文</b>（用户 2026-12-02 拍板 D3）：离线时要按号码找会员。
 * 端点要求 {@code biz:order:create}，只有能在本店收银的人拿得到。
 * {@code level} 回分层代码（NEW / REGULAR / LOYAL / SLEEPING），显示名由端上翻译，与 b-app 一致。
 * 积分本批不回（口径随第二批积分入账一起定）。
 */
@Component
public class MemberSnapshotSource implements StoreSnapshotSource {
    private final MemberMapper members;
    private final PersonPort persons;

    public MemberSnapshotSource(MemberMapper members, PersonPort persons) {
        this.members = members;
        this.persons = persons;
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Item(String memberNo, String name, String phone, String updatedAt, String level, boolean deleted) {}

    @Override
    public String kind() {
        return "members";
    }

    @Override
    public List<Row> page(Scope scope, Window window, int limit) {
        var rows = DataScopeContext.executeWithoutScope(() -> members.snapshot(scope.tenantNo(), scope.entityNo(),
                scope.storeNo(), window.since(), window.afterChangedAt(), window.afterKey(), limit));
        return rows.stream().map(r -> {
            boolean gone = !Integer.valueOf(0).equals(r.deleted()) || !"ACTIVE".equals(r.status());
            String phone = gone || r.personNo() == null ? "" : persons.revealPhone(r.personNo()).orElse("");
            String name = r.remark() == null ? "" : r.remark().strip();
            var item = new Item(r.memberNo(), name, phone,
                    r.updatedAt().atZone(ZoneId.systemDefault()).toInstant().toString(), r.level(), gone);
            return new Row(r.updatedAt(), r.memberNo(), item);
        }).toList();
    }
}
