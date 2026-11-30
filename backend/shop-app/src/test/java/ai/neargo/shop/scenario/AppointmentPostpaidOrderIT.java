package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.numbering.DocumentType;
import ai.neargo.shop.numbering.ReservedDocumentNumber;
import ai.neargo.shop.numbering.store.DocumentNumberCoordinator;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.spi.personnel.PersonnelOperatorFactsPort;
import ai.neargo.shop.spi.resource.ResourceBookingPort;
import ai.neargo.shop.spi.resource.ResourcePlanContract;
import ai.neargo.shop.spi.resource.ResourceSourceAuthorityPort;
import ai.neargo.shop.spi.trade.AppointmentPostpaidAdmissionPort;
import ai.neargo.shop.spi.trade.ServiceExecutionPort.ExecutionScope;
import ai.neargo.shop.spi.user.MerchantOperatorAccessPort;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.spi.user.StoreOwnershipWritePort;
import ai.neargo.shop.trade.service.impl.AppointmentPostpaidOrderStore;
import ai.neargo.shop.trade.service.impl.AppointmentPostpaidOrderStore.Placement;
import ai.neargo.shop.trade.service.impl.AppointmentPostpaidOrderStore.TaskAdmission;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import tools.jackson.databind.ObjectMapper;

@EnabledIfSystemProperty(named = "resource-booking.test.admin-url", matches = "jdbc:mysql://127\\.0\\.0\\.1:.*")
class AppointmentPostpaidOrderIT {
    private static final Placement REQUEST = new Placement("E", "S", "AP", "ITEM", "WO", 1);
    private static final TaskAdmission TASK = new TaskAdmission("TASK", "SKU", "DEF", "{}");
    private JdbcTemplate admin;
    private JdbcTemplate sql;
    private String database;
    private AppointmentPostpaidOrderStore store;
    private MerchantOperatorAccessPort access;
    private ResourceBookingPort resources;
    private PersonnelOperatorFactsPort personnel;

