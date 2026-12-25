package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.OtpStore;
import ai.neargo.shop.common.PhoneRegions;
import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.member.dto.MemberVOs.TagVO;
import ai.neargo.shop.member.entity.MbrMemberTag;
import ai.neargo.shop.member.service.MemberIdleTagService;
import ai.neargo.shop.member.service.MemberService;
import ai.neargo.shop.member.service.MemberTagService;
import ai.neargo.shop.promotion.dto.CouponVOs.CouponSaveCmd;
import ai.neargo.shop.promotion.dto.CouponVOs.CounterCouponUse;
import ai.neargo.shop.promotion.entity.PmtCoupon;
import ai.neargo.shop.promotion.service.CouponGrantService;
import ai.neargo.shop.promotion.service.CouponTemplateService;
import ai.neargo.shop.support.TestLogin;
import ai.neargo.shop.user.service.PersonService;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** TDD-会员营销通用能力-会员接口：消费记录、柜台选券、沉睡自动标签、未绑手机的顾客数。一家主体两家店，外加一家别人的店。 */
@SpringBootTest
@ActiveProfiles("test")
class BizMemberSaleFlowTest {

    private static final int BAD_REQUEST = 10400;
    private static final int NOT_FOUND = 10404;

    @Autowired private WebApplicationContext context;
    @Autowired private ObjectMapper json;
    @Autowired private OtpStore otp;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PersonService people;
    @Autowired private MemberService members;
    @Autowired private MemberTagService tags;
    @Autowired private MemberIdleTagService idleTags;
    @Autowired private CouponTemplateService templates;
    @Autowired private CouponGrantService grants;

    private MockMvc mvc;
    private String token;
    private String id;
    private String entity;
    private String store;
    private String sibling;
    private String foreign;
    private String foreignStore;

    @BeforeEach
    void setUp() throws Exception {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        id = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String phone = phone();
        token = TestLogin.merchantOwner(mvc, json, otp, phone);
        String login = jdbc.queryForObject("SELECT login_no FROM mch_login_credential WHERE scope_key='*' "
                + "AND cred_type='PHONE' AND cred_value=?", String.class, PhoneRegions.e164(phone).orElseThrow());
        entity = "MS-E-" + id;
        store = "MS-S-" + id;
        sibling = "MS-T-" + id;
        foreign = "MS-F-" + id;
        foreignStore = "MS-G-" + id;
        entity(entity, login);
        entity(foreign, "SOMEONE-ELSE");
        store(store, entity);
        store(sibling, entity);
        store(foreignStore, foreign);
        jdbc.update("INSERT INTO mch_account(mch_account_no,entity_no,user_no,login_no,is_owner,is_primary,status,"
                + "tenant_no,created_at,updated_at) VALUES (?,?,?,?,1,1,'ACTIVE','MAIN',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",
                "MS-A-" + id, entity, login, login);
    }

    @Test
    @DisplayName("消费记录：新的在前、分页、只有成交的；别家的单和别人的单不在内")
    void memberOrders() throws Exception {
        Buyer b = member("A", store);
        order("1", b.userNo, entity, store, "COMPLETED", "NORMAL", 1_000, 0);
        order("2", b.userNo, entity, sibling, "REFUNDED", "NORMAL", 2_000, 2_000);
        order("3", b.userNo, entity, store, "WAIT_PAY", "NORMAL", 3_000, 0);
        order("4", b.userNo, entity, store, "COMPLETED", "DINE_BATCH", 4_000, 0);
        order("5", b.userNo, foreign, foreignStore, "COMPLETED", "NORMAL", 5_000, 0);
        order("6", "MS-OTHER-" + id, entity, store, "COMPLETED", "NORMAL", 6_000, 0);

        JsonNode all = ok(get("/biz/member/order/list").param("memberNo", b.memberNo));
        assertThat(all.path("total").asInt()).isEqualTo(2);
        JsonNode newest = all.path("records").get(0);
        assertThat(newest.path("orderNo").asString()).isEqualTo("MS-O-" + id + "-2");
        assertThat(newest.path("storeName").asString()).isEqualTo(sibling);
        assertThat(newest.path("payAmount").asLong()).isEqualTo(2_000);
        assertThat(newest.path("refundedAmount").asLong()).isEqualTo(2_000);
        assertThat(newest.path("lines").get(0).path("title").asString()).isEqualTo("商品2");

        JsonNode second = ok(get("/biz/member/order/list").param("memberNo", b.memberNo)
                .param("page", "2").param("size", "1"));
        assertThat(second.path("records").get(0).path("orderNo").asString()).isEqualTo("MS-O-" + id + "-1");
        assertThat(ok(get("/biz/member/order/list").param("memberNo", b.memberNo).param("storeNo", store))
                .path("total").asInt()).isOne();
    }

