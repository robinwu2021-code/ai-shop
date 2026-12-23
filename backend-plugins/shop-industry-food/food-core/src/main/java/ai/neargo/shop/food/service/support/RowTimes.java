package ai.neargo.shop.food.service.support;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

/**
 * 公共填充（宿主的 AuditMetaObjectHandler）写的时间与时刻互换。
 *
 * <p>{@code updated_at} 一律是<b>本机时区</b>：{@code updateById} 时公共填充会盖掉代码里设的值。
 * {@code created_at} 没有自己设的也是本机时区；自己设成 UTC 的表照 UTC 读，不经过这里。
 */
public final class RowTimes {
    private RowTimes() { }

    public static LocalDateTime local(Instant at) {
        return LocalDateTime.ofInstant(at, ZoneId.systemDefault());
    }

    public static Instant instant(LocalDateTime filled) {
        return filled.atZone(ZoneId.systemDefault()).toInstant();
    }
}
