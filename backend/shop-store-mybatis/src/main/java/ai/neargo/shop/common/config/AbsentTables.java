package ai.neargo.shop.common.config;

import static java.util.Map.entry;

import com.baomidou.mybatisplus.core.toolkit.PluginUtils;
import com.baomidou.mybatisplus.extension.plugins.inner.InnerInterceptor;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.apache.ibatis.executor.statement.StatementHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 功能没启用、正式库也没建的几张表：读作空表（TDD-订单售后与收款商户读对库 §1.2）。
 *
 * <p>只认下面写死的名单，名单外的缺表照旧报错。只改写 {@code FROM / JOIN}；
 * {@code INSERT INTO}、{@code UPDATE} 的目标不改写，往没建的表里写仍然失败。
 * 表是否存在每个库每张表只查一次，建表之后要重启。
 */
public class AbsentTables implements InnerInterceptor {

    private static final Logger log = LoggerFactory.getLogger(AbsentTables.class);

    /** 表 → 列。列要与读它的 SQL 用到的一致。 */
    private static final Map<String, List<String>> OPTIONAL = Map.ofEntries(
            // 积分抵扣订单与它的退款：积分并入订单还没启用
            entry("ord_points_binding", List.of("binding_no", "request_id", "order_no", "sub_order_no", "store_no",
                    "phase",
                    "payload_json", "last_transition_json", "version", "created_at", "updated_at")),
            entry("ord_points_refund_execution", List.of("id", "after_sale_no", "sub_order_no", "state", "input_hash",
                    "payload_json", "cash_payment_no", "net_cash_minor", "result_json", "version", "tenant_no",
                    "created_at", "created_by", "updated_at", "updated_by", "deleted", "last_attempt_at",
                    "closure_version", "return_coupon")),
            entry("ord_points_refund_binding", List.of("after_sale_no", "sub_order_no", "phase", "source_version",
                    "command_json", "preparation_json", "cash_payment_no", "version", "created_at", "updated_at",
                    "outcome_json")),
            // 门店计价配置：设计里已并进 ord_pricing_definition，没有门店启用。美业每次送审都查它，读空 = 没启用试算
            entry("ord_store_pricing_config", List.of("config_no", "entity_no", "store_no", "industry_code",
                    "template_no", "status", "active_revision_no", "draft_template_revision_no", "draft_override",
                    "draft_schema_version", "draft_version", "id", "tenant_no", "created_at", "created_by",
                    "updated_at", "updated_by", "version", "deleted")),
            // 微信发货上传、叫快递取件：设计里已并进运单，功能没启用
            entry("trd_shipping_upload", List.of("order_no", "out_trade_no", "logistics_type", "source_snapshot",
                    "status",
                    "attempts", "err_code", "err_msg", "uploaded_at", "confirm_notified_at", "id", "tenant_no", "created_at",
                    "created_by", "updated_at", "updated_by", "version", "deleted")),
            entry("ord_express_pickup", List.of("pickup_no", "sub_order_no", "order_no", "entity_no", "store_no",
                    "provider", "carrier", "task_id", "provider_order_id", "tracking_no", "status",
                    "provider_status", "weight_g", "charged_weight_g", "freight_minor", "list_price_minor",
                    "freight_booked_minor", "courier_name", "courier_mobile", "fail_reason", "sandbox", "id",
                    "tenant_no", "created_at", "created_by", "updated_at", "updated_by", "version", "deleted")),
            // 旧的手工开票申请：新的开票走发票服务
            entry("ord_invoice_request", List.of("id", "request_no", "order_no", "user_no", "title_type", "title",
                    "tax_no",
                    "email", "amount_minor", "status", "invoice_no", "issued_at", "reject_reason", "operator_no",
                    "tenant_no", "created_at", "created_by", "updated_at", "updated_by", "version", "deleted")),
            // 按法律形式配的准入限制：没配就不限制，见 AdmissionPortImpl。有法律形式的主体每次下单都查它
            entry("mch_admission_policy", List.of("legal_form", "required_deposit_minor", "single_order_limit_minor",
                    "daily_amount_limit_minor", "ban_qualified_category", "banned_category_codes", "enabled", "remark",
                    "id", "tenant_no", "created_at", "created_by", "updated_at", "updated_by", "version", "deleted")),
            // 小区目录：查不到名字就显示编号，见 CommunityQueryPortImpl#communityName
            entry("cmt_community", List.of("community_no", "name", "address", "lat_e6", "lng_e6", "status", "city_code",
                    "region_code", "kind", "origin_code", "coords_source", "source", "alias", "points_enabled", "grid",
                    "parent_no", "fence_radius", "archived_at", "id", "tenant_no", "created_at", "created_by",
                    "updated_at", "updated_by", "version", "deleted")),
            // 设计里已并进运单
            entry("lgs_channel_subscription", List.of("id", "shipment_no", "identity_key", "source_shipment_no",
                    "source_shipment_version", "carrier", "waybill_no", "channel", "state", "ref", "error", "attempts",
                    "last_attempt_at", "last_query_at", "next_retry_at", "created_at", "updated_at")),
            entry("lgs_kd100_sub_attempt", List.of("id", "account_ref", "company_code", "waybill_no", "month_key",
                    "attempt_no", "shipment_no", "identity_key", "callback_id", "result", "result_code",
                    "terminated_at", "created_at", "updated_at")));

