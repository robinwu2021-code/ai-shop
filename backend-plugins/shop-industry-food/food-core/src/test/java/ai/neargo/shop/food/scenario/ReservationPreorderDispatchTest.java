package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.CartResultVO;
import ai.neargo.shop.food.dto.CartVO;
import ai.neargo.shop.food.dto.CreateStaffDiningOrderReq;
import ai.neargo.shop.food.dto.DiningOrderBatchVO;
import ai.neargo.shop.food.dto.OrderExceptionContracts;
import ai.neargo.shop.food.dto.ReservationPreorderContracts.ConvertReq;
import ai.neargo.shop.food.dto.ReservationPreorderContracts.PreorderVO;
import ai.neargo.shop.food.mapper.FoodBusinessOperationsMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReservationMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReservationPreorderMapper;
import ai.neargo.shop.food.service.DiningPricingService;
import ai.neargo.shop.food.service.FoodMaintenanceService.Report;
import ai.neargo.shop.food.service.ReservationPreorderService;
import ai.neargo.shop.food.service.support.OrderExceptionRecords;
import ai.neargo.shop.food.service.support.ReservationPreorderDispatch;
import ai.neargo.shop.spi.trade.PricingCheckoutPort.QuoteVO;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import tools.jackson.databind.ObjectMapper;

/** 该送哪些、送几次、送不成怎么办；存菜、放车、转单的细节在 {@link ReservationPreorderAcceptanceTest}。 */
class ReservationPreorderDispatchTest {
    private static final Instant NOW = Instant.parse("2026-12-23T10:00:00Z");
    private static final String DIGEST = "a".repeat(64);

    private final ObjectMapper json = new ObjectMapper();
    private final ReservationPreorderService preorders = mock(ReservationPreorderService.class);
    private final DiningPricingService pricing = mock(DiningPricingService.class);
    private final OrderExceptionRecords exceptions = mock(OrderExceptionRecords.class);
    private JdbcTemplate db;
    private ReservationPreorderMapper rows;
    private ReservationMapper reservations;
    private FoodBusinessOperationsMapper batches;