    @BeforeEach
    void setup() throws Exception {
        String adminUrl = System.getProperty("resource-booking.test.admin-url");
        assertThat(adminUrl).startsWith("jdbc:mysql://127.0.0.1:");
        admin = new JdbcTemplate(new DriverManagerDataSource(adminUrl, "root", ""));
        database = "postpay_" + UUID.randomUUID().toString().replace("-", "");
        admin.execute("CREATE DATABASE " + database);
        var source = new DriverManagerDataSource(adminUrl.replace("/mysql?", "/" + database + "?"), "root", "");
        sql = new JdbcTemplate(source);
        var ddl = new ClassPathResource("db/n_trade/V1__trade_design.sql").getContentAsString(StandardCharsets.UTF_8);
        for (String table : List.of("ord_appointment", "ord_appointment_item", "ord_appointment_revision",
                "ord_order", "ord_sub_order", "ord_item", "ord_payment", "ord_fulfillment_unit", "ord_execution")) {
            var statement = Pattern.compile("(?ms)^CREATE TABLE `" + table + "` \\(.*?^\\) ENGINE=[^\\n]*;").matcher(ddl);
            assertThat(statement.find()).as(table).isTrue();
            sql.execute(statement.group());
        }
        sql.update("""
                INSERT INTO ord_appointment (tenant_no,entity_no,store_no,appointment_no,work_order_no,hold_no,
                    source,status,start_at,end_at,checked_in_at,timezone,policy_version_no,guest_ref,current_revision)
                VALUES ('MAIN','E','S','AP','WO','HOLD','STAFF','ARRIVED',NOW(3),NOW(3)+INTERVAL 1 HOUR,
                    NOW(3),'Asia/Taipei','POLICY','GUEST-1',1)
                """);
        sql.update("""
                INSERT INTO ord_appointment_item (tenant_no,entity_no,appointment_no,appointment_item_no,
                    sku_no,definition_version_no,qty,uom,item_kind,status)
                VALUES ('MAIN','E','AP','ITEM','SKU','DEF',1,'COUNT','SERVICE','CONFIRMED')
                """);
        sql.update("""
                INSERT INTO ord_appointment_revision (tenant_no,entity_no,store_no,appointment_no,
                    arrangement_revision,status,snapshot)
                VALUES ('MAIN','E','S','AP',1,'CONFIRMED',
                    '{"priceMinor":10000,"items":[{"appointmentItemNo":"ITEM","skuNo":"SKU",
                    "goodsNo":"GOODS","definitionVersionNo":"DEF","qty":1,"priceMinor":10000}]}')
                """);
        var numbers = mock(DocumentNumberCoordinator.class);
        when(numbers.withReservation(anyMap(), any())).thenAnswer(i -> i.<Supplier<?>>getArgument(1).get());
        reserve(numbers, DocumentType.TRADE_ORDER, "ORDER");
        reserve(numbers, DocumentType.TRADE_SUBORDER, "SUB");
        var merchants = mock(MerchantQueryPort.class);
        when(merchants.payStoreOf("S")).thenReturn(Optional.of(new MerchantQueryPort.PayStore(
                1L, "S", "QA", "E", "QA merchant", "TW", "DIRECT")));
        var markets = mock(MarketPort.class);
        when(markets.find("TW")).thenReturn(Optional.of(new MarketPort.MarketBrief(
                "TW", "Taiwan", "TWD", 2, "Asia/Taipei", 1, true)));
        access = mock(MerchantOperatorAccessPort.class);
        when(access.allowed(any())).thenReturn(true);
        resources = mock(ResourceBookingPort.class);
        when(resources.usesOriginalTargetEvidence()).thenReturn(true);
        personnel = mock(PersonnelOperatorFactsPort.class);
        var observed = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MILLIS).minusSeconds(60);
        when(personnel.current(any())).thenReturn(new PersonnelOperatorFactsPort.Observation(
                PersonnelOperatorFactsPort.LinkState.LINKED, observed,
                new PersonnelOperatorFactsPort.OperatorPersonnelFact("PERSON", "ASSIGN", 1, 1, 1, observed, null)));
        var ownership = mock(StoreOwnershipWritePort.class);
        when(ownership.withStoreLock(any(), any(), any(), any())).thenAnswer(i -> i.<Supplier<?>>getArgument(3).get());
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                LoginUser.merchant("TECH", "tech"), null, List.of()));
        var providers = new StaticListableBeanFactory();
        providers.addBean("resources", resources);
        providers.addBean("personnel", personnel);
        store = new AppointmentPostpaidOrderStore(source, new DataSourceTransactionManager(source), numbers,
                merchants, markets, access, ownership, providers.getBeanProvider(ResourceBookingPort.class),
                providers.getBeanProvider(PersonnelOperatorFactsPort.class), new ObjectMapper());
    }

    private static void reserve(DocumentNumberCoordinator numbers, DocumentType type, String number) {
        var reserved = mock(ReservedDocumentNumber.class);
        when(reserved.value()).thenReturn(number);
        when(numbers.takeReserved(type)).thenReturn(reserved);
    }

    @AfterEach
    void cleanup() {
        SecurityContextHolder.clearContext();
        if (admin != null && database != null) admin.execute("DROP DATABASE " + database);
    }

    @Test
    void placesOneRealUnpaidOrderAndReturnsItsOriginalServiceLineOnReplay() {
        var original = store.place(REQUEST);
        assertThat(original.orderNo()).isEqualTo("ORDER");
        assertThat(original.subOrderNo()).isEqualTo("SUB");
        assertThat(original.serviceLineNo()).isEqualTo("ITEM");
        assertThat(original.amountMinor()).isEqualTo(10000);
        assertThat(original.currency()).isEqualTo("TWD");
        assertThat(store.place(REQUEST)).isEqualTo(original);
        assertThat(sql.queryForObject("SELECT status FROM ord_order", String.class)).isEqualTo("WAIT_PAY");
        assertThat(sql.queryForObject("SELECT guest_no FROM ord_order", String.class)).isEqualTo("GUEST-1");
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM ord_order WHERE paid_at IS NULL AND pay_deadline_at IS NULL",
                Long.class)).isOne();
        assertThat(sql.queryForObject("SELECT sub_order_no FROM ord_appointment_item", String.class)).isEqualTo("SUB");
        assertThat(sql.queryForObject("SELECT inventory_lifecycle_version FROM ord_sub_order", Integer.class)).isEqualTo(3);
        assertThat(count("ord_item")).isOne();
        assertThat(sql.queryForObject("SELECT category_type FROM ord_item", String.class)).isEqualTo("SERVICE");
        assertThat(count("ord_payment")).isZero();
    }

    @Test
    void refusesChangedWorkOrderAndUnverifiedPartyWithoutWrites() {
        assertThatThrownBy(() -> store.place(new Placement("E", "S", "AP", "ITEM", "OTHER", 1)))
                .isInstanceOf(BizException.class);
        sql.update("UPDATE ord_appointment SET guest_ref=NULL");
        assertThatThrownBy(() -> store.place(REQUEST)).isInstanceOf(BizException.class);
        assertThat(count("ord_order")).isZero();
    }

    @Test
    void refusesMissingArrivalOrAConflictingLinkedOrder() {
        sql.update("UPDATE ord_appointment SET checked_in_at=NULL");
        assertThatThrownBy(() -> store.place(REQUEST)).isInstanceOf(BizException.class);
        assertThat(count("ord_order")).isZero();
        sql.update("UPDATE ord_appointment SET checked_in_at=NOW(3)");
        store.place(REQUEST);
        sql.update("UPDATE ord_sub_order SET pay_mode='PREPAY'");
        assertThatThrownBy(() -> store.place(REQUEST)).isInstanceOf(BizException.class);
        assertThat(count("ord_order")).isOne();
        assertThat(count("ord_payment")).isZero();
    }

    @Test
    void admitsTheOriginalUnpaidOrderLineOnceForTheVerifiedTask() {
        var first = store.admit(REQUEST, TASK);
        assertThat(first.order().orderNo()).isEqualTo("ORDER");
        assertThat(first.bindingRevision()).isEqualTo(1);
        assertThat(store.admit(REQUEST, TASK)).isEqualTo(first);
        assertThat(count("ord_fulfillment_unit")).isOne();
        assertThat(sql.queryForObject("SELECT state FROM ord_fulfillment_unit", String.class)).isEqualTo("PENDING");
        assertThat(sql.queryForObject("SELECT order_item_id FROM ord_fulfillment_unit", Long.class))
                .isEqualTo(first.order().orderItemId());
        assertThatThrownBy(() -> store.admit(REQUEST, new TaskAdmission("OTHER", "SKU", "DEF", "{}")))
                .isInstanceOf(BizException.class);
        assertThat(count("ord_order")).isOne();
        assertThat(count("ord_payment")).isZero();
    }

    @Test
    void cannotAdmitWrongDefinitionOrCommitAnOrderWithoutItsAdmission() {
        assertThatThrownBy(() -> store.admit(REQUEST, new TaskAdmission("TASK", "SKU", "OTHER", "{}")))
                .isInstanceOf(BizException.class);
        assertThat(count("ord_order")).isZero();
        sql.execute("DROP TABLE ord_fulfillment_unit");
        assertThatThrownBy(() -> store.admit(REQUEST, TASK)).isInstanceOf(RuntimeException.class);
        assertThat(count("ord_order")).isZero();
        assertThat(sql.queryForObject("SELECT sub_order_no FROM ord_appointment_item", String.class)).isNull();
    }

    @Test
    void beautyUsesTheSameTradeAdmissionOnlyForTheOriginalStore() {
        AppointmentPostpaidAdmissionPort boundary = store;
        var wrongStore = new AppointmentPostpaidAdmissionPort.Request(new ExecutionScope("MAIN", "E", "OTHER"),
                "WO", "TASK", "AP", "ITEM", 1, "SKU", "DEF", "{}");
        assertThatThrownBy(() -> boundary.admit(wrongStore)).isInstanceOf(BizException.class);
        assertThat(count("ord_order")).isZero();
        var request = new AppointmentPostpaidAdmissionPort.Request(new ExecutionScope("MAIN", "E", "S"),
                "WO", "TASK", "AP", "ITEM", 1, "SKU", "DEF", "{}");
        var admission = boundary.admit(request);
        assertThat(admission.orderNo()).isEqualTo("ORDER");
        assertThat(admission.serviceLineNo()).isEqualTo("ITEM");
        assertThat(boundary.admit(request)).isEqualTo(admission);
        assertThat(count("ord_payment")).isZero();
    }

    @Test
    void aVoidedFulfillmentUnitCannotBeReissuedAsAnUnpaidAdmission() {
        var original = store.admit(REQUEST, TASK);
        sql.update("UPDATE ord_fulfillment_unit SET state='VOIDED' WHERE unit_no=?", original.unitNo());
        assertThatThrownBy(() -> store.admit(REQUEST, TASK)).isInstanceOf(BizException.class);
        assertThat(count("ord_order")).isOne();
        assertThat(count("ord_fulfillment_unit")).isOne();
        assertThat(count("ord_payment")).isZero();
    }

    @Test
    void reservesOneExecutionAndOnlyStartsAfterTheOriginalResourceSucceeded() {
        AppointmentPostpaidAdmissionPort owner = store;
        var task = new AppointmentPostpaidAdmissionPort.Request(new ExecutionScope("MAIN", "E", "S"),
                "WO", "TASK", "AP", "ITEM", 1, "SKU", "DEF", "{}");
        var admitted = owner.admit(task);
        var begin = new AppointmentPostpaidAdmissionPort.Start(task, admitted, acceptedStart("RESOURCE_START"), "PERSON");
        var accepted = begin.accepted();
        when(resources.queryOriginal(any(), org.mockito.ArgumentMatchers.eq(accepted))).thenReturn(Optional.of(accepted));
        var execution = owner.reserveExecution(begin);
        assertThat(owner.reserveExecution(begin)).isEqualTo(execution);
        var other = acceptedStart("OTHER_RESOURCE_START");
        when(resources.queryOriginal(any(), org.mockito.ArgumentMatchers.eq(other))).thenReturn(Optional.of(other));
        assertThatThrownBy(() -> owner.reserveExecution(
                new AppointmentPostpaidAdmissionPort.Start(task, admitted, other, "PERSON"))).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> owner.reserveExecution(
                new AppointmentPostpaidAdmissionPort.Start(task, admitted, accepted, "OTHER_PERSON")))
                .isInstanceOf(BizException.class);
        assertThat(count("ord_execution")).isOne();
        assertThat(sql.queryForObject("SELECT state FROM ord_execution", String.class)).isEqualTo("PREPARED");
        assertThatThrownBy(() -> owner.recordStarted(begin)).isInstanceOf(BizException.class);
        assertThat(sql.queryForObject("SELECT state FROM ord_fulfillment_unit", String.class)).isEqualTo("PENDING");
        var started = new ResourceBookingPort.Receipt(accepted.binding(), accepted.ownerNo(), "SUCCEEDED", 2,
                accepted.expectedOwnerVersion(), accepted.target(), accepted.frozenPayload(),
                """
                {"status":"IN_USE","holdNo":"HOLD","holdVersion":3,"leaseRevision":1,"ownerRevision":3,
                 "actualAt":"2026-12-01T02:00:00Z"}
                """, null);
        when(resources.queryOriginal(any(), org.mockito.ArgumentMatchers.eq(accepted))).thenReturn(Optional.of(started));
        var result = owner.recordStarted(begin);
        assertThat(result.execution()).isEqualTo(execution);
        assertThat(result.startedAt()).isEqualTo(Instant.parse("2026-12-01T02:00:00Z"));
        assertThat(owner.recordStarted(begin)).isEqualTo(result);
        assertThat(sql.queryForObject("SELECT state FROM ord_execution", String.class)).isEqualTo("DOING");
        assertThat(sql.queryForObject("SELECT state FROM ord_fulfillment_unit", String.class)).isEqualTo("DOING");
        assertThat(sql.queryForObject("SELECT status FROM ord_order", String.class)).isEqualTo("WAIT_PAY");
        assertThat(count("ord_payment")).isZero();
    }

    private static ResourceBookingPort.Receipt acceptedStart(String number) {
        String plan = """
                {"schemaVersion":1,"demands":[{"resourceNo":"ROOM","sourceLineRef":"ITEM:ROOM:0","quantity":1,
                "intervals":[{"startAt":"2026-12-01T02:00:00Z","endAt":"2026-12-01T02:05:00Z"}]}],"qualifications":[]}
                """;
        var binding = new ResourceSourceAuthorityPort.Binding("MAIN", "E", "S", number, "BEAUTY_APPOINTMENT",
                "AP", 1, ResourceBookingPort.START_ACTUAL, "a".repeat(64), ResourcePlanContract.hash(plan));
        return new ResourceBookingPort.Receipt(binding, "OWNER", "ACCEPTED", 1, 2,
                new ResourceBookingPort.Target("HOLD", 2, 1), plan, null, null);
    }

    @Test
    void refusesRevokedStoreAccessAndRollsBackWhenItemCannotBeWritten() {
        when(access.allowed(any())).thenReturn(false);
        assertThatThrownBy(() -> store.place(REQUEST)).isInstanceOf(BizException.class);
        when(access.allowed(any())).thenReturn(true);
        sql.execute("DROP TABLE ord_item");
        assertThatThrownBy(() -> store.place(REQUEST)).isInstanceOf(RuntimeException.class);
        assertThat(count("ord_order")).isZero();
        assertThat(count("ord_sub_order")).isZero();
        assertThat(sql.queryForObject("SELECT sub_order_no FROM ord_appointment_item", String.class)).isNull();
    }

    private long count(String table) {
        return sql.queryForObject("SELECT COUNT(*) FROM " + table, Long.class);
    }
}
