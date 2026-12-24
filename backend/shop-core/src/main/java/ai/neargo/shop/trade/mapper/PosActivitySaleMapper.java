package ai.neargo.shop.trade.mapper;

import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.CONFIRMED;
import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.OFFLINE;
import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.REVERSED;

import ai.neargo.shop.common.config.TradeSqlMapper;
import ai.neargo.shop.trade.policy.PriceQuoteAllocationCodes;
import ai.neargo.shop.trade.service.CounterQuoteService;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** Source facts scoped to a POS store. Refund joins only consume successful, dated original-line records. */
@Mapper
public interface PosActivitySaleMapper extends TradeSqlMapper {
    record Facts(Integer schemaVersion, String memberNo) {}

    record Quote(String tenant, String quoteNo, String orderNo, String subNo, String entity, String store,
                 String industry, String userNo, String memberNo, int schemaVersion, String currency, long goods,
                 long activity, long coupon, long manual, long receivable) {}

    /** 线上单的报价头；{@code economicsHash} 是顾客看到的价的摘要 */
    record OnlineQuote(String tenant, String quoteNo, String payGroupNo, String subNo, String entity, String store,
                       String industry, String userNo, String currency, long goods, long activity, long coupon,
                       long freight, long receivable, String economicsHash) {}

    /** @param kind 见 {@link PriceQuoteAllocationCodes.LineKind} */
    record QuoteLine(String tenant, String quoteNo, String quoteLineNo, String sourceLineNo, String pricingUnitRef,
                     int sort, String goodsNo, String skuNo, String title, String taxClass, int qty, long unitPrice,
                     long goods, long activity, long coupon, long manual, long paid, String kind, long fee) {
        public QuoteLine(String tenant, String quoteNo, String quoteLineNo, String sourceLineNo, String pricingUnitRef,
                         int sort, String goodsNo, String skuNo, String title, String taxClass, int qty, long unitPrice,
                         long goods, long activity, long coupon, long manual, long paid) {
            this(tenant, quoteNo, quoteLineNo, sourceLineNo, pricingUnitRef, sort, goodsNo, skuNo, title, taxClass, qty,
                    unitPrice, goods, activity, coupon, manual, paid, PriceQuoteAllocationCodes.LineKind.GOODS, 0);
        }
    }

    /**
     * @param kind       见 {@link PriceQuoteAllocationCodes.Kind}
     * @param status     占用状态；没有可占用的为空
     * @param benefitRef 活动号、等级编码、券号；人工优惠为空
     * @param owner      谁出钱；门店订单都是商家
     * @param name       活动名、券名、等级名；人工优惠为空
     * @param reason     人工优惠的原因；其余为空
     * @param approvedBy 人工优惠是谁授权的（员工号）；其余为空
     */
    record Allocation(String tenant, String allocationNo, String quoteNo, String quoteLineNo, String orderNo,
                      String subNo, String kind, String status, int step, String applyNo, String benefitRef,
                      String version, String originalVersion, long basis, long discount, String currency,
                      String userNo, String owner, String name, String reason, String approvedBy) {
        public Allocation(String tenant, String allocationNo, String quoteNo, String quoteLineNo, String orderNo,
                          String subNo, String kind, String status, int step, String applyNo, String benefitRef,
                          String version, String originalVersion, long basis, long discount, String currency,
                          String userNo, String owner, String name, String reason) {
            this(tenant, allocationNo, quoteNo, quoteLineNo, orderNo, subNo, kind, status, step, applyNo, benefitRef,
                    version, originalVersion, basis, discount, currency, userNo, owner, name, reason, null);
        }

        public Allocation(String tenant, String allocationNo, String quoteNo, String quoteLineNo, String orderNo,
                          String subNo, String kind, String status, int step, String applyNo, String benefitRef,
                          String version, String originalVersion, long basis, long discount, String currency,
                          String userNo, String name, String reason) {
            this(tenant, allocationNo, quoteNo, quoteLineNo, orderNo, subNo, kind, status, step, applyNo, benefitRef,
                    version, originalVersion, basis, discount, currency, userNo, PriceQuoteAllocationCodes.Owner.MERCHANT, name, reason);
        }
    }

    /** 没带报价号、却带活动事实的旧建单自己补写的那种报价 */
    String FACTS_ENGINE = "POS_SALE_FACTS";

