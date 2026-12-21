package ai.neargo.shop.realtime;

/**
 * 端代码：谁在收（TDD-实时通知模块SSE §2.3.1）。唯一声明处是 {@code realtime-registry.json}，
 * 这里的常量由 {@code RealtimeRegistryTest} 与它逐条对齐。
 */
public final class RealtimeClients {
    /** 收银 POS（设备类型 OFFLINE_POS） */
    public static final String CASHIER_POS = "CASHIER_POS";
    /** 服务员 POS / 点单屏（设备类型 ORDER_SCREEN） */
    public static final String WAITER_POS = "WAITER_POS";
    /** 厨显（设备类型 KDS，按订阅工位） */
    public static final String KDS = "KDS";
    /** 叫号屏（设备类型 CALL_SCREEN） */
    public static final String CALL_SCREEN = "CALL_SCREEN";
    /** 商家 App，不绑设备 */
    public static final String MERCHANT_APP = "MERCHANT_APP";
    /** 顾客 H5 */
    public static final String CUSTOMER_H5 = "CUSTOMER_H5";
    /** 顾客微信小程序 */
    public static final String CUSTOMER_MP = "CUSTOMER_MP";
    /** 打印代理 */
    public static final String PRINT_AGENT = "PRINT_AGENT";

    private RealtimeClients() {
    }
}
