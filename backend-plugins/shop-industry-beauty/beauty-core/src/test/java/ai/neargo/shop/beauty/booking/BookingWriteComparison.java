package ai.neargo.shop.beauty.booking;

import static ai.neargo.shop.beauty.booking.BeautyBookingIT.*;

import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** compare-writes.sh 用两份独立夹具轮换同一条流程，不把建资源和对账算进延迟。 */
class BookingWriteComparison {
    static final ThreadLocal<Long> BORROW = new ThreadLocal<>();

    static HikariDataSource pool(DataSource raw, boolean baseline) {
        var pool = new HikariDataSource() {
            @Override
            public Connection getConnection() throws SQLException {
                long begin = System.nanoTime();
                var connection = super.getConnection();
                BORROW.set(System.nanoTime() - begin);
                return connection;
            }
        };
        pool.setDataSource(raw);
        pool.setMaximumPoolSize(Integer.getInteger(baseline ? "beauty.pool.old" : "beauty.pool.new", 8));
        pool.setMinimumIdle(0);
        System.out.printf("connections %s %d%n", baseline ? "old" : "new", pool.getMaximumPoolSize());
        return pool;
    }

    record Fixture(String label, BeautyBooking engine, JdbcTemplate jdbc, TransactionTemplate tx,
                   Consumer<Instant> clock) {
        long count(String where) {
            return jdbc.queryForObject("SELECT COUNT(*) FROM " + where, Long.class);
        }

        long metric(String name) {
            if (name.equals("lock_deadlocks") || name.equals("lock_timeouts")) {
                return jdbc.queryForObject("""
                        SELECT count FROM information_schema.innodb_metrics
                        WHERE name=? AND status='enabled'
                        """, Long.class, name);
            }
            return Long.parseLong(jdbc.queryForMap("SHOW GLOBAL STATUS LIKE '" + name + "'").get("Value").toString());
        }

        void seed(String prefix, int size) {
            for (int k = 0; k < size; k++) {
                String key = prefix + k;
                jdbc.update("""
                        INSERT INTO rsv_resource(tenant_no,entity_no,resource_no,store_no,resource_type,name,capacity,status)
                        VALUES('MAIN','E',?,'S','ROOM',?,1,'ACTIVE')
                        """, key, key);
                jdbc.update("""
                        INSERT INTO rsv_schedule_rule(tenant_no,entity_no,rule_no,rule_type,resource_no,store_no,timezone,
                          weekday_mask,start_minute,end_minute,end_day_offset,valid_from,status)
                        VALUES('MAIN','E',?,'WEEKLY',?,'S','UTC',127,0,0,1,'2026-01-01','ACTIVE')
                        """, key, key);
            }
        }

        void measure(String op, String prefix, int workers, int round, int loops, ExecutorService pool)
                throws Exception {
            int size = workers * loops;
            clock.accept(op.equals("end") ? at(650) : op.equals("start") ? at(610) : NOW);
            long waits = metric("Innodb_row_lock_waits");
            long locks = metric("Innodb_row_lock_time");
            long dead = metric("lock_deadlocks");
            long timeouts = metric("lock_timeouts");
            var times = new long[size];
            var borrows = new long[size];
            var jobs = new ArrayList<Future<?>>();
            var barrier = new CyclicBarrier(workers);
            long[] begin = new long[workers];
            for (int j = 0; j < workers; j++) {
                int worker = j;
                jobs.add(pool.submit(() -> {
                    barrier.await(30, TimeUnit.SECONDS);
                    begin[worker] = System.nanoTime();
                    for (int k = worker * loops; k < (worker + 1) * loops; k++) {
                        String key = prefix + k;
                        var plan = room(key, 600, 660);
                        var source = src(key);
                        BORROW.remove();
                        long t = System.nanoTime();
                        var outcome = tx.execute(status -> switch (op) {
                            case "reserve" -> engine.reserve(S, source, key, plan);
                            case "confirm" -> engine.confirm(S, source, new BeautyBooking.Target(key, 1), plan);
                            case "end" -> engine.end(S, source, new BeautyBooking.Target(key, 3), plan, "L1");
                            default -> engine.start(S, source, new BeautyBooking.Target(key, 2), plan, "L1");
                        });
                        times[k] = System.nanoTime() - t;
                        borrows[k] = BORROW.get();
                        if (!outcome.succeeded() || outcome.hold().version() !=
                                (op.equals("reserve") ? 1 : op.equals("confirm") ? 2 : 3)) {
                            throw new AssertionError(outcome);
                        }
                    }
                    return null;
                }));
            }
            for (var job : jobs) job.get();
            long span = System.nanoTime() - Arrays.stream(begin).min().getAsLong();
            System.out.printf("locks %s %d %d %s %d %d %d %d%n", op, workers, round, label,
                    metric("Innodb_row_lock_waits") - waits, metric("Innodb_row_lock_time") - locks,
                    metric("lock_deadlocks") - dead, metric("lock_timeouts") - timeouts);
            // 按请求扣除借连接耗时后再求分位数，不能直接相减两个 P95。
            long[] work = new long[size];
            for (int k = 0; k < size; k++) work[k] = times[k] - borrows[k];
            Arrays.sort(work);
            System.out.printf("work %s %d %d %s %.4f %.4f%n", op, workers, round, label,
                    work[size / 2] / 1e6, work[(int) Math.ceil(size * .95) - 1] / 1e6);
            Arrays.sort(borrows);
            System.out.printf("borrow %s %d %d %s %.4f %.4f%n", op, workers, round, label,
                    borrows[size / 2] / 1e6, borrows[(int) Math.ceil(size * .95) - 1] / 1e6);
            Arrays.sort(times);
            System.out.printf("parallel %s %d %d %s %d %.1f %.3f %.3f%n", op, workers, round, label,
                    size, size * 1e9 / span, times[size / 2] / 1e6, times[(int) Math.ceil(size * .95) - 1] / 1e6);
        }

        void verify(String prefix, int size) {
            String like = " LIKE '" + prefix + "%'";
            if (count("rsv_booking_unit WHERE status='CONSUMED' AND consumed_at IS NOT NULL AND version=2"
                    + " AND resource_no=hold_no AND qty=1 AND hold_no"
                    + like) != size * 12
                    || count("rsv_resource_bucket WHERE held_qty=0 AND confirmed_qty=0 AND version=3 AND resource_no"
                    + like) != size * 12
                    || count("rsv_booking_segment WHERE actual_end_at IS NULL AND source_appointment_no=occupation_no "
                    + "AND occupation_no" + like) != size
                    || count("rsv_booking WHERE version=3 AND status='IN_USE' AND hold_no" + like) != size) {
                throw new AssertionError(prefix);
            }
            System.out.println("verified " + prefix + " " + label);
        }
    }

