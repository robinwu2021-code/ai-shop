package ai.neargo.shop.trade.mapper;

import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.AMOUNT_MISMATCH;
import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.CONFIRMED;
import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.DUPLICATE;
import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.LATE;
import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.OFFLINE;
import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.ONLINE;
import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.PAY;
import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.REFUND;
import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.RETURN;
import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.REVERSED;
import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.STORE_COLLECT;

import ai.neargo.shop.common.config.TradeSqlMapper;
import ai.neargo.shop.trade.payment.AbnormalReturns;
import ai.neargo.shop.trade.payment.OfflineReceipt;
import ai.neargo.shop.trade.payment.StoreCollection;
import ai.neargo.shop.trade.service.CashShiftCodes;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.toolkit.Constants;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** Maps App-entered offline receipts to the single trade payment journal. */
public interface OfflinePaymentMapper extends TradeSqlMapper {

    /**
     * 一笔异常收款（{@code p}）该退回多少：多收（AMOUNT_MISMATCH）只退到账当时超出应付的部分，其余整笔。
     * 只算到这一笔为止，之后再到的重复款不影响它，重发退款时金额不变。
     */
    String RETURN_DUE = "(CASE WHEN p.exception_reason=" + AMOUNT_MISMATCH + " THEN GREATEST(0, LEAST(p.amount_minor,"
            + " (SELECT SUM(x.amount_minor) FROM ord_payment x WHERE x.tenant_no='MAIN'"
            + " AND x.store_order_no=p.store_order_no"
            + " AND x.purpose=" + PAY + " AND x.status=" + CONFIRMED + " AND x.amount_minor>0 AND x.deleted=0"
            + " AND p.id>=x.id)"
            + " - (SELECT o.pay_amount FROM ord_store_order o WHERE o.tenant_no='MAIN'"
            + " AND o.store_order_no=p.store_order_no)))"
            + " ELSE p.amount_minor END)";

    /** 关单后才到账的自动退，明确失败满这么多次就停，转人工（TDD-收款事实与异常收款统一 §6 第 4 项，暂定值） */
    int LATE_AUTO_RETURN_LIMIT = 3;

    /** 一笔合并付款的当面收款行的幂等键 */
    String GROUP_OFFLINE_KEY = "CONCAT('GROUP:',#{payGroupNo})";

    /** 一笔异常收款（{@code p}）退回明确失败过几次：{@link #recordFailedReturn} 每次失败记一条 */
    String FAILED_RETURNS = "COALESCE(JSON_LENGTH(p.offline_history),0)";

    /**
     * 待人工退回的异常收款：重复款、多收，和自动退失败满次数停下来的（晚到的，以及线上付的多收）。刷卡机收的由终端异常单
     * 退回原终端
     */
    String ABNORMAL = "p.tenant_no='MAIN' AND p.purpose=" + PAY + " AND p.status=" + CONFIRMED + " AND p.deleted=0"
            + " AND p.pay_order_no IS NOT NULL"
            + " AND ((p.source=" + STORE_COLLECT + " AND p.exception_reason IN (" + DUPLICATE + ","
            + AMOUNT_MISMATCH + "))"
            + " OR ((p.source IN (" + STORE_COLLECT + "," + ONLINE + ") AND p.exception_reason=" + LATE
            + " OR p.source=" + ONLINE + " AND p.exception_reason=" + AMOUNT_MISMATCH + ")"
            + " AND " + FAILED_RETURNS + ">=" + LATE_AUTO_RETURN_LIMIT + "))" + """
                AND NOT EXISTS (SELECT 1 FROM ord_terminal_payment t WHERE t.tenant_no='MAIN'
                    AND t.pay_order_no=p.pay_order_no AND t.terminal_no IS NOT NULL AND t.deleted=0)""";

    record AbnormalPayment(String entityNo, String storeNo, String storeOrderNo, String recordNo, String payOrderNo,
            String reason, Long paidMinor, Long returnMinor, String currency, String payChannel,
            LocalDateTime receivedAt, String refundNo, LocalDateTime returnedAt, String returnedBy, int failedReturns,
            String source, String bizType, String payGroupNo) { }

    /** 异常收款待办。{@code done} 为假 = 还没退回，最早的在前；为真 = 已退回，最近的在前 */
    @Select("""
            <script>
            SELECT p.entity_no, p.store_no, p.store_order_no, p.record_no, p.pay_order_no, p.exception_reason AS reason,
                p.amount_minor AS paid_minor, """ + RETURN_DUE + """
             AS return_minor, p.currency, p.pay_channel, p.received_at,
                r.request_key AS refund_no, r.received_at AS returned_at, r.recorded_by AS returned_by,
                """ + FAILED_RETURNS + " AS failed_returns, p.source, CASE WHEN p.source=" + ONLINE
            + " THEN p.note END AS biz_type, p.pay_group_no"
            + " FROM ord_payment p JOIN ord_store_order s ON s.tenant_no='MAIN' AND s.store_order_no=p.store_order_no"
            + " LEFT JOIN ord_payment r ON r.tenant_no='MAIN' AND r.corrects_record_no=p.record_no"
            + " AND r.purpose=" + REFUND + " AND r.note=" + RETURN + " AND r.deleted=0"
            + " WHERE " + ABNORMAL + """
                <if test="entityNo != null"> AND p.entity_no=#{entityNo} AND p.store_no=#{storeNo}</if>
                <if test="payOrderNo != null"> AND p.pay_order_no=#{payOrderNo}</if>
                <if test="done != null and done"> AND r.id IS NOT NULL ORDER BY r.id DESC</if>
                <if test="done != null and !done"> AND r.id IS NULL AND """ + RETURN_DUE + """
                 > 0 ORDER BY p.id</if>
            LIMIT #{limit}
            </script>
            """)
    List<AbnormalPayment> abnormalPayments(@Param("entityNo") String entityNo, @Param("storeNo") String storeNo,
            @Param("payOrderNo") String payOrderNo, @Param("done") Boolean done, @Param("limit") int limit);

    record GroupOrders(String payGroupNo, long orders) { }