    @Test
    @DisplayName("消费记录：没有账号的会员，柜台成交的单照样列得出来；后来登录绑了账号，前后的单都在，不重复")
    void memberOrdersWithoutAccount() throws Exception {
        String phone = phone();
        String personNo = people.resolveOrCreateByPhone(phone).getPersonNo();
        order("1", null, entity, store, "COMPLETED", "NORMAL", 1_000, 0);
        order("2", null, entity, sibling, "REFUNDED", "NORMAL", 2_000, 2_000);
        order("3", null, entity, store, "COMPLETED", "NORMAL", 3_000, 0);
        for (String no : List.of("1", "2")) {
            members.onOrderPaid("MS-O-" + id + "-" + no, null, personNo, entity, "1".equals(no) ? store : sibling,
                    1_000, System.currentTimeMillis());
        }
        String memberNo = members.find(entity, personNo).orElseThrow().getMemberNo();

        JsonNode all = ok(get("/biz/member/order/list").param("memberNo", memberNo));
        assertThat(all.path("total").asInt()).as("第 3 张是散客的，不算他的").isEqualTo(2);
        assertThat(all.path("records").get(0).path("orderNo").asString()).isEqualTo("MS-O-" + id + "-2");
        assertThat(ok(get("/biz/member/order/list").param("memberNo", memberNo).param("storeNo", store))
                .path("total").asInt()).isOne();

        String userNo = "MS-UN-" + id;
        people.bindOnLogin(userNo, phone);
        order("4", userNo, entity, store, "COMPLETED", "NORMAL", 4_000, 0);
        members.onOrderPaid("MS-O-" + id + "-4", userNo, personNo, entity, store, 4_000, System.currentTimeMillis());
        assertThat(ok(get("/biz/member/order/list").param("memberNo", memberNo)).path("total").asInt()).isEqualTo(3);
    }

    @Test
    @DisplayName("消费记录越权：别家的会员号、别家的门店、不是这家店的会员都查不到；没有账号的会员是空页")
    void memberOrdersStayInScope() throws Exception {
        Buyer other = memberOf(foreign, "F", foreignStore);
        order("1", other.userNo, entity, store, "COMPLETED", "NORMAL", 1_000, 0);
        assertThat(code(get("/biz/member/order/list").param("memberNo", other.memberNo))).isEqualTo(NOT_FOUND);

        Buyer mine = member("A", sibling);
        assertThat(code(get("/biz/member/order/list").param("memberNo", mine.memberNo)
                .param("storeNo", foreignStore))).isNotZero();
        assertThat(code(get("/biz/member/order/list").param("memberNo", mine.memberNo)
                .param("storeNo", store))).as("只在另一家店消费过").isEqualTo(NOT_FOUND);
        assertThat(code(get("/biz/member/order/list").param("memberNo", mine.memberNo).param("size", "101")))
                .isEqualTo(BAD_REQUEST);

        jdbc.update("UPDATE usr_person SET user_no=NULL WHERE user_no=?", mine.userNo);
        assertThat(ok(get("/biz/member/order/list").param("memberNo", mine.memberNo)).path("records")).isEmpty();
    }