    /** 线上建单时落的（TDD-试算与报价统一 §6.8） */
    String ONLINE_ENGINE = "ONLINE_SALE";

    /** 门店订单会指向的报价：旧建单（以及合成一套之前建的所有单）补写的那种，收银员确认的那张，或线上建单落的那种 */
    String SALE_ENGINES = "('" + FACTS_ENGINE + "','" + CounterQuoteService.ENGINE + "','" + ONLINE_ENGINE + "')";

    /** 付清时 {@code JSON_SET} 往里加会员身份：原值为空时加不进去，结果还是空，也不报错 */
    String FACTS_SNAPSHOT = "JSON_OBJECT('memberNo',#{memberNo},'taxCalculated',FALSE)";

    @Insert("""
        INSERT INTO ord_price_quote(tenant_no,quote_no,entity_no,store_no,subject_no,industry_code,source_system,
          source_type,source_no,channel,quote_phase,currency,engine_spec_version,facts_snapshot,schema_version,
          goods_minor,activity_discount_minor,coupon_discount_minor,manual_discount_minor,receivable_minor,
          remaining_due_minor,status,retained_ref)
        VALUES (#{tenant},#{quoteNo},#{entity},#{store},#{userNo},#{industry},'SELF','SUB_ORDER',#{subNo},'POS',
          'CHECKOUT',#{currency},'""" + FACTS_ENGINE + "'," + FACTS_SNAPSHOT + """
          ,#{schemaVersion},#{goods},#{activity},#{coupon},#{manual},#{receivable},#{receivable},'CONSUMED',#{orderNo})
        """)
    int insertQuote(Quote quote);

    /** 不记下单端：线上下单那一层只知道支付场景。会员号也不记，线上单没有「付清时是不是会员」这件事实 */
    @Insert("""
        INSERT INTO ord_price_quote(tenant_no,quote_no,entity_no,store_no,subject_no,industry_code,source_system,
          source_type,source_no,quote_phase,currency,engine_spec_version,economics_hash,facts_snapshot,schema_version,
          goods_minor,activity_discount_minor,coupon_discount_minor,fee_minor,receivable_minor,
          remaining_due_minor,status,retained_ref)
        VALUES (#{tenant},#{quoteNo},#{entity},#{store},#{userNo},#{industry},'SELF','SUB_ORDER',#{subNo},
          'CHECKOUT',#{currency},'""" + ONLINE_ENGINE + "'," + """
          #{economicsHash},JSON_OBJECT('taxCalculated',FALSE),1,#{goods},#{activity},#{coupon},#{freight},#{receivable},
          #{receivable},'CONSUMED',#{payGroupNo})
        """)
    int insertOnlineQuote(OnlineQuote quote);

    @Update("""
        UPDATE ord_store_order SET quote_no=#{quoteNo}
        WHERE tenant_no=#{tenant} AND store_order_no=#{subNo} AND pay_group_no=#{payGroupNo}
        AND admission_kind='LEGACY_FUNDED' AND quote_no IS NULL AND deleted=0
        """)
    int linkOnlineQuote(String tenant, String subNo, String payGroupNo, String quoteNo);

    /** 线上单、行业先付单付清或取消：按报价号找，没有报价的单（旧算法建的）碰不到任何行 */
    @Update("""
        UPDATE ord_price_quote_allocation SET status=#{status},decided_at=CURRENT_TIMESTAMP(3),version=version+1
        WHERE tenant_no=#{tenant} AND quote_no=(SELECT s.quote_no FROM ord_store_order s
          WHERE s.tenant_no=#{tenant} AND s.store_order_no=#{subNo} AND s.deleted=0)
        AND deleted=0 AND status="""
        + PriceQuoteAllocationCodes.Sql.APPLIED)
    int decideOnlineAllocations(String tenant, String subNo, String status);

    /** 收银员确认的那张报价成了订单的报价：补上付清、活动效果要读的会员号 */
    @Update("UPDATE ord_price_quote SET facts_snapshot=" + FACTS_SNAPSHOT + ",version=version+1"
        + " WHERE tenant_no=#{tenant} AND quote_no=#{quoteNo} AND deleted=0")
    int recordFacts(String tenant, String quoteNo, String memberNo);