    /** 合并付款各有几张门店订单：给了门店就只数这家的，不给按调用时的数据域数 */
    @Select("""
            <script>
            SELECT pay_group_no, COUNT(*) AS orders FROM ord_store_order
            WHERE tenant_no='MAIN' AND pay_group_no IN
                <foreach item="no" collection="nos" open="(" separator="," close=")">#{no}</foreach>
                <if test="entityNo != null"> AND entity_no=#{entityNo} AND store_no=#{storeNo}</if>
            GROUP BY pay_group_no
            </script>
            """)
    List<GroupOrders> groupOrders(@Param("nos") java.util.Collection<String> payGroupNos,
            @Param("entityNo") String entityNo, @Param("storeNo") String storeNo);

    /** 记一次退回失败（留痕，次数也用来给下一次换退款号）；次数对不上说明别人已经记过，不重复记 */
    @Update("""
            UPDATE ord_payment SET offline_history=JSON_ARRAY_APPEND(COALESCE(offline_history,JSON_ARRAY()),'$',
                JSON_OBJECT('action','RETURN_FAILED','refundNo',#{refundNo},'failCode',#{failCode},'operatorNo',#{operatorNo},'at',#{at}))
            WHERE tenant_no='MAIN' AND record_no=#{recordNo} AND COALESCE(JSON_LENGTH(offline_history),0)=#{failed}
            """)
    int recordFailedReturn(@Param("recordNo") String recordNo, @Param("failed") int failed, @Param("refundNo") String refundNo,
            @Param("failCode") String failCode, @Param("operatorNo") String operatorNo, @Param("at") String at);

    @Select("SELECT offline_history FROM ord_payment WHERE tenant_no='MAIN' AND record_no=#{recordNo}")
    String offlineHistory(@Param("recordNo") String recordNo);

    /** 这笔收款每次退回失败是谁退的，先后为序；条数就是失败次数。在这里解析：SQL 插件不认 JSON_TABLE */
    default List<String> failedReturnOperators(String recordNo) {
        return AbnormalReturns.failedOperators(offlineHistory(recordNo));
    }

    /** 这笔收款记过的退回行数（note RETURN） */
    @Select("SELECT COUNT(*) FROM ord_payment WHERE tenant_no='MAIN' AND corrects_record_no=#{recordNo}"
            + " AND purpose=" + REFUND + " AND note=" + RETURN + " AND deleted=0")
    long countReturn(@Param("recordNo") String recordNo);

    /** 这个 near-pay 退款单号是不是这笔收款记过失败的一次退回 */
    @Select("""
            SELECT COUNT(*) FROM ord_payment WHERE tenant_no='MAIN' AND record_no=#{recordNo}
                AND JSON_CONTAINS(COALESCE(offline_history,JSON_ARRAY()),JSON_OBJECT('action','RETURN_FAILED','refundNo',#{refundNo}))
            """)
    long countFailedReturn(@Param("recordNo") String recordNo, @Param("refundNo") String refundNo);

    /**
     * 已退回过、又收到另一笔退回成功（判失败的旧号后来成功，钱可能退了两次）：在原付款行记一条 RETURN_LATE_SUCCEEDED 待人工；
     * 同一个退款号只记一次。只在已退回之后记，不影响「失败次数」给下一次换号（那时已不会再换号）
     */
    @Update("""
            UPDATE ord_payment SET offline_history=JSON_ARRAY_APPEND(COALESCE(offline_history,JSON_ARRAY()),'$',
                JSON_OBJECT('action','RETURN_LATE_SUCCEEDED','refundNo',#{refundNo},'amountMinor',#{amountMinor},'at',#{at}))
            WHERE tenant_no='MAIN' AND record_no=#{recordNo} AND NOT JSON_CONTAINS(COALESCE(offline_history,JSON_ARRAY()),
                JSON_OBJECT('action','RETURN_LATE_SUCCEEDED','refundNo',#{refundNo}))
            """)
    int recordLateReturn(@Param("recordNo") String recordNo, @Param("refundNo") String refundNo,
            @Param("amountMinor") long amountMinor, @Param("at") String at);

    /**
     * 一张门店订单上该退回的异常收款合计（退没退都算）：不属于这张订单的钱，判断「退完」时要扣掉。
     * 线上只算多收的；晚到的不算，{@link #onlinePaid} 本来就没有它
     */
    @Select("SELECT COALESCE(SUM(" + RETURN_DUE + "),0)"
            + " FROM ord_payment p WHERE p.tenant_no='MAIN'"
            + " AND p.store_order_no=#{no} AND (p.source=" + STORE_COLLECT + " AND p.exception_reason IS NOT NULL"
            + " OR p.source=" + ONLINE + " AND p.exception_reason=" + AMOUNT_MISMATCH + ")"
            + " AND p.purpose=" + PAY + " AND p.status=" + CONFIRMED
            + " AND p.deleted=0 ")
    long abnormalDue(String no);
    String SCOPE = " source=" + OFFLINE + " AND offline_request_hash IS NOT NULL AND deleted=0 ";
    String PROJECTION = "SELECT id,tenant_no,entity_no,store_no,record_no,amount_minor,currency,"
            + " method AS stored_method,status AS stored_status,"
            + " store_order_no AS order_no,split_share_no,biz_type,biz_no,note,received_at,corrected,recorded_by,"
            + " offline_request_hash AS request_hash,offline_history,version,created_at"
            + " FROM ord_payment WHERE ";
    String OWNED = " AND tenant_no=#{tenant} AND entity_no=#{entity} AND store_no=#{store} ";

    record CashTotal(long totalCount, long totalAmount) {}

    @Select("SELECT COUNT(*) AS total_count, COALESCE(SUM(amount_minor),0) AS total_amount FROM ord_payment WHERE"
            + SCOPE + OWNED + " AND recorded_by=#{actor} AND method='CASH' AND status=" + CONFIRMED
            + " AND currency=#{currency} AND received_at>=#{start} AND received_at<=#{end}")
    CashTotal ownCash(String tenant, String entity, String store, String actor, String currency,
                      LocalDateTime start, LocalDateTime end);

