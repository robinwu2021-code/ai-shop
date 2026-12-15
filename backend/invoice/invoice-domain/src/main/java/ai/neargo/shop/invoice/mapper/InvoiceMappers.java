package ai.neargo.shop.invoice.mapper;

import ai.neargo.shop.invoice.entity.IvcAllowance;
import ai.neargo.shop.invoice.entity.IvcBuyerPreference;
import ai.neargo.shop.invoice.entity.IvcInvoice;
import ai.neargo.shop.invoice.entity.IvcInvoiceLine;
import ai.neargo.shop.invoice.entity.IvcNumberRange;
import ai.neargo.shop.invoice.entity.IvcRegimeProfile;
import ai.neargo.shop.invoice.entity.IvcStoreItem;
import ai.neargo.shop.invoice.entity.IvcStoreSetting;
import ai.neargo.shop.invoice.entity.IvcTransmission;
import ai.neargo.shop.invoice.entity.IvcUserCarrier;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** invoice 域的 Mapper 集合。 */
public final class InvoiceMappers {

    private InvoiceMappers() {
    }

    public interface RegimeProfileMapper extends BaseMapper<IvcRegimeProfile> {
    }

    public interface NumberRangeMapper extends BaseMapper<IvcNumberRange> {

        /**
         * 锁住本期可用的一个号段：门店专用的优先，其次主体共用，同类按起号升序。
         * 必须在事务里调用 —— 锁持有到发票落库提交，这正是「不重号、不跳号」的全部依据。
         */
        @Select("SELECT * FROM ivc_number_range WHERE tenant_no=#{tenant} AND entity_no=#{entity}"
                + " AND regime_code=#{regime} AND period_code=#{period} AND status='ACTIVE'"
                + " AND ((channel_account_no IS NULL AND #{channelAccount,jdbcType=VARCHAR} IS NULL)"
                + " OR channel_account_no=#{channelAccount,jdbcType=VARCHAR})"
                + " AND store_no IN (#{store}, '*') ORDER BY (store_no='*'), start_no LIMIT 1 FOR UPDATE")
        IvcNumberRange lockUsable(@Param("tenant") String tenant, @Param("entity") String entity,
                @Param("regime") String regime, @Param("period") String period, @Param("store") String store,
                @Param("channelAccount") String channelAccount);

        /** 推进到下一号；最后一号用掉时同句置 EXHAUSTED。 */
        @Update("UPDATE ivc_number_range SET next_no=next_no+1,"
                + " status=IF(next_no>end_no,'EXHAUSTED',status), updated_at=CURRENT_TIMESTAMP(3)"
                + " WHERE id=#{id} AND status='ACTIVE' AND next_no<=end_no")
        int advance(@Param("id") long id);

        /** 某期可用号码总数（主体内全部 ACTIVE 号段，含门店专用）。 */
        @Select("SELECT COALESCE(SUM(end_no - next_no + 1), 0) FROM ivc_number_range WHERE tenant_no=#{tenant}"
                + " AND entity_no=#{entity} AND regime_code=#{regime} AND period_code=#{period} AND status='ACTIVE'")
        long remaining(@Param("tenant") String tenant, @Param("entity") String entity,
                @Param("regime") String regime, @Param("period") String period);

        /** 某店某期可用号码数：本店专用加主体共用（{@code '*'}），即这家店开票能取到的号（台湾发票 P1 S13b）。 */
        @Select("SELECT COALESCE(SUM(end_no - next_no + 1), 0) FROM ivc_number_range WHERE tenant_no=#{tenant}"
                + " AND entity_no=#{entity} AND regime_code=#{regime} AND period_code=#{period} AND status='ACTIVE'"
                + " AND store_no IN (#{store}, '*')")
        long remainingForStore(@Param("tenant") String tenant, @Param("entity") String entity,
                @Param("regime") String regime, @Param("period") String period, @Param("store") String store);

        /** 同上，只算绑了某通道账户的号段：有路由时开票只取这些（{@link #lockUsable}），余量要同口径（S10）。 */
        @Select("SELECT COALESCE(SUM(end_no - next_no + 1), 0) FROM ivc_number_range WHERE tenant_no=#{tenant}"
                + " AND entity_no=#{entity} AND regime_code=#{regime} AND period_code=#{period} AND status='ACTIVE'"
                + " AND store_no IN (#{store}, '*') AND channel_account_no=#{account}")
        long remainingForStoreAccount(@Param("tenant") String tenant, @Param("entity") String entity,
                @Param("regime") String regime, @Param("period") String period, @Param("store") String store,
                @Param("account") String account);