    /** 建单之后才知道会员是谁：补进订单那张报价。订单没有报价时碰不到任何行 */
    @Update("UPDATE ord_price_quote SET facts_snapshot=" + FACTS_SNAPSHOT + ",version=version+1"
        + " WHERE tenant_no=#{tenant} AND quote_no=(SELECT s.quote_no FROM ord_store_order s WHERE s.tenant_no=#{tenant}"
        + " AND s.store_order_no=#{subNo} AND s.deleted=0) AND engine_spec_version IN " + SALE_ENGINES + " AND deleted=0")
    int rememberMember(String tenant, String subNo, String memberNo);

    @Update("""
        UPDATE ord_store_order SET quote_no=#{quoteNo}
        WHERE tenant_no=#{tenant} AND store_order_no=#{subNo} AND COALESCE(pay_group_no,store_order_no)=#{orderNo}
        AND admission_kind='STORE_SALE' AND quote_no IS NULL AND deleted=0
        """)
    int linkQuote(String tenant, String subNo, String orderNo, String quoteNo);

    @Update("""
        UPDATE ord_item SET line_no=#{lineNo}
        WHERE tenant_no=#{tenant} AND store_order_no=#{subNo} AND id=#{itemId} AND line_no IS NULL AND deleted=0
        """)
    int linkLine(String tenant, String subNo, long itemId, String lineNo);

    @Insert("""
        INSERT INTO ord_price_quote_line(tenant_no,quote_no,quote_line_no,source_line_no,pricing_unit_ref,
          invoice_line_ref,goods_no,sku_no,line_kind,quantity_start,quantity_end,quantity,unit_price_minor,goods_minor,
          price_adjustment_minor,activity_discount_minor,coupon_discount_minor,manual_discount_minor,
          points_discount_minor,waiver_minor,fee_minor,net_minor,tax_minor,receivable_minor,consideration_offset_minor,
          invoice_base_minor,tax_class,eligibility_snapshot,source_snapshot,sort_order)
        VALUES (#{tenant},#{quoteNo},#{quoteLineNo},#{sourceLineNo},#{pricingUnitRef},#{sourceLineNo},
          #{goodsNo},#{skuNo},#{kind},0,#{qty},#{qty},#{unitPrice},#{goods},0,#{activity},#{coupon},#{manual},
          0,0,#{fee},0,0,#{paid},0,0,COALESCE(#{taxClass},'UNKNOWN'),
          JSON_OBJECT('activityDiscountMinor',#{activity}),JSON_OBJECT('title',#{title},'taxCalculated',FALSE),#{sort})
        """)
    int insertQuoteLine(QuoteLine line);

    @Insert("""
        INSERT INTO ord_price_quote_allocation(tenant_no,allocation_no,quote_no,quote_line_no,allocation_kind,stage,
          step_order,benefit_ref,owner,application_ref,rule_version,basis_minor,amount_minor,evidence_snapshot,
          pay_group_no,store_order_no,currency,status,user_no,benefit_name,reason)
        VALUES (#{tenant},#{allocationNo},#{quoteNo},#{quoteLineNo},#{kind},'DISCOUNT',#{step},#{benefitRef},#{owner},
          #{applyNo},#{version},#{basis},#{discount},
          CASE WHEN #{approvedBy} IS NOT NULL THEN JSON_OBJECT('approvedBy',#{approvedBy})
            WHEN #{originalVersion} IS NULL THEN NULL
            WHEN #{kind}=""" + PriceQuoteAllocationCodes.Sql.MEMBER_PRICE + """
            THEN JSON_OBJECT('ruleVersion',#{originalVersion}) ELSE JSON_OBJECT('activityVersion',#{originalVersion}) END,
          NULLIF(#{orderNo},#{subNo}),#{subNo},#{currency},#{status},#{userNo},#{name},#{reason})
        """)
    int insertAllocation(Allocation allocation);

    record MemberPriceShare(String name, long amountMinor) {}