    @Select(PROJECTION + SCOPE + OWNED + " AND request_key=#{key}")
    OfflineReceipt findKey(String tenant, String entity, String store, String key);

    @Select(PROJECTION + SCOPE + OWNED + " AND record_no=#{no} FOR UPDATE")
    OfflineReceipt lock(String tenant, String entity, String store, String no);

    /**
     * 条件直接加在 {@code ord_payment} 原列上，列名与取值都是表里的（取值用 {@code OfflineReceiptCodes} 换），
     * 按方式筛才走得上 I6 {@code idx_payment_store_method_time}（订单改造 Q3）。
     */
    @Select(PROJECTION + SCOPE + " AND ${ew.sqlSegment}")
    List<OfflineReceipt> list(@Param(Constants.WRAPPER) Wrapper<OfflineReceipt> filter);

    /** 条件的写法同 {@link #list} */
    @Select("SELECT COUNT(*) FROM ord_payment WHERE" + SCOPE + " AND ${ew.sqlSegment}")
    long count(@Param(Constants.WRAPPER) Wrapper<OfflineReceipt> filter);

    @Select("SELECT COALESCE(SUM(amount_minor),0) FROM ord_payment WHERE" + SCOPE + OWNED
            + " AND status=" + CONFIRMED + " AND received_at>=#{from} AND received_at<#{to}")
    long sumRecorded(String tenant, String entity, String store, LocalDateTime from, LocalDateTime to);

    /** {@link #sumRecorded} 里属于储值充值的部分：是预收，不是营业额 */
    @Select("SELECT COALESCE(SUM(amount_minor),0) FROM ord_payment WHERE" + SCOPE + OWNED
            + " AND status=" + CONFIRMED + " AND biz_type='SV_RECHARGE' AND received_at>=#{from} AND received_at<#{to}")
    long sumRecharged(String tenant, String entity, String store, LocalDateTime from, LocalDateTime to);

    @Select("SELECT COALESCE(SUM(amount_minor),0) FROM ord_payment WHERE" + SCOPE + OWNED
            + " AND status=" + CONFIRMED + " AND store_order_no=#{sub} AND currency=#{currency}")
    long sumRecordedOfOrder(String tenant, String entity, String store, String sub, String currency);

    @Insert("INSERT INTO ord_payment(tenant_no,entity_no,store_no,record_no,amount_minor,currency,method,"
            + " pay_group_no,store_order_no,biz_type,biz_no,note,received_at,status,source,purpose,corrected,"
            + "recorded_by,"
            + " request_key,offline_request_hash,offline_history,version,created_at)"
            + " VALUES(#{row.tenantNo},#{row.entityNo},#{row.storeNo},#{row.recordNo},#{row.amountMinor},"
            + "#{row.currency},"
            + " #{row.storedMethod},"
            + " #{parentOrder},#{row.orderNo},CASE WHEN #{row.orderNo} IS NULL THEN NULL"
            + " ELSE 'SUB_ORDER' END,#{row.bizNo},#{row.note},"
            + " #{row.receivedAt}," + CONFIRMED + "," + OFFLINE + "," + PAY + ",0,#{row.recordedBy},#{key},"
            + "#{row.requestHash},"
            + " #{row.offlineHistory},#{row.version},#{row.createdAt}) ")
    int insert(OfflineReceipt row, String parentOrder, String key);

    @Update("UPDATE ord_payment SET amount_minor=#{row.amountMinor},"
            + " method=#{row.storedMethod},received_at=#{row.receivedAt},status=#{row.storedStatus},"
            + " corrected=#{row.corrected},offline_history=#{row.offlineHistory},version=version+1"
            + " WHERE tenant_no=#{row.tenantNo} AND entity_no=#{row.entityNo} AND store_no=#{row.storeNo}"
            + " AND record_no=#{row.recordNo} AND version=#{row.version}"
            + " AND " + SCOPE)
    int update(@Param("row") OfflineReceipt row);

    @Insert("INSERT INTO ord_payment(tenant_no,entity_no,store_no,record_no,amount_minor,currency,method,"
            + " pay_group_no,store_order_no,biz_type,biz_no,received_at,status,source,purpose,corrects_record_no,"
            + "recorded_by)"
            + " SELECT tenant_no,entity_no,store_no,#{no},-amount_minor,currency,method,"
            + " pay_group_no,store_order_no,biz_type,biz_no,#{at}," + CONFIRMED + "," + OFFLINE + "," + PAY + ","
            + "record_no,#{actor}"
            + " FROM ord_payment WHERE tenant_no=#{row.tenantNo} AND entity_no=#{row.entityNo}"
            + " AND store_no=#{row.storeNo}"
            + " AND record_no=#{row.recordNo} AND status=" + REVERSED + " AND " + SCOPE)
    int insertReversal(OfflineReceipt row, String no, LocalDateTime at, String actor);

    /**
     * 挂在子单上的收款（只算收进来的：{@code purpose='PAY'}，终端退款流水 {@code purpose='REFUND'} 不算）。
     * 指定终端收款的那笔连上尝试表取卡组织与卡号遮罩，给收银小票用（P3 刷卡任务书 S-6）；带上支付单号，小票刷卡行的 tradeNo 才有值（P3 review）。
     */
    @Select("SELECT p.pay_order_no,p.amount_minor AS paid_minor,p.currency,p.pay_channel,t.card_brand,t.card_masked"
            + " FROM ord_payment p"
            + " LEFT JOIN ord_terminal_payment t ON t.tenant_no=p.tenant_no AND t.pay_order_no=p.pay_order_no"
            + " WHERE p.tenant_no='MAIN' AND p.store_order_no=#{sub} AND p.source=" + STORE_COLLECT
            + " AND p.purpose=" + PAY + " AND p.status=" + CONFIRMED + " AND p.deleted=0 ")
    List<StoreCollection> collections(String sub);

