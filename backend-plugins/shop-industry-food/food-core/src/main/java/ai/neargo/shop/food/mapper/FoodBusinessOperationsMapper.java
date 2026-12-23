package ai.neargo.shop.food.mapper;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.config.FoodFeatures;
import java.util.stream.Collectors;
import java.util.Collections;
import java.util.Collection;
import java.util.Arrays;
import java.util.ArrayList;
import ai.neargo.shop.food.entity.FnbBusinessSharePlan;
import ai.neargo.shop.food.entity.FnbReturn;
import ai.neargo.shop.food.entity.FoodBusinessOperationRow;

import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import javax.sql.DataSource;

/**
 * 点餐业务的跨表查询与写入。预点单、批次、归属、桌车在行业库，结账、退菜、分开付在交易库；
 * 服务费、服务单、预点、个案、叫号通知还没定去处，留在主库，功能没打开时表不存在，读一律当作没有。
 * 一条 SQL 只碰一个库：跨库的判断先按预点单取号，再到另一个库按号查。
 */
public class FoodBusinessOperationsMapper {
    private final JdbcTemplate db;
    private final JdbcTemplate trade;
    private final JdbcTemplate main;
    private final FoodFeatures features;

    /** 单库：三个句柄是同一个库，功能全开。 */
    public FoodBusinessOperationsMapper(DataSource source) {
        this(source, source, source, FoodFeatures.ALL);
    }

    public FoodBusinessOperationsMapper(DataSource industry, DataSource trade, DataSource main, FoodFeatures features) {
        this.db = new JdbcTemplate(industry);
        this.trade = new JdbcTemplate(trade);
        this.main = new JdbcTemplate(main);
        this.features = features;
    }

    private static String marks(Collection<?> values) {
        return "(" + String.join(",", Collections.nCopies(values.size(), "?")) + ")";
    }

    private static Object[] args(Collection<?> values, Object... before) {
        var all = new ArrayList<Object>(Arrays.asList(before));
        all.addAll(values);
        return all.toArray();
    }

    /** 一批菜现在归哪张预点单，规则见 {@link DishOwnership}；会有多行，取的时候要去重。 */
    private static final String OWNED_BY_CHECK =
            " FROM fnb_order_batch b LEFT JOIN fnb_order_line l ON l.tenant_no=b.tenant_no AND"
                    + " l.entity_no=b.entity_no AND l.batch_no=b.batch_no AND l.deleted=0 LEFT JOIN"
                    + " fnb_check_line_membership lm ON lm.tenant_no=b.tenant_no AND lm.entity_no=b.entity_no AND"
                    + " lm.active_line_no=l.food_line_no AND lm.deleted=0 LEFT JOIN fnb_check_batch_membership bm ON"
                    + " bm.tenant_no=b.tenant_no AND bm.entity_no=b.entity_no AND bm.batch_no=b.batch_no AND"
                    + " bm.deleted=0 AND bm.detached_at IS NULL" + DishOwnership.JOIN_PORTIONS;
    private static final String OWNED_WHERE =
            " WHERE b.tenant_no='MAIN' AND b.entity_no=? AND b.store_no=? AND b.deleted=0 AND "
                    + DishOwnership.OWNER + "=?";

    private static List<FoodBusinessOperationRow> rows(List<Map<String, Object>> rows) {
        return rows.stream().map(FoodBusinessOperationRow::new).toList();
    }

    private static void require(boolean enabled) {
        if (!enabled) throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
    }

    public List<FoodBusinessOperationRow> sourceEvidence(
            String kind, String entity, String store, String sourceNo, boolean lock) {
        String table, column;
        switch (kind) {
            case "CHECK" -> {
                table = "fnb_check";
                column = "check_no";
            }
            case "BATCH" -> {
                table = "fnb_order_batch";
                column = "batch_no";
            }
            // 订位、排队在行业库（ADR-068 修订二），见 FoodIndustryOperationsMapper#sourceEvidence。
            case "PREORDER" -> {
                table = "fnb_reservation_preorder";
                column = "preorder_no";
            }
            default -> throw new IllegalArgumentException("Unsupported operational source");
        }
        if ("PREORDER".equals(kind) && !features.reservationPreorders()) return List.of();
        return rows(
                ("PREORDER".equals(kind) ? main : db).queryForList(
                        "SELECT * FROM "
                                + table
                                + " WHERE tenant_no='MAIN' AND deleted=0 AND entity_no=? AND"
                                + " store_no=? AND "
                                + column
                                + "=?"
                                // 预点单不属于调用方：只读它，不锁（开发方案 §3.1）。
                                + (lock && !"CHECK".equals(kind) ? " FOR UPDATE" : ""),
                        entity,
                        store,
                        sourceNo));
    }

    public List<FoodBusinessOperationRow> operationCases(
            String entity, String store, String status) {
        if (!features.operationCases()) return List.of();
        if (status == null)
            return rows(
                    main.queryForList(
                            "SELECT * FROM fnb_operation_case WHERE entity_no=? AND store_no=?"
                                    + " ORDER BY created_at,case_no LIMIT 200",
                            entity,
                            store));
        return rows(
                main.queryForList(
                        "SELECT * FROM fnb_operation_case WHERE entity_no=? AND store_no=? AND"
                                + " status=? ORDER BY created_at,case_no LIMIT 200",
                        entity,
                        store,
                        status));
    }

    public List<FoodBusinessOperationRow> checkBusinessGuardSelectOrderBatch(
            String e, String store, String batch, String e2, String store2, String batch2) {
        return rows(
                db.queryForList(
                        "SELECT b.check_no FROM fnb_order_batch b WHERE b.entity_no=? AND"
                            + " b.store_no=? AND b.batch_no=? AND b.tenant_no='MAIN' AND b.deleted=0"
                            + " AND NOT EXISTS(SELECT 1 FROM fnb_order_line ol WHERE ol.tenant_no=b.tenant_no"
                            + " AND ol.entity_no=b.entity_no AND ol.batch_no=b.batch_no AND ol.deleted=0) UNION SELECT"
                            + " " + DishOwnership.OWNER + " AS check_no FROM"
                            + " fnb_order_batch b JOIN fnb_order_line l ON l.entity_no=b.entity_no"
                            + " AND l.tenant_no=b.tenant_no AND l.deleted=0 AND l.batch_no=b.batch_no LEFT JOIN fnb_check_line_membership lm ON"
                            + " lm.tenant_no=l.tenant_no AND lm.entity_no=l.entity_no AND lm.deleted=0 AND lm.active_line_no=l.food_line_no LEFT"
                            + " JOIN fnb_check_batch_membership bm ON bm.tenant_no=b.tenant_no AND bm.entity_no=b.entity_no AND"
                            + " bm.batch_no=b.batch_no AND bm.detached_at IS NULL AND bm.deleted=0" + DishOwnership.JOIN_PORTIONS
                            + " WHERE b.tenant_no='MAIN' AND b.deleted=0 AND b.entity_no=? AND b.store_no=? AND b.batch_no=? ORDER BY"
                            + " check_no",
                        e,
                        store,
                        batch,
                        e2,
                        store2,
                        batch2));
    }