    /** 线上单的会员价，一行一笔；没有报价的单（旧算法建的）是空。有名称列之前，等级名记在凭据里 */
    @Select("""
        SELECT COALESCE(a.benefit_name,JSON_VALUE(a.evidence_snapshot,'$.name')) name,a.amount_minor
        FROM ord_store_order s JOIN ord_price_quote_allocation a ON a.tenant_no=s.tenant_no AND a.quote_no=s.quote_no
        WHERE s.tenant_no=#{tenant} AND s.store_order_no=#{subNo} AND s.deleted=0 AND a.deleted=0
        AND a.allocation_kind=""" + PriceQuoteAllocationCodes.Sql.MEMBER_PRICE)
    List<MemberPriceShare> memberPrices(String tenant, String subNo);

    /** 只认订单自己指向的那张：两套报价的旧单里，另一张也记着这个订单号 */
    String ORDER_QUOTE_JOIN = """
        q.tenant_no=s.tenant_no AND q.quote_no=s.quote_no AND q.entity_no=s.entity_no AND q.store_no=s.store_no
        AND q.retained_ref=COALESCE(s.pay_group_no,s.store_order_no) AND q.deleted=0
        """;

    /** 行业先付单的报价不在内：它没有柜台那份会员事实 */
    String POS_QUOTE_JOIN = ORDER_QUOTE_JOIN + "AND q.engine_spec_version IN " + SALE_ENGINES + "\n";

    /** @param kind 见 {@link PriceQuoteAllocationCodes.Kind} */
    record RecordedDiscount(String kind, String name, String reason, String owner, long amountMinor) {}

    /** 订单那张报价上的每一笔优惠，各行合起来，按算的先后；平台与商家各出的部分是两笔 */
    @Select("""
        SELECT a.allocation_kind kind,a.benefit_name name,a.reason,a.owner,SUM(a.amount_minor) amount_minor
        FROM ord_store_order s JOIN ord_price_quote q ON
        """ + ORDER_QUOTE_JOIN + """
        JOIN ord_price_quote_allocation a ON a.tenant_no=q.tenant_no AND a.quote_no=q.quote_no AND a.deleted=0
        WHERE s.tenant_no=#{tenant} AND s.store_order_no=#{subNo} AND s.deleted=0
        GROUP BY a.step_order,a.allocation_kind,a.benefit_ref,a.owner,a.benefit_name,a.reason
        ORDER BY a.step_order
        """)
    List<RecordedDiscount> recordedDiscounts(String tenant, String subNo);

    @Select("""
        SELECT q.schema_version,JSON_VALUE(q.facts_snapshot,'$.memberNo') member_no
        FROM ord_store_order s JOIN ord_price_quote q ON
        """ + POS_QUOTE_JOIN + """
        WHERE s.tenant_no=#{tenant} AND s.store_order_no=#{subNo} AND COALESCE(s.pay_group_no,s.store_order_no)=#{orderNo}
        AND s.admission_kind='STORE_SALE' AND s.deleted=0
        """)
    Facts canonicalFacts(String tenant, String subNo, String orderNo);

    /** 订单上没有买家、但结账时选了会员的，回会员号；散客、有顾客账号的为空 */
    @Select("""
        SELECT JSON_VALUE(q.facts_snapshot,'$.memberNo')
        FROM ord_store_order s JOIN ord_price_quote q ON
        """ + POS_QUOTE_JOIN + """
        WHERE s.tenant_no=#{tenant} AND s.store_order_no=#{subNo} AND s.user_no IS NULL
        AND s.admission_kind='STORE_SALE' AND s.deleted=0
        """)
    String memberWithoutAccount(String tenant, String subNo);

    @Update("""
        UPDATE ord_price_quote SET facts_snapshot=JSON_SET(facts_snapshot,'$.memberAtPayment',CASE WHEN #{active} THEN 1 ELSE 0 END),
          version=version+1
        WHERE tenant_no=#{tenant} AND retained_ref=#{orderNo} AND deleted=0
        AND quote_no=(SELECT s.quote_no FROM ord_store_order s
          WHERE s.tenant_no=#{tenant} AND s.store_order_no=#{subNo} AND s.deleted=0)
        AND engine_spec_version IN """ + SALE_ENGINES)
    int recordCanonicalMembership(String tenant, String subNo, String orderNo, boolean active);