    /** 一批订单各收了多少：{@link #sumRecordedOfOrder} 加 {@link #collections}，按订单与币别合计。 */
    @Select("<script>SELECT store_order_no,currency,SUM(amount_minor) AS paid_minor FROM ord_payment"
            + " WHERE tenant_no='MAIN' AND store_order_no IN"
            + " <foreach collection='orderNos' item='no' open='(' separator=',' close=')'>#{no}</foreach>"
            + " AND status=" + CONFIRMED + " AND deleted=0"
            + " AND ((source=" + STORE_COLLECT + " AND purpose=" + PAY + ") OR (" + SCOPE + "))"
            + " GROUP BY store_order_no,currency</script>")
    List<Collected> collected(@Param("orderNos") Collection<String> orderNos);

    record Collected(String storeOrderNo, String currency, long paidMinor) {}

    @Select("SELECT COUNT(*) FROM ord_payment"
            + " WHERE tenant_no='MAIN' AND pay_order_no=#{no} AND source=" + STORE_COLLECT + " AND deleted=0 ")
    long countCollection(String no);

    /** 原收款行的收款记录号（终端退款流水的 {@code corrects_record_no}） */
    @Select("SELECT record_no FROM ord_payment"
            + " WHERE tenant_no='MAIN' AND pay_order_no=#{no} AND source=" + STORE_COLLECT + " AND purpose=" + PAY
            + " AND deleted=0"
            + " LIMIT 1 ")
    String collectionRecordNo(String no);

    /** 这个退款单号是否已记过流水（幂等；库层另有 uk_ord_payment_entity_no_source_request_key） */
    @Select("SELECT COUNT(*) FROM ord_payment"
            + " WHERE entity_no=#{entityNo} AND source=" + STORE_COLLECT + " AND request_key=#{refundNo} ")
    long countRefund(String entityNo, String refundNo);

    /**
     * 终端退款流水（P3 刷卡任务书 S-8）：负数、{@code purpose=REFUND}、{@code request_key = near-pay 退款单号}
     * （{@code refund_no} 只有 32 宽，超长时只写 request_key），{@code note} 记 VOID / REFUND。
     * <b>不带 {@code pay_order_no}</b>（唯一键归原收款行）、<b>不带 {@code order_no}</b>：按 order_no 求和全部来源的读口
     * （{@code PaymentPortImpl#paid}）看不到它；按 sub_order_no / biz_no 找得到。原收款行保持 CONFIRMED 不改。
     * 付款方式与收款入口沿用原收款行（扫码篇 AS-4）；原行没记方式的旧数据仍记 CARD。
     */
    @Insert("INSERT INTO ord_payment(tenant_no,entity_no,store_no,record_no,amount_minor,currency,method,pay_entry,"
            + " store_order_no,biz_type,biz_no,source,purpose,status,pay_channel,refund_no,request_key,"
            + "corrects_record_no,"
            + " note,received_at,recorded_by)"
            + " SELECT 'MAIN',#{entityNo},#{storeNo},#{recordNo},#{amountMinor},#{currency},"
            + "COALESCE(o.method,'CARD'),o.pay_entry,"
            + " #{subOrderNo},'SUB_ORDER',#{subOrderNo}," + STORE_COLLECT + "," + REFUND + "," + CONFIRMED + ","
            + "#{payChannel},"
            + " CASE WHEN CHAR_LENGTH(#{refundNo}) <= 32 THEN #{refundNo} END,"
            + " #{refundNo},#{correctsRecordNo},#{kind},#{refundedAt},#{operator}"
            + " FROM (SELECT 1 AS one) d LEFT JOIN ord_payment o ON o.tenant_no='MAIN'"
            + " AND o.record_no=#{correctsRecordNo} ")
    int insertTerminalRefund(String entityNo, String storeNo, String recordNo, long amountMinor, String currency,
            String subOrderNo, String payChannel, String refundNo, String correctsRecordNo, String kind,
            LocalDateTime refundedAt, String operator);

    /**
     * 订单改造 C8：一张门店订单可退的收款来源（收进来的每一笔，最近的在前），各带已退累计（{@code corrects_record_no} 指向它的
     * 负数退款行）。现金等线下收款只算端上补录的那几行（有 {@code offline_request_hash}）；{@code terminal} 为 1 是终端收款
     * （尝试行有终端号；收款码、付款链接也有尝试行但没有终端号，走原路退）。异常收款不在里面：重复款、晚到的整笔由退回处理，
     * 多收的只剩属于订单的那部分。线上付的（{@code ONLINE}，餐饮先付单）经 near-pay 原路退。
     */
    @Select("SELECT p.record_no,p.source,p.method,p.pay_order_no,p.pay_channel,p.currency,"
            + " p.amount_minor - CASE WHEN p.exception_reason=" + AMOUNT_MISMATCH + " THEN " + RETURN_DUE
            + " ELSE 0 END AS amount_minor,"
            + " CASE WHEN t.attempt_no IS NULL THEN 0 ELSE 1 END AS terminal,"
            + " COALESCE((SELECT SUM(-r.amount_minor) FROM ord_payment r WHERE r.tenant_no='MAIN'"
            + " AND r.corrects_record_no=p.record_no AND r.purpose=" + REFUND + " AND r.deleted=0"
            + " AND NOT (COALESCE(p.exception_reason,'')=" + AMOUNT_MISMATCH
            + " AND COALESCE(r.note,'')=" + RETURN + ")),0) AS refunded_minor"
            + " FROM ord_payment p"
            + " LEFT JOIN ord_terminal_payment t ON t.tenant_no=p.tenant_no AND t.pay_order_no=p.pay_order_no"
            + " AND t.terminal_no IS NOT NULL"
            + " WHERE p.tenant_no='MAIN' AND p.store_order_no=#{sub} AND p.purpose=" + PAY
            + " AND p.status=" + CONFIRMED
            + " AND p.deleted=0 AND COALESCE(p.exception_reason,'') NOT IN (" + DUPLICATE + "," + LATE + ")"
            + " AND (p.source IN (" + STORE_COLLECT + "," + ONLINE + ")"
            + " OR (p.source=" + OFFLINE + " AND p.offline_request_hash IS NOT NULL))"
            + " ORDER BY p.id DESC ")
    List<java.util.Map<String, Object>> refundSources(String sub);

