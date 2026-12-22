package ai.neargo.shop.realtime.core;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** {@code shop.realtime.*}（TDD-实时通知模块SSE §2.13）。 */
@Getter
@Setter
@Component
@ConfigurationProperties("shop.realtime")
public class RealtimeProperties {
    /** 默认关：不订 MQ、建连回 404、ticker 不碰库；部署时按需打开（与 RealtimeBrokerSource 读同一个键） */
    private boolean enabled = false;
    /** 心跳间隔 */
    private int heartbeatSeconds = 15;
    /** 兜底：每隔这么久重核身份、推 REFRESH 全量与 TASK 提醒、重推收件箱 */
    private int fallbackSeconds = 30;
    /** 每条连接的待写队列；满了断开，端重连后补齐 */
    private int queueCapacity = 64;
    /** 单次写出超过这么久断开 */
    private long writeTimeoutMs = 5000;
    /** 本实例最多连接数 */
    private int maxConnections = 5000;
    /** 同一身份（用户 + 门店 + 端 + 设备）最多几条，多出的踢掉最早那条 */
    private int maxPerIdentity = 4;
    /** MESSAGE 推出后等确认的租约 */
    private int messageLeaseSeconds = 30;
}
