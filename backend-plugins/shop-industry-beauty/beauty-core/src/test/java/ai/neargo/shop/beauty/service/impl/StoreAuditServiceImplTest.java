package ai.neargo.shop.beauty.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.beauty.dto.StoreAuditQuery;
import ai.neargo.shop.beauty.policy.AppointmentAccess;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.spi.personnel.PersonnelFactsPort;
import ai.neargo.shop.spi.personnel.PersonnelFactsPort.PersonnelFact;
import ai.neargo.shop.spi.platform.AuditLogPort;
import ai.neargo.shop.spi.platform.AuditLogPort.StoreEntry;
import ai.neargo.shop.spi.platform.AuditLogPort.StoreQuery;
import ai.neargo.shop.spi.user.MerchantOperatorAccessPort;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.spi.user.MerchantStaffPort;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/** 店里查本店的操作记录（TDD-店内操作记录查询）。 */
class StoreAuditServiceImplTest {
    private static final Instant NOW = Instant.parse("2026-12-24T00:00:00Z");
    private static final StoreAuditQuery ALL = new StoreAuditQuery(null, null, null, null);

    private final AuditLogPort log = mock(AuditLogPort.class);
    private final MerchantOperatorAccessPort grants = mock(MerchantOperatorAccessPort.class);
    private final MerchantQueryPort merchants = mock(MerchantQueryPort.class);
    private final MerchantStaffPort staff = mock(MerchantStaffPort.class);
    private final PersonnelFactsPort personnel = mock(PersonnelFactsPort.class);
    private final ObjectMapper json = JsonMapper.builder().build();
    private final StoreAuditServiceImpl service = new StoreAuditServiceImpl(
            new BeautyAudit(provider(AuditLogPort.class, log), json),
            new AppointmentAccess(provider(MerchantOperatorAccessPort.class, grants), null),
            provider(MerchantQueryPort.class, merchants), provider(MerchantStaffPort.class, staff),
            new DisplayNames(null, provider(PersonnelFactsPort.class, personnel), null, null, null, null,
                    Clock.fixed(NOW, ZoneOffset.UTC)), json, Clock.fixed(NOW, ZoneOffset.UTC));

    private static <T> ObjectProvider<T> provider(Class<T> type, T bean) {
        return new StaticListableBeanFactory(Map.of("bean", bean)).getBeanProvider(type);
    }

