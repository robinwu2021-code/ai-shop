package ai.neargo.shop.numbering.store;

import ai.neargo.shop.numbering.DocumentNumberFormatter;
import ai.neargo.shop.numbering.NumberPrefixRegistry;
import ai.neargo.shop.numbering.SequenceNumbers;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;

/**
 * {@link SequenceNumbers} 的实现：计数器在 {@code sys_sequence}，键 {@code doc:<前缀>}（不含日期，按前缀全局计数），
 * 步长取注册表。领段同时给 {@code cnt:<前缀>:<yyMMdd>} 加同样的数，作「前缀 + 当天」出号量的统计（按领段计，
 * 略多于实际用掉的），超过 80 万告警（22 号 §2.2.1）。
 */
public final class PrefixSequences implements SequenceNumbers {
    static final int MAX_PROBE = 3;
    static final int MAX_OFFLINE = 1000;

    private static final class Segment {
        long next, end;
        Segment(long next, long end) { this.next = next; this.end = end; }
        boolean exhausted() { return next > end; }
    }

    private final JdbcDocumentNumberRepository repository;
    private final Clock clock;
    private final Map<String, Segment> segments = new HashMap<>();

    /**
     * 本系统经本工具发号的前缀（22 号 D1 本轮：OD、OS、TPA、TRA、MGA，与 Pocket 离线号段 L、SH、DE、CM、EX）。
     * 构造时检查都登记为 SEQ6，不是就启动失败。
     */
    public static final java.util.List<String> ISSUED = java.util.List.of("OD", "OS", "TPA", "TRA", "MGA", "L", "SH", "DE", "CM", "EX");

    public PrefixSequences(JdbcDocumentNumberRepository repository, ZoneId businessZone) {
        this(repository, Clock.system(businessZone));
    }

    public PrefixSequences(JdbcDocumentNumberRepository repository, Clock clock) {
        this.repository = Objects.requireNonNull(repository);
        this.clock = Objects.requireNonNull(clock);
        NumberPrefixRegistry.get().requireSequenced(ISSUED);
    }

    LocalDate today() {
        return LocalDate.now(clock);
    }

    @Override
    public String next(String prefix, Predicate<String> taken) {
        return next(prefix, today(), taken);
    }

    /** 指定出号日（单据号服务按业务时间取日期时用） */
    public String next(String prefix, LocalDate date, Predicate<String> taken) {
        var entry = sequenced(prefix);
        for (int i = 0; i < MAX_PROBE; i++) {
            String no = DocumentNumberFormatter.formatSeq6(prefix, date, nextRaw(entry, date));
            if (taken == null || !taken.test(no)) return no;
        }
        throw new IllegalStateException("号码连续 " + MAX_PROBE + " 次撞号：" + prefix + " 在 " + date + " 已回绕");
    }

    @Override
    public Range allocate(String prefix, int size) {
        var entry = sequenced(prefix);
        if (!entry.offline()) throw new IllegalArgumentException("前缀不开放离线号段：" + prefix);
        if (size < 1 || size > MAX_OFFLINE) throw new IllegalArgumentException("号段大小须在 1.." + MAX_OFFLINE);
        long[] raw = repository.claimPrefix(prefix, size, today());
        long start = DocumentNumberFormatter.display(raw[0]);
        long end = DocumentNumberFormatter.display(raw[1]);
        // 不跨回绕点：跨了就截到 999999（后半段作废，计数器已前进，不会重发）
        if (end < start) end = DocumentNumberFormatter.SEQ6_MAX;
        return new Range(prefix, start, end);
    }

    private synchronized long nextRaw(NumberPrefixRegistry.Entry entry, LocalDate date) {
        var segment = segments.get(entry.prefix());
        if (segment == null || segment.exhausted()) {
            long[] range = repository.claimPrefix(entry.prefix(), entry.step(), date);
            segment = new Segment(range[0], range[1]);
            segments.put(entry.prefix(), segment);
        }
        return segment.next++;
    }

    private static NumberPrefixRegistry.Entry sequenced(String prefix) {
        var entry = NumberPrefixRegistry.get().require(prefix);
        if (!entry.sequenced()) throw new IllegalArgumentException("前缀不按新格式发号（注册表 format=" + entry.format() + "）：" + prefix);
        return entry;
    }
}