    @Test
    @DisplayName("柜台选券：抵扣券带报价用的券号，兑换券和次卡分得开且不给券号（券号里就是核销码）")
    void counterCoupons() throws Exception {
        Buyer b = member("A", store);
        assertThat(ok(get("/biz/member/coupon/list").param("memberNo", b.memberNo))).as("一张都没有").isEmpty();

        String cash = coupon(entity, PmtCoupon.REDEEM_ORDER, 1, PmtCoupon.SCOPE_ALL, List.of());
        String exchange = coupon(entity, PmtCoupon.REDEEM_STORE_CODE, 1, PmtCoupon.SCOPE_ALL, List.of());
        String times = coupon(entity, PmtCoupon.REDEEM_STORE_CODE, 5, PmtCoupon.SCOPE_ALL, List.of());
        String elsewhere = coupon(entity, PmtCoupon.REDEEM_ORDER, 1, PmtCoupon.SCOPE_STORE, List.of(sibling));
        String others = coupon(foreign, PmtCoupon.REDEEM_ORDER, 1, PmtCoupon.SCOPE_ALL, List.of());
        String expired = coupon(entity, PmtCoupon.REDEEM_ORDER, 1, PmtCoupon.SCOPE_ALL, List.of());
        for (String no : List.of(cash, exchange, times, elsewhere, others, expired)) {
            grants.reward(b.userNo, no, 1, "MS-ACT-" + id, no);
        }
        jdbc.update("UPDATE ent_instance SET effective_until='2020-01-01 00:00:00' WHERE user_no=? AND template_version_no IN"
                + " (SELECT version_no FROM ent_template WHERE template_no=?)", b.userNo, expired);

        JsonNode list = ok(get("/biz/member/coupon/list").param("memberNo", b.memberNo));
        assertThat(list).hasSize(3);
        JsonNode payable = pick(list, cash);
        assertThat(payable.path("use").asString()).isEqualTo(CounterCouponUse.ORDER_DISCOUNT.name());
        assertThat(payable.path("userCouponNo").asString()).isEqualTo(jdbc.queryForObject(
                "SELECT i.instance_no FROM ent_instance i JOIN ent_template t ON t.version_no=i.template_version_no"
                        + " WHERE i.user_no=? AND t.template_no=?", String.class, b.userNo, cash));
        assertThat(pick(list, exchange).path("use").asString()).isEqualTo(CounterCouponUse.STORE_EXCHANGE.name());
        assertThat(pick(list, exchange).path("userCouponNo").isNull()).isTrue();
        assertThat(pick(list, times).path("use").asString()).isEqualTo(CounterCouponUse.TIMES_CARD.name());
        assertThat(pick(list, times).path("remainingTimes").asInt()).isEqualTo(5);
        assertThat(pick(list, times).path("userCouponNo").isNull()).isTrue();
    }

    @Test
    @DisplayName("柜台选券越权：别家的会员、只在另一家店的会员，都按不存在处理")
    void counterCouponsStayInScope() throws Exception {
        assertThat(code(get("/biz/member/coupon/list").param("memberNo", memberOf(foreign, "F", foreignStore).memberNo)))
                .isEqualTo(NOT_FOUND);
        assertThat(code(get("/biz/member/coupon/list").param("memberNo", member("A", sibling).memberNo)))
                .isEqualTo(NOT_FOUND);
    }

    @Test
    @DisplayName("沉睡标签：保存当场打上；人回来了去掉；手工打的不动；停掉规则后已打的留着")
    void idleRuleTagsAndUntags() throws Exception {
        Buyer sleeper = member("A", store);
        Buyer regular = member("B", store);
        Buyer manual = member("C", store);
        lastOrder(sleeper, 40);
        lastOrder(regular, 2);
        TagVO tag = tag(entity);
        DataScopeContext.executeWithoutScope(() ->
                tags.batch(entity, List.of(manual.memberNo), tag.tagNo(), true, true, "STAFF-1"));

        JsonNode saved = ok(rule(tag.tagNo(), 30));
        assertThat(saved.path("tagged").asInt()).isOne();
        assertThat(saved.path("untagged").asInt()).isZero();
        assertThat(taggedBy(sleeper, tag)).containsExactly(MbrMemberTag.BY_SYSTEM);
        assertThat(taggedBy(regular, tag)).isEmpty();
        assertThat(jdbc.queryForObject("SELECT auto_idle_days FROM mbr_tag WHERE tag_no=?", Integer.class, tag.tagNo()))
                .isEqualTo(30);

        lastOrder(sleeper, 0);
        lastOrder(regular, 31);
        DataScopeContext.executeWithoutScope(idleTags::applyAll);
        assertThat(taggedBy(sleeper, tag)).as("来过了").isEmpty();
        assertThat(taggedBy(regular, tag)).containsExactly(MbrMemberTag.BY_SYSTEM);
        assertThat(taggedBy(manual, tag)).as("商家手工打的，没有沉睡也不去掉").containsExactly("STAFF-1");

        ok(rule(tag.tagNo(), null));
        assertThat(jdbc.queryForObject("SELECT auto_idle_days FROM mbr_tag WHERE tag_no=?", Integer.class, tag.tagNo()))
                .isNull();
        lastOrder(regular, 0);
        DataScopeContext.executeWithoutScope(idleTags::applyAll);
        assertThat(taggedBy(regular, tag)).as("停掉规则，已经打上的留着").containsExactly(MbrMemberTag.BY_SYSTEM);
    }

