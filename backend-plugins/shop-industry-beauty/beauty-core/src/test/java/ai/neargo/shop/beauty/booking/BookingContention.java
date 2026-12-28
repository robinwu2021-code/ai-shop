package ai.neargo.shop.beauty.booking;

import static ai.neargo.shop.beauty.booking.BeautyBookingIT.S;
import static ai.neargo.shop.beauty.booking.BeautyBookingIT.at;
import static ai.neargo.shop.beauty.booking.BeautyBookingIT.local;
import static ai.neargo.shop.beauty.booking.BeautyBookingIT.room;
import static ai.neargo.shop.beauty.booking.BeautyBookingIT.src;
import static ai.neargo.shop.beauty.booking.BeautyBookingIT.staff;

import ai.neargo.shop.beauty.booking.BookingWriteComparison.Fixture;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.springframework.jdbc.core.JdbcTemplate;

/** 与 compare-writes.sh 共用两个独立测试库。每波固定同一资源、同一营业日，按提交结果对账。 */
final class BookingContention {
    private enum Load { ROOM, STAFF, MIX, QUEUE }

    private record Sample(String action, long begin, long end, boolean ok) {}

    static void compare(List<Fixture> versions, int rounds, int waves) throws Exception {
        if (rounds < 1 || waves < 1) {
            throw new IllegalArgumentException("positive rounds and waves required");
        }
        for (var f : versions) {
            f.jdbc().update("UPDATE rsv_resource SET capacity=8 WHERE resource_no='ROOM1'");
            f.jdbc().update("""
                    INSERT INTO rsv_personnel_skill(entity_no,skill_no,personnel_no,goods_no,valid_from,status)
                    WITH RECURSIVE seq(i) AS (SELECT 0 UNION ALL SELECT i+1 FROM seq WHERE i<959)
                    SELECT 'E',CONCAT('SKILL',i),CONCAT('P',1+i DIV 8),CONCAT('G',2+i MOD 8),'2026-01-01','VERIFIED'
                    FROM seq
                    """);
            f.jdbc().execute("ANALYZE TABLE rsv_personnel_skill");
        }
        try (var pool = Executors.newFixedThreadPool(8)) {
            int day = 0;
            for (var load : Load.values()) {
                for (int round = 0; round <= rounds; round++) {
                    int n = round == 0 ? 4 : waves;
                    for (int k = 0; k < 2; k++) {
                        run(versions.get((round + k) % 2), load, day, round, n, pool);
                    }
                    day += n;
                }
            }
        }
    }

    private static void run(Fixture f, Load load, int day, int round, int n, ExecutorService pool) throws Exception {
        var samples = new ArrayList<Sample>();
        long elapsed = 0;
        long waits = f.metric("Innodb_row_lock_waits");
        long waitMs = f.metric("Innodb_row_lock_time");
        long dead = f.metric("lock_deadlocks");
        long timeouts = f.metric("lock_timeouts");
        boolean queue = load == Load.QUEUE;
        for (int wave = 0; wave < (queue ? 1 : n); wave++) {
            int minute = (day + wave) * 1440 + 60;
            String prefix = "W" + (day + wave) + "X";
            f.clock().accept(at(minute + (load == Load.STAFF ? 480 : 0)));
            if (!queue) {
                seed(f.jdbc(), load, prefix, minute);
            }
            var barrier = new CyclicBarrier(8);
            var jobs = new ArrayList<Future<List<Sample>>>();
            for (int j = 0; j < 8; j++) {
                int worker = j;
                jobs.add(pool.submit(() -> {
                    var results = new ArrayList<Sample>();
                    int start = switch (load) {
                        case STAFF, MIX -> minute + worker * 60;
                        case ROOM -> minute;
                        case QUEUE -> minute + 60;
                    };
                    var plan = load == Load.ROOM ? room("ROOM1", start, start + 60) : staff(start, start + 60, "G1");
                    barrier.await(30, TimeUnit.SECONDS);
                    for (int i = 0; i < (queue ? n : 1); i++) {
                        String key = prefix + worker + (queue ? "X" + i : "");
                        results.add(execute(f, load, worker, key, plan, minute));
                    }
                    return results;
                }));
            }
            var batch = new ArrayList<Sample>();
            for (var job : jobs) {
                batch.addAll(job.get(60, TimeUnit.SECONDS));
            }
            elapsed += batch.stream().mapToLong(Sample::end).max().orElseThrow()
                    - batch.stream().mapToLong(Sample::begin).min().orElseThrow();
            samples.addAll(batch);
            check(batch.stream().filter(Sample::ok).count() == (load == Load.STAFF || queue ? 1 : 8), prefix);
            verify(f, load, prefix, minute);
        }
        long deadlocks = f.metric("lock_deadlocks") - dead;
        long failures = f.metric("lock_timeouts") - timeouts;
        System.out.printf("locks %s 8 %d %s %d %d %d %d%n", load, round, f.label(),
                f.metric("Innodb_row_lock_waits") - waits, f.metric("Innodb_row_lock_time") - waitMs,
                deadlocks, failures);
        check(deadlocks == 0 && failures == 0, load.name());
        report(f, load.name(), round, samples, elapsed);
        for (var action : samples.stream().map(Sample::action).distinct().toList()) {
            report(f, load + "-" + action, round, samples.stream().filter(s -> s.action().equals(action)).toList(),
                    elapsed);
        }
    }

