package ai.neargo.shop.realtime;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 收件箱对业务域开的口（TDD-餐饮外带叫号与播报改用收件箱 §2.1）：MESSAGE 类通知的同步落箱、领取、确认与撤回。
 *
 * <p>和 {@link RealtimeNotifier} 的分别：那边「尽力而为、从不抛」；这里 {@link #post} 落不下就抛，
 * 由调用方（一般是发件箱消费者）重试，于是不会丢。推送与 {@link #claim} 抢的是同一行的同一个租约，
 * 一条消息只会到一边手里。没有接收端的进程（如独立部署的行业服务）没有这个 Bean。
 */
public interface RealtimeMailbox {

    /**
     * 收件箱里的一条。
     *
     * @param status     {@code PENDING}、{@code DELIVERED}、{@code ACKED}、{@code EXPIRED}
     * @param result     确认结果；撤回的是 {@code WITHDRAWN}；没确认过为空
     * @param attempts   被领走过几次
     * @param leaseToken 这一次领取的凭证，重新领过就换；没领过为空
     */
    record Message(String inboxNo, String noticeId, String bizCode, Map<String, Object> payload, String status,
                   String result, int attempts, String leaseToken, Instant leaseUntil, Instant expiresAt) { }

    /** 模块开着没有；没开时其余方法都不要调 */
    boolean enabled();

    /**
     * 落箱并触发推送；同一 {@code noticeId} 同一目标只落一次。
     *
     * @return 新落的行数；重投、已过有效期的回 0
     * @throws IllegalArgumentException 不是 MESSAGE 类，或不合登记表
     */
    int post(RealtimeNotice notice);

    /**
     * 替一台设备（或一个人）领它现在能收的，每条带租约。
     *
     * @param noticeId 只领这一条通知；空表示不限
     */
    List<Message> claim(RealtimeSubscriber reader, Set<String> bizCodes, String noticeId, int limit);

    /** 凭领取凭证确认；凭证不对、租约已过、换了结果都回 {@code false}，同一结果重复确认回 {@code true} */
    boolean ack(String entityNo, String storeNo, String inboxNo, String leaseToken, String result);

    Optional<Message> find(String entityNo, String storeNo, String inboxNo);

    /** 某条通知落下的各行（{@code STORE} 目标含模板行）；没落过是空表 */
    List<Message> ofNotice(String entityNo, String storeNo, String noticeId);

    /** 有没有以此开头的通知，不论状态 */
    boolean exists(String entityNo, String storeNo, String noticePrefix);

    /** 撤回以此开头、还没确认的通知：推送与领取都不再给。已经在播的拦不住 */
    int withdraw(String entityNo, String storeNo, String noticePrefix);
}
