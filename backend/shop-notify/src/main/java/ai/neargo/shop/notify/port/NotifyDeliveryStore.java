package ai.neargo.shop.notify.port;

import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.spi.notify.NotifyDeliveryPort;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * {@link NotifyDeliveryPort} 的实现：读写通知模块数据源上的 {@code notify_message} 与 {@code notify_delivery}。
 *
 * <p>用 {@link JdbcClient} 而不是 Mapper：消息实体在 message 域（shop-core），这里只碰两张表的少数几列，
 * 也不想让调用方依赖 message 域。连接经 Spring 取，调用方在同一数据源的事务里时自然加入那个事务。
 *
 * <p>投递所属的租户、主体、门店存在消息上，投递行只有门店；按业务对象查时联表。
 */
@Component
public class NotifyDeliveryStore implements NotifyDeliveryPort {

    private static final String MESSAGE_PREFIX = BizKey.MESSAGE;
    private static final TypeReference<Map<String, String>> MAP = new TypeReference<>() {};
    private static final String SELECT = "SELECT d.id, d.notify_no, d.message_no, d.resend_of_no, d.channel, d.target,"
            + " d.recipient_secret_ref, d.template_code, d.status, d.error, d.provider_msg_id, d.operator_no, d.content,"
            + " d.access_token_hash, d.link_expires_at, d.attempts, d.next_attempt_at, d.sent_at, d.opened_at,"
            + " d.created_at, m.tenant_no, m.entity_no, m.store_no, m.biz_type, m.biz_no, m.values_json"
            + " FROM notify_delivery d JOIN notify_message m ON m.message_no = d.message_no";
    private static final String SCOPE = " WHERE m.tenant_no = :tenant AND m.entity_no = :entity AND m.store_no = :store"
            + " AND m.biz_type = :bizType AND m.biz_no = :bizNo AND d.biz_type = :bizType";

    private final JdbcClient jdbc;
    private final ObjectMapper json;

    public NotifyDeliveryStore(@Qualifier(ModuleDataSources.NOTIFICATION_DATA_SOURCE) DataSource dataSource,
            ObjectMapper json) {
        this.jdbc = JdbcClient.create(dataSource);
        this.json = json;
    }

    @Override
    public Delivery create(Subject subject, NewDelivery delivery) {
        String messageNo = message(subject, delivery.values());
        jdbc.sql("INSERT INTO notify_delivery (tenant_no, notify_no, message_no, resend_of_no, channel, biz_type,"
                        + " store_no, recipient_type, target, recipient_secret_ref, template_code, content, status, attempts,"
                        + " link_expires_at, operator_no, created_at, created_by)"
                        + " VALUES (:tenant, :notifyNo, :messageNo, :resendOf, :channel, :bizType, :store, 'ADDRESS',"
                        + " :target, :secret, :template, :content, 'PENDING', 0, :expires, :operator, :createdAt, :operator)")
                .param("tenant", subject.tenantNo()).param("notifyNo", delivery.notifyNo()).param("messageNo", messageNo)
                .param("resendOf", delivery.resendOfNo()).param("channel", delivery.channel())
                .param("bizType", subject.bizType()).param("store", subject.storeNo()).param("target", delivery.target())
                .param("secret", delivery.recipientSecretRef()).param("template", delivery.templateCode())
                .param("content", write(delivery.attributes())).param("expires", delivery.linkExpiresAt())
                .param("operator", delivery.operatorNo()).param("createdAt", LocalDateTime.now(ZoneOffset.UTC))
                .update();
        return find(subject, delivery.notifyNo()).orElseThrow();
    }

    /** 业务对象的消息：按「业务类型:业务号」去重，没有就建。 */
    private String message(Subject subject, Map<String, String> values) {
        String dedup = subject.bizType() + ":" + subject.bizNo();
        var existing = messageNo(dedup);
        if (existing.isPresent()) return existing.get();
        String messageNo = BizKey.next(MESSAGE_PREFIX);
        try {
            jdbc.sql("INSERT INTO notify_message (tenant_no, message_no, receiver_type, msg_type, values_json, is_read,"
                            + " biz_type, biz_no, entity_no, store_no, dedup_key, at, created_at)"
                            + " VALUES (:tenant, :messageNo, 'GUEST', :bizType, :values, 1, :bizType, :bizNo, :entity, :store,"
                            + " :dedup, :at, :createdAt)")
                    .param("tenant", subject.tenantNo()).param("messageNo", messageNo).param("bizType", subject.bizType())
                    .param("values", write(values)).param("bizNo", subject.bizNo()).param("entity", subject.entityNo())
                    .param("store", subject.storeNo()).param("dedup", dedup).param("at", System.currentTimeMillis())
                    .param("createdAt", LocalDateTime.now(ZoneOffset.UTC))
                    .update();
            return messageNo;
        } catch (DuplicateKeyException raced) {
            return messageNo(dedup).orElseThrow(() -> raced);
        }
    }

    private Optional<String> messageNo(String dedup) {
        return jdbc.sql("SELECT message_no FROM notify_message WHERE dedup_key = :dedup").param("dedup", dedup)
                .query(String.class).optional();
    }

    @Override
    public void setRecipientSecretRef(long id, long recipientSecretRef) {
        jdbc.sql("UPDATE notify_delivery SET recipient_secret_ref = :ref WHERE id = :id")
                .param("ref", recipientSecretRef).param("id", id).update();
    }

    @Override
    public List<Delivery> list(Subject subject, long offset, int limit) {
        return scoped(jdbc.sql(SELECT + SCOPE + " ORDER BY d.id DESC LIMIT :limit OFFSET :offset"), subject)
                .param("limit", limit).param("offset", offset).query(this::row).list();
    }