    /**
     * 线上单当面收的现金（{@link #insertGroupOffline} 那一行），列同 {@link #refundSources}。一行是整笔付款，可能盖几张门店订单：
     * 可退的只算这张订单的应付，已退的只数这张订单的退款行。不在 {@link #refundSources} 里：店员的统一退款不认线上单，
     * 只有售后与它的落帐用（TDD-售后退款走统一退款单 §2.8）。
     */
    @Select("SELECT p.record_no,p.source,p.method,p.pay_order_no,p.pay_channel,p.currency,"
            + " LEAST(p.amount_minor,o.pay_amount) AS amount_minor,0 AS terminal,"
            + " COALESCE((SELECT SUM(-r.amount_minor) FROM ord_payment r WHERE r.tenant_no='MAIN'"
            + " AND r.corrects_record_no=p.record_no AND r.store_order_no=o.store_order_no"
            + " AND r.purpose=" + REFUND + " AND r.deleted=0),0) AS refunded_minor"
            + " FROM ord_store_order o JOIN ord_payment p ON p.entity_no=o.entity_no AND p.source=" + OFFLINE
            + " AND p.request_key=CONCAT('GROUP:',o.pay_group_no)"
            + " WHERE o.tenant_no='MAIN' AND o.store_order_no=#{storeOrderNo} AND p.purpose=" + PAY
            + " AND p.status=" + CONFIRMED + " AND p.method='" + CashShiftCodes.Payment.CASH + "' AND p.deleted=0 ")
    List<java.util.Map<String, Object>> groupCashSource(String storeOrderNo);

    /** 一张门店订单收进来的钱用过哪几种方式，先收的在前；算哪几笔同 {@link #refundSources}。{@code method} 是库里的写法。 */
    @Select("SELECT p.source,COALESCE(NULLIF(p.method,''),p.pay_channel) AS method FROM ord_payment p"
            + " WHERE p.tenant_no='MAIN' AND p.store_order_no=#{storeOrderNo} AND p.purpose=" + PAY
            + " AND p.status=" + CONFIRMED
            + " AND p.deleted=0 AND COALESCE(p.exception_reason,'') NOT IN (" + DUPLICATE + "," + LATE + ")"
            + " AND (p.source IN (" + STORE_COLLECT + "," + ONLINE + ")"
            + " OR (p.source=" + OFFLINE + " AND p.offline_request_hash IS NOT NULL))"
            + " GROUP BY p.source,COALESCE(NULLIF(p.method,''),p.pay_channel) ORDER BY MIN(p.id)")
    List<java.util.Map<String, Object>> paidMethods(String storeOrderNo);

    /**
     * 订单改造 C8：门店订单上所有退款行（现金 + 收款单 + 终端 + 线上），按入账顺序，金额为正；{@code kind} 是 note（退回异常收款为 RETURN）。
     * 线上晚到付款的退回不在内：那笔钱从没算进这张订单的实收。
     */
    @Select("SELECT request_key AS refund_no, -amount_minor AS amount_minor, note AS kind, source,"
            + " received_at AS refunded_at FROM ord_payment"
            + " WHERE entity_no=#{entityNo} AND store_order_no=#{subOrderNo} AND purpose=" + REFUND
            + " AND (source IN (" + STORE_COLLECT + "," + OFFLINE + ") OR (source=" + ONLINE
            + " AND COALESCE(note,'')<>" + RETURN + "))"
            + " AND deleted=0 ORDER BY id")
    List<java.util.Map<String, Object>> orderRefunds(String entityNo, String subOrderNo);

    /** 门店订单线上付的实收（合并支付单分摊到它的那一行）；晚到的不算，多收的整笔都算（超出的由 {@link #abnormalDue} 扣） */
    @Select("SELECT COALESCE(SUM(amount_minor),0) FROM ord_payment"
            + " WHERE tenant_no='MAIN' AND store_order_no=#{no} AND source=" + ONLINE + " AND purpose=" + PAY
            + " AND status=" + CONFIRMED
            + " AND deleted=0 AND COALESCE(exception_reason,'')<>" + LATE)
    long onlinePaid(String no);

    @Select("""
            SELECT COUNT(*) FROM ord_payment
            WHERE entity_no=#{entityNo} AND source=#{source} AND request_key=#{key}
            """)
    long countRefundKey(String entityNo, String source, String key);

    /** 收款单（出码、付款链接）挂到的那一行：门店订单号与收款记录号（C8：近端退款结果落帐用） */
    @Select("SELECT store_order_no,store_no,record_no,method,pay_channel,amount_minor,exception_reason FROM ord_payment"
            + " WHERE tenant_no='MAIN' AND pay_order_no=#{no} AND source=" + STORE_COLLECT + " AND purpose=" + PAY
            + " AND deleted=0"
            + " LIMIT 1 ")
    java.util.Map<String, Object> collectionRow(String no);

    /**
     * 订单改造 K4：合并支付单付款成功，按门店订单分摊的一行线上收款（同一张支付单 N 行，各自的门店订单与金额）。
     * {@code request_key} 是 {@code PG:} + 门店订单号，同一张门店订单只记一行。
     *
     * @param method 实际付款方式，不知道的为空
     */
    @Insert("INSERT INTO ord_payment(tenant_no,entity_no,store_no,record_no,amount_minor,currency,pay_group_no,"
            + " store_order_no,biz_type,biz_no,source,purpose,status,pay_order_no,pay_channel,method,request_key,"
            + "received_at)"
            + " VALUES('MAIN',#{entityNo},#{storeNo},#{recordNo},#{amountMinor},#{currency},#{payGroupNo},"
            + " #{storeOrderNo},'SUB_ORDER',#{storeOrderNo}," + ONLINE + "," + PAY + "," + CONFIRMED + ","
            + "#{payOrderNo},#{payChannel},#{method},"
            + " CONCAT('PG:',#{storeOrderNo}),#{receivedAt}) ")
    int insertPayGroupShare(String entityNo, String storeNo, String recordNo, long amountMinor, String currency,
            String payGroupNo, String storeOrderNo, String payOrderNo, String payChannel, String method,
            LocalDateTime receivedAt);