    @Update("""
        UPDATE ord_price_quote_allocation SET status=#{status},decided_at=CURRENT_TIMESTAMP(3),version=version+1
        WHERE tenant_no=#{tenant} AND store_order_no=#{subNo} AND COALESCE(pay_group_no,store_order_no)=#{orderNo}
        AND deleted=0 AND allocation_kind IN ("""
        + PriceQuoteAllocationCodes.Sql.ACTIVITY + "," + PriceQuoteAllocationCodes.Sql.COUPON + ") AND status="
        + PriceQuoteAllocationCodes.Sql.APPLIED)
    int decideAllocations(String tenant, String subNo, String orderNo, String status);

    record Coverage(String currency, Long firstPaid) {}
    record Line(String subNo,long itemId,String currency,long paidAt,Boolean memberAtPayment,int qty,long paid,long discount,
                long refundQty,long refundMinor,boolean cashReturned,boolean missingReturn) {}

    /** 订单改造 K3：零售单只读门店订单（付款时间、币别、应付第 2 波起在门店订单上；单店不再有合并支付单） */
    String SCOPED_SALE = """
        FROM ord_store_order s
        LEFT JOIN ord_price_quote q ON
        """ + POS_QUOTE_JOIN;

    String SCOPED_FILTER = """
        WHERE s.tenant_no=#{tenant} AND s.entity_no=#{entity} AND s.store_no=#{store}
        AND s.admission_kind='STORE_SALE'
        AND s.deleted=0 AND s.paid_at < #{end}
        """;

    String MEMBERSHIP = "JSON_VALUE(q.facts_snapshot,'$.memberAtPayment')";

    @Select("SELECT s.currency,MIN(CASE WHEN " + MEMBERSHIP + " IS NOT NULL THEN s.paid_at END) first_paid "
        + SCOPED_SALE + SCOPED_FILTER + " GROUP BY s.currency")
    List<Coverage> canonicalCoverage(String tenant, String entity, String store, long end);

    String SELECTED_ACTIVITY = """
        a.tenant_no=q.tenant_no AND a.quote_no=q.quote_no AND a.store_order_no=s.store_order_no
        AND a.benefit_ref=#{activity} AND a.deleted=0
        AND a.allocation_kind=""" + PriceQuoteAllocationCodes.Sql.ACTIVITY + " AND a.status="
        + PriceQuoteAllocationCodes.Sql.COMMITTED + "\n";

    String CASH_RETURN = "FROM ord_payment r JOIN ord_payment p ON p.tenant_no=r.tenant_no"
            + " AND p.record_no=r.corrects_record_no"
            + " AND p.entity_no=r.entity_no AND p.store_no=r.store_no AND p.store_order_no=r.store_order_no"
            + " AND p.deleted=0"
            + " WHERE r.tenant_no=s.tenant_no AND r.entity_no=s.entity_no AND r.store_no=s.store_no"
            + " AND r.store_order_no=s.store_order_no AND r.currency=s.currency AND r.source=" + OFFLINE
            + " AND r.method='CASH'"
            + " AND p.currency=r.currency AND p.source=" + OFFLINE + " AND p.method='CASH' AND p.status=" + REVERSED
            + " AND p.amount_minor=s.pay_amount AND r.amount_minor=-p.amount_minor AND r.status=" + CONFIRMED
            + " AND r.deleted=0 ";

    /** 店员在订单上退的：不建售后单，记在退款义务上；替售后退的由售后单自己减 */
    String COUNTER_REFUND = "o.execution_no LIKE '" + StoreOrderRefundMapper.PREFIX
            + "%' AND o.after_sale_no IS NULL AND o.deleted=0 ";

    /**
     * @param linesJson  退了哪几行（{@code ServiceLineRefunds.Lines}）；只退金额的为空
     * @param paidMinor  已经退成的钱
     */
    record CounterRefund(String subNo, String linesJson, long paidMinor) {}

    /** 期间内付清的门店单，到 {@code end} 为止在订单上退掉的，一次退款一行 */
    @Select("""
        SELECT s.store_order_no sub_no,MAX(o.result_json) lines_json,
          SUM(CASE WHEN o.state='SUCCEEDED' THEN o.amount_minor ELSE 0 END) paid_minor
        FROM ord_store_order s JOIN ord_refund_obligation o ON o.tenant_no=s.tenant_no
          AND o.store_order_no=s.store_order_no AND
        """ + COUNTER_REFUND + SCOPED_FILTER + """
        AND s.paid_at >= #{start} AND o.finished_at < #{end}
        GROUP BY s.store_order_no,o.execution_no
        """)
    List<CounterRefund> counterRefunds(String tenant, String entity, String store, long start, long end);

