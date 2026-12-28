package ai.neargo.shop.beauty.scenario;

import static ai.neargo.shop.beauty.scenario.BeautyExecutionFixture.T0;
import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.beauty.booking.mapper.BaselineBookingMappers;
import ai.neargo.shop.beauty.booking.mapper.BookingMappers;
import ai.neargo.shop.beauty.booking.mapper.PreviousBookingMappers;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission;
import ai.neargo.shop.beauty.entity.BtyTradeBinding;
import ai.neargo.shop.beauty.mapper.BaselineBeautyMappers;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.common.config.ModuleDataSources;
import java.sql.Statement;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.apache.ibatis.executor.statement.StatementHandler;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.apache.ibatis.session.ResultHandler;
import org.apache.ibatis.session.SqlSessionFactory;
import org.springframework.context.ApplicationContext;

/** compare.sh 临时编译拆分前的 Mapper，与当前 Mapper 共用连接池、事务管理器和拦截器。 */
public class BeautyReadComparison {
    private static final String BASELINE = System.getProperty("beauty.read.baseline", "all");
    private static final boolean BOARD_ONLY = !BASELINE.equals("all");
    private static final List<String> RESOURCES = List.of("R1");

    private static void board(List<?> held, List<?> used, List<?> overdue) {
        assertThat(held).hasSize(400);
        assertThat(used).hasSize(400);
        assertThat(overdue).hasSize(40);
    }

    private static void paid(List<BtyServiceSubmission> rows, List<BtyTradeBinding> bindings, String guard) {
        assertThat(rows).hasSize(30).extracting(BtyServiceSubmission::getSubmissionNo)
                .doesNotHaveDuplicates().startsWith("351", "352").endsWith("380");
        assertThat(bindings).hasSize(100).allMatch(row -> guard.equals(row.getGuardNo()));
    }

    public static void main(String[] args) throws Exception {
        int n = Integer.parseInt(args[0]);
        String mode = args[1];
        boolean direct = mode.equals("direct");
        for (boolean booking : List.of(true, false)) {
            var fixture = new BeautyBatchReadIT();
            try {
                if (booking) fixture.seedBoard();
                else fixture.seedPaid();
                fixture.sql.execute("ANALYZE TABLE rsv_booking_unit, rsv_booking_segment, rsv_booking, rsv_resource,"
                        + " bty_appointment, bty_appointment_item, bty_work_order, bty_service_submission,"
                        + " bty_trade_binding, bty_service_task");
                fixture.runner().run(context -> {
                    if (booking) {
                        var oldUnits = context.getBean(BaselineBookingMappers.UnitMapper.class);
                        var oldSegments = context.getBean(BaselineBookingMappers.SegmentMapper.class);
                        var priorUnits = context.getBean(PreviousBookingMappers.UnitMapper.class);
                        var priorSegments = context.getBean(PreviousBookingMappers.SegmentMapper.class);
                        var units = context.getBean(BookingMappers.UnitMapper.class);
                        var segments = context.getBean(BookingMappers.SegmentMapper.class);
                        var now = T0.plusMinutes(1);
                        compare(context, "booking", mode, n, sku -> {
                            if (BASELINE.equals("prior")) {
                                var spans = priorUnits.selectBoardSpans("MAIN", "E", "S", RESOURCES, T0, T0.plusHours(1));
                                board(spans.held(), spans.used(), priorSegments.selectOverdueSpans(
                                        "MAIN", T0, T0.plusHours(1), 40));
                                assertThat(spans.held()).filteredOn(row -> row.skuNo() == null).hasSize(350);
                                assertThat(spans.used()).filteredOn(row -> sku.equals(row.skuNo())).hasSize(50);
                                return;
                            }
                            var held = oldUnits.selectHeldSpans("MAIN", "E", "S", RESOURCES, T0, T0.plusHours(1));
                            var used = oldSegments.selectUsedSpans("MAIN", "E", "S", RESOURCES,
                                    direct ? now : T0, direct ? now : T0.plusHours(1));
                            board(held, used, oldSegments.selectOverdueSpans("MAIN", T0, T0.plusHours(1), 40));
                            if (!direct) {
                                assertThat(held).filteredOn(row -> row.skuNo() == null).hasSize(350);
                                assertThat(used).filteredOn(row -> sku.equals(row.skuNo())).hasSize(50);
                            }
                        }, sku -> {
                            if (direct) {
                                board(units.selectHeldForOverrun("MAIN", "E", "S", Map.of("R1", "P1"), T0, T0.plusHours(1)),
                                        segments.selectRunning("MAIN", "E", "S", RESOURCES, now),
                                        segments.selectOverdueSpans("MAIN", T0, T0.plusHours(1), 40));
                            } else {
                                var spans = units.selectBoardSpans("MAIN", "E", "S", Map.of("R1", "P1"), T0, T0.plusHours(1));
                                board(spans.held(), spans.used(), segments.selectOverdueSpans("MAIN", T0, T0.plusHours(1), 40));
                                assertThat(spans.held()).filteredOn(row -> row.skuNo() == null).hasSize(350);
                                assertThat(spans.used()).filteredOn(row -> sku.equals(row.skuNo())).hasSize(50);
                            }
                        }, "SKU", sku -> fixture.sql.update("UPDATE bty_appointment_item SET sku_no=?", sku));
                    } else if (!direct) {
                        var oldOrders = context.getBean(BaselineBeautyMappers.ServiceSubmissionMapper.class);
                        var oldBindings = context.getBean(BaselineBeautyMappers.TradeBindingMapper.class);
                        var orders = context.getBean(BeautyMappers.ServiceSubmissionMapper.class);
                        var bindings = context.getBean(BeautyMappers.TradeBindingMapper.class);
                        compare(context, "paid", mode, n,
                                guard -> paid(oldOrders.selectPaidRecheckDue(T0, T0, T0, 30),
                                        oldBindings.selectCurrentForWorkOrder("E", "S", "W"), guard),
                                guard -> paid(orders.selectPaidRecheckDue(T0, T0, T0, 30),
                                        bindings.selectCurrentForWorkOrder("E", "S", "W"), guard),
                                "G", guard -> fixture.sql.update("UPDATE bty_trade_binding SET guard_no=?", guard));
                    }
                });
            } finally {
                fixture.clear();
            }
            if (direct || BOARD_ONLY) break;
        }
    }

