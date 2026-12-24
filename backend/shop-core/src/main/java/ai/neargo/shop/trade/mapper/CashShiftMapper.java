package ai.neargo.shop.trade.mapper;

import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.DEPOSIT;
import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.OFFLINE;
import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.PAY;
import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.REFUND;

import ai.neargo.shop.common.config.TradeSqlMapper;
import ai.neargo.shop.trade.order.TransactedOrders;
import ai.neargo.shop.trade.service.CashShiftCodes;
import ai.neargo.shop.trade.service.CashShiftCodes.CountPurpose;
import ai.neargo.shop.trade.service.CashShiftCodes.DayStatus;
import ai.neargo.shop.trade.service.CashShiftCodes.EntryKind;
import ai.neargo.shop.trade.service.CashShiftCodes.Payment;
import ai.neargo.shop.trade.service.CashShiftCodes.ShiftStatus;
import ai.neargo.shop.trade.service.CashShiftService.Counter;
import ai.neargo.shop.trade.service.CashShiftService.MethodMoney;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 班次、钱箱流水、清点、日结与营业日的 SQL（TDD-班次钱箱日结上服务端）。
 *
 * <p>行记录的字段顺序就是 SELECT 的列顺序。现金销售与退款不在这几张表里，读的是 {@code ord_payment} 的现金行；
 * 本类对那张表只做两件事：按班次合计，和交班时把班次号写到 {@code cash_shift_no} 上，别的列不碰。
 */
public interface CashShiftMapper extends TradeSqlMapper {

    record ShiftRow(String shiftNo, String dayNo, LocalDate businessDate, String deviceNo, String deviceShiftId,
                    String cashierNo, String currency, String status, LocalDateTime openedAt, LocalDateTime closedAt,
                    String closedBy, String closeCountNo, Long cashSaleAmount, Long cashRefundAmount) {}

    record EntryRow(String entryNo, String shiftNo, String kind, long amount, String currency, String reasonCode,
                    String note, String countNo, String deviceEntryId, String operatorNo, LocalDateTime occurredAt) {}

    /** 一个班的钱箱流水按类别合计。 */
    record Ledger(long opening, long payIn, long payOut, long over, long shortage) {
        /** 流水这一侧的净额：进减出。 */
        public long net() {
            return opening + payIn - payOut + over - shortage;
        }
    }

    record CountRow(String countNo, String shiftNo, String purpose, String currency, long expectedAmount,
                    long countedAmount, long varianceAmount, String pieces, String reason, String countedBy,
                    LocalDateTime countedAt) {}

    /** 现金收款合计与现金退款合计（都是正数）。 */
    record Cash(long sale, long refund) {
        public long net() {
            return sale - refund;
        }
    }

    record DayRow(String dayNo, LocalDate businessDate, LocalDateTime startsAt, LocalDateTime endsAt, String status) {}

    record CloseRow(String closeNo, String dayNo, LocalDate businessDate, String currency, int shiftCount,
                    long openingAmount, long cashSaleAmount, long cashRefundAmount, long payInAmount,
                    long payOutAmount, long expectedAmount, long countedAmount, long varianceAmount,
                    long lateCashAmount, long unassignedCashAmount, String closedBy, LocalDateTime closedAt) {}

    String SHIFT_OPEN = "'" + ShiftStatus.OPEN + "'", SHIFT_CLOSED = "'" + ShiftStatus.CLOSED + "'";
    String DAY_OPEN = "'" + DayStatus.OPEN + "'", DAY_CLOSED = "'" + DayStatus.CLOSED + "'";
    String CASH = "'" + Payment.CASH + "'", CONFIRMED = "'" + Payment.CONFIRMED + "'",
            REVERSED = "'" + Payment.REVERSED + "'";

    String SCOPE = " tenant_no='MAIN' AND entity_no=#{c.entity} AND store_no=#{c.store} ";

    // ---------------------------------------------------------------- 班次

    String SHIFT = """
            SELECT shift_no,day_no,business_date,device_no,device_shift_id,cashier_no,currency,status,opened_at,
                   closed_at,closed_by,close_count_no,cash_sale_amount,cash_refund_amount
            FROM ord_cash_shift WHERE
            """ + SCOPE;