    @Test
    @DisplayName("沉睡标签越权与校验：别家的标签、不存在的标签、天数不合法")
    void idleRuleStaysInScope() throws Exception {
        assertThat(code(rule(tag(foreign).tagNo(), 30))).isEqualTo(NOT_FOUND);
        assertThat(code(rule("NO-SUCH", 30))).isEqualTo(NOT_FOUND);
        TagVO mine = tag(entity);
        assertThat(code(rule(mine.tagNo(), 0))).isEqualTo(BAD_REQUEST);
        assertThat(code(rule(mine.tagNo(), 3651))).isEqualTo(BAD_REQUEST);
        jdbc.update("UPDATE mbr_tag SET tag_type='SYS' WHERE tag_no=?", mine.tagNo());
        assertThat(code(rule(mine.tagNo(), 30))).isEqualTo(ErrorCode.MEMBER_TAG_SYSTEM_READONLY.code());
    }

    @Test
    @DisplayName("未绑手机的顾客数：下过单、名下没有手机号的账号，按主体和按门店分别数；没有订单是 0")
    void unlinkedBuyers() {
        assertThat(unlinked(null)).isZero();
        Buyer bound = member("A", store);
        order("1", bound.userNo, entity, store, "COMPLETED", "NORMAL", 1_000, 0);
        order("2", "MS-WX1-" + id, entity, store, "COMPLETED", "NORMAL", 1_000, 0);
        order("3", "MS-WX1-" + id, entity, store, "COMPLETED", "NORMAL", 1_000, 0);
        order("4", "MS-WX2-" + id, entity, sibling, "COMPLETED", "NORMAL", 1_000, 0);
        order("5", "MS-WX3-" + id, entity, store, "WAIT_PAY", "NORMAL", 1_000, 0);
        order("6", "MS-WX4-" + id, foreign, foreignStore, "COMPLETED", "NORMAL", 1_000, 0);
        assertThat(unlinked(null)).isEqualTo(2);
        assertThat(unlinked(store)).isOne();
        assertThat(unlinked(sibling)).isOne();
    }

    private int unlinked(String storeNo) {
        return DataScopeContext.executeWithoutScope(() -> members.stats(entity, storeNo).unlinkedBuyers());
    }

    private record Buyer(String userNo, String memberNo) {
    }

    private Buyer member(String mark, String storeNo) {
        return memberOf(entity, mark, storeNo);
    }

    private Buyer memberOf(String entityNo, String mark, String storeNo) {
        String userNo = "MS-U" + mark + "-" + id;
        String phone = phone();
        String personNo = people.resolveOrCreateByPhone(phone).getPersonNo();
        people.bindOnLogin(userNo, phone);
        members.onOrderPaid("MS-JOIN" + mark + "-" + id, userNo, personNo, entityNo, storeNo, 1_000,
                System.currentTimeMillis());
        return new Buyer(userNo, members.find(entityNo, personNo).orElseThrow().getMemberNo());
    }

    private static String phone() {
        return "137" + String.format("%08d", Math.floorMod(UUID.randomUUID().getLeastSignificantBits(), 100_000_000));
    }

