package ai.neargo.shop.common;

import java.util.Currency;

/**
 * 优惠减完至少还要收多少。各业务现在的下限不一样，由调用的地方各自选一个；口径改了，只换那一处选的值。
 *
 * <p>比的是最后要付的钱，服务费、配送费算在内。哪些单要比（只在用了优惠时、只在店员改价时）仍由各业务自己判断。
 */
public enum LeastDue {
    /** 可以减到不收钱 */
    NOTHING,
    /** 不能减到 0 元，再少也行 */
    ABOVE_ZERO,
    /** 至少收 1 元 */
    ONE_UNIT;

    /** 下限是多少，最小货币单位 */
    public long minor(String currency) {
        return switch (this) {
            case NOTHING -> 0;
            case ABOVE_ZERO -> 1;
            case ONE_UNIT -> (long) Math.pow(10, Currency.getInstance(currency).getDefaultFractionDigits());
        };
    }

    /** 不够下限就拒绝，不替店员截断 */
    public void require(long dueMinor, String currency) {
        if (dueMinor < minor(currency)) throw BizException.of(ErrorCode.STORE_ORDER_TOTAL_INVALID);
    }
}
