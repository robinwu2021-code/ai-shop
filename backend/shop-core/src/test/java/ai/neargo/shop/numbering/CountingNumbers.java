package ai.neargo.shop.numbering;

import java.time.LocalDate;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;

/** 测试用的发号：不连库，格式与正式的一样。整个进程共用一个计数，几个服务写同一张表也不会撞号 */
public final class CountingNumbers implements SequenceNumbers {
    private static final AtomicLong VALUE = new AtomicLong();

    @Override
    public String next(BizNumber type, Predicate<String> taken) {
        return type.format(LocalDate.now(), VALUE.incrementAndGet());
    }

    @Override
    public Range allocate(String prefix, int size) {
        throw new UnsupportedOperationException();
    }
}