    /** {@link #insertPayGroupShare} 那一行的付款方式；没记过为空 */
    @Select("SELECT method FROM ord_payment WHERE tenant_no='MAIN' AND store_order_no=#{storeOrderNo}"
            + " AND source=" + ONLINE + " AND purpose=" + PAY
            + " AND request_key=CONCAT('PG:',#{storeOrderNo}) AND deleted=0")
    String onlineMethod(String storeOrderNo);

    /**
     * 商家确认收到一笔线上单的当面付款（TDD-线上单当面收款与备注取消 §2.2）：合并支付单整笔记一行，挂在第一张门店订单上。
     * {@code request_key} 按合并支付单取，同一笔钱记不成两行。不写 {@code offline_request_hash}：这一行跟着订单走，
     * 不进线下记账列表，也不能单独更正或作废。
     *
     * @param method     表里的词，见 {@code OfflineReceiptCodes#storedMethod}
     * @param receivedAt UTC，见 {@code OrderPaymentTimes#utc}
     */
    @Insert("INSERT INTO ord_payment(tenant_no,entity_no,store_no,record_no,amount_minor,currency,method,"
            + " pay_group_no,store_order_no,biz_type,biz_no,source,purpose,status,request_key,recorded_by,"
            + " received_at)"
            + " VALUES('MAIN',#{entityNo},#{storeNo},#{recordNo},#{amountMinor},#{currency},#{method},"
            + " #{payGroupNo},#{storeOrderNo},'SUB_ORDER',#{storeOrderNo}," + OFFLINE + "," + PAY + "," + CONFIRMED
            + "," + GROUP_OFFLINE_KEY + ",#{recordedBy},#{receivedAt}) ")
    int insertGroupOffline(String entityNo, String storeNo, String recordNo, long amountMinor, String currency,
            String method, String payGroupNo, String storeOrderNo, String recordedBy, LocalDateTime receivedAt);

    /** {@link #insertGroupOffline} 那一行的付款方式（表里的词）；没记过为空 */
    @Select("SELECT method FROM ord_payment WHERE entity_no=#{entityNo} AND source=" + OFFLINE
            + " AND request_key=" + GROUP_OFFLINE_KEY + " AND deleted=0")
    String groupOfflineMethod(String entityNo, String payGroupNo);

    /**
     * 订单改造 C7 / G4：线上单关了之后才付成功的一笔，记在第一张门店订单上（异常 LATE，等自动退回）。
     * {@code note} 记 near-pay 业务类型（退款要按它调）；唯一键 {@code (pay_order_no, store_order_no)} 保证只记一次。
     */
    @Insert("INSERT INTO ord_payment(tenant_no,entity_no,store_no,record_no,amount_minor,currency,pay_group_no,"
            + " store_order_no,biz_type,biz_no,source,purpose,status,pay_order_no,pay_channel,request_key,"
            + " exception_reason,note,received_at)"
            + " VALUES('MAIN',#{entityNo},#{storeNo},#{recordNo},#{amountMinor},#{currency},#{payGroupNo},"
            + " #{storeOrderNo},'SUB_ORDER',#{storeOrderNo}," + ONLINE + "," + PAY + "," + CONFIRMED + ","
            + "#{payOrderNo},#{payChannel},"
            + " CONCAT('LATE:',#{storeOrderNo})," + LATE + ",#{bizType},#{receivedAt}) ")
    int insertLateOnline(String entityNo, String storeNo, String recordNo, long amountMinor, String currency,
            String payGroupNo, String storeOrderNo, String payOrderNo, String payChannel, String bizType,
            LocalDateTime receivedAt);

    /**
     * 线上付的、还没退回、还该自动退的异常付款：晚到的退全额（订单改造 C7），多收的只退多出的部分。多收那笔有一部分属于订单，
     * 正被订单退款占着的先等它有结果，否则分不清回来的是哪一笔。
     */
    @Select("""
            SELECT p.store_no,p.store_order_no,p.pay_order_no,
            """ + RETURN_DUE + " AS amount_minor,p.note AS biz_type,p.record_no,"
            + FAILED_RETURNS + " AS failed_returns FROM ord_payment p"
            + " WHERE p.tenant_no='MAIN' AND p.source=" + ONLINE + " AND p.purpose=" + PAY
            + " AND p.exception_reason IN (" + LATE + "," + AMOUNT_MISMATCH + ")"
            + " AND p.pay_order_no IS NOT NULL AND p.deleted=0"
            + " AND NOT EXISTS (SELECT 1 FROM ord_payment r WHERE r.tenant_no='MAIN'"
            + " AND r.corrects_record_no=p.record_no"
            + " AND r.purpose=" + REFUND + " AND r.note=" + RETURN + " AND r.deleted=0)"
            + " AND NOT EXISTS (SELECT 1 FROM ord_refund_obligation o WHERE o.tenant_no='MAIN'"
            + " AND o.source_no=p.record_no AND o.execution_no LIKE 'SRX%'"
            + " AND o.state IN ('PENDING','PROCESSING') AND o.deleted=0)"
            + " AND " + RETURN_DUE + " > 0 AND " + FAILED_RETURNS + "<" + LATE_AUTO_RETURN_LIMIT + """
             ORDER BY p.id LIMIT #{limit}
            """)
    List<java.util.Map<String, Object>> lateOnlinePayments(int limit);

    /** 线上付的异常付款那一行：晚到的（订单改造 C7）或多收的 */
    @Select("SELECT store_order_no,store_no,record_no,method,pay_channel,amount_minor,exception_reason FROM ord_payment"
            + " WHERE tenant_no='MAIN' AND pay_order_no=#{no} AND source=" + ONLINE + " AND purpose=" + PAY
            + " AND exception_reason IN (" + LATE + "," + AMOUNT_MISMATCH + ") AND deleted=0"
            + " LIMIT 1 ")
    java.util.Map<String, Object> lateOnlineRow(String no);