    @Insert("""
            INSERT INTO ord_cash_shift
              (tenant_no,entity_no,store_no,shift_no,day_no,business_date,device_no,device_shift_id,cashier_no,
               currency,status,opened_at,created_by)
            VALUES ('MAIN',#{c.entity},#{c.store},#{no},#{day.dayNo},#{day.businessDate},#{device},#{deviceShiftId},
                    #{c.actor},#{currency},
                    """ + SHIFT_OPEN + ",#{openedAt},#{c.actor})")
    int insertShift(@Param("c") Counter c, @Param("no") String no, @Param("day") DayRow day,
                    @Param("device") String device, @Param("deviceShiftId") String deviceShiftId,
                    @Param("currency") String currency, @Param("openedAt") LocalDateTime openedAt);

    @Select(SHIFT + " AND shift_no=#{no}")
    ShiftRow findShift(@Param("c") Counter c, @Param("no") String no);

    @Select(SHIFT + " AND shift_no=#{no} FOR UPDATE")
    ShiftRow lockShift(@Param("c") Counter c, @Param("no") String no);

    @Select(SHIFT + " AND device_no=#{device} AND device_shift_id=#{deviceShiftId}")
    ShiftRow findByDeviceShift(@Param("c") Counter c, @Param("device") String device,
                               @Param("deviceShiftId") String deviceShiftId);

    /** 这位收银员在这家店当班中的班；一位收银员同时最多一个。 */
    @Select(SHIFT + " AND cashier_no=#{cashier} AND status=" + SHIFT_OPEN)
    ShiftRow openOf(@Param("c") Counter c, @Param("cashier") String cashier);

    @Select(SHIFT + " AND day_no=#{dayNo} ORDER BY opened_at,id")
    List<ShiftRow> shiftsOfDay(@Param("c") Counter c, @Param("dayNo") String dayNo);

    @Select(SHIFT + " AND business_date=#{date} ORDER BY opened_at,id LIMIT 200")
    List<ShiftRow> shiftsOfDate(@Param("c") Counter c, @Param("date") LocalDate date);

    @Update("UPDATE ord_cash_shift SET status=" + SHIFT_CLOSED + ",closed_at=#{closedAt},closed_by=#{c.actor},"
            + "close_count_no=#{countNo},cash_sale_amount=#{cash.sale},cash_refund_amount=#{cash.refund},"
            + "version=version+1,updated_by=#{c.actor} WHERE" + SCOPE + "AND shift_no=#{no} AND status=" + SHIFT_OPEN)
    int closeShift(@Param("c") Counter c, @Param("no") String no, @Param("closedAt") LocalDateTime closedAt,
                   @Param("countNo") String countNo, @Param("cash") Cash cash);

    // ---------------------------------------------------------------- 钱箱流水

    String ENTRY = """
            SELECT entry_no,shift_no,kind,amount,currency,reason_code,note,count_no,device_entry_id,operator_no,
                   occurred_at
            FROM ord_cash_entry WHERE
            """ + SCOPE;

    @Insert("""
            INSERT INTO ord_cash_entry
              (tenant_no,entity_no,store_no,entry_no,shift_no,kind,amount,currency,reason_code,note,count_no,
               device_entry_id,operator_no,occurred_at,created_by)
            VALUES ('MAIN',#{c.entity},#{c.store},#{e.entryNo},#{e.shiftNo},#{e.kind},#{e.amount},#{e.currency},
                    #{e.reasonCode},#{e.note},#{e.countNo},#{e.deviceEntryId},#{c.actor},#{e.occurredAt},#{c.actor})
            """)
    int insertEntry(@Param("c") Counter c, @Param("e") EntryRow e);

    @Select(ENTRY + " AND shift_no=#{shiftNo} AND device_entry_id=#{deviceEntryId}")
    EntryRow findEntry(@Param("c") Counter c, @Param("shiftNo") String shiftNo,
                       @Param("deviceEntryId") String deviceEntryId);

    @Select(ENTRY + " AND shift_no=#{shiftNo} ORDER BY occurred_at,id")
    List<EntryRow> entries(@Param("c") Counter c, @Param("shiftNo") String shiftNo);

