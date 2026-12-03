package ai.neargo.shop.support;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 测试里读、改现金退款执行。旧表 {@code ord_refund_execution} 已不再写（TDD-交易域旧库配置清理 C2），
 * 执行存在设计表 {@code ord_refund_obligation}（kind=CASH）：冻结输入在 payload_json（摘要进 input_hash），
 * 进度在 result_json，state / next_attempt_at / authority_proof / finished_at 是它们的投影。
 *
 * <p>列名沿用旧表的下划线写法，按「进度 → 冻结输入 → 表列」的顺序找；改动后重算摘要与投影，
 * 让 {@code CanonicalRefundExecutionJournal} 读回时的一致性校验照样通过。
 */
public final class RefundExecutions {
    private static final String ROW = "SELECT * FROM ord_refund_obligation WHERE kind='CASH' AND execution_no=?";

    private final JdbcTemplate jdbc;
    private final ObjectMapper json = new JsonMapper();

    public RefundExecutions(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public int count(String afterSaleNo) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM ord_refund_obligation WHERE kind='CASH' AND execution_no=?",
                Integer.class, key(afterSaleNo));
    }

    public String text(String afterSaleNo, String column) {
        Object value = value(afterSaleNo, column);
        return value == null ? null : value.toString();
    }

    public Long number(String afterSaleNo, String column) {
        Object value = value(afterSaleNo, column);
        return value == null ? null : ((Number) value).longValue();
    }

    public Object value(String afterSaleNo, String column) {
        return row(afterSaleNo).get(column);
    }

    /** 一条执行按旧表列名摊平：进度与冻结输入的字段覆盖同名表列。 */
    public Map<String, Object> row(String afterSaleNo) {
        Map<String, Object> stored = jdbc.queryForMap(ROW, key(afterSaleNo));
        Map<String, Object> flat = new HashMap<>(stored);
        flat.remove("state");
        put(flat, read((String) stored.get("payload_json")));
        put(flat, read((String) stored.get("result_json")));
        return flat;
    }

    /** 按旧表列名改字段；error_code 是表列，其余写进进度或冻结输入。 */
    public void set(String afterSaleNo, Map<String, Object> changes) {
        Map<String, Object> stored = jdbc.queryForMap(ROW, key(afterSaleNo));
        ObjectNode payload = read((String) stored.get("payload_json"));
        ObjectNode result = read((String) stored.get("result_json"));
        String errorCode = (String) stored.get("error_code");
        for (var change : changes.entrySet()) {
            String key = camel(change.getKey());
            if ("errorCode".equals(key)) {
                errorCode = (String) change.getValue();
            } else if (result.has(key)) {
                result.set(key, json.valueToTree(change.getValue()));
            } else if (payload.has(key)) {
                payload.set(key, json.valueToTree(change.getValue()));
            } else {
                throw new IllegalArgumentException("unknown refund execution field " + change.getKey());
            }
        }
        String status = text(result, "status");
        boolean succeeded = "SUCCEEDED".equals(status);
        long next = recoverable(result, errorCode) ? result.get("nextAttemptAt").asLong() : Long.MAX_VALUE;
        String payloadJson = json.writeValueAsString(payload);
        jdbc.update("UPDATE ord_refund_obligation SET payload_json=?,input_hash=?,amount_minor=?,result_json=?,"
                        + "state=?,error_code=?,authority_proof=?,finished_at=?,next_attempt_at=? WHERE id=?",
                payloadJson, sha256(payloadJson), payload.get("amountMinor").asLong(), json.writeValueAsString(result),
                "PREPARED".equals(status) ? "PENDING" : status, errorCode,
                succeeded ? text(result, "paymentNo") : null,
                succeeded ? result.get("succeededAt").asLong() : null, next, stored.get("id"));
    }

    public void set(String afterSaleNo, String column, Object value) {
        Map<String, Object> change = new HashMap<>();
        change.put(column, value);
        set(afterSaleNo, change);
    }

    /** 售后单号或执行号（{@code RF-<售后单号>}）都认。 */
    private static String key(String afterSaleOrExecutionNo) {
        return afterSaleOrExecutionNo.startsWith("RF-") ? afterSaleOrExecutionNo : "RF-" + afterSaleOrExecutionNo;
    }

    /** 与 CanonicalRefundExecutionJournal.isRecoverable 同一规则：不可恢复的执行不进到期队列。 */
    private static boolean recoverable(JsonNode result, String errorCode) {
        if ("REFUND_EXECUTION_CONFLICT".equals(errorCode)) {
            return false;
        }
        return switch (String.valueOf(text(result, "status"))) {
            case "SUCCEEDED" -> !"DONE".equals(text(result, "resourceStatus"))
                    || "PENDING".equals(text(result, "closureStatus"));
            case "FAILED" -> "REVERSAL".equals(text(result, "phase")) && text(result, "paymentNo") == null
                    && "REVERSE_UNCONFIRMED".equals(errorCode);
            default -> true;
        };
    }

    private ObjectNode read(String value) {
        return (ObjectNode) json.readTree(value);
    }

    private void put(Map<String, Object> flat, ObjectNode node) {
        for (var field : node.properties()) {
            JsonNode value = field.getValue();
            flat.put(snake(field.getKey()), value.isNull() ? null
                    : value.isNumber() ? value.numberValue()
                    : value.isBoolean() ? value.asBoolean() : value.asString());
        }
    }

    private static String text(JsonNode node, String key) {
        JsonNode value = node.get(key);
        return value == null || value.isNull() ? null : value.asString();
    }

    private static String camel(String column) {
        StringBuilder out = new StringBuilder();
        boolean upper = false;
        for (char c : column.toCharArray()) {
            if (c == '_') {
                upper = true;
            } else {
                out.append(upper ? Character.toUpperCase(c) : c);
                upper = false;
            }
        }
        return out.toString();
    }

    private static String snake(String field) {
        return field.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase();
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
