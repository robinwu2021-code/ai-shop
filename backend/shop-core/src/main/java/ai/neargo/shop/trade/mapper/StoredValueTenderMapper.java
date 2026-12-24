package ai.neargo.shop.trade.mapper;

import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.CONFIRMED;
import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.OFFLINE;
import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.PAY;
import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.REVERSED;

import ai.neargo.shop.common.config.TradeSqlMapper;
import java.time.LocalDateTime;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** 储值在 {@code ord_payment} 里的行。充值收款不挂订单，{@code biz_type=SV_RECHARGE}、{@code biz_no} 是充值单号。 */
public interface StoredValueTenderMapper extends TradeSqlMapper {

    String RECHARGE_ROW = " tenant_no='MAIN' AND entity_no=#{entity} AND store_no=#{store} AND source=" + OFFLINE
            + " AND biz_type='SV_RECHARGE' AND biz_no=#{no} AND deleted=0 AND corrects_record_no IS NULL ";

    @Select("SELECT record_no FROM ord_payment WHERE" + RECHARGE_ROW + "LIMIT 1")
    String rechargeRecordNo(@Param("entity") String entity, @Param("store") String store, @Param("no") String no);

    /** 带 {@code offline_request_hash}：收款记录列表只认有它的行 */
    @Insert("""
            INSERT INTO ord_payment(tenant_no,entity_no,store_no,record_no,amount_minor,currency,method,biz_type,biz_no,
                note,received_at,status,source,purpose,corrected,recorded_by,request_key,offline_request_hash,version,
                created_at)
            VALUES('MAIN',#{entity},#{store},#{recordNo},#{amount},#{currency},#{method},'SV_RECHARGE',#{no},#{note},
                #{receivedAt},""" + CONFIRMED + "," + OFFLINE + "," + PAY + """
            ,0,#{operator},CONCAT('SV_RECHARGE:',#{no}),#{hash},1,
                #{createdAt})
            """)
    int insertRecharge(@Param("entity") String entity, @Param("store") String store, @Param("no") String no,
            @Param("recordNo") String recordNo, @Param("amount") long amount, @Param("currency") String currency,
            @Param("method") String method, @Param("note") String note, @Param("receivedAt") LocalDateTime receivedAt,
            @Param("operator") String operator, @Param("hash") String hash,
            @Param("createdAt") LocalDateTime createdAt);

    @Update("UPDATE ord_payment SET status=" + REVERSED + ",version=version+1 WHERE" + RECHARGE_ROW
            + "AND status=" + CONFIRMED)
    int markRechargeReversed(@Param("entity") String entity, @Param("store") String store, @Param("no") String no);

    /** 冲正行沿用原行的付款方式，现金因此从当班钱箱里扣掉 */
    @Insert("""
            INSERT INTO ord_payment(tenant_no,entity_no,store_no,record_no,amount_minor,currency,method,biz_type,biz_no,
                received_at,status,source,purpose,corrects_record_no,recorded_by,request_key)
            SELECT p.tenant_no,p.entity_no,p.store_no,#{recordNo},-p.amount_minor,p.currency,p.method,p.biz_type,p.biz_no,
                #{at},""" + CONFIRMED + "," + OFFLINE + "," + PAY + """
            ,p.record_no,#{operator},CONCAT('SV_REVERSE:',#{no})
            FROM ord_payment p WHERE p.tenant_no='MAIN' AND p.entity_no=#{entity} AND p.store_no=#{store}
                AND p.source=""" + OFFLINE + " AND p.biz_type='SV_RECHARGE' AND p.biz_no=#{no} AND p.deleted=0"
            + " AND p.corrects_record_no IS NULL AND p.status=" + REVERSED)
    int insertRechargeReversal(@Param("entity") String entity, @Param("store") String store, @Param("no") String no,
            @Param("recordNo") String recordNo, @Param("at") LocalDateTime at, @Param("operator") String operator);
}