        /** 主体下登记过专用号段的门店（任一期、任一状态）。 */
        @Select("SELECT DISTINCT store_no FROM ivc_number_range WHERE tenant_no=#{tenant} AND entity_no=#{entity}"
                + " AND regime_code=#{regime} AND store_no<>'*'")
        List<String> rangeStores(@Param("tenant") String tenant, @Param("entity") String entity,
                @Param("regime") String regime);

        /** 运营端：某期各主体可用号码数（键：entityNo / remaining）。 */
        @Select("SELECT entity_no AS entityNo, COALESCE(SUM(end_no - next_no + 1), 0) AS remaining"
                + " FROM ivc_number_range WHERE tenant_no=#{tenant} AND period_code=#{period} AND status='ACTIVE'"
                + " GROUP BY entity_no")
        List<Map<String, Object>> remainingByEntity(@Param("tenant") String tenant, @Param("period") String period);

        /** 某期还有未用号码、尚未做空白上报的号段（期末空白字轨上报用）。 */
        @Select("SELECT * FROM ivc_number_range WHERE tenant_no=#{tenant} AND entity_no=#{entity}"
                + " AND regime_code=#{regime} AND period_code=#{period} AND next_no<=end_no"
                + " AND blank_reported_at IS NULL ORDER BY track, start_no")
        List<IvcNumberRange> blankCandidates(@Param("tenant") String tenant, @Param("entity") String entity,
                @Param("regime") String regime, @Param("period") String period);

        /** 同主体同税制同期同字轨内是否有重叠号段。 */
        @Select("SELECT COUNT(*) FROM ivc_number_range WHERE tenant_no=#{tenant} AND entity_no=#{entity}"
                + " AND regime_code=#{regime} AND period_code=#{period} AND track=#{track}"
                + " AND start_no<=#{end} AND end_no>=#{start}")
        int countOverlap(@Param("tenant") String tenant, @Param("entity") String entity,
                @Param("regime") String regime, @Param("period") String period, @Param("track") String track,
                @Param("start") int start, @Param("end") int end);
    }

    public interface InvoiceMapper extends BaseMapper<IvcInvoice> {

        /**
         * 拿到号段锁之后的复查必须是锁定读：可重复读隔离下，普通 SELECT 读的是本事务第一次读时的快照，
         * 看不见排在前面的请求刚提交的发票，于是会去撞唯一键而不是返回原发票。
         */
        @Select("SELECT * FROM ivc_invoice WHERE tenant_no=#{tenant} AND entity_no=#{entity}"
                + " AND active_source_key=#{key} FOR SHARE")
        IvcInvoice lockActive(@Param("tenant") String tenant, @Param("entity") String entity,
                @Param("key") String key);

        /** 条件累加折让：超出剩余可折让时 0 行，由调用方报 INVOICE_ALLOWANCE_EXCEEDED。 */
        @Update("UPDATE ivc_invoice SET allowed_minor=allowed_minor+#{amount}, updated_at=CURRENT_TIMESTAMP(3)"
                + " WHERE id=#{id} AND status='ISSUED' AND allowed_minor+#{amount}<=total_minor")
        int addAllowance(@Param("id") long id, @Param("amount") long amount);

        /** 折让作废时回退累计折让；状态不对或会减成负数时 0 行。 */
        @Update("UPDATE ivc_invoice SET allowed_minor=allowed_minor-#{amount}, updated_at=CURRENT_TIMESTAMP(3)"
                + " WHERE id=#{id} AND status='ISSUED' AND allowed_minor>=#{amount}")
        int releaseAllowance(@Param("id") long id, @Param("amount") long amount);
    }

    public interface InvoiceLineMapper extends BaseMapper<IvcInvoiceLine> {
    }

    public interface AllowanceMapper extends BaseMapper<IvcAllowance> {
    }

    public interface TransmissionMapper extends BaseMapper<IvcTransmission> {

