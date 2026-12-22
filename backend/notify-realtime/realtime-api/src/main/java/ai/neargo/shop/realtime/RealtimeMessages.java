package ai.neargo.shop.realtime;

/** MQ 信封上的固定值（TDD-实时通知模块SSE §2.3.5）。 */
public final class RealtimeMessages {
    public static final String EVENT_TYPE = "REALTIME_NOTICE_REQUESTED";
    public static final String AGGREGATE_TYPE = "REALTIME_STORE";
    /** 每个实例一条广播订阅：各自把通知投给连在本实例上的端 */
    public static final String SUBSCRIPTION = "realtime-fanout";

    private RealtimeMessages() {
    }
}