    private static void concurrent(String name, int workers, int n, List<Consumer<String>> runs, String value) {
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(workers)) {
            for (int round = 0; round < (BOARD_ONLY ? 6 : 4); round++) {
                for (int j = 0; j < 2; j++) {
                    int k = (round + j) % 2;
                    long[] samples = new long[workers * n];
                    var start = new java.util.concurrent.CyclicBarrier(workers);
                    var jobs = new java.util.ArrayList<java.util.concurrent.Future<Long>>();
                    for (int worker = 0; worker < workers; worker++) {
                        int offset = worker * n;
                        jobs.add(pool.submit(() -> {
                            var run = runs.get(k);
                            for (int i = 0; i < (BOARD_ONLY ? 61 : 10); i++) run.accept(value);
                            start.await(30, java.util.concurrent.TimeUnit.SECONDS);
                            long begin = System.nanoTime();
                            for (int i = 0; i < n; i++) {
                                long t = System.nanoTime();
                                run.accept(value);
                                samples[offset + i] = System.nanoTime() - t;
                            }
                            return begin;
                        }));
                    }
                    long first = Long.MAX_VALUE;
                    for (var job : jobs) first = Math.min(first, job.get());
                    long duration = System.nanoTime() - first;
                    Arrays.sort(samples);
                    System.out.printf("parallel %s %d %d %s %d %.1f %.3f %.3f%n", name, workers,
                            round + 1, k == 0 ? "old" : "new", samples.length, samples.length * 1e9 / duration,
                            samples[samples.length / 2] / 1e6, samples[(int) Math.ceil(samples.length * .95) - 1] / 1e6);
                }
            }
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
    }

    private static void compare(ApplicationContext context, String name, String mode, int n, Consumer<String> old,
            Consumer<String> current, String initial, Consumer<String> change) {
        int workers = Integer.getInteger("beauty.read.workers", 1);
        if (workers > 1) {
            if (!mode.equals("paired") && !mode.equals("direct")) throw new IllegalArgumentException(mode);
            if (name.equals("booking")) concurrent(mode, workers, n, List.of(old, current), initial);
            return;
        }
        var trace = new Trace();
        context.getBean(ModuleDataSources.INDUSTRY_SQL_SESSION_FACTORY, SqlSessionFactory.class).getConfiguration()
                .addInterceptor(trace);
        var runs = mode.equals("original") ? List.of(old) : List.of(old, current);
        for (var run : runs) run.accept(initial);
        trace.explain = false;
        long[][] times = new long[runs.size()][n];
        int[] sql = new int[runs.size()];
        String value = initial;
        for (int i = BOARD_ONLY ? -101 : -5; i < n; i++) {
            if (mode.equals("mixed") && i >= 0 && i % 4 == 0) {
                value = initial + i;
                change.accept(value);
            }
            for (int j = 0; j < runs.size(); j++) {
                int k = Math.floorMod(i + j, runs.size());
                trace.count = 0;
                long start = System.nanoTime();
                runs.get(k).accept(value);
                long elapsed = System.nanoTime() - start;
                if (i >= 0) times[k][i] = elapsed;
                sql[k] = trace.count;
            }
        }
        for (int k = 0; k < runs.size(); k++) {
            Arrays.sort(times[k]);
            System.out.printf("perf %s %s %s n=%d SQL=%d p50=%.3fms p95=%.3fms%n", mode, name,
                    k == 0 ? "old" : "new", n, sql[k], times[k][n / 2] / 1e6, times[k][(int) (n * .95)] / 1e6);
        }
    }

    @Intercepts(@Signature(type = StatementHandler.class, method = "query", args = {Statement.class, ResultHandler.class}))
    static final class Trace implements Interceptor {
        int count;
        boolean explain = true;

        @Override
        public Object intercept(Invocation call) throws Throwable {
            count++;
            Object rows = call.proceed();
            if (explain) {
                var statement = (Statement) call.getArgs()[0];
                String raw = statement.toString();
                // CALL 的各条内部语句由独立数据库脚本检查。MySQL 不支持 EXPLAIN CALL。
                if (raw.contains("CALL bty_")) {
                    System.out.println("procedure " + raw.substring(raw.indexOf("CALL"), raw.indexOf('(', raw.indexOf("CALL"))));
                    return rows;
                }
                var connection = statement.getConnection();
                try (var analyze = connection.createStatement();
                        var rs = analyze.executeQuery("EXPLAIN ANALYZE " + raw.substring(raw.indexOf("SELECT")))) {
                    if (rs.next()) System.out.println(rs.getString(1));
                }
                try (var plan = connection.createStatement();
                        var rs = plan.executeQuery("EXPLAIN FORMAT=TRADITIONAL " + raw.substring(raw.indexOf("SELECT")))) {
                    System.out.print("plan " + connection.unwrap(com.mysql.cj.jdbc.JdbcConnection.class).getId());
                    while (rs.next()) System.out.printf(" %s/%s/%s/%s", rs.getString("table"), rs.getString("type"),
                            rs.getString("key"), rs.getString("rows"));
                    System.out.println();
                }
            }
            return rows;
        }
    }
}
