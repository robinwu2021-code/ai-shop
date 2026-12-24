package ai.neargo.shop.trade.mapper;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.spi.trade.IndustryFulfillmentPort.Reference;
import ai.neargo.shop.trade.entity.OrdAfterSale;
import ai.neargo.shop.trade.mapper.IndustryOrderAmendmentRows.Applied;
import ai.neargo.shop.trade.mapper.IndustryOrderAmendmentRows.Draft;
import ai.neargo.shop.trade.mapper.IndustryOrderAmendmentRows.FeeApplication;
import ai.neargo.shop.trade.mapper.IndustryOrderAmendmentRows.FeeLine;
import ai.neargo.shop.trade.mapper.IndustryOrderAmendmentRows.Journal;
import ai.neargo.shop.trade.mapper.IndustryOrderAmendmentRows.Line;
import ai.neargo.shop.trade.order.machine.aftersale.AfterSaleStatus;
import ai.neargo.shop.trade.service.DeliveryTaskCodes;
import ai.neargo.shop.trade.support.IndustryFulfillmentCodes;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.util.List;

import javax.sql.DataSource;

/**
 * 行业单改单（退菜、改费用）的读写：{@code ord_after_sale} 与 {@code ord_after_sale_item}。
 *
 * <p>同一张表还装顾客售后，靠 {@code type} 分开，这里的每条语句都带上它。改单只改应收、不退钱，办完就是 {@code CLOSED}；
 * 没办完的停在 {@code APPLIED}，厨房那一步看 {@code kitchen_status}。应收一共调了多少由已办完的改单加总，不另存。
 */
@Repository
public class IndustryOrderAmendmentMapper {
    /** 行业单的改单，拼进别处的条件用 */
    public static final String TYPES = "('" + OrdAfterSale.RETURN_DISH + "','" + OrdAfterSale.AMEND + "')";
    /** 已经算进应收的改单 */
    public static final String APPLIED = "a.type IN " + TYPES + " AND a.status='" + AfterSaleStatus.CLOSED.name() + "'";

    private static final String PENDING = "type='" + OrdAfterSale.RETURN_DISH + "' AND status='"
            + AfterSaleStatus.APPLIED.name() + "'";
    private static final String SUM_OF_LINES = " FROM ord_after_sale_item l JOIN ord_after_sale a"
            + " ON a.after_sale_no=l.after_sale_no WHERE a.tenant_no=? AND a.entity_no=? AND a.store_order_no=?"
            + " AND a.source_system=? AND " + APPLIED + " AND l.item_id=?";

    private static final RowMapper<Journal> JOURNAL = (r, n) -> new Journal(
            r.getLong("id"),
            r.getString("tenant_no"),
            r.getString("entity_no"),
            r.getString("store_no"),
            r.getString("pay_group_no"),
            r.getString("store_order_no"),
            r.getString("after_sale_no"),
            r.getString("source_request_key"),
            r.getString("source_request_hash"),
            r.getString("type"),
            r.getString("review_no"),
            AfterSaleStatus.CLOSED.name().equals(r.getString("status")),
            r.getString("actor_no"),
            r.getString("reason"),
            r.getString("currency"),
            r.getLong("receivable_delta_minor"));
    private static final RowMapper<Line> LINE = (r, n) -> new Line(
            r.getLong("item_id"),
            r.getBigDecimal("quantity"),
            r.getString("disposition"),
            r.getLong("receivable_reduction_minor"),
            r.getLong("net_reduction_minor"),
            r.getLong("tax_reduction_minor"));

    private final JdbcTemplate db;

    public IndustryOrderAmendmentMapper(@Qualifier(ModuleDataSources.TRADE_DATA_SOURCE) DataSource ds) {
        db = new JdbcTemplate(ds);
    }

    public Journal byKey(Reference ref, String operation) {
        var rows = db.query(
                "SELECT * FROM ord_after_sale WHERE tenant_no=? AND entity_no=? AND store_no=? AND source_system=?"
                        + " AND source_request_key=? AND type IN " + TYPES,
                JOURNAL, ref.scope().tenantNo(), ref.scope().entityNo(), ref.scope().storeNo(),
                ref.source().sourceSystem(), operation);
        return rows.isEmpty() ? null : rows.getFirst();
    }