    @Select("SELECT COALESCE(SUM(CASE WHEN kind='" + EntryKind.OPENING + "' THEN amount END),0),"
            + "COALESCE(SUM(CASE WHEN kind='" + EntryKind.PAY_IN + "' THEN amount END),0),"
            + "COALESCE(SUM(CASE WHEN kind='" + EntryKind.PAY_OUT + "' THEN amount END),0),"
            + "COALESCE(SUM(CASE WHEN kind='" + EntryKind.OVER + "' THEN amount END),0),"
            + "COALESCE(SUM(CASE WHEN kind='" + EntryKind.SHORT + "' THEN amount END),0)"
            + " FROM ord_cash_entry WHERE" + SCOPE + "AND shift_no=#{shiftNo}")
    Ledger ledger(@Param("c") Counter c, @Param("shiftNo") String shiftNo);

    // ---------------------------------------------------------------- 清点

    @Insert("""
            INSERT INTO ord_cash_count
              (tenant_no,entity_no,store_no,count_no,shift_no,purpose,currency,expected_amount,counted_amount,
               variance_amount,pieces,reason,counted_by,counted_at,created_by)
            VALUES ('MAIN',#{c.entity},#{c.store},#{n.countNo},#{n.shiftNo},#{n.purpose},#{n.currency},
                    #{n.expectedAmount},#{n.countedAmount},#{n.varianceAmount},#{n.pieces},#{n.reason},#{c.actor},
                    #{n.countedAt},#{c.actor})
            """)
    int insertCount(@Param("c") Counter c, @Param("n") CountRow n);

    @Select("""
            SELECT count_no,shift_no,purpose,currency,expected_amount,counted_amount,variance_amount,pieces,reason,
                   counted_by,counted_at
            FROM ord_cash_count WHERE
            """ + SCOPE + "AND count_no=#{no}")
    CountRow findCount(@Param("c") Counter c, @Param("no") String no);

    /** 一个营业日里各班交班清点的应有、实点、差异合计（借 Ledger 的前三格装，不另立记录）。 */
    @Select("SELECT COALESCE(SUM(n.expected_amount),0),COALESCE(SUM(n.counted_amount),0),"
            + "COALESCE(SUM(n.variance_amount),0),0,0 FROM ord_cash_shift s JOIN ord_cash_count n"
            + " ON n.tenant_no=s.tenant_no AND n.count_no=s.close_count_no AND n.purpose='" + CountPurpose.CLOSE + "'"
            + " WHERE s.tenant_no='MAIN' AND s.entity_no=#{c.entity} AND s.store_no=#{c.store} AND s.day_no=#{dayNo}")
    Ledger closeCountsOfDay(@Param("c") Counter c, @Param("dayNo") String dayNo);

    // ---------------------------------------------------------------- ord_payment 的现金行

    /**
     * 算进钱箱的现金行：方式是现金；金额为正的是收款（已收，或后来被冲正的，钱当时进过钱箱），
     * 金额为负的是退款（已收）。已撤销的不算。
     */
    String CASH_ROWS = " p.tenant_no='MAIN' AND p.entity_no=#{c.entity} AND p.store_no=#{c.store} AND p.method=" + CASH
            + " AND p.currency=#{currency} AND p.deleted=0 AND ((p.amount_minor>0 AND p.status IN (" + CONFIRMED + ","
            + REVERSED + ")) OR (p.amount_minor<0 AND p.status=" + CONFIRMED + ")) ";

    /** 归班规则（TDD §2.4）：实收时间在当班时间内，且已写了这个班次号，或还没写班次号而收款人是当班收银员。 */
    String OF_SHIFT = " AND p.received_at>=#{s.openedAt} AND p.received_at<#{until} AND (p.cash_shift_no=#{s.shiftNo}"
            + " OR (p.cash_shift_no IS NULL AND p.recorded_by=#{s.cashierNo})) ";

    String CASH_SUMS = "SELECT COALESCE(SUM(CASE WHEN p.amount_minor>0 THEN p.amount_minor END),0),"
            + "COALESCE(SUM(CASE WHEN p.amount_minor<0 THEN -p.amount_minor END),0) FROM ord_payment p WHERE";

    /** 一个班现在命中的现金：当班中传 until = 很远的将来，已交班传交班时间。 */
    @Select(CASH_SUMS + CASH_ROWS + OF_SHIFT)
    Cash cash(@Param("c") Counter c, @Param("s") ShiftRow s, @Param("currency") String currency,
              @Param("until") LocalDateTime until);

