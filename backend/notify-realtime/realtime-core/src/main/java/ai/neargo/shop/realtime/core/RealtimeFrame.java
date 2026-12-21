package ai.neargo.shop.realtime.core;

import java.util.Map;

/**
 * 一帧（TDD-实时通知模块SSE §2.10）。{@code name == null} 是心跳注释行。
 *
 * @param mergeKey 非空时，队列里已有同键的帧就不再入队（REFRESH 全量、TASK 提醒）
 */
record RealtimeFrame(String name, Map<String, Object> data, String mergeKey, boolean completeAfter) {

    static final RealtimeFrame HEARTBEAT = new RealtimeFrame(null, null, null, false);

    static RealtimeFrame of(String name, Map<String, Object> data) {
        return new RealtimeFrame(name, data, null, false);
    }

    static RealtimeFrame merged(String name, Map<String, Object> data, String mergeKey) {
        return new RealtimeFrame(name, data, mergeKey, false);
    }

    static RealtimeFrame last(String name) {
        return new RealtimeFrame(name, Map.of("v", 1), null, true);
    }
}