    /** 这几道菜现在所在的帐单，按编号排序（锁的顺序）；给了份号时，分过份的菜只看那几份。 */
    public List<String> checkBusinessGuardDishChecks(String e, String store, String batch, Collection<String> dishes,
            Collection<String> portionNos) {
        if (dishes.isEmpty()) return List.of();
        var values = new ArrayList<Object>(dishes);
        values.addAll(portionNos);
        return db.queryForList("SELECT DISTINCT " + DishOwnership.OWNER + " AS check_no" + OWNED_BY_CHECK
                + " WHERE b.tenant_no='MAIN' AND b.deleted=0 AND b.entity_no=? AND b.store_no=? AND b.batch_no=? AND "
                + DishOwnership.OWNER + " IS NOT NULL AND l.food_line_no IN " + marks(dishes)
                + (portionNos.isEmpty() ? "" : " AND (p.id IS NULL OR p.portion_no IN " + marks(portionNos) + ")")
                + " ORDER BY check_no", String.class, args(values, e, store, batch));
    }

    public long checkBusinessGuardPendingReturns(String entity, String store, String check) {
        var batches = db.queryForList("SELECT DISTINCT b.batch_no" + OWNED_BY_CHECK + OWNED_WHERE,
                String.class, entity, store, check);
        if (batches.isEmpty()) return 0;
        return trade.queryForObject("SELECT COUNT(*) FROM fnb_return WHERE tenant_no='MAIN' AND entity_no=? AND store_no=?"
                + " AND deleted=0 AND status IN ('" + FnbReturn.BUSINESS_REQUESTED + "','" + FnbReturn.APPROVAL_PENDING
                + "','" + FnbReturn.APPROVAL_UNKNOWN + "') AND batch_no IN " + marks(batches),
                Long.class, args(batches, entity, store));
    }

    public List<FoodBusinessOperationRow> checkBusinessGuardSelectCheck(
            String entity, String store, String check) {
        return rows(
                db.queryForList(
                        "SELECT status,service_state FROM fnb_check WHERE tenant_no='MAIN' AND"
                            + " deleted=0 AND entity_no=? AND store_no=? AND check_no=? FOR UPDATE",
                        entity,
                        store,
                        check));
    }

    /** 同上一条，不加行锁。 */
    public List<FoodBusinessOperationRow> checkBusinessGuardReadCheck(
            String entity, String store, String check) {
        return rows(
                db.queryForList(
                        "SELECT status,service_state FROM fnb_check WHERE tenant_no='MAIN' AND"
                            + " deleted=0 AND entity_no=? AND store_no=? AND check_no=?",
                        entity,
                        store,
                        check));
    }

    public Long checkBusinessGuardCountCheckFreeze(String entity, String store, String check) {
        return db.queryForObject(
                "SELECT COUNT(*) FROM fnb_check_freeze WHERE entity_no=? AND store_no=? AND"
                        + " active_check_no=?",
                Long.class,
                entity,
                store,
                check);
    }

    /** 正在结账的明细：直接记着这张预点单，或者记着这张预点单名下批次的零售订单。 */
    public Long checkBusinessGuardCountSettlementItem(String entity, String store, String check) {
        // 后付不建零售订单的批次没有订单对应，靠结账明细自己的 check_no 命中
        var roots = db.queryForList("SELECT DISTINCT k.payment_root_no" + OWNED_BY_CHECK
                + " JOIN fnb_core_order_binding k ON k.entity_no=b.entity_no AND k.batch_no=b.batch_no" + OWNED_WHERE
                + " AND k.payment_root_no IS NOT NULL", String.class, entity, store, check);
        return trade.queryForObject("SELECT COUNT(*) FROM fnb_settlement_item i JOIN fnb_settlement s ON"
                + " s.entity_no=i.entity_no AND s.settlement_no=i.settlement_no WHERE i.entity_no=? AND s.store_no=?"
                + " AND i.deleted=0 AND s.deleted=0 AND s.status IN ('FROZEN','COLLECTING') AND (i.check_no=?"
                + (roots.isEmpty() ? "" : " OR i.payment_root_no IN " + marks(roots)) + ")",
                Long.class, args(roots, entity, store, check));
    }

    public int checkBusinessGuardUpdateBusinessSharePlan(
            String value1, String actor, String entity, String store, String check) {
        return trade.update(
                "UPDATE fnb_business_share_plan SET"
                    + " status='" + FnbBusinessSharePlan.CANCELLED_BUSINESS_ONLY + "',active_check_no=NULL,cancellation_reason=?,updated_by=?,updated_at=UTC_TIMESTAMP(3),version=version+1"
                    + " WHERE entity_no=? AND store_no=? AND active_check_no=? AND status IN"
                    + " ('" + FnbBusinessSharePlan.DRAFT_BUSINESS_ONLY + "','" + FnbBusinessSharePlan.CONFIRMED_BUSINESS_ONLY + "')",
                value1,
                actor,
                entity,
                store,
                check);
    }

    public List<FoodBusinessOperationRow> checkCollaborationSelectOrderLine(
            String e, String store, String check) {
        return rows(
                db.queryForList(
                        "SELECT l.food_line_no,l.source_line_ref,l.batch_no,l.qty,l.unit,l.version"
                            + " AS line_version,l.seat_no,l.selection_version,b.status,b.version AS"
                            + " batch_version,b.quote_ref,b.quote_hash,bm.membership_no,bm.version"
                            + " AS membership_version,lm.membership_no AS"
                            + " line_membership_no,lm.version AS line_membership_version FROM"
                            + " fnb_order_line l JOIN fnb_order_batch b ON b.entity_no=l.entity_no"
                            + " AND b.batch_no=l.batch_no LEFT JOIN fnb_check_line_membership lm ON"
                            + " lm.tenant_no=l.tenant_no AND lm.entity_no=l.entity_no AND lm.deleted=0 AND lm.active_line_no=l.food_line_no LEFT"
                            + " JOIN fnb_check_batch_membership bm ON bm.tenant_no=b.tenant_no AND bm.entity_no=b.entity_no AND"
                            + " bm.batch_no=b.batch_no AND bm.detached_at IS NULL AND bm.deleted=0"
                            + " WHERE b.entity_no=? AND b.store_no=? AND l.deleted=0 AND"
                            + " b.deleted=0 AND " + DishOwnership.HELD_BY
                            + " ORDER BY l.batch_no,l.food_line_no FOR UPDATE",
                        e,
                        store,
                        check,
                        check));
    }

    public List<FoodBusinessOperationRow> checkCollaborationSelectOrderLine2(
            String e, String store, String line) {
        return rows(
                db.queryForList(
                        "SELECT DISTINCT " + DishOwnership.OWNER + " AS current_check_no"
                            + " FROM fnb_order_line l JOIN fnb_order_batch b ON"
                            + " b.entity_no=l.entity_no AND b.batch_no=l.batch_no LEFT JOIN"
                            + " fnb_check_line_membership lm ON lm.entity_no=l.entity_no AND"
                            + " lm.active_line_no=l.food_line_no LEFT JOIN"
                            + " fnb_check_batch_membership bm ON bm.entity_no=b.entity_no AND"
                            + " bm.batch_no=b.batch_no AND bm.detached_at IS NULL AND bm.deleted=0" + DishOwnership.JOIN_PORTIONS
                            + " WHERE b.entity_no=? AND b.store_no=? AND l.food_line_no=? AND"
                            + " l.deleted=0 AND b.deleted=0",
                        e,
                        store,
                        line));
    }