    /**
     * 订单改造 K6：取消后才到账（LATE）、还没退回、还该自动退的收款单，先到先退。终端单（尝试行有终端号）
     * 除外：near-pay 不接受终端单走普通退款，它由终端异常单「退回」到原终端执行（TDD-扫码付款与退款统一 AS-1）
     */
    @Select("""
            SELECT p.store_no,p.store_order_no,p.pay_order_no,p.amount_minor,p.record_no,
            """ + FAILED_RETURNS + " AS failed_returns FROM ord_payment p"
            + " WHERE p.tenant_no='MAIN' AND p.source=" + STORE_COLLECT + " AND p.purpose=" + PAY
            + " AND p.exception_reason=" + LATE
            + " AND p.pay_order_no IS NOT NULL AND p.deleted=0"
            + " AND NOT EXISTS (SELECT 1 FROM ord_payment r WHERE r.tenant_no='MAIN'"
            + " AND r.corrects_record_no=p.record_no"
            + " AND r.purpose=" + REFUND + " AND r.deleted=0)"
            + " AND NOT EXISTS (SELECT 1 FROM ord_terminal_payment t WHERE t.tenant_no='MAIN'"
            + " AND t.pay_order_no=p.pay_order_no AND t.terminal_no IS NOT NULL AND t.deleted=0)"
            + " AND " + FAILED_RETURNS + "<" + LATE_AUTO_RETURN_LIMIT + """
             ORDER BY p.id LIMIT #{limit}
            """)
    List<java.util.Map<String, Object>> lateCollections(int limit);

    /**
     * 订单改造 C8：一行退款（负数）。{@code source} OFFLINE 是现金退款，STORE_COLLECT 是收款单原路退。
     *
     * @param method 原收款那一行的方式，收和退才在汇总的同一行；那一行没记过就为空
     */
    @Insert("INSERT INTO ord_payment(tenant_no,entity_no,store_no,record_no,amount_minor,currency,method,"
            + " store_order_no,biz_type,biz_no,source,purpose,status,pay_order_no,pay_channel,refund_no,request_key,"
            + " corrects_record_no,note,received_at,recorded_by)"
            + " VALUES('MAIN',#{entityNo},#{storeNo},#{recordNo},#{amountMinor},#{currency},#{method},"
            + " #{subOrderNo},'SUB_ORDER',#{subOrderNo},#{source}," + REFUND + "," + CONFIRMED + ",#{payOrderNo},"
            + "#{payChannel},"
            + " CASE WHEN CHAR_LENGTH(#{requestKey}) <= 32 THEN #{requestKey} END,"
            + " #{requestKey},#{correctsRecordNo},#{kind},#{refundedAt},#{operator}) ")
    int insertOrderRefund(String entityNo, String storeNo, String recordNo, long amountMinor, String currency,
            String method, String subOrderNo, String source, String payOrderNo, String payChannel, String requestKey,
            String correctsRecordNo, String kind, LocalDateTime refundedAt, String operator);

    /** 一笔挂到门店订单上的收款；{@code paidAt} 是 UTC，不能为空（空了数据库不会替它填） */
    @Insert("INSERT INTO ord_payment(tenant_no,entity_no,store_no,record_no,amount_minor,currency,pay_group_no,"
            + " store_order_no,biz_type,biz_no,source,purpose,status,pay_order_no,pay_channel,method,pay_entry,"
            + "received_at)"
            + " VALUES('MAIN',#{row.entityNo},#{row.storeNo},#{recordNo},#{row.paidMinor},#{row.currency},"
            + " #{row.orderNo},#{row.subOrderNo},'SUB_ORDER',"
            + "#{row.subOrderNo}," + STORE_COLLECT + "," + PAY + "," + CONFIRMED + ","
            + " #{row.payOrderNo},#{row.payChannel},#{row.method},#{row.payEntry},#{paidAt}) ")
    int insertCollection(StoreCollection row, String recordNo, LocalDateTime paidAt);

    /** 餐饮点餐 M9 步骤 6：收款只落在一个分帐份额上时，记下份额编号 */
    @org.apache.ibatis.annotations.Update("UPDATE ord_payment SET split_share_no = #{shareNo} WHERE tenant_no='MAIN'"
            + " AND record_no = #{recordNo} AND split_share_no IS NULL")
    int linkShare(String recordNo, String shareNo);

    /** 记了份额编号的一笔收款 */
    record ShareRow(String shareNo, String recordNo, long amountMinor) { }

    /** 门店订单上记了份额编号的收款，按入帐顺序；口径同「已收」：手记的只算端上补录的，作废的不算 */
    @Select("SELECT split_share_no AS share_no, record_no, amount_minor FROM ord_payment"
            + " WHERE tenant_no='MAIN' AND store_order_no=#{sub} AND split_share_no IS NOT NULL AND purpose=" + PAY
            + " AND status=" + CONFIRMED + " AND deleted=0"
            + " AND (source=" + STORE_COLLECT + " OR (source=" + OFFLINE + " AND offline_request_hash IS NOT NULL))"
            + " ORDER BY id ")
    List<ShareRow> shareLedger(String sub);

    /** 一笔异常收款还该退回多少；退回过的、刷卡机收的（退回原终端）为空 */
    @Select("SELECT " + RETURN_DUE + " FROM ord_payment p WHERE p.tenant_no='MAIN' AND p.record_no=#{recordNo}"
            + " AND NOT EXISTS (SELECT 1 FROM ord_payment r WHERE r.tenant_no='MAIN'"
            + " AND r.corrects_record_no=p.record_no AND r.purpose=" + REFUND + " AND r.note=" + RETURN
            + " AND r.deleted=0)"
            + " AND NOT EXISTS (SELECT 1 FROM ord_terminal_payment t WHERE t.tenant_no='MAIN'"
            + " AND t.pay_order_no=p.pay_order_no AND t.terminal_no IS NOT NULL AND t.deleted=0)")
    Long pendingReturn(@Param("recordNo") String recordNo);

