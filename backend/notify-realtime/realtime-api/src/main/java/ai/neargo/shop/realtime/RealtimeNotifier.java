package ai.neargo.shop.realtime;

import java.util.Collection;

/**
 * 统一发送接口（TDD-实时通知模块SSE §2.2）。业务域只依赖它，不依赖接收端。
 *
 * <p>三条约定：发送前按登记表校验，不合格的记日志后丢弃；在当前事务<b>提交之后</b>才发；
 * <b>永远不抛异常</b> —— 推送是锦上添花，不能让业务事务因为它失败。
 * 本期只有经消息中间件（MQ）一种投递。
 */
public interface RealtimeNotifier {

    void send(RealtimeNotice notice);

    default void sendAll(Collection<RealtimeNotice> notices) {
        notices.forEach(this::send);
    }
}