    public List<FoodBusinessOperationRow> checkCollaborationSelectOrderLine3(
            String e, String store, String check) {
        return rows(
                db.queryForList(
                        "SELECT l.food_line_no FROM fnb_order_line l JOIN fnb_order_batch b ON"
                            + " b.entity_no=l.entity_no AND b.batch_no=l.batch_no LEFT JOIN"
                            + " fnb_check_line_membership lm ON lm.entity_no=l.entity_no AND"
                            + " lm.active_line_no=l.food_line_no LEFT JOIN"
                            + " fnb_check_batch_membership bm ON bm.entity_no=b.entity_no AND"
                            + " bm.batch_no=b.batch_no AND bm.detached_at IS NULL AND bm.deleted=0"
                            + " WHERE b.entity_no=? AND b.store_no=? AND l.deleted=0 AND"
                            + " b.deleted=0 AND " + DishOwnership.HELD_BY
                            + " ORDER BY l.food_line_no FOR UPDATE",
                        e,
                        store,
                        check,
                        check));
    }

    /** 还没有结果的送单；被拒的（FAILED）没有送成，不算 */
    public Long checkCollaborationCountOrderBatch(String e, String store, String check) {
        return db.queryForObject(
                "SELECT COUNT(*) FROM fnb_order_batch WHERE entity_no=? AND store_no=? AND"
                        + " check_no=? AND deleted=0 AND status NOT IN ('ACCEPTED','CANCELLED','FAILED')",
                Long.class,
                e,
                store,
                check);
    }

    public Long checkCollaborationCountReturnItem(String e, String line) {
        return trade.queryForObject(
                "SELECT COUNT(*) FROM fnb_return_item i JOIN fnb_return r ON"
                    + " r.entity_no=i.entity_no AND r.return_no=i.return_no WHERE i.entity_no=? AND"
                    + " i.food_line_no=? AND i.deleted=0 AND r.deleted=0 AND r.status NOT IN"
                    + " ('REJECTED','CANCELLED','CLOSED','APPROVED')",
                Long.class,
                e,
                line);
    }

    public int checkCollaborationUpdateCheck(String actor, String e, String store, String check) {
        return db.update(
                "UPDATE fnb_check SET"
                    + " service_state='RELEASED',version=version+1,updated_by=?,updated_at=UTC_TIMESTAMP(3)"
                    + " WHERE entity_no=? AND store_no=? AND check_no=?",
                actor,
                e,
                store,
                check);
    }

    public List<FoodBusinessOperationRow> checkCollaborationSelectOrderBatch(
            String entity, String store, String batch) {
        return rows(
                db.queryForList(
                        "SELECT check_no,status FROM fnb_order_batch WHERE tenant_no='MAIN' AND"
                            + " deleted=0 AND entity_no=? AND store_no=? AND batch_no=? FOR UPDATE",
                        entity,
                        store,
                        batch));
    }

    public Long checkCollaborationCountCheckLineMembership(String entity, String batch) {
        return db.queryForObject(
                "SELECT COUNT(*) FROM fnb_check_line_membership WHERE entity_no=? AND batch_no=?"
                        + " AND active_line_no IS NOT NULL",
                Long.class,
                entity,
                batch);
    }

    public List<FoodBusinessOperationRow> checkCollaborationSelectCheckBatchMembership(
            String entity, String batch) {
        return rows(
                db.queryForList(
                        "SELECT membership_no,check_no FROM fnb_check_batch_membership WHERE"
                            + " entity_no=? AND batch_no=? AND deleted=0 AND detached_at IS NULL"
                            + " FOR UPDATE",
                        entity,
                        batch));
    }

    public Long checkCollaborationCountReturn(String entity, String store, String batch) {
        var lines = db.queryForList("SELECT food_line_no FROM fnb_order_line WHERE entity_no=? AND batch_no=?",
                String.class, entity, batch);
        if (lines.isEmpty()) return 0L;
        return trade.queryForObject("SELECT COUNT(*) FROM fnb_return r JOIN fnb_return_item i ON"
                + " i.entity_no=r.entity_no AND i.return_no=r.return_no WHERE r.entity_no=? AND r.store_no=? AND"
                + " r.deleted=0 AND i.deleted=0 AND r.status<>'REJECTED' AND i.food_line_no IN " + marks(lines),
                Long.class, args(lines, entity, store));
    }

    public int checkCollaborationUpdateCheckBatchMembership(
            String actor, String entity, String batch) {
        return db.update(
                "UPDATE fnb_check_batch_membership SET"
                    + " detached_at=UTC_TIMESTAMP(3),updated_at=UTC_TIMESTAMP(3),updated_by=?,version=version+1"
                    + " WHERE entity_no=? AND batch_no=? AND detached_at IS NULL AND deleted=0",
                actor,
                entity,
                batch);
    }

    public int checkCollaborationInsertCheckBatchMembership(
            String entity,
            String value2,
            String checkNo,
            String batch,
            String op,
            String actor,
            String actor2) {
        return db.update(
                "INSERT INTO fnb_check_batch_membership"
                    + " (entity_no,membership_no,check_no,batch_no,attached_at,operation_no,created_at,updated_at,created_by,updated_by)"
                    + " VALUES (?,?,?,?,UTC_TIMESTAMP(3),?,UTC_TIMESTAMP(3),UTC_TIMESTAMP(3),?,?)",
                entity,
                value2,
                checkNo,
                batch,
                op,
                actor,
                actor2);
    }

    public int checkCollaborationUpdateCheck2(
            String actor, String entity, String store, String checkNo, long version) {
        return db.update(
                "UPDATE fnb_check SET version=version+1,updated_by=?,updated_at=UTC_TIMESTAMP(3)"
                        + " WHERE entity_no=? AND store_no=? AND check_no=? AND version=?",
                actor,
                entity,
                store,
                checkNo,
                version);
    }

    public int checkCollaborationUpdateCheckCart2(
            String actor, String entity, String store, String checkNo) {
        return db.update(
                "UPDATE fnb_check_cart SET"
                    + " status='ARCHIVED',version=version+1,updated_by=?,updated_at=UTC_TIMESTAMP(3)"
                    + " WHERE entity_no=? AND store_no=? AND check_no=? AND status='OPEN'",
                actor,
                entity,
                store,
                checkNo);
    }

    public List<FoodBusinessOperationRow> checkCollaborationSelectOrderLine4(
            String e, String store, String line) {
        return rows(
                db.queryForList(
                        "SELECT l.food_line_no,l.batch_no,l.seat_no,l.qty,l.unit,b.check_no FROM"
                            + " fnb_order_line l JOIN fnb_order_batch b ON b.entity_no=l.entity_no"
                            + " AND b.batch_no=l.batch_no WHERE l.entity_no=? AND b.store_no=? AND"
                            + " l.food_line_no=? AND l.deleted=0 AND b.deleted=0 AND"
                            + " b.status='ACCEPTED' FOR UPDATE",
                        e,
                        store,
                        line));
    }

