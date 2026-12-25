package ai.neargo.shop.common;

import java.util.Arrays;
import java.util.Random;
import java.util.function.Supplier;

/** 分摊对照测试共用的输入：固定种子，出错时按种子能重放。 */
final class AllocationCases {
    static final long[] STEPS = {1, 1, 10, 100, 100, 1_000};

    private AllocationCases() {
    }

    /** 算出来的份额；抛错时只记异常类型 */
    record Outcome(String shares, Class<?> error) {
        static Outcome of(Supplier<long[]> call) {
            try {
                return new Outcome(Arrays.toString(call.get()), null);
            } catch (RuntimeException e) {
                return new Outcome(null, e.getClass());
            }
        }
    }

    /** 0 到 11 行，大小从个位数到接近 {@code Long.MAX_VALUE}；常带 0 行、相同的行（并列余数）和整元行 */
    static long[] amounts(Random random, boolean negative) {
        long[] amounts = new long[random.nextInt(12)];
        long bound = switch (random.nextInt(6)) {
            case 0 -> 1;
            case 1 -> 4;
            case 2 -> 1_000;
            case 3 -> 5_000_000;
            case 4 -> 1L << 40;
            default -> Long.MAX_VALUE / (1 + random.nextInt(12));
        };
        boolean whole = random.nextInt(3) == 0;
        for (int i = 0; i < amounts.length; i++) {
            long amount = i > 0 && random.nextInt(4) == 0 ? amounts[i - 1] : random.nextLong(bound);
            if (random.nextInt(6) == 0) amount = 0;
            if (whole) amount -= amount % 100;
            amounts[i] = negative && random.nextInt(5) == 0 ? -amount : amount;
        }
        return amounts;
    }

    /** 多数不超过合计，也有 0、1、负数、超过合计和接近 {@code Long.MAX_VALUE} 的 */
    static long total(Random random, long[] amounts) {
        long sum = Math.max(1, Arrays.stream(amounts).sum());
        return switch (random.nextInt(10)) {
            case 0 -> random.nextInt(3) - 1;
            case 1 -> -random.nextLong(sum);
            case 2 -> sum;
            case 3 -> Long.MAX_VALUE - random.nextInt(200);
            case 4 -> random.nextLong(sum) / 100 * 100;
            default -> random.nextLong(sum);
        };
    }

    static long step(Random random) {
        return STEPS[random.nextInt(STEPS.length)];
    }
}