    private static Sample execute(Fixture f, Load load, int worker, String key, String plan, int minute) {
        if (load == Load.MIX && worker >= 4) {
            long t = System.nanoTime();
            var slots = f.engine().capacity(S, Set.of("STAFF1"), at(minute), at(minute + 240), null);
            long end = System.nanoTime();
            check(slots.size() == 48, key);
            for (int i = 0; i < slots.size(); i++) {
                int expected = i < 12 ? 1 : slots.get(i / 12 * 12).used();
                check(expected >= 0 && expected <= 1 && slots.get(i).used() == expected, key);
            }
            return new Sample("read", t, end, true);
        }
        boolean reserve = load == Load.QUEUE || load == Load.MIX && worker > 0;
        var source = src(key);
        long t = System.nanoTime();
        var result = f.tx().execute(status -> reserve ? f.engine().reserve(S, source, key, plan)
                : f.engine().start(S, source, new BeautyBooking.Target(key, 2), plan, "L1"));
        long end = System.nanoTime();
        if (!result.succeeded()) {
            check("CAPACITY_UNAVAILABLE".equals(result.rejection()), key + result);
            return new Sample("denied", t, end, false);
        }
        check(result.hold().version() == (reserve ? 1 : 3), key);
        return new Sample(reserve ? "reserve" : "start", t, end, true);
    }

    // 只预置已确认单，开工走完整服务事务。房间同一小时八份，技师八个不同小时的客人同时迟到。
    private static void seed(JdbcTemplate sql, Load load, String prefix, int minute) {
        int appointments = load == Load.MIX ? 1 : 8;
        int capacity = load == Load.ROOM ? 8 : 1;
        String resource = load == Load.ROOM ? "ROOM1" : "STAFF1";
        sql.update("""
                INSERT INTO rsv_booking(entity_no,store_no,hold_no,source_type,source_no,is_current,status,version)
                WITH RECURSIVE seq(i) AS (SELECT 0 UNION ALL SELECT i+1 FROM seq WHERE i+1<?)
                SELECT 'E','S',CONCAT(?,i),'APPOINTMENT',CONCAT(?,i),1,'CONFIRMED',2 FROM seq
                """, appointments, prefix, prefix);
        sql.update("""
                INSERT INTO rsv_resource_bucket(entity_no,store_no,resource_no,bucket_no,start_at,end_at,unit,
                    status,capacity,confirmed_qty,version)
                WITH RECURSIVE seq(i) AS (SELECT 0 UNION ALL SELECT i+1 FROM seq WHERE i+1<?)
                SELECT 'E',?,?,CONCAT(?,'B',i),? + INTERVAL (i*5) MINUTE,? + INTERVAL (i*5+5) MINUTE,
                    'SLOT','OPEN',?,?,2 FROM seq
                """, appointments * 12 / capacity, capacity == 1 ? null : "S", resource, prefix, local(minute),
                local(minute), capacity, capacity);
        sql.update("""
                INSERT INTO rsv_booking_unit(entity_no,store_no,hold_no,resource_no,bucket_no,unit_no,start_at,end_at,
                    qty,status,source_line_ref,version)
                WITH RECURSIVE seq(i) AS (SELECT 0 UNION ALL SELECT i+1 FROM seq WHERE i+1<?)
                SELECT 'E','S',CONCAT(?,i DIV 12),?,CONCAT(?,'B',i MOD ?),CONCAT(?,'U',i),
                    ? + INTERVAL ((i MOD ?)*5) MINUTE,? + INTERVAL ((i MOD ?)*5+5) MINUTE,1,'CONFIRMED','L1:R:0',1
                FROM seq
                """, appointments * 12, prefix, resource, prefix, appointments * 12 / capacity, prefix, local(minute),
                appointments * 12 / capacity, local(minute), appointments * 12 / capacity);
    }

