package ai.neargo.shop.beauty.port;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.beauty.BeautyTenant;
import ai.neargo.shop.beauty.booking.BeautyBooking;
import ai.neargo.shop.beauty.dto.AppointmentAssignmentVO;
import ai.neargo.shop.beauty.dto.WorkOrderTaskSnapshotVO;
import ai.neargo.shop.beauty.entity.BtyAppointment;
import ai.neargo.shop.beauty.entity.BtyServiceParticipation;
import ai.neargo.shop.beauty.entity.BtyServiceTask;
import ai.neargo.shop.beauty.entity.BtyWorkOrder;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.service.impl.AppointmentPersistence;
import ai.neargo.shop.beauty.service.impl.TaipeiMarket;
import ai.neargo.shop.beauty.service.impl.WorkOrderCoordinator.TaskExecutionSnapshot;
import ai.neargo.shop.common.codec.Digests;
import ai.neargo.shop.print.api.PrintFactRef;
import ai.neargo.shop.print.api.PrintFailure;
import ai.neargo.shop.print.api.PrintScope;
import ai.neargo.shop.print.api.PrintSourceReference;
import ai.neargo.shop.spi.member.MemberQueryPort;
import ai.neargo.shop.spi.personnel.PersonnelFactsPort;
import ai.neargo.shop.spi.personnel.PersonnelFactsPort.PersonnelFact;
import ai.neargo.shop.spi.product.GoodsCatalogQueryPort;
import ai.neargo.shop.spi.product.GoodsCatalogQueryPort.GoodsSummary;
import ai.neargo.shop.spi.user.StoreCardQueryPort;
import ai.neargo.shop.spi.user.StoreDirectoryPort.StoreCard;
import ai.neargo.shop.spi.user.UserQueryPort;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 美业三种单据的内容与单据号（TDD-美业通知提醒与单据打印 AC13、AC14）。 */
class BeautyPrintSourceFactsPortImplTest {
    private static final String NO = "BTWO1";
    private static final OffsetDateTime TWO_PM = OffsetDateTime.parse("2026-12-24T06:00:00Z");
    private static final LocalDateTime OPENED = LocalDateTime.parse("2026-12-24T05:55:00");
    private static final PrintScope SCOPE = new PrintScope(BeautyTenant.NO, "E", "S");

    private final ObjectMapper json = new ObjectMapper();
    private final BeautyMappers.WorkOrderMapper orders = mock(BeautyMappers.WorkOrderMapper.class);
    private final BeautyMappers.ServiceTaskMapper tasks = mock(BeautyMappers.ServiceTaskMapper.class);
    private final BeautyMappers.ServiceParticipationMapper participations =
            mock(BeautyMappers.ServiceParticipationMapper.class);
    private final BtyWorkOrder order = new BtyWorkOrder();
    private static final String REMINDER = "施作前請看手機上的過敏提醒，並再向顧客確認";
    private final BtyServiceTask cut = task("BTST1", "G1", "P1", "染劑過敏\t先試敏");
    private final BtyServiceTask dye = task("BTST2", "G2", "P2", null);
    private final MemberQueryPort members = mock(MemberQueryPort.class);
    private BeautyPrintSourceFactsPortImpl port;

