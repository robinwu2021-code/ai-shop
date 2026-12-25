package ai.neargo.shop.numbering.store;

import ai.neargo.shop.numbering.DocumentNumberFormatter;
import ai.neargo.shop.numbering.NumberPrefixRegistry;
import ai.neargo.shop.numbering.SequenceNumbers;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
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
 * {@link SequenceNumbers} 的实现，引擎是 CosId（TDD-号码生成换CosId）。CosId 只给递增的原值，前缀校验、业务日期与
 * 6 位回绕在这里做：它自己不回绕，也不支持「不按天计数却显示到日」。CosId 的类型不出这个类。
 *
 * <p>计数在 {@code sys_number_range}，键 {@code shop/<前缀或名字>}，{@code next_value} 是<b>下一个</b>要发的值。
 *
 * <p><b>数据源要专用，归本类关闭</b>：领号常发生在业务事务里，与业务共用连接池时，池子被事务占满就谁也领不到号。
 */
public final class CosIdSequences implements SequenceNumbers, AutoCloseable {

    /** 本系统经本工具发号的前缀；构造时检查都登记为 SEQ6，不是就启动失败 */
    public static final List<String> ISSUED = List.of("OD", "OS", "TPA", "TRA", "MGA", "L", "SH", "DE", "CM", "EX");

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
    private final Map<String, SegmentGenerator> generators = new ConcurrentHashMap<>();

    /** @param clock 时区取业务时区，决定号码上的日期 */
    public CosIdSequences(DataSource dataSource, Clock clock) {
        this.dataSource = Objects.requireNonNull(dataSource);
        this.clock = Objects.requireNonNull(clock);
        NumberPrefixRegistry.get().requireSequenced(ISSUED);
        // 雪花算法的两张表用不到、也不建，表名留默认值
        var tables = new JdbcTables(TABLE, JdbcTables.DEFAULT.slot(), JdbcTables.DEFAULT.namespace());
        this.store = new JdbcStore(dataSource, JdbcStore.of(dataSource, TIMEOUT).dialect(), tables, TIMEOUT);
        this.ranges = store.ranges();
    }

    @Override
    public String next(String prefix, Predicate<String> taken) {
        return next(prefix, LocalDate.now(clock), taken);
    }

    /** 指定出号日（单据号服务按业务时间取日期时用） */
    String next(String prefix, LocalDate date, Predicate<String> taken) {
        var generator = generators.computeIfAbsent(sequenced(prefix).prefix(), this::generator);
        for (int i = 0; i < MAX_PROBE; i++) {
            String no = DocumentNumberFormatter.formatSeq6(prefix, date, generator.generate());
            if (taken == null || !taken.test(no)) return no;
        }
        throw new IllegalStateException("号码连续 " + MAX_PROBE + " 次撞号：" + prefix + " 在 " + date + " 已回绕");
    }

    @Override
    public Range allocate(String prefix, int size) {
        if (!sequenced(prefix).offline()) throw new IllegalArgumentException("前缀不开放离线号段：" + prefix);
        if (size < 1 || size > MAX_OFFLINE) throw new IllegalArgumentException("号段大小须在 1.." + MAX_OFFLINE);
        var raw = ranges.reserve(KEY_PREFIX + prefix, size, 1);   // [start, end)
        long start = DocumentNumberFormatter.display(raw.start());
        long end = DocumentNumberFormatter.display(raw.end() - 1);
        // 不跨回绕点：跨了就截到 999999（后半段作废，计数器已前进，不会重发）
        return new Range(prefix, start, end < start ? DocumentNumberFormatter.SEQ6_MAX : end);
    }

    @Override
    public long nextValue(String name) {
        return ranges.reserve(KEY_PREFIX + name, 1, 1).start();
    }

    @Override
    public void close() throws Exception {
        generators.values().forEach(SegmentGenerator::close);
        refill.close();
        store.close();
        if (dataSource instanceof AutoCloseable pool) pool.close();
    }

    private SegmentGenerator generator(String prefix) {
        var policy = BatchPolicy.builder().step(NumberPrefixRegistry.get().require(prefix).step()).build();
        return new SegmentGenerator(prefix, KEY_PREFIX + prefix, ranges, policy, refill, TimeSource.SYSTEM, GeneratorListener.NOOP);
    }

    private static NumberPrefixRegistry.Entry sequenced(String prefix) {
        var entry = NumberPrefixRegistry.get().require(prefix);
        if (!entry.sequenced()) throw new IllegalArgumentException("前缀不按新格式发号（注册表 format=" + entry.format() + "）：" + prefix);
        return entry;
    }
}
