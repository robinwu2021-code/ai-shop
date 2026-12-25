package ai.neargo.shop.numbering;

import java.util.function.Predicate;

/**
 * 统一号码工具（22 号 D1）：前缀 + yyMMdd + 6 位，前缀须在 {@link NumberPrefixRegistry} 登记为 SEQ6。
 * 号段在独立短事务里领（可以在业务事务里调），各实例内存缓存一段；号可以不连续，只保证唯一与可读，不当对账计数。
 */
public interface SequenceNumbers {

    /** 按当前业务日出一个号 */
    default String next(String prefix) {
        return next(prefix, null);
    }

    /**
     * 出一个号。{@code taken} 判断这个号是否已被占（序号回绕后撞唯一键的兜底）：占了就取下一个，最多试 3 次，仍撞就报错，
     * 不静默覆盖。
     */
    String next(String prefix, Predicate<String> taken);

    /**
     * 离线号段（Pocket 离线开单用，注册表 offline=Y 的前缀）：领 {@code size} 个序号，返回 6 位序号的闭区间。
     * 号段不跨回绕点：快到 999999 时可能少于 {@code size}，下一次从 000001 起。
     */
    Range allocate(String prefix, int size);

    /** 按名字领一个计数器原值（从 1 起只增不减），不加前缀和日期；门店代码用 */
    long nextValue(String name);

    record Range(String prefix, long start, long end) {}
}
