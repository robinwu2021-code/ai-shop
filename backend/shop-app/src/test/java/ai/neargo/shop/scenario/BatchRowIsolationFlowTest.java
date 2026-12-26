package ai.neargo.shop.scenario;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.job.api.JobResult;
import ai.neargo.job.api.JobStatus;
import ai.neargo.shop.fulfillment.entity.FulShipment;
import ai.neargo.shop.fulfillment.entity.FulShipmentTrace;
import ai.neargo.shop.fulfillment.job.LogisticsTracePollingJob;
import ai.neargo.shop.fulfillment.mapper.FulfillmentMappers.ShipmentMapper;
import ai.neargo.shop.fulfillment.mapper.FulfillmentMappers.ShipmentTraceMapper;
import ai.neargo.shop.fulfillment.service.LogisticsService;
import ai.neargo.shop.job.RecoveryBatch;
import ai.neargo.shop.promotion.entity.MktGroupBuy;
import ai.neargo.shop.promotion.entity.PmtPeriod;
import ai.neargo.shop.promotion.job.GroupExpireJob;
import ai.neargo.shop.promotion.job.PeriodCutoffJob;
import ai.neargo.shop.promotion.mapper.GroupBuyMappers.GroupBuyMapper;
import ai.neargo.shop.promotion.mapper.PromotionMappers.PeriodMapper;
import ai.neargo.shop.promotion.service.GroupSettleService;
import ai.neargo.shop.promotion.service.PeriodService;
import ai.neargo.shop.spi.logistics.LogisticsTracePort;
import ai.neargo.shop.spi.logistics.TraceResult;
import ai.neargo.shop.spi.logistics.TraceResult.TraceNode;
import ai.neargo.shop.spi.logistics.TraceStatus;
import ai.neargo.shop.spi.trade.GroupOrderPort;
import ai.neargo.shop.spi.trade.PeriodOrderPort;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;

