package ai.neargo.shop.realtime;

import java.util.Optional;

/**
 * 顾客会话核对 SPI（TDD-实时通知模块SSE §2.9）：顾客端（{@code /mp/realtime/stream}）不走店员登录，
 * 凭业务给的会话凭证建连。由会话所在域实现（餐饮：入桌会话）；建连时调一次，兜底时再调，结果为空就断开。
 */
public interface RealtimeSessionVerifier {

    /**
     * @param sessionNo   会话号（请求体）
     * @param token       会话凭证（请求头）
     * @param buyerUserNo 顾客另带了会员登录时的会员号，没有为 {@code null}
     * @return 核对通过的连接身份：主体、门店、{@code userNo}（会员号或 {@code S:<会话号>}）与认领范围 {@code refs}
     */
    Optional<RealtimeSubscriber> verify(String clientCode, String sessionNo, String token, String buyerUserNo);
}
