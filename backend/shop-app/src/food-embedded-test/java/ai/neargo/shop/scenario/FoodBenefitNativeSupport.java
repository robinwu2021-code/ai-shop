package ai.neargo.shop.scenario;

import ai.neargo.shop.common.OtpStore;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.promotion.dto.ActivityVOs.ActivityDraft;
import ai.neargo.shop.promotion.entity.PmtActivity;
import ai.neargo.shop.promotion.service.ActivityService;
import ai.neargo.shop.promotion.service.CouponTemplateService;
import ai.neargo.shop.spi.user.PersonPort;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.Map;
import java.util.stream.StreamSupport;

import javax.sql.DataSource;

/** 用到活动、券、会员的整链：库改成正式库的样子，再加几样现成的优惠 */
abstract class FoodBenefitNativeSupport extends FoodPayFlowNativeSupport {
    @Autowired ActivityService activities;
    @Autowired CouponTemplateService coupons;
    @Autowired OtpStore otp;
    @Autowired PersonPort people;
    @Autowired @Qualifier(ModuleDataSources.MEMBER_MARKETING_DATA_SOURCE) DataSource memberData;

    /** 启动与旧迁移链的核对由别的整链用例做；这里要改库结构，不再核对 */
    @Override
    void nativeMigrationsAndRealHostStartTogether() {
        // 不标 @Test，本类不跑
    }

    /** 本机库由旧迁移链建，把活动与报价改成正式库的样子 */
    @BeforeEach
    void matchTheRealTradeSchema() {
        dropLegacyPartyChecks();
        // 活动表在会员营销库，没有要求主库另有一份活动父行的触发器
        for (String trigger : sql.queryForList("SELECT trigger_name FROM information_schema.triggers"
                + " WHERE trigger_schema=DATABASE() AND trigger_name LIKE 'trg_ccf_pmt_%'", String.class))
            sql.execute("DROP TRIGGER " + trigger);
        // 报价表的这些列可空、没有检查约束
        var trade = tradeSql();
        for (String table : List.of("ord_price_quote", "ord_price_quote_line", "ord_price_quote_allocation")) {
            for (String check : trade.queryForList("SELECT constraint_name FROM information_schema.table_constraints"
                    + " WHERE table_schema=DATABASE() AND table_name=? AND constraint_type='CHECK'",
                    String.class, table))
                trade.execute("ALTER TABLE " + table + " DROP CHECK " + check);
            for (var column : trade.queryForList("SELECT column_name AS name, column_type AS type"
                    + " FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name=?"
                    + " AND is_nullable='NO' AND column_default IS NULL AND extra=''", table))
                trade.execute("ALTER TABLE " + table + " MODIFY " + column.get("name") + " " + column.get("type"));
        }
    }

    /** 不限门槛、全店可用的整单立减 5.00 */
    String cut500() {
        return cut500(5);
    }

    /** @param quota 一共能用几次 */
    String cut500(int quota) {
        long now = System.currentTimeMillis();
        return activities.save("M0001", new ActivityDraft(null, "结帐立减", "BASKET", null,
                PmtActivity.TRIGGER_NONE, null, null, PmtActivity.BENEFIT_CUT, 500L, null, null, PmtActivity.ONE_OFF,
                now - 1000, now + 86_400_000L, null, quota, null, List.of(), List.of()), "OP").activityNo();
    }

    /** 结束活动，免得别的用例自动带出它；名额用完已经自己结束的不管 */
    void end(String activity) {
        if (!PmtActivity.ENDED.equals(activities.detail("M0001", activity).status()))
            activities.setStatus("M0001", activity, PmtActivity.ENDED);
    }

    static List<String> items(JsonNode priced) {
        return StreamSupport.stream(priced.path("discounts").spliterator(), false).map(d -> d.path("kind").asString()
                + ":" + d.path("refNo").asString() + ":" + d.path("amountMinor").asLong()).toList();
    }

    String login(String phone) throws Exception {
        host.post("/mp/user/otp/send", Map.of("phone", phone), buyer().token(), host.key());
        return host.post("/mp/user/login", Map.of("grantType", "PHONE_OTP", "principal", phone,
                "credential", otp.peek(phone).orElseThrow(), "agreed", true), null, host.key())
                .path("token").asString();
    }

    /** 这位顾客在本店的会员号 */
    String memberOf(String phone) {
        String no = "MB" + host.key().replace("-", "").substring(0, 20);
        new JdbcTemplate(memberData).update("INSERT INTO mbr_member(tenant_no,member_no,scope_type,scope_no,entity_no,"
                + "person_no,status,source,first_store_no,joined_at,created_at,updated_at)"
                + " VALUES('MAIN',?,'ENTITY','M0001','M0001',?,'ACTIVE','MANUAL',?,"
                + "UTC_TIMESTAMP(3),UTC_TIMESTAMP(),UTC_TIMESTAMP())",
                no, people.findByPhone(phone).orElseThrow().personNo(), STORE);
        return no;
    }

    String couponStatus(String coupon, String customer) throws Exception {
        for (var each : host.ok("GET", "/mp/coupon/mine", null, customer))
            if (coupon.equals(each.path("userCouponNo").asString())) return each.path("status").asString();
        return null;
    }
}
