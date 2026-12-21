package ai.neargo.shop.realtime;

import java.util.Set;

/**
 * 业务授权 SPI（TDD-实时通知模块SSE §2.9）：业务归属域实现，判断某条连接能不能收它的业务代码。
 * 建连时与每次重核都会调；本模块不懂业务权限，没有授权者的业务代码一律不给（{@code STORE_MESSAGE} 除外，
 * 它只要求登录本店）。
 */
public interface RealtimeAuthorizer {

    /** 负责哪些业务代码 */
    Set<String> bizCodes();

    boolean allow(RealtimeSubscriber subscriber, String bizCode);
}