    /** 一张门店订单收成的每一笔，读最新已提交的并锁住。算不算多收同 {@link #RETURN_DUE} */
    @Select("SELECT amount_minor FROM ord_payment WHERE tenant_no='MAIN' AND store_order_no=#{no} AND purpose=" + PAY
            + " AND status=" + CONFIRMED + " AND amount_minor>0 AND deleted=0 FOR UPDATE")
    List<Long> lockReceived(@Param("no") String storeOrderNo);

    /** 订单改造 K2：把一笔收款标成异常（LATE 取消后才到、DUPLICATE 付清后又到、AMOUNT_MISMATCH 多收） */
    @org.apache.ibatis.annotations.Update("UPDATE ord_payment SET exception_reason = #{reason} WHERE tenant_no='MAIN'"
            + " AND pay_order_no = #{no} AND purpose=" + PAY + " AND deleted=0 AND exception_reason IS NULL")
    int markCollectionException(@org.apache.ibatis.annotations.Param("no") String payOrderNo,
                                @org.apache.ibatis.annotations.Param("reason") String reason);

    /**
     * 门店销售单的交易流水一行。{@code receivedAt} 是 UTC，旧行可能没有，这时用 {@code createdAt}（服务端本地时间）。{@code note} 区分退款方式（RETURN = 退回异常收款）；{@code attemptStatus} 是收款行
     * 对应终端收款尝试的状态（EXCEPTION / RETURNED 的收款是挂上但核对不过的异常收款，不显示成收款成功）。
     */
    record SaleEvent(String purpose, long amountMinor, LocalDateTime receivedAt, LocalDateTime createdAt, String actor,
            String note, String attemptStatus) {}

    @Select("SELECT p.purpose, p.amount_minor, p.received_at, p.created_at,"
            + " p.recorded_by AS actor, p.note,"
            + " (SELECT t.status FROM ord_terminal_payment t WHERE p.pay_order_no IS NOT NULL"
            + " AND t.tenant_no=p.tenant_no AND t.pay_order_no=p.pay_order_no ORDER BY t.id DESC LIMIT 1)"
            + " AS attempt_status"
            + " FROM ord_payment p"
            + " WHERE p.tenant_no=#{tenant} AND p.entity_no=#{entity} AND p.store_no=#{store}"
            + " AND p.store_order_no=#{sub} AND p.deleted=0 AND p.status=" + CONFIRMED
            + " AND p.purpose IN (" + PAY + "," + REFUND + ")"
            + " ORDER BY p.id ")
    List<SaleEvent> storeSaleEvents(@Param("tenant") String tenant, @Param("entity") String entity,
            @Param("store") String store, @Param("sub") String sub);

    /** 没挂进流水的异常收款（核对不过的那 7 种原因）：钱在 near-pay、不在订单上，详情仍要看得到。时间都是服务端本地时间 */
    record SaleException(long paidMinor, LocalDateTime paidAt, String status, String failCode,
            LocalDateTime settledAt) {}

    @Select("SELECT t.paid_minor, COALESCE(t.paid_at, t.created_at) AS paid_at, t.status, t.fail_code, t.settled_at"
            + " FROM ord_terminal_payment t"
            + " WHERE t.tenant_no=#{tenant} AND t.entity_no=#{entity} AND t.store_no=#{store}"
            + " AND t.store_order_no=#{sub}"
            + " AND t.status IN ('EXCEPTION','RETURNED') AND t.pay_order_no IS NOT NULL"
            + " AND NOT EXISTS (SELECT 1 FROM ord_payment p WHERE p.tenant_no=t.tenant_no"
            + " AND p.source=" + STORE_COLLECT + " AND p.pay_order_no=t.pay_order_no)"
            + " ORDER BY t.id ")
    List<SaleException> storeSaleExceptions(@Param("tenant") String tenant, @Param("entity") String entity,
            @Param("store") String store, @Param("sub") String sub);

    /**
     * 门店销售单已入账的一笔收款（订单详情的付款明细）；终端收款连尝试表取实际付款方式与渠道交易号。
     * {@code operatorNo} 是收款人，口径同 {@link StoreOrderReceiptMapper}：记账的人，没有就取发起收款的人。
     * 付款时间依次取 {@code attemptPaidAt}（尝试表，服务端本地时间）、{@code receivedAt}（UTC）、{@code createdAt}（服务端本地时间）
     */
    record SalePayment(String payOrderNo, String payChannel, long amountMinor, LocalDateTime attemptPaidAt,
            LocalDateTime receivedAt, LocalDateTime createdAt, String actor, String paymentMethod, String channelTradeNo,
            String payEntry, String refundRoute, String operatorNo) {}

    @Select("SELECT p.pay_order_no, p.pay_channel, p.amount_minor, t.paid_at AS attempt_paid_at,"
            + " p.received_at, p.created_at,"
            + " p.recorded_by AS actor, COALESCE(t.payment_method, p.method) AS payment_method, t.channel_trade_no,"
            + " CASE WHEN p.pay_entry='SCAN_CUSTOMER' THEN p.pay_entry"
            + " ELSE COALESCE(t.entry, p.pay_entry) END AS pay_entry,"
            + " CASE WHEN p.pay_order_no IS NULL THEN 'CASH'"
            + " WHEN t.terminal_no IS NOT NULL THEN 'TERMINAL' ELSE 'ORIGINAL' END AS refund_route,"
            + " COALESCE(p.recorded_by, t.operator_no) AS operator_no"
            + " FROM ord_payment p"
            + " LEFT JOIN ord_terminal_payment t ON t.tenant_no=p.tenant_no AND t.pay_order_no=p.pay_order_no"
            + " WHERE p.tenant_no=#{tenant} AND p.entity_no=#{entity} AND p.store_no=#{store}"
            + " AND p.store_order_no=#{sub} AND p.deleted=0 AND p.status=" + CONFIRMED + " AND p.purpose=" + PAY
            + " AND (t.status IS NULL OR t.status NOT IN ('EXCEPTION','RETURNED'))"
            + " ORDER BY p.id ")
    List<SalePayment> storeSalePayments(@Param("tenant") String tenant, @Param("entity") String entity,
            @Param("store") String store, @Param("sub") String sub);
}