        /** 运营端：按主体汇总未送达任务（键：entityNo / pending / held / needsReview / dueSoon / overdue）。 */
        @Select("SELECT entity_no AS entityNo,"
                + " SUM(CASE WHEN status IN ('PENDING','SENDING','FAILED') THEN 1 ELSE 0 END) AS pending,"
                + " SUM(CASE WHEN status='HELD' THEN 1 ELSE 0 END) AS held,"
                + " SUM(CASE WHEN status='REVIEW' THEN 1 ELSE 0 END) AS needsReview,"
                + " SUM(CASE WHEN report_deadline_at <= #{now} THEN 1 ELSE 0 END) AS overdue,"
                + " SUM(CASE WHEN report_warn_at <= #{now} AND report_deadline_at > #{now} THEN 1 ELSE 0 END) AS dueSoon"
                + " FROM ivc_transmission WHERE tenant_no=#{tenant} AND status<>'SENT' GROUP BY entity_no")
        List<Map<String, Object>> backlogByEntity(@Param("tenant") String tenant, @Param("now") LocalDateTime now);
    }

    public interface BuyerPreferenceMapper extends BaseMapper<IvcBuyerPreference> {
    }

    public interface UserCarrierMapper extends BaseMapper<IvcUserCarrier> {
    }

    public interface StoreSettingMapper extends BaseMapper<IvcStoreSetting> {

        /**
         * 店级号段告警键（台湾发票 P1 S13b）：键 storeNo / rangeAlertKey / nextRangeAlertKey。
         * 告警键只给巡检用，不进实体，免得门店设定的读写都依赖这两列。
         */
        @Select("SELECT store_no AS storeNo, range_alert_key AS rangeAlertKey,"
                + " next_range_alert_key AS nextRangeAlertKey FROM ivc_store_setting"
                + " WHERE tenant_no=#{tenant} AND entity_no=#{entity}")
        List<Map<String, Object>> rangeAlertKeys(@Param("tenant") String tenant, @Param("entity") String entity);

        /**
         * 记本期告警键；门店还没有设定行时补一行（手动开、无默认课税别，与「没有行」等价）。
         *
         * <p><b>必须是 {@code @Insert}</b>：写成 {@code @Update} 时 MyBatis 把它记成 UPDATE，
         * 运行环境里的 {@code DataPermissionInterceptor} 会解析 UPDATE / DELETE 语句，
         * 解析出 INSERT 就走到 {@code JsqlParserSupport.processInsert} 的默认实现、抛
         * {@code UnsupportedOperationException}（.81 号段巡检约 12-08 起每轮失败即此）。
         * 单测自建 SqlSessionFactory 不带该拦截器，所以测不出；{@code UpsertAnnotationTest} 盯着。
         */
        @Insert("INSERT INTO ivc_store_setting (tenant_no, entity_no, store_no, invoice_timing, range_alert_key,"
                + " created_at, created_by, updated_at, updated_by) VALUES (#{tenant}, #{entity}, #{store}, 'MANUAL',"
                + " #{key,jdbcType=VARCHAR}, UTC_TIMESTAMP(3), 'SYSTEM', UTC_TIMESTAMP(3), 'SYSTEM')"
                + " ON DUPLICATE KEY UPDATE range_alert_key=VALUES(range_alert_key)")
        int saveRangeAlertKey(@Param("tenant") String tenant, @Param("entity") String entity,
                @Param("store") String store, @Param("key") String key);

        /** 记下期缺号段的告警键；同上（也必须是 {@code @Insert}）。 */
        @Insert("INSERT INTO ivc_store_setting (tenant_no, entity_no, store_no, invoice_timing, next_range_alert_key,"
                + " created_at, created_by, updated_at, updated_by) VALUES (#{tenant}, #{entity}, #{store}, 'MANUAL',"
                + " #{key,jdbcType=VARCHAR}, UTC_TIMESTAMP(3), 'SYSTEM', UTC_TIMESTAMP(3), 'SYSTEM')"
                + " ON DUPLICATE KEY UPDATE next_range_alert_key=VALUES(next_range_alert_key)")
        int saveNextRangeAlertKey(@Param("tenant") String tenant, @Param("entity") String entity,
                @Param("store") String store, @Param("key") String key);
    }

    public interface StoreItemMapper extends BaseMapper<IvcStoreItem> {
    }
}