    /**
     * 一个班收、退的各种方式。归班规则同 {@link #OF_SHIFT}；刷卡、扫码的收款行不写收款人，按支付单找到发起收款的那位。
     * 顾客自己在线上付的没有收款人，不属于任何班。写在 {@code <script>} 里，所以不用小于号。
     */
    String SHIFT_ROWS = " FROM ord_payment p LEFT JOIN ord_terminal_payment t ON t.tenant_no=p.tenant_no"
            + " AND t.pay_order_no=p.pay_order_no WHERE p.tenant_no='MAIN' AND p.entity_no=#{c.entity}"
            + " AND p.store_no=#{c.store} AND p.currency=#{s.currency} AND p.deleted=0"
            + " AND p.purpose IN (" + PAY + "," + DEPOSIT + "," + REFUND + ")"
            + " AND (p.status=" + CONFIRMED + " OR (p.amount_minor>0 AND p.status=" + REVERSED + "))"
            + " AND p.received_at>=#{s.openedAt} AND #{until}>p.received_at AND (p.cash_shift_no=#{s.shiftNo}"
            + " OR (p.cash_shift_no IS NULL AND COALESCE(p.recorded_by,t.operator_no)=#{s.cashierNo})) ";

    @Select("SELECT " + MoneySummaryMapper.METHOD + " AS method," + MoneySummaryMapper.SUMS + SHIFT_ROWS
            + "GROUP BY 1 ORDER BY 1")
    List<MethodMoney> moneyByMethod(@Param("c") Counter c, @Param("s") ShiftRow s,
                                    @Param("until") LocalDateTime until);

    /** {@link #moneyByMethod} 的刷卡里，用店里自己的外接刷卡机、由店员记下的那部分；没有返回 {@code null} */
    @Select("SELECT 'CARD' AS method," + MoneySummaryMapper.SUMS + SHIFT_ROWS
            + "AND p.source=" + OFFLINE + " AND " + MoneySummaryMapper.METHOD + "='CARD' GROUP BY p.source")
    MethodMoney externalCard(@Param("c") Counter c, @Param("s") ShiftRow s, @Param("until") LocalDateTime until);

    record Sales(long orderCount, long discountMinor) {}

    /** 这个班卖掉几单、一共优惠多少。一单分几次收、跨了班，算在收到最后一笔的那个班，几个班加起来不会重复 */
    @Select("<script>SELECT COUNT(*) AS order_count,COALESCE(SUM(o.discount_amount),0) AS discount_minor FROM (SELECT DISTINCT p.store_order_no AS no" + SHIFT_ROWS
            + "AND p.amount_minor>0 AND NOT EXISTS (SELECT 1 FROM ord_payment q WHERE q.tenant_no='MAIN'"
            + " AND q.store_order_no=p.store_order_no AND q.deleted=0 AND q.amount_minor>0"
            + " AND q.status IN (" + CONFIRMED + "," + REVERSED + ") AND q.received_at>p.received_at)) x"
            + " JOIN ord_store_order o ON o.tenant_no='MAIN' AND o.store_order_no=x.no AND o.deleted=0"
            + " WHERE " + TransactedOrders.SQL_SCRIPT + "</script>")
    Sales sales(@Param("c") Counter c, @Param("s") ShiftRow s, @Param("until") LocalDateTime until);

    /** 把规则命中、还没写班次号的现金行写上班次号。只动这一列。 */
    @Update("UPDATE ord_payment p SET p.cash_shift_no=#{s.shiftNo} WHERE" + CASH_ROWS
            + " AND p.received_at>=#{s.openedAt} AND p.received_at<#{until} AND p.cash_shift_no IS NULL"
            + " AND p.recorded_by=#{s.cashierNo}")
    int stamp(@Param("c") Counter c, @Param("s") ShiftRow s, @Param("currency") String currency,
              @Param("until") LocalDateTime until);

