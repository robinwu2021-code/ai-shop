package ai.neargo.shop.merchant.booking.impl;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.resource.ResourceBookingPort;
import ai.neargo.shop.spi.resource.ResourceBookingPort.Hold;
import ai.neargo.shop.spi.resource.ResourceBookingPort.Receipt;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Proves the synchronous hold projection of an already committed resource command. */
@Component
@ConditionalOnProperty(name = "shop.booking.rsv-canonical.enabled", havingValue = "true")
public final class RsvHoldLookup {
    private final JdbcTemplate jdbc;
    private final RsvCommandCompletion completion;
    private final ObjectMapper json;
    private final String lookup;

    public RsvHoldLookup(@Qualifier("dataSource") DataSource source, RsvCommandCompletion completion,
            ObjectMapper json, @Value("${shop.booking.rsv-read.trade-schema}") String schema) {
        if (!schema.matches("[A-Za-z0-9_]+")) {
            throw new IllegalArgumentException("Invalid reservation schema");
        }
        this.jdbc = new JdbcTemplate(source);
        this.completion = completion;
        this.json = json;
        lookup = """
                SELECT status,version,is_current FROM `%s`.rsv_booking
                WHERE tenant_no=? AND entity_no=? AND store_no=? AND source_type=? AND source_no=?
                    AND hold_no=? AND deleted=0
                """.formatted(schema);
    }

    public Hold find(Receipt terminal, String holdNo) {
        completion.requireCommitted(terminal);
        if (!"SUCCEEDED".equals(terminal.status())) {
            throw unavailable();
        }
        var result = json.readTree(terminal.resultPayload());
        var binding = terminal.binding();
        String status = switch (binding.action()) {
            case "RESERVE" -> "HELD";
            case "CONFIRM", "RECONCILE", "REPLACE" -> "CONFIRMED";
            case "RELEASE" -> "RELEASED";
            case "EXPIRE" -> "EXPIRED";
            case ResourceBookingPort.START_ACTUAL -> "IN_USE";
            case ResourceBookingPort.END_ACTUAL -> "FINISHED";
            default -> throw unavailable();
        };
        long holdVersion = positive(result, "holdVersion");
        long leaseRevision = positive(result, "leaseRevision");
        long ownerRevision = positive(result, "ownerRevision");
        if (holdNo == null || !holdNo.equals(result.path("holdNo").asString())
                || !status.equals(result.path("status").asString())
                || ownerRevision - 1 != terminal.expectedOwnerVersion()) {
            throw unavailable();
        }
        boolean current = !"RELEASED".equals(status) && !"EXPIRED".equals(status) && !"FINISHED".equals(status);
        var rows = jdbc.query(lookup, (rs, n) -> new State(rs.getString("status"), rs.getLong("version"),
                rs.getObject("is_current", Integer.class)), binding.tenantNo(), binding.entityNo(),
                binding.storeNo(), binding.sourceType(), binding.sourceNo(), holdNo);
        if (rows.size() != 1) {
            throw unavailable();
        }
        var row = rows.getFirst();
        if (!status.equals(row.status()) || holdVersion != row.version()
                || !Integer.valueOf(current ? 1 : 0).equals(row.current())) {
            throw unavailable();
        }
        return new Hold(holdNo, status, holdVersion, leaseRevision, binding.sourceRevision(), ownerRevision,
                binding.planHash());
    }

    private static long positive(JsonNode result, String field) {
        var value = result.path(field);
        if (!value.isIntegralNumber() || !value.canConvertToLong() || value.asLong() < 1) {
            throw unavailable();
        }
        return value.asLong();
    }

    private static BizException unavailable() {
        return BizException.of(ErrorCode.RESOURCE_DEPENDENCY_UNAVAILABLE);
    }

    private record State(String status, long version, Integer current) {}
}