    @BeforeEach
    void wire() {
        order.setId(Long.MAX_VALUE);
        order.setEntityNo("E");
        order.setStoreNo("S");
        order.setWorkOrderNo(NO);
        order.setAppointmentNo("BTAP1");
        order.setCustomerRef("USER:U1");
        order.setStatus(BtyWorkOrder.OPEN);
        order.setCreatedAt(OPENED);
        when(orders.selectScoped("E", "S", NO)).thenReturn(order);
        when(orders.selectById(Long.MAX_VALUE)).thenReturn(order);
        when(tasks.selectForWorkOrder("E", "S", NO)).thenReturn(List.of(cut, dye));
        var root = new BtyAppointment();
        root.setStartAt(TWO_PM.toLocalDateTime());
        root.setTimezone("UTC"); // 以前的预约存成了 UTC，单据照样按店里的时间印（5.48）
        var roots = mock(BeautyMappers.AppointmentMapper.class);
        when(roots.selectOne(any())).thenReturn(root);

        var tx = mock(PlatformTransactionManager.class);
        when(tx.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        var stores = mock(StoreCardQueryPort.class);
        when(stores.cards(any())).thenReturn(Map.of("S",
                new StoreCard("S", "小林美髮", "E", null, "ACTIVE", true, null, null, null, null, 0, 0)));
        var users = mock(UserQueryPort.class);
        when(users.find("U1")).thenReturn(Optional.of(new UserQueryPort.UserBrief("U1", "林小姐", "5678", null)));
        var people = mock(PersonnelFactsPort.class);
        when(people.getBatch(any())).thenReturn(List.of(person("P1", "小安"), person("P2", "阿哲")));
        var goods = mock(GoodsCatalogQueryPort.class);
        when(goods.getGoodsBatch(any(), any(), any())).thenReturn(List.of(
                new GoodsSummary("G1", "E", "S", "剪髮", null, true, null, 1),
                new GoodsSummary("G2", "E", "S", "染髮", null, true, null, 1)));
        var db = new AppointmentPersistence(roots, mock(BeautyMappers.AppointmentArrangementMapper.class),
                mock(BeautyMappers.AppointmentItemMapper.class), mock(BeautyBooking.class), json, null, tx);
        port = new BeautyPrintSourceFactsPortImpl(db, orders, tasks, participations,
                new BeautyPrintSourceFactsPortImpl.Lookups(provider(stores), provider(users), provider(people),
                        provider(goods), provider(members), TaipeiMarket.prices()), json, () -> tx,
                Clock.fixed(Instant.parse("2026-12-24T08:00:00Z"), ZoneOffset.UTC));
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> provider(T value) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(value);
        return provider;
    }

    private static PersonnelFact person(String no, String name) {
        return new PersonnelFact(no, "J" + no, "S", name, null, true, null, null, List.of());
    }

    private BtyServiceTask task(String no, String goodsNo, String person, String note) {
        var task = new BtyServiceTask();
        task.setTaskNo(no);
        task.setStatus(BtyServiceTask.PENDING);
        task.setQty(BigDecimal.ONE);
        task.setDoneQty(BigDecimal.ZERO);
        task.setCreatedAt(OPENED);
        plan(task, goodsNo, person, note);
        return task;
    }

    private void plan(BtyServiceTask task, String goodsNo, String person, String note) {
        task.setExecutionSnapshot(json.writeValueAsString(new TaskExecutionSnapshot(1, "ASSIGNED",
                new WorkOrderTaskSnapshotVO(1, goodsNo, "SKU", "V", "H", 60, 0, 0, List.of(), List.of(),
                        note == null ? List.of() : List.of(note)),
                List.of(new AppointmentAssignmentVO("I1", "R", person, "RES", TWO_PM, TWO_PM.plusHours(1)),
                        new AppointmentAssignmentVO("I1", "ROOM", null, "ROOM1", TWO_PM, TWO_PM.plusHours(1))),
                TWO_PM, TWO_PM.plusHours(1), null)));
    }

    private List<PrintFactRef> refs(String scene) {
        return port.referencesByOrder(SCOPE, NO).stream().filter(ref -> ref.scene().equals(scene)).toList();
    }

    private JsonNode content(PrintFactRef ref) {
        var payload = port.snapshot(ref).immutablePayload();
        assertThat(payload.sha256()).isEqualTo(Digests.sha256Hex(payload.canonicalJson())).isEqualTo(ref.snapshotHash());
        var tree = json.readTree(payload.canonicalJson());
        sorted(tree);
        assertThat(tree.path("source").path("factNo").asString()).isEqualTo(ref.factNo());
        return tree;
    }

    /** 打印中心只认按键名排好序的 JSON。 */
    private static void sorted(JsonNode node) {
        if (node.isObject()) assertThat(List.copyOf(node.propertyNames())).isSorted();
        node.forEach(BeautyPrintSourceFactsPortImplTest::sorted);
    }

    @Test
    void openWorkOrderHasOneServiceOrderAndOneTicketPerTask() {
        assertThat(port.referencesByOrder(SCOPE, NO)).extracting(PrintFactRef::scene)
                .containsExactly("SERVICE_ORDER", "SERVICE_START", "SERVICE_START");
        assertThat(port.referencesByOrder(SCOPE, NO)).extracting(PrintFactRef::factNo).doesNotHaveDuplicates()
                .allSatisfy(no -> assertThat(no).hasSizeLessThanOrEqualTo(32));

        var whole = content(refs("SERVICE_ORDER").getFirst());
        assertThat(whole.path("store").path("name").asString()).isEqualTo("小林美髮");
        assertThat(whole.path("store").path("timezone").asString()).isEqualTo("Asia/Taipei");
        assertThat(whole.path("fields").path("customerDisplay").asString()).isEqualTo("林小姐（尾號 5678）");
        assertThat(whole.path("fields").path("personnelDisplay").asString()).isEqualTo("小安、阿哲");
        assertThat(whole.path("fields").path("appointmentAt").asString()).isEqualTo("2026-12-24T06:00:00Z");
        assertThat(whole.path("fields").path("safetyNotice").asString()).isEqualTo("染劑過敏 先試敏；" + REMINDER);
        assertThat(whole.path("lines")).extracting(line -> line.path("title").asString()).containsExactly("剪髮", "染髮");

        var second = content(refs("SERVICE_START").getLast());
        assertThat(second.path("fields").path("personnelDisplay").asString()).isEqualTo("阿哲");
        assertThat(second.path("fields").path("safetyNotice").asString()).isEqualTo(REMINDER);
        assertThat(second.path("lines")).hasSize(1);
    }

    /** 5.55：会员印本店登记的名字；会员那边查不到就照旧印账号昵称，不让整张印不出来。 */
    @Test
    void membersArePrintedByTheNameTheStoreGaveThem() {
        when(members.membersAmong("E", Set.of("U1")))
                .thenReturn(Map.of("U1", new MemberQueryPort.MemberBrief("Carl")));
        assertThat(customer()).isEqualTo("Carl（尾號 5678）");
        when(members.membersAmong("E", Set.of("U1"))).thenReturn(Map.of("U1", new MemberQueryPort.MemberBrief(null)));
        assertThat(customer()).isEqualTo("林小姐（尾號 5678）");
        when(members.membersAmong("E", Set.of("U1"))).thenThrow(new IllegalStateException("down"));
        assertThat(customer()).isEqualTo("林小姐（尾號 5678）");
    }

    /** 会员名是店员写的备注，不能让顾客看到：交给顾客的消费凭条印账号昵称，店员用的两种印会员名。 */
    @Test
    void receiptHandedToTheCustomerDoesNotShowTheStoresNote() {
        when(members.membersAmong("E", Set.of("U1")))
                .thenReturn(Map.of("U1", new MemberQueryPort.MemberBrief("三樓陳小姐")));
        cut.setStatus(BtyServiceTask.DONE);
        cut.setDoneQty(BigDecimal.ONE);
        order.setStatus(BtyWorkOrder.SERVICE_FINISHED);
        order.setFinishedAt(LocalDateTime.parse("2026-12-24T07:30:00"));
        assertThat(customer("SERVICE_COMPLETE")).isEqualTo("林小姐（尾號 5678）");
        assertThat(customer("SERVICE_ORDER")).isEqualTo("三樓陳小姐（尾號 5678）");
        assertThat(customer("SERVICE_START")).isEqualTo("三樓陳小姐（尾號 5678）");
    }

    private String customer() {
        return customer("SERVICE_ORDER");
    }

    private String customer(String scene) {
        return content(refs(scene).getFirst()).path("fields").path("customerDisplay").asString();
    }

    @Test
    void sameContentIsTheSameTicketAndAChangedTechnicianIsANewOne() {
        var before = port.referencesByOrder(SCOPE, NO);
        assertThat(port.referencesByOrder(SCOPE, NO)).isEqualTo(before);
        plan(dye, "G2", "P1", null);
        var after = port.referencesByOrder(SCOPE, NO);
        assertThat(after.get(1)).isEqualTo(before.get(1));
        assertThat(after.get(0)).isNotEqualTo(before.get(0));
        assertThat(after.get(2)).isNotEqualTo(before.get(2));
        assertThatThrownBy(() -> port.snapshot(before.get(0))).isInstanceOf(PrintFailure.class);
        // 已经按下去的那张照出
        assertThat(port.executionGuard(before.get(0)).allowed()).isTrue();
    }

    @Test
    void receiptAppearsOnceFinishedAndListsWhoDidWhat() {
        cut.setStatus(BtyServiceTask.DONE);
        cut.setDoneQty(BigDecimal.ONE);
        dye.setStatus(BtyServiceTask.VOIDED);
        assertThat(refs("SERVICE_COMPLETE")).isEmpty();
        order.setStatus(BtyWorkOrder.SERVICE_FINISHED);
        order.setFinishedAt(LocalDateTime.parse("2026-12-24T07:30:00"));
        order.setCustomerRef("GUEST:X");
        var part = new BtyServiceParticipation();
        part.setPersonnelNo("P2");
        when(participations.selectForTask(eq("E"), eq("S"), eq(NO), eq("BTST1"))).thenReturn(List.of(part, part));

        var receipt = content(refs("SERVICE_COMPLETE").getFirst());
        assertThat(receipt.path("fields").path("customerDisplay").asString()).isEqualTo("散客");
        assertThat(receipt.path("fields").path("personnelDisplay").asString()).isEqualTo("阿哲");
        assertThat(receipt.path("lines")).extracting(line -> line.path("title").asString()).containsExactly("剪髮");
        assertThat(receipt.path("source").path("occurredAt").asString()).isEqualTo("2026-12-24T07:30:00Z");
    }

    @Test
    void othersOrdersAreNotLookedUpAndMultipleTicketsNeedANumber() {
        assertThat(port.referencesByOrder(SCOPE, "SO1")).isEmpty();
        verifyNoInteractions(orders);
        assertThatThrownBy(() -> port.resolveReference(
                new PrintSourceReference("SERVICE_TASK", NO, null, null, "SERVICE_START"), SCOPE))
                .isInstanceOf(PrintFailure.class);
        var ref = refs("SERVICE_START").getLast();
        assertThat(port.resolveReference(new PrintSourceReference("SERVICE_TASK", NO, ref.factNo(), null,
                "SERVICE_START"), SCOPE)).isEqualTo(ref);
        // 别家门店拿到单据号也看不到
        assertThatThrownBy(() -> port.snapshot(new PrintFactRef(ref.tenantNo(), "E", "OTHER", ref.sourceType(),
                ref.factNo(), ref.bizRevision(), ref.scene(), ref.snapshotHash()))).isInstanceOf(PrintFailure.class);
    }
}
