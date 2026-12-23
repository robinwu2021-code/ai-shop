package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.beauty.BeautyTenant;
import ai.neargo.shop.beauty.booking.BeautyBooking;
import ai.neargo.shop.beauty.booking.entity.RsvPersonnelSkill;
import ai.neargo.shop.beauty.booking.entity.RsvResource;
import ai.neargo.shop.beauty.booking.mapper.BookingMappers;
import ai.neargo.shop.beauty.dto.PublicStaffVO;
import ai.neargo.shop.beauty.dto.StaffBriefVO;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.policy.AppointmentAccess;
import ai.neargo.shop.beauty.service.StaffDirectoryService;
import ai.neargo.shop.spi.personnel.PersonnelFactsPort;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;

/** 名单取自排班资源，任职与显示名问平台，在岗问预约引擎此刻的班次（与查可约同一口径）。读不到就抛出，不当成没有人。 */
public final class StaffDirectoryServiceImpl implements StaffDirectoryService {
    /** 引擎一次最多算 50 个资源。 */
    private static final int BATCH = 50;
    /** 单据往前看多久。 */
    private static final Duration LOOK_BACK = Duration.ofDays(90);

    private final AppointmentPersistence db;
    private final AppointmentAccess access;
    private final AppointmentMatching matching;
    private final BookingMappers.ResourceMapper resources;
    private final BookingMappers.PersonnelSkillMapper skills;
    private final BeautyMappers.ServiceParticipationMapper participations;
    private final ObjectProvider<PersonnelFactsPort> personnel;
    private final DisplayNames names;
    private final Clock clock;

    public StaffDirectoryServiceImpl(AppointmentPersistence db, AppointmentAccess access,
            AppointmentMatching matching, BookingMappers.ResourceMapper resources,
            BookingMappers.PersonnelSkillMapper skills,
            BeautyMappers.ServiceParticipationMapper participations, ObjectProvider<PersonnelFactsPort> personnel,
            DisplayNames names, Clock clock) {
        this.db = db;
        this.access = access;
        this.matching = matching;
        this.resources = resources;
        this.skills = skills;
        this.participations = participations;
        this.personnel = personnel;
        this.names = names;
        this.clock = clock;
    }

    @Override
    public List<StaffBriefVO> list(String entity, String store, String actor, boolean includeUnschedulable) {
        access.merchant(entity, store, actor, false);
        var now = clock.instant();
        var result = new ArrayList<StaffBriefVO>();
        for (var rows : batches(entity, store)) result.addAll(briefs(entity, store, employed(entity, store, rows, now), now));
        result.sort(Comparator.comparing(StaffBriefVO::name, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(StaffBriefVO::personnelNo));
        if (includeUnschedulable) result.addAll(unschedulable(entity, store, result, now));
        return List.copyOf(result);
    }

    @Override
    public List<PublicStaffVO> listPublic(String storeNo) {
        var scope = matching.scope(storeNo);
        var now = clock.instant();
        var result = new ArrayList<PublicStaffVO>();
        for (var rows : batches(scope.entityNo(), storeNo)) {
            employed(scope.entityNo(), storeNo, rows, now).stream()
                    .filter(member -> member.fact().publicVisible() && !member.services().isEmpty())
                    .forEach(member -> result.add(new PublicStaffVO(member.fact().personnelNo(),
                            member.fact().displayName(), member.services())));
        }
        result.sort(Comparator.comparing(PublicStaffVO::name, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(PublicStaffVO::personnelNo));
        return List.copyOf(result);
    }

    /** 主体的技师排班资源，按引擎的上限分批。 */
    private List<List<RsvResource>> batches(String entity, String store) {
        var staff = db.read(() -> resources.selectCandidateRows(BeautyTenant.NO, entity, store)).stream()
                .filter(row -> BeautyBooking.Type.STAFF.name().equals(row.getResourceType())).toList();
        var result = new ArrayList<List<RsvResource>>();
        for (int i = 0; i < staff.size(); i += BATCH) {
            result.add(staff.subList(i, Math.min(staff.size(), i + BATCH)));
        }
        return result;
    }

    /** 近来出现在本店单据上、不在 {@code listed} 里的人；已不在本店任职的没有名字。 */
    private List<StaffBriefVO> unschedulable(String entity, String store, List<StaffBriefVO> listed, Instant now) {
        var since = LocalDateTime.ofInstant(now.minus(LOOK_BACK), ZoneOffset.UTC);
        var seen = db.read(() -> {
            var people = new TreeSet<>(resources.selectBookedPersonnel(BeautyTenant.NO, entity, store, since));
            people.addAll(participations.selectPersonnel(entity, store, since));
            return people;
        });
        listed.forEach(row -> seen.remove(row.personnelNo()));
        var people = names.people(entity, store, seen);
        return seen.stream().map(no -> new StaffBriefVO(no, people.get(no), List.of(), false, false)).toList();
    }

    /** 在本店任职的一位：排班资源、任职资料、会做的项目。 */
    private record Member(RsvResource resource, PersonnelFactsPort.PersonnelFact fact,
            List<StaffBriefVO.Skill> services) { }

    /** 主体的技师里，现在在本店任职的那些。 */
    private List<Member> employed(String entity, String store, List<RsvResource> rows, Instant now) {
        var employed = personnel.getObject().getBatch(new PersonnelFactsPort.Query(BeautyTenant.NO, entity, store,
                        rows.stream().map(RsvResource::getPersonnelNo).collect(Collectors.toSet()), now)).stream()
                .collect(Collectors.toMap(PersonnelFactsPort.PersonnelFact::personnelNo, fact -> fact,
                        (first, again) -> first));
        if (employed.isEmpty()) return List.of();
        var utc = LocalDateTime.ofInstant(now, ZoneOffset.UTC);
        Map<String, List<StaffBriefVO.Skill>> services = db.read(() -> skills.selectEffective(BeautyTenant.NO,
                        entity, store, employed.keySet(), utc)).stream()
                .filter(skill -> skill.getValidFrom() == null || !skill.getValidFrom().isAfter(utc))
                .collect(Collectors.groupingBy(RsvPersonnelSkill::getPersonnelNo, Collectors.mapping(
                        skill -> new StaffBriefVO.Skill(skill.getGoodsNo(), skill.getSkuNo()), Collectors.toList())));
        return rows.stream().filter(row -> employed.containsKey(row.getPersonnelNo()))
                .map(row -> new Member(row, employed.get(row.getPersonnelNo()),
                        services.getOrDefault(row.getPersonnelNo(), List.of()).stream().distinct().toList())).toList();
    }

    private List<StaffBriefVO> briefs(String entity, String store, List<Member> members, Instant now) {
        if (members.isEmpty()) return List.of();
        Set<String> onDuty = db.booking.windows(new BeautyBooking.Scope(BeautyTenant.NO, entity, store),
                        members.stream().map(member -> member.resource().getResourceNo()).collect(Collectors.toSet()), now,
                        now.plus(1, ChronoUnit.MINUTES)).stream()
                .filter(shift -> !shift.startAt().isAfter(now) && shift.endAt().isAfter(now))
                .map(BeautyBooking.Window::resourceNo).collect(Collectors.toSet());
        return members.stream().map(member -> new StaffBriefVO(member.fact().personnelNo(),
                member.fact().displayName(), member.services(),
                onDuty.contains(member.resource().getResourceNo()))).toList();
    }
}
