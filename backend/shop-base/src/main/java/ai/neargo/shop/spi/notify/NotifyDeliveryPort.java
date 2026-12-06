package ai.neargo.shop.spi.notify;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 任意域 → 通知：把「给某个业务对象发一封信」记在通知表里（{@code notify_message} + {@code notify_delivery}）。
 *
 * <p>一个业务对象（如一张发票）一条消息，消息上带业务号与变量；每发一次（首发、重发）一条投递。
 * 发信本身仍由调用方经 {@link MailPort} 完成，这里只管投递记录的状态。
 *
 * <p><b>事务</b>：实现走通知模块的数据源，不自开事务。调用方要与自己的业务同事务，就得和通知模块绑同一个具名数据源
 * （如发票与通知都绑 {@code service}），否则每条语句各自提交。
 *
 * <p>时间一律毫秒（与通知表一致）；{@link Delivery#claimedAt} 是最近一次被领取去发送的时刻（存于 {@code next_attempt_at}）。
 */
public interface NotifyDeliveryPort {

    /** 投递所属的业务对象：租户、主体、门店、业务类型、业务号。 */
    record Subject(String tenantNo, String entityNo, String storeNo, String bizType, String bizNo) {
    }

    /**
     * 新建一次投递。
     *
     * @param values     消息变量；只在建消息（该业务对象的第一次投递）时写入，之后沿用
     * @param target     收件地址的掩码（只放掩码，明文在密钥库，按 {@code recipientSecretRef} 取）
     * @param attributes 本次投递的附加信息（如原因、内容摘要），存为 JSON，不放原文
     */
    record NewDelivery(String notifyNo, String resendOfNo, String channel, String target, Long recipientSecretRef,
            String templateCode, String operatorNo, Long linkExpiresAt, Map<String, String> values,
            Map<String, String> attributes) {
    }

    record Delivery(long id, String notifyNo, String messageNo, Subject subject, Map<String, String> values,
            String resendOfNo, String channel, String target, Long recipientSecretRef, String templateCode,
            String status, String error, String providerMsgId, String operatorNo, Map<String, String> attributes,
            String accessTokenHash, Long linkExpiresAt, int attempts, Long claimedAt, Long sentAt, Long openedAt,
            LocalDateTime createdAt) {
    }

    /** 建一次投递，状态 {@code PENDING}。该业务对象还没有消息时一并建消息（按业务类型 + 业务号去重）。 */
    Delivery create(Subject subject, NewDelivery delivery);

    /** 补记收件地址的密钥引用（密钥要按投递 id 封存，所以建完才有）。 */
    void setRecipientSecretRef(long id, long recipientSecretRef);

    /** 某个业务对象的投递，按 id 倒序分页。 */
    List<Delivery> list(Subject subject, long offset, int limit);

    long count(Subject subject, Collection<String> statuses, boolean firstOnly);

    Optional<Delivery> find(Subject subject, String notifyNo);

    /** 按链接令牌摘要找一次投递：状态在 {@code statuses} 内、链接未过期。 */
    Optional<Delivery> findByAccessToken(String bizType, String accessTokenHash, Collection<String> statuses,
            long nowMillis);

    /** 待发的投递，按 id 正序。 */
    List<Delivery> pending(String bizType, int limit);

    /** 领取去发送：{@code PENDING → SENDING}，次数加一、记领取时刻。抢不到返回 false。 */
    boolean claim(long id, long nowMillis);

    /** 领取超过时限仍在 {@code SENDING} 的，改成 {@code toStatus} 并记错误码；返回改了几条。 */
    int expireClaimed(String bizType, long claimedBefore, String toStatus, String error, long nowMillis);

    /** 发送前记下链接令牌摘要与内容附加信息；仍是 {@code SENDING} 才写。 */
    boolean prepare(long id, String accessTokenHash, Map<String, String> attributes);

    /** 结束一次发送：仍是 {@code SENDING} 才改。{@code ACCEPTED} 等成功状态记发送时刻。 */
    boolean finish(long id, String status, String error, String providerMsgId, long nowMillis);

    /** 记第一次打开链接的时刻；已记过不动。 */
    void markOpened(long id, long nowMillis);
}