    @Select("""
        SELECT s.store_order_no sub_no,i.id item_id,s.currency,s.paid_at,
          CASE
        """ + MEMBERSHIP + """
          WHEN '1' THEN TRUE WHEN '0' THEN FALSE END member_at_payment,
          i.qty,i.paid_share_minor paid,COALESCE((
            SELECT SUM(a.amount_minor) FROM ord_price_quote_allocation a
            JOIN ord_price_quote_line l ON l.tenant_no=a.tenant_no AND l.quote_no=a.quote_no
              AND l.quote_line_no=a.quote_line_no AND l.source_line_no=i.line_no AND l.deleted=0
            WHERE
        """ + SELECTED_ACTIVITY + """
          ),0) discount,
          COALESCE((SELECT SUM(r.qty) FROM ord_after_sale_item r JOIN ord_after_sale a
            ON a.tenant_no=r.tenant_no AND a.after_sale_no=r.after_sale_no AND a.store_order_no=r.store_order_no
            WHERE r.tenant_no=s.tenant_no AND r.store_order_no=s.store_order_no AND r.item_id=i.id AND r.deleted=0
            AND a.deleted=0 AND a.refunded_at < #{end} AND a.status='REFUNDED'
            AND COALESCE(a.refund_mode,'CASH')='CASH'),0) refund_qty,
          COALESCE((SELECT SUM(r.refund_minor) FROM ord_after_sale_item r JOIN ord_after_sale a
            ON a.tenant_no=r.tenant_no AND a.after_sale_no=r.after_sale_no AND a.store_order_no=r.store_order_no
            WHERE r.tenant_no=s.tenant_no AND r.store_order_no=s.store_order_no AND r.item_id=i.id AND r.deleted=0
            AND a.deleted=0 AND a.refunded_at < #{end} AND a.status='REFUNDED'
            AND COALESCE(a.refund_mode,'CASH')='CASH'),0) refund_minor,
          EXISTS(SELECT 1
        """ + CASH_RETURN + """
            AND r.received_at < #{endUtc}) cash_returned,
          (EXISTS(SELECT 1 FROM ord_after_sale a WHERE a.tenant_no=s.tenant_no AND a.store_order_no=s.store_order_no
            AND a.deleted=0 AND a.status='REFUNDED' AND COALESCE(a.refund_mode,'CASH')='CASH'
            AND (a.refunded_at IS NULL OR (a.refunded_at < #{end} AND NOT EXISTS (
              SELECT 1 FROM ord_after_sale_item r WHERE r.tenant_no=a.tenant_no AND r.after_sale_no=a.after_sale_no
              AND r.store_order_no=a.store_order_no AND r.deleted=0))))
          OR (s.refund_progress='FULL' AND NOT EXISTS(SELECT 1
        """ + CASH_RETURN + """
            AND r.received_at IS NOT NULL) AND NOT EXISTS(
              SELECT 1 FROM ord_after_sale a WHERE a.tenant_no=s.tenant_no AND a.store_order_no=s.store_order_no
              AND a.deleted=0 AND a.status='REFUNDED') AND NOT EXISTS(
              SELECT 1 FROM ord_refund_obligation o WHERE o.tenant_no=s.tenant_no AND o.store_order_no=s.store_order_no
              AND o.state='SUCCEEDED' AND
        """ + COUNTER_REFUND + """
          ))) missing_return
        """ + SCOPED_SALE + """
        JOIN ord_item i ON i.tenant_no=s.tenant_no AND i.store_order_no=s.store_order_no AND i.deleted=0
        """ + SCOPED_FILTER + """
        AND s.paid_at >= #{start} AND (
        """ + MEMBERSHIP + """
          IS NULL OR EXISTS(SELECT 1 FROM ord_price_quote_allocation a WHERE
        """ + SELECTED_ACTIVITY + """
          ))
        ORDER BY s.paid_at,s.store_order_no,i.id
        """)
    List<Line> canonicalLines(String tenant, String entity, String store, String activity, long start, long end,
                              LocalDateTime endUtc);
}