    public List<FoodBusinessOperationRow> checkCollaborationSelectCheckLineMembership(
            String e, String line) {
        return rows(
                db.queryForList(
                        "SELECT check_no FROM fnb_check_line_membership WHERE entity_no=? AND"
                                + " active_line_no=? FOR UPDATE",
                        e,
                        line));
    }

    public List<FoodBusinessOperationRow> checkCollaborationSelectCheckBatchMembership2(
            String e, String batchNo) {
        return rows(
                db.queryForList(
                        "SELECT check_no FROM fnb_check_batch_membership WHERE entity_no=? AND"
                                + " batch_no=? AND detached_at IS NULL AND deleted=0 FOR UPDATE",
                        e,
                        batchNo));
    }

    public Long checkCollaborationCountReturnItem2(String e, String line) {
        return trade.queryForObject(
                "SELECT COUNT(*) FROM fnb_return_item i JOIN fnb_return r ON"
                    + " r.entity_no=i.entity_no AND r.return_no=i.return_no WHERE i.entity_no=? AND"
                    + " i.food_line_no=? AND i.deleted=0 AND r.deleted=0 AND r.status<>'REJECTED'",
                Long.class,
                e,
                line);
    }

    public Long checkCollaborationCountSettlementItem(String e, String batchNo) {
        // 后付不建零售订单的批次没有订单对应：一桌结账的明细 scope_key 是 CHECK:<预点单>:<批次>
        var roots = db.queryForList("SELECT DISTINCT payment_root_no FROM fnb_core_order_binding WHERE entity_no=?"
                + " AND batch_no=? AND payment_root_no IS NOT NULL", String.class, e, batchNo);
        return trade.queryForObject("SELECT COUNT(*) FROM fnb_settlement_item i JOIN fnb_settlement s ON"
                + " s.entity_no=i.entity_no AND s.settlement_no=i.settlement_no WHERE i.entity_no=? AND"
                + " s.status IN ('FROZEN','COLLECTING') AND s.deleted=0 AND (i.scope_key LIKE CONCAT('CHECK:%:', ?)"
                + (roots.isEmpty() ? "" : " OR i.payment_root_no IN " + marks(roots)) + ")",
                Long.class, args(roots, e, batchNo));
    }

    /** 单行归属在这张帐单的菜，已受理的批次才算。改归属的都先锁帐单，这里不再锁行。 */
    public List<FoodBusinessOperationRow> checkRegroupOwnedLines(String e, String store, String check) {
        return rows(db.queryForList("SELECT lm.batch_no,lm.food_line_no,lm.source_seat_no,lm.qty,lm.unit"
                + " FROM fnb_check_line_membership lm JOIN fnb_order_batch b ON b.entity_no=lm.entity_no"
                + " AND b.batch_no=lm.batch_no AND b.deleted=0 AND b.status='ACCEPTED' WHERE lm.entity_no=?"
                + " AND lm.store_no=? AND lm.check_no=? AND lm.active_line_no IS NOT NULL AND lm.deleted=0"
                + " ORDER BY lm.food_line_no", e, store, check));
    }

    /** 整批归属在这张帐单（没移过的看下单那张）的已受理批次。 */
    public List<String> checkRegroupOwnedBatches(String e, String store, String check) {
        return db.queryForList("SELECT b.batch_no FROM fnb_order_batch b LEFT JOIN fnb_check_batch_membership bm"
                + " ON bm.entity_no=b.entity_no AND bm.batch_no=b.batch_no AND bm.detached_at IS NULL AND bm.deleted=0"
                + " WHERE b.tenant_no='MAIN' AND b.entity_no=? AND b.store_no=? AND b.deleted=0 AND b.status='ACCEPTED'"
                + " AND COALESCE(bm.check_no,b.check_no)=? ORDER BY b.batch_no", String.class, e, store, check);
    }

    public int checkCollaborationUpdateCheckLineMembership(String actor, String e, String line) {
        return db.update(
                "UPDATE fnb_check_line_membership SET"
                    + " active_line_no=NULL,detached_at=UTC_TIMESTAMP(3),version=version+1,updated_by=?,updated_at=UTC_TIMESTAMP(3)"
                    + " WHERE entity_no=? AND active_line_no=?",
                actor,
                e,
                line);
    }

    public int checkCollaborationInsertCheckLineMembership(
            String e,
            String store,
            String value3,
            String checkNo,
            String batchNo,
            String line,
            String line2,
            String seatNo,
            BigDecimal qty,
            String unit,
            String op,
            String actor,
            String actor2) {
        return db.update(
                "INSERT INTO fnb_check_line_membership"
                    + " (entity_no,store_no,membership_no,check_no,batch_no,food_line_no,active_line_no,source_seat_no,qty,unit,operation_no,attached_at,created_at,updated_at,created_by,updated_by)"
                    + " VALUES"
                    + " (?,?,?,?,?,?,?,?,?,?,?,UTC_TIMESTAMP(3),UTC_TIMESTAMP(3),UTC_TIMESTAMP(3),?,?)",
                e,
                store,
                value3,
                checkNo,
                batchNo,
                line,
                line2,
                seatNo,
                qty,
                unit,
                op,
                actor,
                actor2);
    }

    public int checkCollaborationUpdateCheck3(
            String actor, String e, String store, String checkNo, long version) {
        return db.update(
                "UPDATE fnb_check SET version=version+1,updated_by=?,updated_at=UTC_TIMESTAMP(3)"
                        + " WHERE entity_no=? AND store_no=? AND check_no=? AND version=?",
                actor,
                e,
                store,
                checkNo,
                version);
    }

    public int checkCollaborationUpdateCheckCart3(
            String actor, String e, String store, String checkNo) {
        return db.update(
                "UPDATE fnb_check_cart SET"
                    + " status='ARCHIVED',version=version+1,updated_by=?,updated_at=UTC_TIMESTAMP(3)"
                    + " WHERE entity_no=? AND store_no=? AND check_no=? AND status='OPEN'",
                actor,
                e,
                store,
                checkNo);
    }

    public int checkCollaborationInsertCheckFreeze(
            String entity,
            String store,
            String no,
            String check,
            String check2,
            String sourceHash,
            String reason,
            String actor,
            String actor2) {
        return db.update(
                "INSERT INTO fnb_check_freeze"
                    + " (entity_no,store_no,freeze_no,check_no,active_check_no,source_hash,status,reason,created_at,updated_at,created_by,updated_by)"
                    + " VALUES (?,?,?,?,?,?,'ACTIVE',?,UTC_TIMESTAMP(3),UTC_TIMESTAMP(3),?,?)",
                entity,
                store,
                no,
                check,
                check2,
                sourceHash,
                reason,
                actor,
                actor2);
    }

    public List<FoodBusinessOperationRow> checkCollaborationSelectCheckFreeze(
            String entity, String store, String no) {
        return rows(
                db.queryForList(
                        "SELECT check_no FROM fnb_check_freeze WHERE entity_no=? AND store_no=? AND"
                                + " freeze_no=?",
                        entity,
                        store,
                        no));
    }