    @Override
    public long count(Subject subject, Collection<String> statuses, boolean firstOnly) {
        String sql = "SELECT COUNT(*) FROM notify_delivery d JOIN notify_message m ON m.message_no = d.message_no" + SCOPE
                + (statuses == null || statuses.isEmpty() ? "" : " AND d.status IN (:statuses)")
                + (firstOnly ? " AND d.resend_of_no IS NULL" : "");
        var spec = scoped(jdbc.sql(sql), subject);
        if (statuses != null && !statuses.isEmpty()) spec = spec.param("statuses", statuses);
        return spec.query(Long.class).single();
    }

    @Override
    public Optional<Delivery> find(Subject subject, String notifyNo) {
        return scoped(jdbc.sql(SELECT + SCOPE + " AND d.notify_no = :notifyNo"), subject).param("notifyNo", notifyNo)
                .query(this::row).optional();
    }

    @Override
    public Optional<Delivery> findByAccessToken(String bizType, String accessTokenHash, Collection<String> statuses,
            long nowMillis) {
        return jdbc.sql(SELECT + " WHERE d.access_token_hash = :hash AND d.biz_type = :bizType AND d.status IN (:statuses)"
                        + " AND d.link_expires_at > :now")
                .param("hash", accessTokenHash).param("bizType", bizType).param("statuses", statuses)
                .param("now", nowMillis).query(this::row).optional();
    }

    @Override
    public List<Delivery> pending(String bizType, int limit) {
        return jdbc.sql(SELECT + " WHERE d.biz_type = :bizType AND d.status = 'PENDING' ORDER BY d.id LIMIT :limit")
                .param("bizType", bizType).param("limit", limit).query(this::row).list();
    }

    @Override
    public boolean claim(long id, long nowMillis) {
        return jdbc.sql("UPDATE notify_delivery SET status = 'SENDING', attempts = COALESCE(attempts, 0) + 1,"
                        + " next_attempt_at = :now WHERE id = :id AND status = 'PENDING'")
                .param("now", nowMillis).param("id", id).update() == 1;
    }

    @Override
    public int expireClaimed(String bizType, long claimedBefore, String toStatus, String error, long nowMillis) {
        return jdbc.sql("UPDATE notify_delivery SET status = :to, error = :error, sent_at = :now"
                        + " WHERE biz_type = :bizType AND status = 'SENDING' AND next_attempt_at < :before")
                .param("to", toStatus).param("error", error).param("now", nowMillis).param("bizType", bizType)
                .param("before", claimedBefore).update();
    }

    @Override
    public boolean prepare(long id, String accessTokenHash, Map<String, String> attributes) {
        var current = jdbc.sql("SELECT content FROM notify_delivery WHERE id = :id").param("id", id)
                .query(String.class).optional().orElse(null);
        var merged = new LinkedHashMap<>(read(current));
        if (attributes != null) merged.putAll(attributes);
        return jdbc.sql("UPDATE notify_delivery SET access_token_hash = :hash, content = :content"
                        + " WHERE id = :id AND status = 'SENDING'")
                .param("hash", accessTokenHash).param("content", write(merged)).param("id", id).update() == 1;
    }

    @Override
    public boolean finish(long id, String status, String error, String providerMsgId, long nowMillis) {
        return jdbc.sql("UPDATE notify_delivery SET status = :status, error = :error, provider_msg_id = :msgId,"
                        + " sent_at = :now WHERE id = :id AND status = 'SENDING'")
                .param("status", status).param("error", error).param("msgId", providerMsgId).param("now", nowMillis)
                .param("id", id).update() == 1;
    }

    @Override
    public void markOpened(long id, long nowMillis) {
        jdbc.sql("UPDATE notify_delivery SET opened_at = :now WHERE id = :id AND opened_at IS NULL")
                .param("now", nowMillis).param("id", id).update();
    }

    private static JdbcClient.StatementSpec scoped(JdbcClient.StatementSpec spec, Subject subject) {
        return spec.param("tenant", subject.tenantNo()).param("entity", subject.entityNo())
                .param("store", subject.storeNo()).param("bizType", subject.bizType()).param("bizNo", subject.bizNo());
    }

    private Delivery row(ResultSet rs, int i) throws SQLException {
        var created = rs.getTimestamp("created_at");
        return new Delivery(rs.getLong("id"), rs.getString("notify_no"), rs.getString("message_no"),
                new Subject(rs.getString("tenant_no"), rs.getString("entity_no"), rs.getString("store_no"),
                        rs.getString("biz_type"), rs.getString("biz_no")),
                read(rs.getString("values_json")), rs.getString("resend_of_no"), rs.getString("channel"),
                rs.getString("target"), longOrNull(rs, "recipient_secret_ref"), rs.getString("template_code"),
                rs.getString("status"), rs.getString("error"), rs.getString("provider_msg_id"),
                rs.getString("operator_no"), read(rs.getString("content")), rs.getString("access_token_hash"),
                longOrNull(rs, "link_expires_at"), rs.getInt("attempts"), longOrNull(rs, "next_attempt_at"),
                longOrNull(rs, "sent_at"), longOrNull(rs, "opened_at"),
                created == null ? null : created.toLocalDateTime());
    }

    private static Long longOrNull(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    private String write(Map<String, String> values) {
        return values == null || values.isEmpty() ? null : json.writeValueAsString(values);
    }

    private Map<String, String> read(String text) {
        return text == null || text.isBlank() ? Map.of() : json.readValue(text, MAP);
    }
}
