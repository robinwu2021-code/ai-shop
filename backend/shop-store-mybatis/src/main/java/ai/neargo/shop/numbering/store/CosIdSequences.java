package ai.neargo.shop.numbering.store;

import ai.neargo.shop.numbering.BizNumber;
import ai.neargo.shop.numbering.DocumentNumberFormatter;
import ai.neargo.shop.numbering.NumberPrefixRegistry;
import ai.neargo.shop.numbering.SequenceNumbers;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Predicate;
import javax.sql.DataSource;
import me.ahoo.cosid.observe.GeneratorListener;
import me.ahoo.cosid.segment.BatchPolicy;
import me.ahoo.cosid.segment.RangeStore;
import me.ahoo.cosid.segment.SegmentGenerator;
import me.ahoo.cosid.store.jdbc.JdbcStore;
import me.ahoo.cosid.store.jdbc.JdbcTables;
import me.ahoo.cosid.time.TimeSource;

/**
 * {@link SequenceNumbers} 的实现，引擎是 CosId（TDD-号码生成换CosId）。CosId 只给递增的原值，日期、
 * 回绕与格式由 {@link BizNumber} 定：它自己不回绕，也不支持「不按天计数却显示到日」。CosId 的类型不出这个类。
 *
 * <p>计数在 {@code sys_number_range}，键 {@code shop/<BizNumber#key>}，{@code next_value} 是<b>下一个</b>要发的值。
 *
 * <p><b>数据源要专用，归本类关闭</b>：领号常发生在业务事务里，与业务共用连接池时，池子被事务占满就谁也领不到号。
 */
public final class CosIdSequences implements SequenceNumbers, AutoCloseable {

    static final String TABLE = "sys_number_range";
    private static final String KEY_PREFIX = "shop/";
    private static final int MAX_PROBE = 3;
    private static final int MAX_OFFLINE = 1000;
    private static final Duration TIMEOUT = Duration.ofSeconds(3);

    private final DataSource dataSource;
    private final Clock clock;
    private final JdbcStore store;
    private final RangeStore ranges;
    private final ExecutorService refill = Executors.newVirtualThreadPerTaskExecutor();
    private final Map<BizNumber, SegmentGenerator> generators = new ConcurrentHashMap<>();

    /** @param clock 时区取业务时区，决定号码上的日期 */
    public CosIdSequences(DataSource dataSource, Clock clock) {
        this.dataSource = Objects.requireNonNull(dataSource);
        this.clock = Objects.requireNonNull(clock);
        for (var type : BizNumber.values()) type.step();   // 有前缀没登记成 SEQ6 就启动失败
        // 雪花算法的两张表用不到、也不建，表名留默认值
        var tables = new JdbcTables(TABLE, JdbcTables.DEFAULT.slot(), JdbcTables.DEFAULT.namespace());
        this.store = new JdbcStore(dataSource, JdbcStore.of(dataSource, TIMEOUT).dialect(), tables, TIMEOUT);
        this.ranges = store.ranges();
    }

    @Override
    public String next(BizNumber type, Predicate<String> taken) {
        var date = LocalDate.now(clock.withZone(type.zone(clock.getZone())));
        for (int i = 0; i < MAX_PROBE; i++) {
            String no = type.format(date, value(type));
            if (taken == null || !taken.test(no)) return no;
        }
        throw new IllegalStateException("号码连续 " + MAX_PROBE + " 次撞号：" + type + " 在 " + date + " 已回绕");
    }

    private long value(BizNumber type) {
        return type.step() == 1 ? reserveOne(type.key())
                : generators.computeIfAbsent(type, this::generator).generate();
    }

    /** 直接向数据库领一个，不经内存号段 */
    long reserveOne(String key) {
        return ranges.reserve(KEY_PREFIX + key, 1, 1).start();
    }

    @Override
    public Range allocate(String prefix, int size) {
        if (!NumberPrefixRegistry.get().require(prefix).offline()) throw new IllegalArgumentException("前缀不开放离线号段：" + prefix);
        if (size < 1 || size > MAX_OFFLINE) throw new IllegalArgumentException("号段大小须在 1.." + MAX_OFFLINE);
        var raw = ranges.reserve(KEY_PREFIX + prefix, size, 1);   // [start, end)
        long start = DocumentNumberFormatter.display(raw.start());
        long end = DocumentNumberFormatter.display(raw.end() - 1);
        // 不跨回绕点：跨了就截到 999999（后半段作废，计数器已前进，不会重发）
        return new Range(prefix, start, end < start ? DocumentNumberFormatter.SEQ6_MAX : end);
    }

    @Override
    public void close() throws Exception {
        generators.values().forEach(SegmentGenerator::close);
        refill.close();
        store.close();
        if (dataSource instanceof AutoCloseable pool) pool.close();
    }

    private SegmentGenerator generator(BizNumber type) {
        var policy = BatchPolicy.builder().step(type.step()).build();
        return new SegmentGenerator(type.key(), KEY_PREFIX + type.key(), ranges, policy, refill, TimeSource.SYSTEM, GeneratorListener.NOOP);
    }
}
