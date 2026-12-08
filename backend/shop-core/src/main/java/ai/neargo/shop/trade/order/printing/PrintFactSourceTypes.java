package ai.neargo.shop.trade.order.printing;

import ai.neargo.shop.print.api.PrintFailure;

/**
 * 打印事实的来源类型：库里按设计取值（{@code biz_print_fact.source_type}：ORDER / AFTER_SALE / STORED_VALUE …），
 * 打印接口上的 {@code PrintFactRef.sourceType} 暂沿用原词（SUB_ORDER / REFUND / RECHARGE）。
 * 两套词只在这里互换；打印中心改用设计取值时（Pocket《05-打印模块需求与设计》M3）删掉本类。
 */
public final class PrintFactSourceTypes {
    private PrintFactSourceTypes() {}

    public static final String ORDER = "ORDER";
    public static final String AFTER_SALE = "AFTER_SALE";
    public static final String STORED_VALUE = "STORED_VALUE";

    /** 接口词 → 库里的取值。 */
    public static String stored(String apiType) {
        return switch (apiType) {
            case "SUB_ORDER" -> ORDER;
            case "REFUND" -> AFTER_SALE;
            case "RECHARGE" -> STORED_VALUE;
            default -> throw new PrintFailure("print.sourceMismatch");
        };
    }

    /** 库里的取值 → 接口词。 */
    public static String api(String storedType) {
        return switch (storedType) {
            case ORDER -> "SUB_ORDER";
            case AFTER_SALE -> "REFUND";
            case STORED_VALUE -> "RECHARGE";
            default -> throw new IllegalStateException("Unknown print fact source type " + storedType);
        };
    }
}