    public List<FoodBusinessOperationRow> checkCollaborationSelectCheckFreeze2(
            String entity, String store, String no) {
        return rows(
                db.queryForList(
                        "SELECT * FROM fnb_check_freeze WHERE entity_no=? AND store_no=? AND"
                                + " freeze_no=? FOR UPDATE",
                        entity,
                        store,
                        no));
    }

    public Long checkCollaborationCountSettlementItem2(String entity, String check, String store) {
        return trade.queryForObject(
                "SELECT COUNT(*) FROM fnb_settlement_item i JOIN fnb_settlement s ON"
                        + " s.entity_no=i.entity_no AND s.settlement_no=i.settlement_no WHERE"
                        + " i.entity_no=? AND i.check_no=? AND s.store_no=? AND s.deleted=0 AND"
                        + " s.status<>'CANCELLED'",
                Long.class,
                entity,
                check,
                store);
    }

    public int checkCollaborationUpdateCheckFreeze(String actor, String no, String entity) {
        return db.update(
                "UPDATE fnb_check_freeze SET"
                    + " active_check_no=NULL,status='RELEASED',version=version+1,updated_at=UTC_TIMESTAMP(3),updated_by=?"
                    + " WHERE freeze_no=? AND entity_no=?",
                actor,
                no,
                entity);
    }

    public List<FoodBusinessOperationRow> checkCollaborationSelectCheck(
            String e, String s, String c) {
        return rows(
                db.queryForList(
                        "SELECT version FROM fnb_check WHERE entity_no=? AND store_no=? AND"
                                + " check_no=? AND deleted=0 FOR UPDATE",
                        e,
                        s,
                        c));
    }

    public int checkCollaborationInsertActionLog(
            String e,
            String s,
            String value3,
            String object,
            String action,
            String actor,
            String reason,
            String value8,
            String value9,
            String actor2,
            String actor3) {
        // 与公共填充写的其他操作记录同一口径（本机时区），读的一侧才换算得对
        var now = LocalDateTime.now();
        return db.update(
                "INSERT INTO fnb_operation_receipt"
                    + " (entity_no,store_no,operation_no,object_type,object_no,action,operator_no,reason,request_no,result_hash,created_at,updated_at,created_by,updated_by)"
                    + " VALUES (?,?,?,'CHECK',?,?,?,?,?,?,?,?,?,?)",
                e,
                s,
                value3,
                object,
                action,
                actor,
                reason,
                value8,
                value9,
                now,
                now,
                actor2,
                actor3);
    }

    public Long reservationPreorderCountReservationPreorder(
            String e, String s, String reservation) {
        return main.queryForObject(
                "SELECT COUNT(*) FROM fnb_reservation_preorder WHERE entity_no=? AND store_no=? AND"
                        + " active_reservation_no=?",
                Long.class,
                e,
                s,
                reservation);
    }

    public int reservationPreorderInsertReservationPreorder(
            String e,
            String s,
            String no,
            String reservation,
            String reservation2,
            LocalDateTime value6,
            String value7,
            String a,
            String a2) {
        return main.update(
                "INSERT INTO fnb_reservation_preorder"
                    + " (entity_no,store_no,preorder_no,reservation_no,active_reservation_no,status,cutoff_at,selection_snapshot,created_at,updated_at,created_by,updated_by)"
                    + " VALUES (?,?,?,?,?,'DRAFT',?,?,UTC_TIMESTAMP(3),UTC_TIMESTAMP(3),?,?)",
                e,
                s,
                no,
                reservation,
                reservation2,
                value6,
                value7,
                a,
                a2);
    }

    public int reservationPreorderUpdateReservationPreorder(
            String a, String a2, String e, String no) {
        return main.update(
                "UPDATE fnb_reservation_preorder SET"
                    + " status='PREPARING',prepare_actor=?,version=version+1,updated_by=?,updated_at=UTC_TIMESTAMP(3)"
                    + " WHERE entity_no=? AND preorder_no=?",
                a,
                a2,
                e,
                no);
    }

    public int reservationPreorderUpdateReservationPreorder2(
            String cartNo, String a, String e, String no) {
        return main.update(
                "UPDATE fnb_reservation_preorder SET"
                    + " status='READY',cart_no=?,version=version+1,updated_by=?,updated_at=UTC_TIMESTAMP(3)"
                    + " WHERE entity_no=? AND preorder_no=? AND status='PREPARING'",
                cartNo,
                a,
                e,
                no);
    }

    public int reservationPreorderUpdateReservationPreorder3(
            String hash, String value2, String a, String a2, String e, String no) {
        return main.update(
                "UPDATE fnb_reservation_preorder SET"
                    + " status='CONVERTING',conversion_hash=?,conversion_request=?,convert_actor=?,version=version+1,updated_by=?,updated_at=UTC_TIMESTAMP(3)"
                    + " WHERE entity_no=? AND preorder_no=?",
                hash,
                value2,
                a,
                a2,
                e,
                no);
    }

    public int reservationPreorderUpdateReservationPreorder4(
            String state, String batchNo, String state2, String a, String e, String no) {
        return main.update(
                "UPDATE fnb_reservation_preorder SET status=?,batch_no=?,active_reservation_no=CASE"
                        + " WHEN ?='CONVERTED' THEN NULL ELSE active_reservation_no"
                        + " END,version=version+1,updated_by=?,updated_at=UTC_TIMESTAMP(3) WHERE"
                        + " entity_no=? AND preorder_no=?",
                state,
                batchNo,
                state2,
                a,
                e,
                no);
    }

    public int reservationPreorderUpdateReservationPreorder5(
            String reason, String a, String e, String no) {
        return main.update(
                "UPDATE fnb_reservation_preorder SET"
                    + " status='CANCELLED',active_reservation_no=NULL,cancellation_reason=?,version=version+1,updated_by=?,updated_at=UTC_TIMESTAMP(3)"
                    + " WHERE entity_no=? AND preorder_no=?",
                reason,
                a,
                e,
                no);
    }

    public List<FoodBusinessOperationRow> reservationPreorderSelectReservationPreorder(
            String e, String s, String reservation, String no, boolean lock) {
        return rows(
                main.queryForList(
                        "SELECT * FROM fnb_reservation_preorder WHERE entity_no=? AND store_no=?"
                                + " AND reservation_no=? AND preorder_no=? AND deleted=0"
                                + (lock ? " FOR UPDATE" : ""),
                        e,
                        s,
                        reservation,
                        no));
    }

    public int businessOperationsUpdateCheck(
            String a, String a2, String e, String s, String sourceNo) {
        return db.update(
                "UPDATE fnb_check SET"
                    + " service_employee_no=?,version=version+1,updated_by=?,updated_at=UTC_TIMESTAMP(3)"
                    + " WHERE entity_no=? AND store_no=? AND check_no=? AND"
                    + " (service_employee_no IS NULL OR service_employee_no<>?)",
                a,
                a2,
                e,
                s,
                sourceNo,
                a);
    }

    public List<FoodBusinessOperationRow> businessOperationsSelectOperationCase(
            String e, String s, String active) {
        require(features.operationCases());
        return rows(
                main.queryForList(
                        "SELECT * FROM fnb_operation_case WHERE entity_no=? AND store_no=? AND"
                                + " active_source=?",
                        e,
                        s,
                        active));
    }