    @BeforeEach
    void seatedGuestWithSavedDishes() throws Exception {
        var source = new DriverManagerDataSource(
                "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        db = new JdbcTemplate(source);
        String common = "id BIGINT AUTO_INCREMENT PRIMARY KEY,tenant_no VARCHAR(32) DEFAULT 'MAIN',entity_no VARCHAR(32),"
                + "store_no VARCHAR(32),version BIGINT DEFAULT 0,deleted INT DEFAULT 0,created_at TIMESTAMP,"
                + "created_by VARCHAR(32),updated_at TIMESTAMP,updated_by VARCHAR(32),status VARCHAR(24),";
        db.execute("CREATE TABLE fnb_reservation_preorder(" + common + "preorder_no VARCHAR(64),reservation_no VARCHAR(64),"
                + "cutoff_at TIMESTAMP(3) NOT NULL,selection_snapshot JSON NOT NULL,"
                + "active_reservation_no VARCHAR(64),cart_no VARCHAR(64),batch_no VARCHAR(64),prepare_actor VARCHAR(64),"
                + "convert_actor VARCHAR(64),conversion_hash CHAR(64),conversion_request VARCHAR(4000),"
                + "send_attempts INT DEFAULT 0 NOT NULL,send_next_at TIMESTAMP(3),send_error VARCHAR(64))");
        db.execute("CREATE TABLE fnb_reservation(" + common + "request_key VARCHAR(64),request_hash VARCHAR(64),"
                + "reservation_no VARCHAR(64),resource_hold_no VARCHAR(64),buyer_no VARCHAR(32),contact_ref VARCHAR(64),contact_phone VARCHAR(32),note VARCHAR(200),"
                + "party_size INT,start_at TIMESTAMP,end_at TIMESTAMP,deposit_ref VARCHAR(64),check_no VARCHAR(64))");
        db.execute("CREATE TABLE fnb_check(" + common + "check_no VARCHAR(64),pay_mode VARCHAR(16))");
        db.execute("CREATE TABLE fnb_order_batch(" + common + "cart_no VARCHAR(64),batch_no VARCHAR(64))");
        db.update("INSERT INTO fnb_reservation(entity_no,store_no,status,reservation_no,check_no,updated_by,buyer_no)"
                + " VALUES('E','S','ARRIVED','RES','CHECK','HOST','BUYER')");
        db.update("INSERT INTO fnb_check(entity_no,store_no,status,check_no,pay_mode)"
                + " VALUES('E','S','OPEN','CHECK','POSTPAY')");
        db.update("INSERT INTO fnb_reservation_preorder(entity_no,store_no,status,preorder_no,reservation_no,"
                + "active_reservation_no,cutoff_at,selection_snapshot) VALUES('E','S','DRAFT','PRE','RES','RES',?,'[]')",
                utc(NOW));
        var configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(ReservationPreorderMapper.class);
        configuration.addMapper(ReservationMapper.class);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setConfiguration(configuration);
        var sql = new SqlSessionTemplate(factory.getObject());
        rows = sql.getMapper(ReservationPreorderMapper.class);
        reservations = sql.getMapper(ReservationMapper.class);
        batches = new FoodBusinessOperationsMapper(source);

        when(preorders.prepareCart(any(), any(), any(), any(), any(), anyLong(), any())).thenAnswer(call -> {
            db.update("UPDATE fnb_reservation_preorder SET status='READY',cart_no='CART',prepare_actor=?,"
                    + "version=version+1", (String) call.getArgument(2));
            return new CartResultVO(new CartVO("CART", "S", "CHECK", null, null, "OPEN", "WAITER", "DINE_IN", null, 2L,
                    List.of()));
        });
        when(preorders.get("E", "S", "RES", "PRE")).thenAnswer(call -> new PreorderVO("PRE", "RES", status(), NOW,
                List.of(), "CART", null, db.queryForObject("SELECT version FROM fnb_reservation_preorder", Long.class)));
        when(pricing.staffQuote(any(), any(), any(), any(), any())).thenReturn(new QuoteVO("QUOTE", "OPEN", null, 2,
                DIGEST, "TWD", List.of(), null, DIGEST));
        when(preorders.convert(any(), any(), any(), any(), any(), any(), any())).thenAnswer(call -> {
            db.update("UPDATE fnb_reservation_preorder SET status='CONVERTED',batch_no='BATCH',active_reservation_no=NULL");
            return batch("ACCEPTED");
        });
    }

    @Test
    void dishesAreSentOnceUnderTheHostWhoSeatedTheGuest() {
        assertThat(at(NOW).runDue(10)).isEqualTo(new Report(1, 0));
        var request = ArgumentCaptor.forClass(ConvertReq.class);
        verify(preorders).convert(eq("E"), eq("S"), eq("HOST"), eq("RES"), eq("PRE"), request.capture(), anyString());
        assertThat(request.getValue()).isEqualTo(new ConvertReq(1,
                new CreateStaffDiningOrderReq("BUYER", "CART", 2, "QUOTE", DIGEST, "POSTPAY")));
        assertThat(at(NOW.plusSeconds(600)).runDue(10)).isEqualTo(new Report(0, 0));
        verify(preorders, times(1)).convert(any(), any(), any(), any(), any(), any(), any());
        verifyNoInteractions(exceptions);
    }

    @Test
    void nothingIsSentUntilAPostpayGuestIsActuallySeated() {
        for (String change : List.of("fnb_reservation SET status='CONFIRMED'", "fnb_reservation SET status='CANCELLED'",
                "fnb_reservation SET status='NO_SHOW'", "fnb_reservation SET check_no=NULL",
                "fnb_check SET status='VOIDED'", "fnb_check SET pay_mode='PREPAY'",
                "fnb_reservation_preorder SET status='CANCELLED'")) {
            db.update("UPDATE fnb_reservation SET status='ARRIVED',check_no='CHECK'");
            db.update("UPDATE fnb_check SET status='OPEN',pay_mode='POSTPAY'");
            db.update("UPDATE " + change);
            assertThat(at(NOW).runDue(10)).as(change).isEqualTo(new Report(0, 0));
        }
        verifyNoInteractions(preorders, pricing);
    }

    @Test
    void failuresWaitLongerEachTimeAndTheThirdRemindsTheStaff() {
        doThrow(BizException.of(ErrorCode.CONFLICT)).when(preorders)
                .prepareCart(any(), any(), any(), any(), any(), anyLong(), any());
        assertThat(at(NOW).runDue(10)).isEqualTo(new Report(0, 1));
        assertThat(at(NOW.plusSeconds(29)).runDue(10)).as("还没到再试的时候").isEqualTo(new Report(0, 0));
        assertThat(at(NOW.plusSeconds(30)).runDue(10)).isEqualTo(new Report(0, 1));
        verifyNoInteractions(exceptions);
        assertThat(at(NOW.plusSeconds(60)).runDue(10)).as("第二次之后隔一分钟").isEqualTo(new Report(0, 0));
        assertThat(at(NOW.plusSeconds(90)).runDue(10)).isEqualTo(new Report(0, 1));
        verify(exceptions).openForCheck(eq("E"), eq("S"), eq("CHECK"), eq(OrderExceptionContracts.PREORDER_NOT_SENT),
                eq("PRE"), eq(OrderExceptionRecords.Detail.refused("CONFLICT")), eq("OPEN"), any());
        assertThat(db.queryForObject("SELECT send_error FROM fnb_reservation_preorder", String.class))
                .isEqualTo("CONFLICT");
    }

    @Test
    void whileOneMachineIsSendingTheOthersLeaveItAlone() {
        doAnswer(call -> {
            assertThat(at(NOW.plusSeconds(100)).runDue(10)).isEqualTo(new Report(0, 0));
            throw BizException.of(ErrorCode.CONFLICT);
        }).when(preorders).prepareCart(any(), any(), any(), any(), any(), anyLong(), any());
        assertThat(at(NOW).runDue(10)).isEqualTo(new Report(0, 1));
    }

    /** 进程死在中间：占住的两分钟过了，下一轮照原来那一份接着做，不重新报价。 */
    @Test
    void aHalfDoneConversionContinuesWithTheSameRequest() {
        var frozen = new CreateStaffDiningOrderReq("BUYER", "CART", 2, "OLD", DIGEST, "POSTPAY");
        converting(frozen, null);
        db.update("UPDATE fnb_reservation_preorder SET send_attempts=1,send_next_at=?", utc(NOW));
        assertThat(at(NOW).runDue(10)).isEqualTo(new Report(1, 0));
        var request = ArgumentCaptor.forClass(ConvertReq.class);
        verify(preorders).convert(any(), any(), eq("HOST"), any(), any(), request.capture(), any());
        assertThat(request.getValue().order()).isEqualTo(frozen);
        verifyNoInteractions(pricing);
    }

    @Test
    void anExpiredQuoteIsTakenAgainOnlyWhenNoOrderExists() {
        converting(new CreateStaffDiningOrderReq("BUYER", "CART", 2, "OLD", DIGEST, "POSTPAY"), null);
        doThrow(BizException.of(ErrorCode.CONFLICT)).when(preorders)
                .convert(any(), any(), any(), any(), any(), any(), any());
        db.update("INSERT INTO fnb_order_batch(entity_no,store_no,status,cart_no,batch_no) VALUES('E','S','SUBMITTING','CART','B')");
        at(NOW).runDue(10);
        assertThat(status()).as("可能已经下单了").isEqualTo("CONVERTING");
        db.update("DELETE FROM fnb_order_batch");
        at(NOW.plusSeconds(30)).runDue(10);
        assertThat(status()).isEqualTo("READY");
        assertThat(db.queryForMap("SELECT conversion_hash,conversion_request,convert_actor FROM fnb_reservation_preorder")
                .values()).containsOnlyNulls();
    }

    @Test
    void anOrderThatIsNotAcceptedYetCountsAsNotSent() {
        doReturn(batch("UNKNOWN")).when(preorders)
                .convert(any(), any(), any(), any(), any(), any(), any());
        assertThat(at(NOW).runDue(10)).isEqualTo(new Report(0, 1));
        assertThat(db.queryForObject("SELECT send_error FROM fnb_reservation_preorder", String.class))
                .isEqualTo("BATCH_UNKNOWN");
    }

    @Test
    void staffCanSendAgainWithoutWaiting() {
        db.update("UPDATE fnb_reservation_preorder SET send_attempts=9,send_next_at=?", utc(NOW.plusSeconds(300)));
        at(NOW).retry("E", "S", "PRE");
        assertThat(status()).isEqualTo("CONVERTED");
        at(NOW).retry("E", "S", "PRE");
        verify(preorders, times(1)).convert(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void retryTellsTheStaffWhyItWasRefused() {
        when(pricing.staffQuote(any(), any(), any(), any(), any()))
                .thenThrow(BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED));
        assertThatThrownBy(() -> at(NOW).retry("E", "S", "PRE")).isInstanceOfSatisfying(BizException.class,
                refused -> assertThat(refused.errorCode()).isEqualTo(ErrorCode.PRICING_OWNER_UNSUPPORTED));
    }

    @Test
    void closedPreordersAreNeverSentButOneThatMayBeOrderedCannotBeClosed() {
        converting(new CreateStaffDiningOrderReq("BUYER", "CART", 2, "OLD", DIGEST, "POSTPAY"), null);
        conflict(() -> at(NOW).abandon("E", "S", "HOST", "PRE"));
        db.update("UPDATE fnb_reservation_preorder SET batch_no='B'");
        db.update("INSERT INTO fnb_order_batch(entity_no,store_no,status,cart_no,batch_no) VALUES('E','S','UNKNOWN','CART','B')");
        conflict(() -> at(NOW).abandon("E", "S", "HOST", "PRE"));
        db.update("UPDATE fnb_order_batch SET status='FAILED'");
        at(NOW).abandon("E", "S", "HOST", "PRE");
        assertThat(status()).isEqualTo("EXPIRED");
        assertThat(db.queryForObject("SELECT active_reservation_no FROM fnb_reservation_preorder", String.class)).isNull();
        assertThat(at(NOW).settled("E", "S", "PRE")).isTrue();
        assertThat(at(NOW.plusSeconds(600)).runDue(10)).isEqualTo(new Report(0, 0));
        verify(preorders, never()).convert(any(), any(), any(), any(), any(), any(), any());
    }

    private void converting(CreateStaffDiningOrderReq frozen, String batch) {
        db.update("UPDATE fnb_reservation_preorder SET status='CONVERTING',cart_no='CART',prepare_actor='HOST',"
                + "convert_actor='HOST',conversion_hash=?,conversion_request=?,batch_no=?", DIGEST,
                json.writeValueAsString(frozen), batch);
    }

    private static void conflict(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(BizException.class,
                refused -> assertThat(refused.errorCode()).isEqualTo(ErrorCode.CONFLICT));
    }

    private ReservationPreorderDispatch at(Instant time) {
        return new ReservationPreorderDispatch(rows, reservations, batches, preorders, pricing, exceptions, json,
                Clock.fixed(time, ZoneOffset.UTC));
    }

    private String status() {
        return db.queryForObject("SELECT status FROM fnb_reservation_preorder", String.class);
    }

    private static LocalDateTime utc(Instant time) {
        return LocalDateTime.ofInstant(time, ZoneOffset.UTC);
    }

    private static DiningOrderBatchVO batch(String status) {
        return new DiningOrderBatchVO("BATCH", "S", "CHECK", "CART", 2, "QUOTE", status, "POSTPAY",
                LocalDate.of(2026, 12, 23), "ORDER", "SUBORDER", "CREATED", "TWD", 1200L, 0);
    }
}