    public List<Journal> pending(int limit) {
        return db.query("SELECT * FROM ord_after_sale WHERE " + PENDING + " ORDER BY updated_at LIMIT ?",
                JOURNAL, limit);
    }

    public List<Line> lines(String no) {
        return db.query("SELECT * FROM ord_after_sale_item WHERE after_sale_no=? AND line_kind='GOODS'"
                        + " ORDER BY item_id",
                LINE, no);
    }

    /** 这一行已经退了几份，不管东西怎么处置 */
    public BigDecimal reduced(Reference ref, Long item) {
        return db.queryForObject("SELECT COALESCE(SUM(l.quantity),0)" + SUM_OF_LINES, BigDecimal.class,
                line(ref, item));
    }

    /** 其中没做就撤掉的 */
    public BigDecimal cancelled(Reference ref, Long item) {
        return db.queryForObject("SELECT COALESCE(SUM(l.quantity),0)" + SUM_OF_LINES + " AND l.disposition='CANCEL'",
                BigDecimal.class, line(ref, item));
    }

    /** 这张改单之前，可能免掉交付的份数：撤掉的和报损的 */
    public BigDecimal releasableBefore(Reference ref, Long item, Long amendment) {
        return db.queryForObject("SELECT COALESCE(SUM(l.quantity),0)" + SUM_OF_LINES
                        + " AND l.disposition IN ('CANCEL','LOSS') AND a.id<?",
                BigDecimal.class, ref.scope().tenantNo(), ref.scope().entityNo(), ref.subOrderNo(),
                ref.source().sourceSystem(), item, amendment);
    }

    public long moneyReduced(Reference ref, Long item) {
        return db.queryForObject("SELECT COALESCE(SUM(l.receivable_reduction_minor),0)" + SUM_OF_LINES,
                Long.class, line(ref, item));
    }

    public long netReduced(Reference ref, Long item) {
        return db.queryForObject("SELECT COALESCE(SUM(l.net_reduction_minor),0)" + SUM_OF_LINES,
                Long.class, line(ref, item));
    }

    public long feeLineAdjustment(Reference ref, Long item) {
        return db.queryForObject("SELECT COALESCE(SUM(l.fee_adjust_minor),0)" + SUM_OF_LINES,
                Long.class, line(ref, item));
    }

    private static Object[] line(Reference ref, Long item) {
        return new Object[] {ref.scope().tenantNo(), ref.scope().entityNo(), ref.subOrderNo(),
                ref.source().sourceSystem(), item};
    }

    /** 这张支付单的应收一共被改单调了多少，负数是减 */
    public long receivableAdjustment(String tenantNo, String entityNo, String orderNo) {
        return db.queryForObject("SELECT COALESCE(SUM(a.receivable_delta_minor),0) FROM ord_after_sale a WHERE"
                        + " a.tenant_no=? AND a.entity_no=? AND a.store_order_no IN"
                        + " (SELECT store_order_no FROM ord_store_order WHERE pay_group_no=?) AND " + APPLIED,
                Long.class, tenantNo, entityNo, orderNo);
    }

    public long pendingAmendments(String tenant, String sub) {
        return db.queryForObject("SELECT COUNT(*) FROM ord_after_sale WHERE tenant_no=? AND store_order_no=? AND "
                + PENDING, Long.class, tenant, sub);
    }

    public long pendingFulfillments(String tenant, String sub) {
        return db.queryForObject("SELECT COUNT(*) FROM ord_fulfillment WHERE tenant_no=? AND store_order_no=?"
                        + " AND source_system<>'" + DeliveryTaskCodes.SOURCE_SYSTEM + "' AND status IN ('"
                        + IndustryFulfillmentCodes.PENDING + "','" + IndustryFulfillmentCodes.DOING + "')",
                Long.class, tenant, sub);
    }