    public int businessOperationsInsertOperationCase(
            String e,
            String s,
            String no,
            String kind,
            String sourceNo,
            String active,
            String ownerNo,
            String sourceHash,
            String reason,
            String a,
            String a2) {
        require(features.operationCases());
        return main.update(
                "INSERT INTO fnb_operation_case"
                    + " (entity_no,store_no,case_no,source_kind,source_no,active_source,owner_no,status,source_hash,reason,created_at,updated_at,created_by,updated_by)"
                    + " VALUES (?,?,?,?,?,?,?,'OPEN',?,?,UTC_TIMESTAMP(3),UTC_TIMESTAMP(3),?,?)",
                e,
                s,
                no,
                kind,
                sourceNo,
                active,
                ownerNo,
                sourceHash,
                reason,
                a,
                a2);
    }

    public int businessOperationsUpdateOperationCase(String a, String e, String no) {
        return main.update(
                "UPDATE fnb_operation_case SET"
                    + " status='RECOVERING',version=version+1,updated_by=?,updated_at=UTC_TIMESTAMP(3)"
                    + " WHERE entity_no=? AND case_no=?",
                a,
                e,
                no);
    }

    public int businessOperationsUpdateOperationCase2(
            String sourceHash, String reason, String a, String e, String no) {
        return main.update(
                "UPDATE fnb_operation_case SET"
                    + " status='RESOLVED',active_source=NULL,resolution_hash=?,resolution_reason=?,version=version+1,updated_by=?,updated_at=UTC_TIMESTAMP(3)"
                    + " WHERE entity_no=? AND case_no=?",
                sourceHash,
                reason,
                a,
                e,
                no);
    }

    public List<FoodBusinessOperationRow> businessOperationsSelectOperationCase2(
            String e, String s, String no, boolean lock) {
        require(features.operationCases());
        return rows(
                main.queryForList(
                        "SELECT * FROM fnb_operation_case WHERE entity_no=? AND store_no=? AND"
                                + " case_no=?"
                                + (lock ? " FOR UPDATE" : ""),
                        e,
                        s,
                        no));
    }

    public int businessOperationsInsertActionLog(
            String e,
            String s,
            String value3,
            String no,
            String action,
            String a,
            String reason,
            String value8,
            String hash,
            String a2,
            String a3) {
        return db.update(
                "INSERT INTO fnb_operation_receipt"
                    + " (entity_no,store_no,operation_no,object_type,object_no,action,operator_no,reason,request_no,result_hash,created_at,updated_at,created_by,updated_by)"
                    + " VALUES"
                    + " (?,?,?,'OPERATIONS',?,?,?,?,?,?,UTC_TIMESTAMP(3),UTC_TIMESTAMP(3),?,?)",
                e,
                s,
                value3,
                no,
                action,
                a,
                reason,
                value8,
                hash,
                a2,
                a3);
    }

    /** 门店命令的回执：同一门店、同一命令、同一请求键只有一行；对象是门店自己。 */
    public int insertCommandReceipt(
            String e, String store, String no, String command, String keyHash, String actor, String hash) {
        return db.update(
                "INSERT INTO fnb_operation_receipt"
                        + " (entity_no,store_no,operation_no,object_type,object_no,action,request_no,request_hash,"
                        + "operator_no,created_at,updated_at,created_by,updated_by)"
                        + " VALUES (?,?,?,'COMMAND',?,?,?,?,?,UTC_TIMESTAMP(3),UTC_TIMESTAMP(3),?,?)",
                e, store, no, store, command, keyHash, hash, actor, actor, actor);
    }

    public int finishCommandReceipt(String result, String e, String store, String command, String keyHash) {
        return db.update(
                "UPDATE fnb_operation_receipt SET result_json=?,version=version+1,updated_at=UTC_TIMESTAMP(3)"
                        + " WHERE entity_no=? AND store_no=? AND object_type='COMMAND' AND object_no=? AND action=?"
                        + " AND request_no=?",
                result, e, store, store, command, keyHash);
    }

    public List<FoodBusinessOperationRow> commandReceipt(String e, String store, String command, String keyHash) {
        return rows(
                db.queryForList(
                        "SELECT operator_no,request_hash,result_json FROM fnb_operation_receipt"
                                + " WHERE entity_no=? AND store_no=? AND object_type='COMMAND' AND object_no=?"
                                + " AND action=? AND request_no=? FOR UPDATE",
                        e, store, store, command, keyHash));
    }

    /** 订单域批次状态（不加锁，补做扫描判断用）；批次不在返回 null。 */
    public String batchStatus(String e, String store, String batch) {
        var found =
                db.queryForList(
                        "SELECT status FROM fnb_order_batch WHERE entity_no=? AND store_no=? AND batch_no=?"
                                + " AND deleted=0",
                        String.class,
                        e,
                        store,
                        batch);
        return found.isEmpty() ? null : found.getFirst();
    }

    public List<FoodBusinessOperationRow> capacityOriginalBatch(
            String e, String store, String batch) {
        return rows(
                db.queryForList(
                        "SELECT cart_no,status FROM fnb_order_batch WHERE entity_no=? AND"
                                + " store_no=? AND batch_no=? AND deleted=0 FOR UPDATE",
                        e,
                        store,
                        batch));
    }

    public List<FoodBusinessOperationRow> reservationActivePreorders(
            String entity, String store, String reservation) {
        if (!features.reservationPreorders()) return List.of();
        return rows(
                main.queryForList(
                        "SELECT * FROM fnb_reservation_preorder WHERE entity_no=? AND store_no=?"
                                + " AND active_reservation_no=? ORDER BY preorder_no FOR UPDATE",
                        entity,
                        store,
                        reservation));
    }

    public int cancelReservationPreorder(
            String entity, String preorder, String reason, String actor) {
        if (!features.reservationPreorders()) return 0;
        return main.update(
                "UPDATE fnb_reservation_preorder SET"
                    + " status='CANCELLED',active_reservation_no=NULL,cancellation_reason=?,version=version+1,updated_at=UTC_TIMESTAMP(3),updated_by=?"
                    + " WHERE entity_no=? AND preorder_no=? AND status IN ('DRAFT','READY')",
                reason,
                actor,
                entity,
                preorder);
    }

    public List<FoodBusinessOperationRow> closeOperationCases(
            String entity, String store, LocalDateTime from, LocalDateTime until) {
        if (!features.operationCases()) return List.of();
        return rows(
                main.queryForList(
                        "SELECT"
                            + " case_no,source_kind,source_no,status,source_hash,resolution_hash,version"
                            + " FROM fnb_operation_case WHERE entity_no=? AND store_no=? AND"
                            + " created_at>=? AND created_at<? ORDER BY case_no",
                        entity,
                        store,
                        from,
                        until));
    }

    public List<FoodBusinessOperationRow> closeSourceReference(
            String entity, String store, String reference, LocalDate date) {
        return rows(
                db.queryForList(
                        "SELECT"
                            + " k.binding_no,k.payment_root_no,k.store_order_no,k.status,k.version,b.batch_no,b.business_date"
                            + " FROM fnb_core_order_binding k JOIN fnb_order_batch b ON"
                            + " b.entity_no=k.entity_no AND b.batch_no=k.batch_no WHERE"
                            + " b.entity_no=? AND b.store_no=? AND b.business_date=? AND"
                            + " k.deleted=0 AND b.deleted=0 AND (k.binding_no=? OR"
                            + " k.payment_root_no=? OR k.store_order_no=?) ORDER BY k.binding_no",
                        entity,
                        store,
                        date,
                        reference,
                        reference,
                        reference));
    }