/**
 * 拼团到期、集单截单 / 取消、物流轨迹三个批处理：坏一条，其余照常，任务报失败并写明几条，下一轮还能再试。
 *
 * <p>只看任务结果与库里的行，不看内部返回值。
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:batch-row-isolation;"
        + "MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1")
@ActiveProfiles("test")
@DisplayName("批处理：坏一条不拖住整批")
class BatchRowIsolationFlowTest {

    @Autowired private GroupSettleService groups;
    @Autowired private PeriodService periods;
    @Autowired private LogisticsService logistics;
    @Autowired private GroupBuyMapper groupMapper;
    @Autowired private PeriodMapper periodMapper;
    @Autowired private ShipmentMapper shipmentMapper;
    @Autowired private ShipmentTraceMapper traceMapper;
    @Autowired private JdbcTemplate jdbc;
    @MockitoSpyBean private GroupOrderPort groupOrders;
    @MockitoSpyBean private PeriodOrderPort periodOrders;
    @MockitoBean private LogisticsTracePort carrier;

    @AfterEach
    void clean() {
        reset(groupOrders, periodOrders, carrier);
        jdbc.update("delete from pmt_group where group_no like 'ISO-%'");
        jdbc.update("delete from cmt_period where period_no like 'ISO-%'");
        jdbc.update("delete from lgs_waybill where shipment_no like 'ISO-%'");
        jdbc.update("delete from lgs_waybill_node where shipment_no like 'ISO-%'");
    }

    private static LocalDateTime utc() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }

    /** 整轮抛出去也算一种结果：改之前就是这样 */
    private static String outcome(java.util.function.Supplier<JobResult> job) {
        try {
            JobResult r = job.get();
            return r.status() + " " + r.detail();
        } catch (RuntimeException e) {
            return "整轮抛出 " + e.getMessage();
        }
    }

    // ---------------------------------------------------------------- 拼团

    private String expireGroups() {
        return outcome(() -> new GroupExpireJob(groups).run(null));
    }

    private void group(String no) {
        MktGroupBuy g = new MktGroupBuy();
        g.setGroupNo(no);
        g.setInitiatorUserNo("U-ISO");
        g.setGoodsNo("G-ISO");
        g.setSkuNo("S-ISO");
        g.setEntityNo("M0001");
        g.setTitle("隔离");
        g.setGroupPriceAmount(100L);
        g.setOriginPriceAmount(200L);
        g.setMinCount(3);
        g.setJoinedCount(1);
        g.setStatus(MktGroupBuy.OPEN);
        g.setEndAt(utc().minusMinutes(5));
        DataScopeContext.executeWithoutScope(() -> groupMapper.insert(g));
    }

    private List<String> groupStatuses() {
        return jdbc.queryForList("select status from pmt_group where group_no like 'ISO-%' order by group_no", String.class);
    }

    @Test
    @DisplayName("★★★ 一个团退款抛异常：三个团都置失败，其余两个照退；补扫接得住这个团，修好后任务恢复成功")
    void groupRefundFailureDoesNotStopTheRest() {
        for (String no : List.of("ISO-1", "ISO-2", "ISO-3")) group(no);
        doThrow(new IllegalStateException("退不动")).when(groupOrders).refundAll(eq("ISO-2"), any());

        assertThat(expireGroups()).isEqualTo("FAILED 3 个团到期未成团，已置失败；1 个团没处理完，下一轮再试");
        assertThat(groupStatuses()).containsOnly(MktGroupBuy.FAILED);
        verify(groupOrders, org.mockito.Mockito.atLeastOnce()).refundAll(eq("ISO-1"), any());
        verify(groupOrders, org.mockito.Mockito.atLeastOnce()).refundAll(eq("ISO-3"), any());

        // 团已经不是 OPEN，只能靠补扫再碰到它
        clearInvocations(groupOrders);
        assertThat(expireGroups()).isEqualTo("FAILED 1 个团没处理完，下一轮再试");
        verify(groupOrders).refundAll(eq("ISO-2"), any());

        reset(groupOrders);
        assertThat(expireGroups()).isEqualTo("SUCCESS null");
        verify(groupOrders).refundAll(eq("ISO-2"), any());
    }

    @Test
    @DisplayName("★★★ 退款在里面被接住、只报了失败张数：任务同样报失败")
    void swallowedRefundFailureIsStillReported() {
        group("ISO-1");
        org.mockito.Mockito.doReturn(new RecoveryBatch.Tally(1, 0, 1)).when(groupOrders).refundAll(eq("ISO-1"), any());

        assertThat(expireGroups()).isEqualTo("FAILED 1 个团到期未成团，已置失败；1 个团没处理完，下一轮再试");
    }

    // ---------------------------------------------------------------- 集单

    private String cutPeriods() {
        return outcome(() -> new PeriodCutoffJob(periods).run(null));
    }

    private void period(String no, String status, LocalDateTime cutoffAt, LocalDateTime deadline) {
        PmtPeriod p = new PmtPeriod();
        p.setPeriodNo(no);
        p.setActivityNo("ACT-" + no);
        p.setEntityNo("M0001");
        p.setPeriodDate("2026-12-01");
        p.setPickupDate("2026-12-02");
        p.setCutoffAt(cutoffAt);
        p.setStatus(status);
        p.setDecideDeadline(deadline);
        DataScopeContext.executeWithoutScope(() -> periodMapper.insert(p));
    }

    private List<String> periodStatuses() {
        return jdbc.queryForList("select status from cmt_period where period_no like 'ISO-%' order by period_no", String.class);
    }

    @Test
    @DisplayName("★★★ 一期截单失败：其余照截，超时取消照做；这一期留在收单中，修好后下一轮截掉")
    void periodCutoffFailureDoesNotStopTheRest() {
        for (String no : List.of("ISO-1", "ISO-2", "ISO-3")) period(no, PmtPeriod.OPEN, utc().minusMinutes(5), null);
        period("ISO-4", PmtPeriod.SHORT, utc().minusHours(20), utc().minusMinutes(5));
        doThrow(new IllegalStateException("读不到")).when(periodOrders).lines(List.of("ISO-2"));

        assertThat(cutPeriods()).isEqualTo("FAILED 截单 2 期，发起退款 0 张；1 期没处理完，下一轮再试");
        assertThat(periodStatuses()).containsExactly(PmtPeriod.CONFIRMED, PmtPeriod.OPEN, PmtPeriod.CONFIRMED,
                PmtPeriod.CANCELLED);

        reset(periodOrders);
        assertThat(cutPeriods()).isEqualTo("SUCCESS 截单 1 期，发起退款 0 张");
        assertThat(periodStatuses().get(1)).isEqualTo(PmtPeriod.CONFIRMED);
    }

    @Test
    @DisplayName("★★★ 一期取消后退款失败：其余照退；截单已过 3 天的期，补扫也接得住")
    void periodRefundFailureIsSweptEvenWhenTheCutoffIsOld() {
        for (String no : List.of("ISO-1", "ISO-2", "ISO-3")) {
            period(no, PmtPeriod.SHORT, utc().minusDays(5), utc().minusMinutes(5));
        }
        doThrow(new IllegalStateException("退不动")).when(periodOrders).refundAll(eq("ISO-2"), any());

        assertThat(cutPeriods()).isEqualTo("FAILED 截单 0 期，发起退款 0 张；1 期没处理完，下一轮再试");
        assertThat(periodStatuses()).containsOnly(PmtPeriod.CANCELLED);
        verify(periodOrders, org.mockito.Mockito.atLeastOnce()).refundAll(eq("ISO-3"), any());

        reset(periodOrders);
        assertThat(cutPeriods()).isEqualTo("SUCCESS null");
        verify(periodOrders).refundAll(eq("ISO-2"), any());
    }

    // ---------------------------------------------------------------- 物流轨迹

    private String pollTraces(int limit) {
        return outcome(() -> new LogisticsTracePollingJob(logistics, null, limit).run(null));
    }

    /** @param age 越大越久没刷，越先轮到 */
    private void shipment(String no, int age) {
        FulShipment s = new FulShipment();
        s.setShipmentNo(no);
        s.setSubOrderNo("SUB-" + no);
        s.setCarrier("YTO");
        s.setWaybillNo("WB-" + no);
        s.setStatus(FulShipment.CREATED);
        DataScopeContext.executeWithoutScope(() -> shipmentMapper.insert(s));
        jdbc.update("update lgs_waybill set updated_at = ? where shipment_no = ?", LocalDateTime.now().minusDays(age), no);
    }

    private FulShipment row(String no) {
        return DataScopeContext.executeWithoutScope(() -> shipmentMapper.selectOne(
                Wrappers.<FulShipment>lambdaQuery().eq(FulShipment::getShipmentNo, no)));
    }

    private long nodes(String no) {
        return DataScopeContext.executeWithoutScope(() -> traceMapper.selectCount(
                Wrappers.<FulShipmentTrace>lambdaQuery().eq(FulShipmentTrace::getShipmentNo, no)));
    }

    /** 承运商按运单号答；返回问过哪些，顺带断言外呼时没有开着事务 */
    private List<String> carrierAnswers(Function<String, Optional<TraceResult>> answer) {
        List<String> asked = new ArrayList<>();
        doAnswer(call -> {
            String waybill = call.getArgument(2);
            asked.add(waybill + (TransactionSynchronizationManager.isActualTransactionActive() ? "（在事务里）" : ""));
            return answer.apply(waybill);
        }).when(carrier).trace(any(), any(), any(), any());
        return asked;
    }

    private static Optional<TraceResult> onTheWay(String waybill, String... texts) {
        List<TraceNode> nodes = new ArrayList<>();
        for (String t : texts) nodes.add(new TraceNode(1000L + nodes.size(), TraceStatus.IN_TRANSIT, t, "武汉市"));
        return Optional.of(new TraceResult(waybill, "YTO", TraceStatus.IN_TRANSIT, "yto", nodes));
    }

    private void nextRoundIsDue() {
        jdbc.update("update lgs_waybill set trace_queried_at = trace_queried_at - 3600000 where shipment_no like 'ISO-%'");
    }

    @Test
    @DisplayName("★★★ 一单落库失败：只回滚它自己，前后的单都留下；半小时内不再查它，到点再试")
    void traceWriteFailureRollsBackOnlyThatShipment() {
        shipment("ISO-1", 3);
        shipment("ISO-2", 2);
        shipment("ISO-3", 1);
        List<String> asked = carrierAnswers(w -> w.equals("WB-ISO-2")
                ? onTheWay(w, "已揽收", "长".repeat(5000)) : onTheWay(w, "运输中"));

        assertThat(pollTraces(300)).isEqualTo(
                "FAILED 扫到在途 3 单：查到轨迹 3，新增节点 2 单，推进状态 2（其中签收 0）；1 单没处理完，下一轮再试");
        assertThat(asked).as("外部查询不放在事务里").containsExactly("WB-ISO-1", "WB-ISO-2", "WB-ISO-3");
        assertThat(row("ISO-1").getStatus()).isEqualTo(FulShipment.IN_TRANSIT);
        assertThat(row("ISO-3").getStatus()).isEqualTo(FulShipment.IN_TRANSIT);
        assertThat(row("ISO-2").getStatus()).isEqualTo(FulShipment.CREATED);
        assertThat(List.of(nodes("ISO-1"), nodes("ISO-2"), nodes("ISO-3"))).containsExactly(1L, 0L, 1L);

        asked.clear();
        pollTraces(300);
        assertThat(asked).as("查过一次就按单计了费，间隔内不许再查").isEmpty();

        nextRoundIsDue();
        carrierAnswers(w -> onTheWay(w, "已揽收"));
        assertThat(pollTraces(300)).startsWith("SUCCESS 扫到在途 3 单：查到轨迹 3，新增节点 3 单，推进状态 1");
        assertThat(row("ISO-2").getStatus()).isEqualTo(FulShipment.IN_TRANSIT);
    }

    @Test
    @DisplayName("★★★ 查询抛异常、查不到：都只算自己的，都排到队尾，不占住后面的单")
    void failedQueriesGoToTheBackOfTheQueue() {
        shipment("ISO-1", 9);
        shipment("ISO-2", 8);
        shipment("ISO-3", 7);
        List<String> asked = carrierAnswers(w -> switch (w) {
            case "WB-ISO-1" -> throw new IllegalStateException("超时");
            case "WB-ISO-2" -> Optional.empty();
            default -> onTheWay(w, "运输中");
        });

        String first = pollTraces(1);
        pollTraces(1);
        pollTraces(1);

        assertThat(asked).containsExactly("WB-ISO-1", "WB-ISO-2", "WB-ISO-3");
        assertThat(first).startsWith("FAILED 扫到在途 1 单：查到轨迹 0").contains("1 单没处理完，下一轮再试");
        assertThat(row("ISO-1").getStatus()).isEqualTo(FulShipment.CREATED);
        assertThat(row("ISO-2").getStatus()).as("查不到不编造推进").isEqualTo(FulShipment.CREATED);
        assertThat(row("ISO-3").getStatus()).isEqualTo(FulShipment.IN_TRANSIT);
    }
}