    // paired 每个动作都紧邻对照，两边共用线程池。其他模式保留逐版本跑完三步的顺序。
    private static void run(List<Fixture> batch, int workers, int round, int loops, boolean close) throws Exception {
        String prefix = "A" + workers + "X" + round + "X";
        for (var subject : batch) subject.seed(prefix, workers * loops);
        try (var pool = Executors.newFixedThreadPool(workers)) {
            for (String op : List.of("reserve", "confirm", "start")) {
                for (var subject : batch) subject.measure(op, prefix, workers, round, loops, pool);
            }
            for (var subject : batch) subject.verify(prefix, workers * loops);
            if (close) {
                for (var subject : batch) subject.measure("end", prefix, workers, round, loops, pool);
                for (var subject : batch) {
                    if (subject.count("rsv_booking_segment WHERE actual_end_at IS NOT NULL"
                            + " AND source_appointment_no IS NULL AND resource_personnel_no IS NULL"
                            + " AND occupation_no LIKE '" + prefix + "%'") != workers * loops) {
                        throw new AssertionError(prefix);
                    }
                }
            }
        }
    }

    static void compare(String[] args, List<Fixture> subjects) throws Exception {
        if (List.of("hot", "control", "paired", "paired-end").contains(args[2])) {
            // 与 AppointmentPersistence.writes 相同。独立容量读由引擎开可重复读事务。
            subjects.forEach(f -> f.tx().setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED));
        }
        if (args[2].equals("hot")) {
            BookingContention.compare(subjects, Integer.parseInt(args[0]), Integer.parseInt(args[1]));
            return;
        }
        for (int workers : List.of(4, 8)) {
            for (int round = 0; round <= Integer.parseInt(args[0]); round++) {
                int loops = round == 0 ? 6 : Integer.parseInt(args[1]);
                var order = round % 2 == 0 ? subjects : subjects.reversed();
                if (args[2].equals("paired") || args[2].equals("paired-end")) {
                    run(order, workers, round, loops, args[2].equals("paired-end"));
                } else {
                    for (var subject : order) run(List.of(subject), workers, round, loops, false);
                }
            }
        }
    }
}