    public int recordQueueNotice(
            String e,
            String store,
            String no,
            String ticket,
            long version,
            String contact,
            String actor) {
        if (!features.queueNotices()) return 0;
        return main.update(
                "INSERT INTO fnb_queue_notice"
                    + " (entity_no,store_no,notice_no,ticket_no,ticket_version,contact_ref,status,next_attempt_at,created_at,updated_at,created_by,updated_by)"
                    + " VALUES"
                    + " (?,?,?,?,?,?,'PENDING',UTC_TIMESTAMP(3),UTC_TIMESTAMP(3),UTC_TIMESTAMP(3),?,?)"
                    + " ON DUPLICATE KEY UPDATE ticket_no=VALUES(ticket_no)",
                e,
                store,
                no,
                ticket,
                version,
                contact,
                actor,
                actor);
    }

    public List<FoodBusinessOperationRow> queueNotices(String e, String store, String ticket) {
        if (!features.queueNotices()) return List.of();
        return rows(
                main.queryForList(
                        "SELECT * FROM fnb_queue_notice WHERE entity_no=? AND store_no=? AND"
                                + " ticket_no=? ORDER BY ticket_version",
                        e,
                        store,
                        ticket));
    }

    public List<FoodBusinessOperationRow> queueNotice(String e, String store, String no) {
        if (!features.queueNotices()) return List.of();
        return rows(
                main.queryForList(
                        "SELECT * FROM fnb_queue_notice WHERE entity_no=? AND store_no=? AND"
                                + " notice_no=?",
                        e,
                        store,
                        no));
    }

    public List<FoodBusinessOperationRow> dueQueueNotices(LocalDateTime now, int limit) {
        if (!features.queueNotices()) return List.of();
        return rows(
                main.queryForList(
                        "SELECT * FROM fnb_queue_notice WHERE status IN"
                            + " ('PENDING','ACCEPTED','UNKNOWN') AND next_attempt_at<=? ORDER BY"
                            + " next_attempt_at,id LIMIT ?",
                        now,
                        limit));
    }

    public int claimQueueNotice(
            String e,
            String store,
            String no,
            long version,
            LocalDateTime now,
            LocalDateTime lease) {
        return main.update(
                "UPDATE fnb_queue_notice SET"
                        + " next_attempt_at=?,version=version+1,updated_at=UTC_TIMESTAMP(3) WHERE"
                        + " entity_no=? AND store_no=? AND notice_no=? AND version=? AND"
                        + " next_attempt_at<=? AND status IN ('PENDING','ACCEPTED','UNKNOWN')",
                lease,
                e,
                store,
                no,
                version,
                now);
    }

    public int finishQueueNotice(
            String e,
            String store,
            String no,
            long version,
            String status,
            String receipt,
            String error,
            LocalDateTime next) {
        return main.update(
                "UPDATE fnb_queue_notice SET"
                    + " status=?,provider_ref=?,last_error=?,next_attempt_at=?,version=version+1,updated_at=UTC_TIMESTAMP(3)"
                    + " WHERE entity_no=? AND store_no=? AND notice_no=? AND version=?",
                status,
                receipt,
                error,
                next,
                e,
                store,
                no,
                version);
    }

    public List<FoodBusinessOperationRow> feeBindings(String e, String store, String check) {
        if (!features.fees()) return List.of();
        return rows(
                main.queryForList(
                        "SELECT * FROM fnb_fee_source_binding WHERE entity_no=? AND store_no=? AND"
                                + " (check_no IS NULL OR check_no=?) ORDER BY rule_no,check_no",
                        e,
                        store,
                        check));
    }

    public List<FoodBusinessOperationRow> feeBinding(
            String e, String store, String rule, String scope, boolean lock) {
        require(features.fees());
        return rows(
                main.queryForList(
                        "SELECT * FROM fnb_fee_source_binding WHERE entity_no=? AND store_no=? AND"
                                + " rule_no=? AND binding_scope=?"
                                + (lock ? " FOR UPDATE" : ""),
                        e,
                        store,
                        rule,
                        scope));
    }

    public int insertFeeBinding(
            String e,
            String store,
            String no,
            String check,
            String rule,
            String revision,
            String scope,
            String kind,
            String unit,
            BigDecimal quantity,
            String refs,
            String waiver,
            boolean enabled,
            String actor) {
        require(features.fees());
        return main.update(
                "INSERT INTO fnb_fee_source_binding"
                    + " (entity_no,store_no,binding_no,check_no,rule_no,revision_no,binding_scope,kind,unit,package_quantity,basis_source_refs,waiver_evidence,enabled,version,created_at,updated_at,created_by,updated_by)"
                    + " VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,0,UTC_TIMESTAMP(3),UTC_TIMESTAMP(3),?,?)",
                e,
                store,
                no,
                check,
                rule,
                revision,
                scope,
                kind,
                unit,
                quantity,
                refs,
                waiver,
                enabled,
                actor,
                actor);
    }

    public int updateFeeBinding(
            String e,
            String store,
            String rule,
            String scope,
            String revision,
            String kind,
            String unit,
            BigDecimal quantity,
            String refs,
            String waiver,
            boolean enabled,
            long version,
            String actor) {
        require(features.fees());
        return main.update(
                "UPDATE fnb_fee_source_binding SET"
                    + " revision_no=?,kind=?,unit=?,package_quantity=?,basis_source_refs=?,waiver_evidence=?,enabled=?,version=version+1,updated_at=UTC_TIMESTAMP(3),updated_by=?"
                    + " WHERE entity_no=? AND store_no=? AND rule_no=? AND binding_scope=? AND"
                    + " version=?",
                revision,
                kind,
                unit,
                quantity,
                refs,
                waiver,
                enabled,
                actor,
                e,
                store,
                rule,
                scope,
                version);
    }

    public List<FoodBusinessOperationRow> feeCheck(String e, String store, String check) {
        return rows(
                db.queryForList(
                        "SELECT party_size FROM fnb_check WHERE entity_no=? AND store_no=? AND"
                                // 结帐中也要取得到人数：整桌结帐先把预点单置为结帐中，再试算服务费。
                                + " check_no=? AND deleted=0 AND status IN ('OPEN','SETTLING') AND"
                                + " service_state='OPEN'",
                        e,
                        store,
                        check));
    }

    public Long activeServiceForms(String entity, String store, String check) {
        if (!features.serviceForms()) return 0L;
        return main.queryForObject(
                "SELECT COUNT(*) FROM fnb_service_form WHERE entity_no=? AND store_no=? AND"
                        + " active_check_no=? AND status='ACTIVE'",
                Long.class,
                entity,
                store,
                check);
    }

