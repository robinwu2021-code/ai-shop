package ai.neargo.shop.common;

/**
 * 店员按比例改价时要减多少。只有公式：减额再向下取到步长、最低收多少、不能超过什么，各业务自己管。
 *
 * <p>自动的优惠（券、会员价）不走这里：它们一律减额向下取到分，有角分的币种会与这里差一分。
 */
public final class ManualOff {

    private ManualOff() {
    }

    /**
     * 有角分的币种（{@code step} 为 1）应付四舍五入到分，减额是剩下的；步长更大的（台币整元）减额向下取到最小单位，
     * 还没有收到步长上。
     *
     * @param payableRateBp 付原价的几成（万分比）：九折 = 9000
     */
    public static long percent(long base, int payableRateBp, long step) {
        return step == 1 ? base - (Math.multiplyExact(base, (long) payableRateBp) + 5_000) / 10_000
                : Math.multiplyExact(base, 10_000L - payableRateBp) / 10_000;
    }
}