    /** 一段时间里不属于任何班次的现金：没写班次号，收款人在实收那一刻也没有班。 */
    @Select(CASH_SUMS + CASH_ROWS + """
             AND p.received_at>=#{from} AND p.received_at<#{to} AND p.cash_shift_no IS NULL
             AND NOT EXISTS (SELECT 1 FROM ord_cash_shift s WHERE s.tenant_no=p.tenant_no AND s.store_no=#{c.store}
                 AND s.cashier_no=p.recorded_by COLLATE utf8mb4_bin AND p.received_at>=s.opened_at
                 AND (s.closed_at IS NULL OR p.received_at<s.closed_at))
            """)
    Cash unassigned(@Param("c") Counter c, @Param("currency") String currency, @Param("from") LocalDateTime from,
                    @Param("to") LocalDateTime to);

    // ---------------------------------------------------------------- 营业日与日结单

    String DAY = "SELECT day_no,business_date,starts_at,ends_at,status FROM ord_business_day"
            + " WHERE tenant_no='MAIN' AND store_no=#{c.store} AND business_date=#{date} AND deleted=0";

    /** 没有当天的营业日行就建一行；已有（比如餐饮开的）什么都不做。唯一键是门店 + 营业日期。 */
    @Insert("INSERT INTO ord_business_day (tenant_no,entity_no,day_no,store_no,business_date,policy_no,starts_at,"
            + "ends_at,status,current_close_refs,created_by,updated_by) VALUES ('MAIN',#{c.entity},#{dayNo},#{c.store},"
            + "#{date},'" + CashShiftCodes.NATURAL_DAY_POLICY + "',#{startsAt},#{endsAt}," + DAY_OPEN
            + ",'{}',#{c.actor},#{c.actor}) ON DUPLICATE KEY UPDATE id=id")
    int insertDay(@Param("c") Counter c, @Param("dayNo") String dayNo, @Param("date") LocalDate date,
                  @Param("startsAt") LocalDateTime startsAt, @Param("endsAt") LocalDateTime endsAt);

    @Select(DAY)
    DayRow findDay(@Param("c") Counter c, @Param("date") LocalDate date);

    @Select(DAY + " FOR UPDATE")
    DayRow lockDay(@Param("c") Counter c, @Param("date") LocalDate date);

    @Update("UPDATE ord_business_day SET status=" + DAY_CLOSED + ",current_close_refs=#{refs},version=version+1,"
            + "updated_by=#{c.actor} WHERE tenant_no='MAIN' AND day_no=#{dayNo} AND status=" + DAY_OPEN)
    int closeDay(@Param("c") Counter c, @Param("dayNo") String dayNo, @Param("refs") String refs);

    String CLOSE = """
            SELECT close_no,day_no,business_date,currency,shift_count,opening_amount,cash_sale_amount,
                   cash_refund_amount,pay_in_amount,pay_out_amount,expected_amount,counted_amount,variance_amount,
                   late_cash_amount,unassigned_cash_amount,closed_by,closed_at
            FROM ord_day_close WHERE
            """ + SCOPE;

    @Insert("""
            INSERT INTO ord_day_close
              (tenant_no,entity_no,store_no,close_no,day_no,business_date,currency,shift_count,opening_amount,
               cash_sale_amount,cash_refund_amount,pay_in_amount,pay_out_amount,expected_amount,counted_amount,
               variance_amount,late_cash_amount,unassigned_cash_amount,closed_by,closed_at,created_by)
            VALUES ('MAIN',#{c.entity},#{c.store},#{d.closeNo},#{d.dayNo},#{d.businessDate},#{d.currency},
                    #{d.shiftCount},#{d.openingAmount},#{d.cashSaleAmount},#{d.cashRefundAmount},#{d.payInAmount},
                    #{d.payOutAmount},#{d.expectedAmount},#{d.countedAmount},#{d.varianceAmount},#{d.lateCashAmount},
                    #{d.unassignedCashAmount},#{c.actor},#{d.closedAt},#{c.actor})
            """)
    int insertClose(@Param("c") Counter c, @Param("d") CloseRow d);

    @Select(CLOSE + " AND day_no=#{dayNo}")
    CloseRow findClose(@Param("c") Counter c, @Param("dayNo") String dayNo);

    @Select(CLOSE + " AND business_date>=#{from} AND business_date<=#{to} ORDER BY business_date DESC LIMIT 100")
    List<CloseRow> closes(@Param("c") Counter c, @Param("from") LocalDate from, @Param("to") LocalDate to);
}