    public void insert(Draft d) {
        db.update("INSERT INTO ord_after_sale(tenant_no,entity_no,store_no,pay_group_no,store_order_no,after_sale_no,"
                        + "source_system,source_request_key,source_request_hash,type,review_no,status,kitchen_status,"
                        + "refund_status,actor_no,reason,currency,receivable_delta_minor,net_delta_minor,"
                        + "tax_delta_minor,created_by,updated_by,created_at,updated_at)"
                        + " VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,'NONE',?,?,?,?,?,?,?,?,CURRENT_TIMESTAMP(3),"
                        + "CURRENT_TIMESTAMP(3))",
                d.reference().scope().tenantNo(), d.reference().scope().entityNo(), d.reference().scope().storeNo(),
                d.reference().orderNo(), d.reference().subOrderNo(), d.amendmentNo(),
                d.reference().source().sourceSystem(), d.operationKey(), d.requestHash(), d.type(), d.sourceReturnNo(),
                (d.closed() ? AfterSaleStatus.CLOSED : AfterSaleStatus.APPLIED).name(),
                d.sourceReturnNo() == null ? null : "PENDING", d.actorNo(), d.reason(), d.currency(),
                d.receivableDeltaMinor(), d.netDeltaMinor(), d.taxDeltaMinor(), d.actorNo(), d.actorNo());
    }

    /** {@code qty} 是顾客售后退几件，这里不用，份数记在 {@code quantity} */
    public void insertLine(Draft d, Line line) {
        db.update("INSERT INTO ord_after_sale_item(tenant_no,store_order_no,after_sale_no,item_id,qty,line_kind,"
                        + "quantity,disposition,receivable_reduction_minor,net_reduction_minor,tax_reduction_minor,"
                        + "created_by) VALUES(?,?,?,?,0,'GOODS',?,?,?,?,?,?)",
                d.reference().scope().tenantNo(), d.reference().subOrderNo(), d.amendmentNo(), line.orderItemId(),
                line.quantity(), line.disposition(), line.receivableReductionMinor(), line.netReductionMinor(),
                line.taxReductionMinor(), d.actorNo());
    }

    public void insertFeeLine(Draft d, FeeLine line) {
        db.update("INSERT INTO ord_after_sale_item(tenant_no,store_order_no,after_sale_no,item_id,qty,line_kind,"
                        + "fee_adjust_minor,created_by) VALUES(?,?,?,?,0,'FEE',?,?)",
                d.reference().scope().tenantNo(), d.reference().subOrderNo(), d.amendmentNo(), line.orderItemId(),
                line.amountMinor(), d.actorNo());
    }

    public void confirm(Long id, String actor) {
        db.update("UPDATE ord_after_sale SET status='" + AfterSaleStatus.CLOSED.name() + "',kitchen_status='HANDLED',"
                + "updated_by=? WHERE id=? AND " + PENDING, actor, id);
    }

    /** 放回库存的结果不明，等补做 */
    public void unknown(Long id) {
        db.update("UPDATE ord_after_sale SET kitchen_status='VOIDING' WHERE id=? AND " + PENDING, id);
    }

    public FeeApplication feeApplication(Reference ref, String no) {
        var rows =
                db.query(
                        "SELECT quote_no,rule_no,revision_no,scope_no,fee_minor FROM"
                            + " ord_pricing_fee_application WHERE entity_no=? AND store_no=? AND"
                            + " application_no=? AND order_no=? AND sub_order_no=?",
                        (r, n) ->
                                new FeeApplication(
                                        r.getString(1),
                                        r.getString(2),
                                        r.getString(3),
                                        r.getString(4),
                                        r.getLong(5)),
                        ref.scope().entityNo(),
                        ref.scope().storeNo(),
                        no,
                        ref.orderNo(),
                        ref.subOrderNo());
        return rows.size() == 1 ? rows.getFirst() : null;
    }

    public String quoteResult(Reference ref, String quote) {
        var rows =
                db.query(
                        "SELECT result_snapshot FROM ord_price_quote WHERE tenant_no=? AND"
                                + " entity_no=? AND store_no=? AND quote_no=?",
                        (r, n) -> r.getString(1),
                        ref.scope().tenantNo(),
                        ref.scope().entityNo(),
                        ref.scope().storeNo(),
                        quote);
        return rows.size() == 1 ? rows.getFirst() : null;
    }

    public List<Applied> applied(Reference ref) {
        return db.query("SELECT a.after_sale_no,a.source_request_hash,a.type,a.receivable_delta_minor"
                        + " FROM ord_after_sale a WHERE a.tenant_no=? AND a.entity_no=? AND a.store_order_no=?"
                        + " AND a.source_system=? AND " + APPLIED + " ORDER BY a.id",
                (r, n) -> new Applied(r.getString(1), r.getString(2), r.getString(3), r.getLong(4)),
                ref.scope().tenantNo(), ref.scope().entityNo(), ref.subOrderNo(), ref.source().sourceSystem());
    }
}