    private void lastOrder(Buyer b, int daysAgo) {
        jdbc.update("UPDATE mbr_member SET last_order_at=? WHERE member_no=?",
                UtcTime.of(System.currentTimeMillis() - TimeUnit.DAYS.toMillis(daysAgo)), b.memberNo);
    }

    private TagVO tag(String entityNo) {
        return DataScopeContext.executeWithoutScope(() -> tags.create(entityNo, "久未到店" + id, "BOSS-1"));
    }

    private List<String> taggedBy(Buyer b, TagVO tag) {
        return jdbc.queryForList("SELECT tagged_by FROM mbr_member_tag WHERE member_no=? AND tag_no=? AND deleted=0",
                String.class, b.memberNo, tag.tagNo());
    }

    private String coupon(String entityNo, String redeemMode, int times, String scope, List<String> refs) {
        return templates.save(entityNo, new CouponSaveCmd(null, "券" + redeemMode + times, PmtCoupon.CASH, 300L, null, null,
                0L, null, scope, refs, null, PmtCoupon.RELATIVE, null, null, 30, PmtCoupon.ISSUE_ACTIVITY, redeemMode,
                times, 50, 1, null), "OP").couponNo();
    }

    private void order(String no, String userNo, String entityNo, String storeNo, String status, String kind,
                       long pay, long refunded) {
        String orderNo = "MS-O-" + id + "-" + no;
        jdbc.update("INSERT INTO ord_store_order(store_order_no,pay_group_no,user_no,entity_no,store_no,status,order_kind,"
                + "fulfillment,pay_amount,refunded_minor,created_at,updated_at) VALUES (?,?,?,?,?,?,?,'STORE_PICKUP',?,?,"
                + "CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)", orderNo, "P-" + orderNo, userNo == null ? "WALK-IN" : userNo, entityNo, storeNo, status,
                kind, pay, refunded);
        if (userNo == null) {
            jdbc.update("UPDATE ord_store_order SET customer_kind='WALK_IN', admission_kind='STORE_SALE', caller='RETAIL',"
                    + " user_no=NULL, identity_revision=NULL WHERE store_order_no=?", orderNo);
        }
        jdbc.update("INSERT INTO ord_item(store_order_no,pay_group_no,goods_no,sku_no,title,qty,amount,is_gift,created_at,"
                + "updated_at) VALUES (?,?,'G','K',?,1,?,FALSE,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)", orderNo, "P-" + orderNo,
                "商品" + no, pay);
    }

    private void entity(String no, String login) {
        jdbc.update("INSERT INTO mch_entity(entity_no,owner_user_no,owner_login_no,name,status,tenant_no,created_at,updated_at)"
                + " VALUES (?,?,?,?,'ACTIVE','MAIN',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)", no, login, login, no);
    }

    private void store(String no, String entityNo) {
        jdbc.update("INSERT INTO mch_store(store_no,entity_no,name,status,tenant_no,created_at,updated_at) "
                + "VALUES (?,?,?,'ACTIVE','MAIN',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)", no, entityNo, no);
    }

    private static JsonNode pick(JsonNode list, String couponNo) {
        for (JsonNode c : list) {
            if (couponNo.equals(c.path("couponNo").asString())) {
                return c;
            }
        }
        throw new AssertionError("列表里没有券 " + couponNo + "：" + list);
    }


    private MockHttpServletRequestBuilder rule(String tagNo, Integer days) {
        return post("/biz/member-tag/idle-rule/update").contentType(MediaType.APPLICATION_JSON)
                .content("{\"tagNo\":\"" + tagNo + "\",\"idleDays\":" + days + "}");
    }

    private JsonNode ok(MockHttpServletRequestBuilder request) throws Exception {
        JsonNode body = send(request);
        assertThat(body.path("code").asInt()).as(body.toString()).isZero();
        return body.path("data");
    }

    private int code(MockHttpServletRequestBuilder request) throws Exception {
        return send(request).path("code").asInt();
    }

    private JsonNode send(MockHttpServletRequestBuilder request) throws Exception {
        return json.readTree(mvc.perform(request.header("Authorization", "Bearer " + token).header("X-Store-No", store))
                .andReturn().getResponse().getContentAsString());
    }
}
