package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.beauty.dto.StoreAuditQuery;
import ai.neargo.shop.beauty.dto.StoreAuditVO;
import ai.neargo.shop.beauty.policy.AppointmentAccess;
import ai.neargo.shop.beauty.service.StoreAuditService;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.Messages;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.spi.platform.AuditLogPort.StoreEntry;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.spi.user.MerchantStaffPort;

import org.springframework.beans.factory.ObjectProvider;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/** 店里查本店的操作记录：判权限、限时间、补姓名，快照里的金额与内部编号不往外带。 */
public final class StoreAuditServiceImpl implements StoreAuditService {
    /** 审计表只有时间上有索引，一次查多长要有上限。 */
    private static final Duration MAX_WINDOW = Duration.ofDays(31);
    private static final String FROM = "fromPersonnelNo";
    private static final String TO = "toPersonnelNo";
    private static final String OWNER = "auth.identity.role.owner";

    private final BeautyAudit audit;
    private final AppointmentAccess access;
    private final ObjectProvider<MerchantQueryPort> merchants;
    private final ObjectProvider<MerchantStaffPort> staff;
    private final DisplayNames people;
    private final ObjectMapper json;
    private final Clock clock;

    public StoreAuditServiceImpl(BeautyAudit audit, AppointmentAccess access,
            ObjectProvider<MerchantQueryPort> merchants, ObjectProvider<MerchantStaffPort> staff, DisplayNames people,
            ObjectMapper json, Clock clock) {
        this.audit = audit;
        this.access = access;
        this.merchants = merchants;
        this.staff = staff;
        this.people = people;
        this.json = json;
        this.clock = clock;
    }

    @Override
    public PageData<StoreAuditVO> list(String entity, String store, String actor, StoreAuditQuery query, int page,
            int size) {
        // 原因里可能写到钱，所以只给看得到本店金额的人
        if (!access.canViewOrders(entity, store, actor)) {
            throw BizException.of(ErrorCode.FORBIDDEN);
        }
        Instant to = query.to() == null ? clock.instant() : query.to().toInstant();
        Instant from = query.from() == null ? to.minus(MAX_WINDOW) : query.from().toInstant();
        if (!to.isAfter(from) || Duration.between(from, to).compareTo(MAX_WINDOW) > 0
                || query.action() != null && !BeautyAudit.CODES.contains(query.action())) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        var found = audit.page(entity, store, query.action(), query.refNo(), from, to, page, size);
        Map<String, String> names = names(entity, found.records());
        var facts = found.records().stream().map(row -> json.readTree(row.afterJson())).toList();
        // 看得到这份记录的店长不一定读得了技师名单，所以姓名在这里给
        var technicians = people.people(entity, store, facts.stream()
                .flatMap(row -> Stream.of(text(row, FROM), text(row, TO))).toList());
        return PageData.of(IntStream.range(0, facts.size())
                .mapToObj(i -> view(found.records().get(i), facts.get(i), names, technicians)).toList(),
                found.total(), found.page(), found.size());
    }

    private static StoreAuditVO view(StoreEntry row, JsonNode facts, Map<String, String> names,
            Map<String, String> technicians) {
        String from = text(facts, FROM);
        String to = text(facts, TO);
        return new StoreAuditVO(row.action(), row.detail(), row.critical(),
                named(row) ? row.operatorName() : names.get(row.operatorNo()), row.target(),
                text(facts, "workOrderNo"), text(facts, "appointmentNo"), text(facts, "aftersaleNo"), from, to,
                technicians.get(from), technicians.get(to), row.at());
    }

    private static String text(JsonNode facts, String key) {
        return facts.path(key).asString(null);
    }

    /** 操作时没填姓名的，现在再查一次；店主还是没填就叫「店主」。 */
    private Map<String, String> names(String entity, List<StoreEntry> rows) {
        Set<String> unnamed = rows.stream().filter(row -> !named(row)).map(StoreEntry::operatorNo)
                .collect(Collectors.toSet());
        if (unnamed.isEmpty()) return Map.of();
        var names = new HashMap<>(merchants.getObject().staffDisplayNames(entity, unnamed));
        if (!names.keySet().containsAll(unnamed)) {
            staff.getObject().staffUserNos(entity, Set.of()).stream().filter(unnamed::contains)
                    .forEach(owner -> names.putIfAbsent(owner, Messages.get(OWNER)));
        }
        return names;
    }

    private static boolean named(StoreEntry row) {
        return row.operatorName() != null && !row.operatorName().isBlank();
    }
}