    private static void verify(Fixture f, Load load, String prefix, int minute) {
        int started = load == Load.ROOM ? 8 : load == Load.QUEUE ? 0 : 1;
        int held = load == Load.MIX ? 3 : load == Load.QUEUE ? 1 : 0;
        int pending = load == Load.STAFF ? 7 : 0;
        String like = " LIKE '" + prefix + "%'";
        check(f.count("rsv_booking WHERE hold_no" + like) == started + held + pending, prefix);
        check(f.count("rsv_booking WHERE status='IN_USE' AND version=3 AND hold_no" + like) == started, prefix);
        check(f.count("rsv_booking WHERE status='HELD' AND version=1 AND hold_no" + like) == held, prefix);
        check(f.count("rsv_booking WHERE status='CONFIRMED' AND version=2 AND hold_no" + like) == pending, prefix);
        check(f.count("rsv_booking_unit WHERE status='HELD' AND version=0 AND hold_no" + like) == held * 12, prefix);
        check(f.count("rsv_booking_unit WHERE status='CONFIRMED' AND version=1 AND hold_no" + like)
                == pending * 12, prefix);
        check(f.count("rsv_booking_unit WHERE status='CONSUMED' AND consumed_at IS NOT NULL AND version=2 AND hold_no"
                + like) == started * 12, prefix);
        check(f.count("rsv_booking_segment WHERE source_appointment_no=occupation_no AND actual_end_at IS NULL "
                + "AND occupation_no" + like) == started, prefix);
        int errors = f.jdbc().queryForObject("""
                SELECT COUNT(*) FROM (
                  SELECT b.id,b.held_qty,b.confirmed_qty,b.capacity
                  FROM rsv_resource_bucket b LEFT JOIN rsv_booking_unit u
                    ON u.tenant_no=b.tenant_no AND u.entity_no=b.entity_no AND u.bucket_no=b.bucket_no
                  WHERE b.start_at>=? AND b.start_at<? GROUP BY b.id
                  HAVING b.held_qty<>SUM(IF(u.status='HELD',u.qty,0))
                      OR b.confirmed_qty<>SUM(IF(u.status='CONFIRMED',u.qty,0))
                      OR b.held_qty+b.confirmed_qty>b.capacity
                ) mismatch
                """, Integer.class, local(minute), local(minute + 480));
        check(errors == 0, prefix);
        // 在下一模拟营业日前关段。计时排除夹具准备、核对和关段。
        f.jdbc().update("UPDATE rsv_booking_segment SET actual_end_at=expected_end_at WHERE occupation_no LIKE ?",
                prefix + "%");
    }

    private static void report(Fixture f, String name, int round, List<Sample> samples, long span) {
        var times = samples.stream().mapToLong(s -> s.end() - s.begin()).sorted().toArray();
        int size = times.length;
        System.out.printf("parallel %s 8 %d %s %d %.1f %.3f %.3f%n", name, round, f.label(), size, size * 1e9 / span,
                times[size / 2] / 1e6, times[(int) Math.ceil(size * .95) - 1] / 1e6);
    }

    private static void check(boolean ok, String key) {
        if (!ok) {
            throw new AssertionError(key);
        }
    }
}