    @BeforeEach
    void signInAsOwnerOfS1() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                LoginUser.merchantByUser("U1", ""), null, List.of()));
        when(grants.allowed(any())).thenAnswer(call -> {
            MerchantOperatorAccessPort.Query q = call.getArgument(0);
            return "E1".equals(q.entityNo()) && "S1".equals(q.storeNo())
                    && BizPerms.ORDER_VIEW.equals(q.permission());
        });
        when(log.storePage(any())).thenReturn(PageData.empty(1, 20));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    private static StoreEntry entry(String operatorNo, String operatorName, String after) {
        return new StoreEntry("BEAUTY_TASK_ASSIGN", "W1", "換技師", false, operatorNo, operatorName, after, NOW);
    }

    private static void refused(ErrorCode code, Runnable call) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(code));
    }

    /** 别的商家、别的店、没有看订单与金额的权限：都拒绝，不去查。 */
    @Test
    void refusedWithoutOrderViewInThatStore() {
        refused(ErrorCode.FORBIDDEN, () -> service.list("E1", "S2", "U1", ALL, 1, 20));
        refused(ErrorCode.FORBIDDEN, () -> service.list("E2", "S1", "U1", ALL, 1, 20));
        // 其余权限都有，只差这一条
        doAnswer(call -> !BizPerms.ORDER_VIEW.equals(
                ((MerchantOperatorAccessPort.Query) call.getArgument(0)).permission())).when(grants).allowed(any());
        refused(ErrorCode.FORBIDDEN, () -> service.list("E1", "S1", "U1", ALL, 1, 20));
        verifyNoInteractions(log);
    }

    /** 不给条件：最近 31 天、美业自己的全部动作。 */
    @Test
    void defaultsToTheLastThirtyOneDaysOfBeautyActions() {
        service.list("E1", "S1", "U1", ALL, 1, 20);
        var query = ArgumentCaptor.forClass(StoreQuery.class);
        verify(log).storePage(query.capture());
        assertThat(query.getValue()).satisfies(q -> {
            assertThat(q.entityNo()).isEqualTo("E1");
            assertThat(q.storeNo()).isEqualTo("S1");
            assertThat(q.from()).isEqualTo(Instant.parse("2026-11-23T00:00:00Z"));
            assertThat(q.to()).isEqualTo(NOW);
            assertThat(q.actions()).hasSize(BeautyAudit.Action.values().length)
                    .allSatisfy(action -> assertThat(action).startsWith("BEAUTY_"));
        });
    }

    @Test
    void badWindowOrForeignActionIsRejected() {
        var to = OffsetDateTime.parse("2026-12-24T00:00:00Z");
        for (var query : List.of(new StoreAuditQuery(null, null, to.minusDays(32), to),
                new StoreAuditQuery(null, null, to, to), new StoreAuditQuery("MERCHANT_AUDIT", null, null, null))) {
            refused(ErrorCode.BAD_REQUEST, () -> service.list("E1", "S1", "U1", query, 1, 20));
        }
        verifyNoInteractions(log);
    }

    /** 快照里的金额、顾客编号、登录号都不出现在返回里。 */
    @Test
    void amountsAndInternalNumbersStayInside() {
        when(log.storePage(any())).thenReturn(PageData.of(List.of(entry("LOGIN9", "小美",
                "{\"entityNo\":\"E1\",\"storeNo\":\"S1\",\"workOrderNo\":\"W1\",\"appointmentNo\":\"A1\","
                        + "\"aftersaleNo\":\"F1\",\"fromPersonnelNo\":\"P1\",\"toPersonnelNo\":\"P2\","
                        + "\"refundMinor\":98765,\"customerRef\":\"CUST7\",\"userNo\":\"USER8\"}")), 1, 1, 20));
        var page = service.list("E1", "S1", "U1", ALL, 1, 20);
        assertThat(page.records()).singleElement().satisfies(row -> {
            assertThat(row.operatorName()).isEqualTo("小美");
            assertThat(row.workOrderNo()).isEqualTo("W1");
            assertThat(row.appointmentNo()).isEqualTo("A1");
            assertThat(row.aftersaleNo()).isEqualTo("F1");
            assertThat(row.fromPersonnelNo()).isEqualTo("P1");
            assertThat(row.toPersonnelNo()).isEqualTo("P2");
        });
        assertThat(json.writeValueAsString(page)).doesNotContain("98765", "CUST7", "USER8", "LOGIN9", "E1");
        verifyNoInteractions(merchants, staff);
    }

    /** 操作时没填姓名：现在查得到就用现在的，店主没填叫「店主」，都不是的为空。 */
    @Test
    void missingNamesAreLookedUp() {
        String after = "{\"entityNo\":\"E1\",\"storeNo\":\"S1\"}";
        when(log.storePage(any())).thenReturn(PageData.of(List.of(entry("U1", "", after), entry("M2", null, after),
                entry("M3", " ", after)), 3, 1, 20));
        when(merchants.staffDisplayNames("E1", Set.of("U1", "M2", "M3"))).thenReturn(Map.of("M2", "阿珍"));
        when(staff.staffUserNos("E1", Set.of())).thenReturn(List.of("U1"));
        var names = service.list("E1", "S1", "U1", ALL, 1, 20).records().stream().map(row -> row.operatorName())
                .toList();
        assertThat(names.get(0)).isNotBlank().isNotEqualTo("U1");
        assertThat(names.get(1)).isEqualTo("阿珍");
        assertThat(names.get(2)).isNull();
    }

    private static StoreEntry swap(String from, String to) {
        return entry("U1", "小美", "{\"fromPersonnelNo\":\"" + from + "\",\"toPersonnelNo\":\"" + to + "\"}");
    }

    private static PersonnelFact person(String no, String name) {
        return new PersonnelFact(no, "A-" + no, "S1", name, null, true, null, null, List.of());
    }

    /** 换技师的带上两位的称呼：整页只查一次，已离店的留空。 */
    @Test
    void technicianNamesAreReadOncePerPage() {
        var rows = IntStream.range(0, 25).mapToObj(i -> swap("P" + 2 * i, "P" + (2 * i + 1))).toList();
        when(log.storePage(any())).thenReturn(PageData.of(rows, 25, 1, 50));
        when(personnel.getBatch(any())).thenAnswer(call -> {
            PersonnelFactsPort.Query q = call.getArgument(0);
            assertThat(q.entityNo()).isEqualTo("E1");
            assertThat(q.storeNo()).isEqualTo("S1");
            return q.personnelNos().stream().filter(no -> !"P49".equals(no)).map(no -> person(no, "技師" + no)).toList();
        });
        var found = service.list("E1", "S1", "U1", ALL, 1, 50).records();
        assertThat(found.getFirst().fromPersonnelName()).isEqualTo("技師P0");
        assertThat(found.getFirst().toPersonnelName()).isEqualTo("技師P1");
        assertThat(found.getLast().fromPersonnelName()).isEqualTo("技師P48");
        assertThat(found.getLast().toPersonnelName()).isNull();
        verify(personnel).getBatch(any());
    }

    /** 人员那边查不到：姓名留空，纪录照给。没有换技师的那一页不去查。 */
    @Test
    void missingTechnicianNamesDoNotFailThePage() {
        when(log.storePage(any())).thenReturn(PageData.of(List.of(entry("U1", "小美", "{}")), 1, 1, 20));
        assertThat(service.list("E1", "S1", "U1", ALL, 1, 20).records()).hasSize(1);
        verify(personnel, never()).getBatch(any());

        when(log.storePage(any())).thenReturn(PageData.of(List.of(swap("P1", "P2")), 1, 1, 20));
        when(personnel.getBatch(any())).thenThrow(new IllegalStateException("down"));
        assertThat(service.list("E1", "S1", "U1", ALL, 1, 20).records()).singleElement().satisfies(row -> {
            assertThat(row.fromPersonnelNo()).isEqualTo("P1");
            assertThat(row.fromPersonnelName()).isNull();
            assertThat(row.toPersonnelName()).isNull();
        });
        verify(personnel).getBatch(any());
    }
}