    private static final Pattern READ = Pattern.compile(
            "(?i)\\b(FROM|JOIN)(\\s+)(" + String.join("|", OPTIONAL.keySet()) + ")\\b(?:(\\s+)(?:AS\\s+)?([a-z_]\\w*))?");
    /** 表名后面跟的是这些词时，它不是别名。 */
    private static final Pattern KEYWORD = Pattern.compile(
            "(?i)WHERE|ON|JOIN|LEFT|RIGHT|INNER|CROSS|GROUP|ORDER|LIMIT|FOR|UNION|HAVING|SET|FORCE|USE|IGNORE");

    private static final Map<String, Boolean> PRESENT = new ConcurrentHashMap<>();

    @Override
    public void beforePrepare(StatementHandler handler, Connection connection, Integer transactionTimeout) {
        var bound = PluginUtils.mpStatementHandler(handler).mPBoundSql();
        String sql = bound.sql();
        if (!READ.matcher(sql).find()) {
            return;
        }
        String rewritten = rewrite(sql, connection);
        if (!rewritten.equals(sql)) {
            bound.sql(rewritten);
        }
    }

    static String rewrite(String sql, Connection connection) {
        Matcher m = READ.matcher(sql);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String table = m.group(3).toLowerCase(Locale.ROOT);
            if (present(connection, table)) {
                m.appendReplacement(out, Matcher.quoteReplacement(m.group()));
                continue;
            }
            String next = m.group(5);
            boolean keyword = next != null && KEYWORD.matcher(next).matches();
            String alias = next == null || keyword ? table : next;
            m.appendReplacement(out, Matcher.quoteReplacement(m.group(1) + m.group(2) + empty(table) + " " + alias
                    + (keyword ? m.group(4) + next : "")));
        }
        return m.appendTail(out).toString();
    }

    private static String empty(String table) {
        return OPTIONAL.get(table).stream().map(c -> "NULL AS " + c)
                .collect(Collectors.joining(",", "(SELECT ", " FROM DUAL WHERE 1=0)"));
    }

    /** 手写 SQL 用：这张表在不在。查不了就抛出，不当成「没有」。 */
    public static boolean present(JdbcTemplate db, String table) {
        return Boolean.TRUE.equals(db.execute((ConnectionCallback<Boolean>) c -> present(c, table)));
    }

    private static boolean present(Connection connection, String table) {
        try {
            var meta = connection.getMetaData();
            String catalog = connection.getCatalog();
            String key = meta.getURL() + "|" + catalog + "|" + table;
            Boolean known = PRESENT.get(key);
            if (known == null) {
                known = exists(connection, catalog, table) || exists(connection, catalog, table.toUpperCase(Locale.ROOT));
                PRESENT.put(key, known);
                if (!known) {
                    log.warn("[absent-table] 库 {} 没有表 {}，相关功能未启用：读取按空表处理，写入会失败", catalog, table);
                }
            }
            return known;
        } catch (SQLException e) {
            throw new DataAccessResourceFailureException("查不到表 " + table + " 是否存在", e);
        }
    }

    private static boolean exists(Connection connection, String catalog, String table) throws SQLException {
        try (var rs = connection.getMetaData().getTables(catalog, null, table.replace("_", "\\_"), null)) {
            return rs.next();
        }
    }
}