    public List<FoodBusinessOperationRow> checkFormEvidence(
            String entity, String store, String check) {
        if (!features.serviceForms()) return List.of();
        return rows(
                main.queryForList(
                        "SELECT form_no,kind,status,guaranteed_persons,actual_persons,version FROM"
                            + " fnb_service_form WHERE entity_no=? AND store_no=? AND check_no=?"
                            + " ORDER BY form_no",
                        entity,
                        store,
                        check));
    }

    public List<FoodBusinessOperationRow> closeServiceForms(
            String entity, String store, LocalDateTime from, LocalDateTime until) {
        if (!features.serviceForms()) return List.of();
        return rows(
                main.queryForList(
                        "SELECT"
                            + " form_no,kind,status,menu_revision_no,guaranteed_persons,actual_persons,check_no,version"
                            + " FROM fnb_service_form WHERE entity_no=? AND store_no=? AND"
                            + " starts_at>=? AND starts_at<? ORDER BY form_no",
                        entity,
                        store,
                        from,
                        until));
    }

    public List<FoodBusinessOperationRow> currentCoreBindings(
            String e, String store, String check) {
        return rows(
                db.queryForList(
                        "SELECT DISTINCT b.batch_no,k.payment_root_no,k.store_order_no FROM"
                            + " fnb_order_batch b JOIN fnb_core_order_binding k ON"
                            + " k.entity_no=b.entity_no AND k.batch_no=b.batch_no AND"
                            + " k.status='BOUND' AND k.deleted=0 JOIN fnb_order_line l ON"
                            + " l.entity_no=b.entity_no AND l.batch_no=b.batch_no AND l.deleted=0"
                            + " LEFT JOIN fnb_check_line_membership lm ON lm.entity_no=l.entity_no"
                            + " AND lm.active_line_no=l.food_line_no LEFT JOIN"
                            + " fnb_check_batch_membership bm ON bm.entity_no=b.entity_no AND"
                            + " bm.batch_no=b.batch_no AND bm.detached_at IS NULL AND bm.deleted=0" + DishOwnership.JOIN_PORTIONS
                            + " WHERE b.entity_no=? AND b.store_no=? AND b.deleted=0 AND "
                            + DishOwnership.OWNER + "=? ORDER BY b.batch_no",
                        e,
                        store,
                        check));
    }

    public List<FoodBusinessOperationRow> inheritedFeeContracts(
            String e, String store, String check, String rule) {
        if (!features.fees()) return List.of();
        var carts = rows(db.queryForList("SELECT DISTINCT b.cart_no,b.cart_version" + OWNED_BY_CHECK + OWNED_WHERE
                + " AND l.id IS NOT NULL AND b.status='ACCEPTED'", e, store, check));
        if (carts.isEmpty()) return List.of();
        var numbers = carts.stream().map(row -> row.text("cart_no")).distinct().toList();
        var versions = carts.stream().map(row -> row.text("cart_no") + ":" + row.get("cart_version"))
                .collect(Collectors.toSet());
        return rows(main.queryForList("SELECT scope_no,quantity,kind,revision_no,id,cart_no,cart_version FROM"
                + " fnb_fee_contract_claim WHERE entity_no=? AND store_no=? AND rule_no=? AND cart_no IN "
                + marks(numbers) + " ORDER BY id DESC", args(numbers, e, store, rule))).stream()
                .filter(row -> versions.contains(row.text("cart_no") + ":" + row.get("cart_version"))).toList();
    }

    public List<FoodBusinessOperationRow> cartFeeContract(
            String e, String store, String cart, long version, String rule) {
        if (!features.fees()) return List.of();
        return rows(
                main.queryForList(
                        "SELECT * FROM fnb_fee_contract_claim WHERE entity_no=? AND store_no=? AND"
                                + " cart_no=? AND cart_version=? AND rule_no=?",
                        e,
                        store,
                        cart,
                        version,
                        rule));
    }

    public int cartFeeContract(
            String e,
            String store,
            String cart,
            long version,
            String rule,
            String revision,
            String scope,
            String kind,
            BigDecimal quantity,
            String hash) {
        return main.update(
                "INSERT INTO"
                    + " fnb_fee_contract_claim(entity_no,store_no,cart_no,cart_version,rule_no,revision_no,scope_no,kind,quantity,source_hash)"
                    + " VALUES(?,?,?,?,?,?,?,?,?,?)",
                e,
                store,
                cart,
                version,
                rule,
                revision,
                scope,
                kind,
                quantity,
                hash);
    }

    public int bindingContract(String e, String store, String rule, String check, String contract) {
        return main.update(
                "UPDATE fnb_fee_source_binding SET contract_scope_no=? WHERE entity_no=? AND"
                        + " store_no=? AND rule_no=? AND binding_scope=?",
                contract,
                e,
                store,
                rule,
                check);
    }

    /** 来源（购物车）已接单的批次：容量绑定补做用。 */
    /** 预占来源若是购物车：它的状态；不是购物车返回 null。 */
    public String capacitySourceCartStatus(String e, String store, String cart) {
        var found =
                db.queryForList(
                        "SELECT status FROM fnb_check_cart WHERE entity_no=? AND store_no=? AND cart_no=? AND deleted=0",
                        String.class,
                        e,
                        store,
                        cart);
        return found.isEmpty() ? null : found.getFirst();
    }

    /** 购物车下还没失败或取消的批次数（在下单、已接单都算）。 */
    public int liveBatchesForCart(String e, String store, String cart) {
        return db.queryForObject(
                "SELECT COUNT(*) FROM fnb_order_batch WHERE entity_no=? AND store_no=? AND cart_no=?"
                        + " AND status NOT IN ('CANCELLED','FAILED') AND deleted=0",
                Integer.class,
                e,
                store,
                cart);
    }

    /** 购物车是不是已取消预点单的购物车。 */
    public boolean cartOfCancelledPreorder(String e, String store, String cart) {
        if (!features.reservationPreorders()) return false;
        return main.queryForObject(
                        "SELECT COUNT(*) FROM fnb_reservation_preorder WHERE entity_no=? AND store_no=? AND cart_no=?"
                                + " AND status='CANCELLED'",
                        Integer.class,
                        e,
                        store,
                        cart)
                > 0;
    }

    /** 预占来源若是到店单：状态与结束时间；不是到店单返回空。 */
    public List<FoodBusinessOperationRow> capacitySourceForm(String e, String store, String form) {
        if (!features.serviceForms()) return List.of();
        return rows(
                main.queryForList(
                        "SELECT status,ends_at FROM fnb_service_form WHERE entity_no=? AND store_no=? AND form_no=?"
                                + " AND deleted=0",
                        e,
                        store,
                        form));
    }

    public List<FoodBusinessOperationRow> acceptedBatchesForCart(String e, String store, String cart) {
        return rows(
                db.queryForList(
                        "SELECT batch_no FROM fnb_order_batch WHERE entity_no=? AND store_no=? AND cart_no=?"
                                + " AND status='ACCEPTED' AND deleted=0",
                        e,
                        store,
                        cart));
    }

    /** 账单下的到店单号（门店交易库）。 */
    public List<String> formNosForCheck(String e, String check) {
        if (!features.serviceForms()) return List.of();
        return main.queryForList(
                "SELECT form_no FROM fnb_service_form WHERE entity_no=? AND check_no=?",
                String.class,
                e,
                check);
    }
}
