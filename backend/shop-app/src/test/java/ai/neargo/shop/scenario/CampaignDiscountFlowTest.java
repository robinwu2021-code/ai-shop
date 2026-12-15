package ai.neargo.shop.scenario;

import ai.neargo.shop.trade.order.mapper.StoreOrderMapper;

import ai.neargo.shop.trade.order.mapper.PaymentMapper;

import ai.neargo.shop.trade.order.mapper.OrderItemMapper;

import ai.neargo.shop.support.TestLogin;
import ai.neargo.shop.marketing.campaign.entity.MktCampaign;
import ai.neargo.shop.marketing.campaign.mapper.CampaignMappers.CampaignMapper;
import ai.neargo.shop.marketing.coupon.entity.MktCoupon;
import ai.neargo.shop.marketing.coupon.mapper.CouponMappers.CouponMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 店铺活动的自动优惠 —— **补的是一条从来没人测过的断裂**。
 *
 * <p>`mkt_campaign` 表此前**没有任何消费方**：读它的只有它自己的
 * mapper / service / controller。商家在 B 端建了满减活动，后端存下来了，
 * 下单时一分钱不减，而商家侧界面显示活动「进行中」。
 *
 * <p>四层测试当时全绿，因为后端测的是「活动能不能建、字段校验对不对」——
 * **没有任何一条测「建了活动之后，下单金额有没有变」**。
 * 这个文件里的每一条测的都是后者。
 */
@SpringBootTest
@ActiveProfiles("test")
class CampaignDiscountFlowTest {

    /** 本测试造的活动都用这个名字，便于精确清理 */
    private static final String TEST_CAMPAIGN = "测试活动";
    /**
     * 本类建的活动一律用这个号前缀。
     *
     * <p><b>清理按号删，不按名删</b>：2026-09-20 让 `fullCut(name, ...)` 真的用上那个名字
     * （优惠依据要把活动名发给买家）之后，按名删的那条钩子就删不掉它们了 ——
     * 残留活动泄漏进别的用例，症状是「本来不该减的单减了 800」，而报错指向毫不相干的用例。
     */
    private static final String TEST_CAMPAIGN_PREFIX = "CPTEST";

    @Autowired
    private ai.neargo.shop.common.OtpStore otpStore;

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private ObjectMapper json;


    @Autowired
    private CampaignMapper campaignMapper;

    @Autowired
    private CouponMapper couponMapper;

    /**
     * 每条用例开始前和结束后清掉本测试自己造的活动。
     *
     * <p>不清的话测试之间会互相污染：同一个 H2 库里，前一条用例建的 RUNNING 满减
     * 对后一条仍然生效 —— 「未开始/已结束的活动不生效」那条因此会拿到上一条的 800。
     * 结束后也必须清理：仅在开始前清理会让最后一条用例的活动泄漏到下一个测试类。
     * 按本类前缀（兼容旧名字）精确删而不是清空整张表：别的用例（以及 DevSeeder）可能也有活动，
     * 清空会把它们一起带走，那种失败最难查。
     */
    @org.junit.jupiter.api.BeforeEach
    @AfterEach
    void clearOwnCampaigns() {
        ai.neargo.common.data.scope.DataScopeContext.executeWithoutScope(() ->
                campaignMapper.delete(com.baomidou.mybatisplus.core.toolkit.Wrappers
                        .<MktCampaign>lambdaQuery()
                        .likeRight(MktCampaign::getCampaignNo, TEST_CAMPAIGN_PREFIX)
                        .or().eq(MktCampaign::getName, TEST_CAMPAIGN)));
    }

    private MockMvc mvc() {
        return MockMvcBuilders.webAppContextSetup(context)
                .apply(org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity())
                .build();
    }

    /*
     * 2026-12-03：活动算价只走新模型（TDD-活动与营销活动的合并 第②步）。原先这里 14 条用例测的是
     * 老模型 mkt_campaign 的满减、买赠、特价怎么算价，那条路已经下线；新模型的同类算价由
     * ActivityCutTriggerFlowTest、RetailItemBenefitFlowTest、ComboActivityFlowTest 等覆盖。
     * 留下一条闸门：老表里就算还有进行中的活动，也不再改价格、不再出赠品行。
     */
    @Test
    @DisplayName("★ 老模型已下线：mkt_campaign 里进行中的满减、买赠、特价都不再影响价格")
    void legacyCampaignsNoLongerPrice() throws Exception {
        String token = login("13000140001");
        fullCut("M0001", "满50减8", 5000L, 800L);
        flash("M0001", 3000L, "G0002");
        buyGift("M0001", 2, 1, "G0001");
        addToCart(token, "G0001", "SK0001", 2);
        addToCart(token, "G0002", "SK0003", 1);

        JsonNode a = preview(token, null).get("amount");
        assertThat(a.get("discountMinor").asLong()).isZero();
        assertThat(a.get("goodsMinor").asLong()).isEqualTo(4980L * 2 + 6980L);
        assertThat(goodsDetail(token, "G0002").get("price").asLong()).isEqualTo(6980L);

        String orderNo = createOrder(token, null, "legacy-retired");
        assertThat(itemsOf(orderNo)).noneMatch(i -> Boolean.TRUE.equals(i.getIsGift()));
        assertThat(payAmountOf(orderNo)).isEqualTo(4980L * 2 + 6980L);
    }

    @Test
    @DisplayName("★ 建多规格商品的限时特价被拒，且给的是**专用错误码** —— 通用的「参数有误」会让商家反复改价格")
    void creatingFlashOnMultiSkuGoodsIsRejected() throws Exception {
        String bizToken = merchant("18600160901", "特价·多规格");
        long now = System.currentTimeMillis();
        mvc().perform(post("/biz/campaign").header("Authorization", "Bearer " + bizToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"type\":\"FLASH\",\"name\":\"多规格特价\",\"startAt\":" + (now - 1000)
                                + ",\"endAt\":" + (now + Duration.ofDays(1).toMillis())
                                + ",\"flashPriceMinor\":3000,\"goodsNos\":[\"G0001\"]}"))
                // 70004 = FLASH_MULTI_SKU_UNSUPPORTED。此前是通用的 10400「请求参数有误」，
                // 商家看不出问题在「这件商品有两个规格，而活动价只有一个」
                .andExpect(jsonPath("$.code").value(70004));
    }

    // ---------------------------------------------------------------- 店铺券桥接

    @Test
    @DisplayName("★ 商家建的店铺券活动 → 领券中心真的能领到")
    void merchantCouponCampaignBecomesReceivableCoupon() throws Exception {
        String bizToken = merchant("18600150901", "券桥接·可领");
        String campaignNo = saveCouponCampaign(bizToken, "店庆券 满50减5", 5000L, 500L);
        toggleCampaign(bizToken, campaignNo, true);

        String token = login("13000150001");
        JsonNode center = centerCoupons(token);
        JsonNode mine = findCoupon(center, "店庆券 满50减5");
        assertThat(mine).as("建了店铺券活动，领券中心却看不到 —— 这正是此前断掉的那半段").isNotNull();

        // 领得到（此前这一步无从谈起：根本没有券）
        String userCouponNo = receive(token, mine.get("couponNo").asString());
        assertThat(userCouponNo).isNotBlank();

        /*
         * 顺带锁住一条**正确但容易被当成 bug** 的行为：商家券只作用于本店。
         * 这条断言最初是写错的 —— 我拿新商家的券去抵扣 M0001 的商品，
         * 期望它减 500，结果被拒（40002）。被拒才是对的：
         * 商家自己出资的券去抵别家的货，等于让 A 商家替 B 商家掏钱。
         */
        addToCart(token, "G0001", "SK0001", 2); // G0001 属于 M0001，不是这张券的店
        mvc().perform(post("/mp/order/preview").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fulfillment\":\"STORE_PICKUP\",\"pickupNo\":\"PP0001\",\"couponNo\":\""
                                + userCouponNo + "\"}"))
                .andExpect(jsonPath("$.code").value(40002));
    }

    @Test
    @DisplayName("重复保存同一个活动只对应一张券 —— 不能存一次多发一张")
    void savingTwiceDoesNotDuplicateCoupon() throws Exception {
        String bizToken = merchant("18600150902", "券桥接·不重复");
        String campaignNo = saveCouponCampaign(bizToken, "只发一张", 5000L, 300L);
        toggleCampaign(bizToken, campaignNo, true);
        // 改个名再存一次
        saveCouponCampaign(bizToken, "只发一张", 5000L, 300L, campaignNo);

        String token = login("13000150002");
        long n = 0;
        for (JsonNode c : centerCoupons(token)) {
            if ("只发一张".equals(c.get("title").asString())) n++;
        }
        assertThat(n).isEqualTo(1L);
    }

    @Test
    @DisplayName("暂停活动，券停止发放 —— 但已领的不受影响")
    void pausingCampaignStopsIssuing() throws Exception {
        String bizToken = merchant("18600150903", "券桥接·暂停");
        String campaignNo = saveCouponCampaign(bizToken, "会被暂停的券", 5000L, 400L);
        toggleCampaign(bizToken, campaignNo, true);

        String token = login("13000150003");
        String couponNo = findCoupon(centerCoupons(token), "会被暂停的券").get("couponNo").asString();
        String userCouponNo = receive(token, couponNo);

        toggleCampaign(bizToken, campaignNo, false);

        // 领券中心不再出现
        String other = login("13000150004");
        assertThat(findCoupon(centerCoupons(other), "会被暂停的券")).isNull();
        // 但已领的那张还在用户券包里 —— 那是他已经拿到手的东西，停发不等于收回
        assertThat(userCouponNo).isNotBlank();
        String bag = mvc().perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .get("/mp/coupon/mine").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(bag).contains(userCouponNo);
    }

    // ---------------------------------------------------------------- 装配

    /**
     * 建一个满减活动。
     *
     * <p><b>name 真的会落到活动上</b>：此前这个参数被丢掉了（活动名恒为「测试活动」），
     * 于是调用处写着「满50减8」，库里却不是 —— 读用例的人会以为名字有用。
     * 2026-09-20 优惠依据要把名字发给买家，这才露出来。
     */
    private void fullCut(String entityNo, String name, long threshold, long off) {
        long now = System.currentTimeMillis();
        campaign(entityNo, MktCampaign.FULL_CUT, MktCampaign.RUNNING, threshold, off,
                now - 1000L, now + Duration.ofDays(7).toMillis(), name);
    }

    private void buyGift(String entityNo, int buyN, int giftM, String goodsNo) {
        long now = System.currentTimeMillis();
        MktCampaign c = new MktCampaign();
        c.setCampaignNo(TEST_CAMPAIGN_PREFIX + System.nanoTime());
        c.setEntityNo(entityNo);
        c.setType(MktCampaign.BUY_GIFT);
        c.setName(TEST_CAMPAIGN);
        c.setStatus(MktCampaign.RUNNING);
        c.setBuyN(buyN);
        c.setGiftM(giftM);
        c.setGoodsNos("[\"" + goodsNo + "\"]");
        c.setStartAt(now - 1000L);
        c.setEndAt(now + Duration.ofDays(7).toMillis());
        campaignMapper.insert(c);
    }

    @Autowired
    private OrderItemMapper itemMapper;

    @Autowired
    private PaymentMapper orderMapper;

    private java.util.List<ai.neargo.shop.trade.entity.OrdItem> itemsOf(String orderNo) {
        return ai.neargo.common.data.scope.DataScopeContext.executeWithoutScope(() ->
                itemMapper.selectList(com.baomidou.mybatisplus.core.toolkit.Wrappers
                        .<ai.neargo.shop.trade.entity.OrdItem>lambdaQuery()
                        .eq(ai.neargo.shop.trade.entity.OrdItem::getPayGroupNo, orderNo)));
    }

    private long payAmountOf(String orderNo) {
        return ai.neargo.common.data.scope.DataScopeContext.executeWithoutScope(() ->
                orderMapper.selectOne(com.baomidou.mybatisplus.core.toolkit.Wrappers
                        .<ai.neargo.shop.trade.entity.OrdOrder>lambdaQuery()
                        .eq(ai.neargo.shop.trade.entity.OrdOrder::getPayGroupNo, orderNo))).getPayAmount();
    }

    private void flash(String entityNo, long price, String goodsNo) {
        long now = System.currentTimeMillis();
        flashWindow(entityNo, price, goodsNo, now - 1000L, now + Duration.ofDays(7).toMillis());
    }

    private void flashWindow(String entityNo, long price, String goodsNo, long startAt, long endAt) {
        MktCampaign c = new MktCampaign();
        c.setCampaignNo(TEST_CAMPAIGN_PREFIX + System.nanoTime());
        c.setEntityNo(entityNo);
        c.setType(MktCampaign.FLASH);
        c.setName(TEST_CAMPAIGN);
        c.setStatus(MktCampaign.RUNNING);
        c.setFlashPriceMinor(price);
        c.setGoodsNos("[\"" + goodsNo + "\"]");
        c.setStartAt(startAt);
        c.setEndAt(endAt);
        campaignMapper.insert(c);
    }

    private JsonNode goodsDetail(String token, String goodsNo) throws Exception {
        String body = mvc().perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .get("/mp/goods/" + goodsNo).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return json.readTree(body).get("data");
    }

    private void campaign(String entityNo, String type, String status,
                          long threshold, long off, long startAt, long endAt) {
        campaign(entityNo, type, status, threshold, off, startAt, endAt, TEST_CAMPAIGN);
    }

    private void campaign(String entityNo, String type, String status,
                          long threshold, long off, long startAt, long endAt, String name) {
        MktCampaign c = new MktCampaign();
        c.setCampaignNo(TEST_CAMPAIGN_PREFIX + System.nanoTime());
        c.setEntityNo(entityNo);
        c.setType(type);
        c.setName(name == null || name.isBlank() ? TEST_CAMPAIGN : name);
        c.setStatus(status);
        c.setThresholdMinor(threshold);
        c.setDiscountMinor(off);
        c.setStartAt(startAt);
        c.setEndAt(endAt);
        campaignMapper.insert(c);
    }

    private String platformCoupon(String title, long face, long threshold) {
        MktCoupon c = new MktCoupon();
        c.setCouponNo("CU" + System.nanoTime());
        c.setTitle(title);
        c.setType(MktCoupon.FULL_CUT);
        c.setFaceMinor(face);
        c.setThresholdMinor(threshold);
        c.setFunder(MktCoupon.BY_PLATFORM);
        c.setPerUserLimit(1);
        c.setStartAt(System.currentTimeMillis() - 1000L);
        c.setEndAt(System.currentTimeMillis() + Duration.ofDays(7).toMillis());
        c.setStatus("ACTIVE");
        couponMapper.insert(c);
        return c.getCouponNo();
    }

    private String receive(String token, String couponNo) throws Exception {
        String body = mvc().perform(post("/mp/coupon/" + couponNo + "/receive")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return json.readTree(body).get("data").get("userCouponNo").asString();
    }

    private void addToCart(String token, String goodsNo, String skuNo, int qty) throws Exception {
        mvc().perform(post("/mp/cart/add").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"goodsNo\":\"" + goodsNo + "\",\"skuNo\":\"" + skuNo
                                + "\",\"qty\":" + qty + "}"))
                .andExpect(status().isOk());
    }

    private JsonNode preview(String token, String userCouponNo) throws Exception {
        String coupon = userCouponNo == null ? "" : ",\"couponNo\":\"" + userCouponNo + "\"";
        String body = mvc().perform(post("/mp/order/preview").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fulfillment\":\"STORE_PICKUP\",\"pickupNo\":\"PP0001\"" + coupon + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn().getResponse().getContentAsString();
        return json.readTree(body).get("data");
    }

    private String createOrder(String token, String userCouponNo, String idemKey) throws Exception {
        String coupon = userCouponNo == null ? "" : ",\"couponNo\":\"" + userCouponNo + "\"";
        String body = mvc().perform(post("/mp/order").header("Authorization", "Bearer " + token)
                        .header("Idempotency-Key", idemKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fulfillment\":\"STORE_PICKUP\",\"pickupNo\":\"PP0001\"" + coupon + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn().getResponse().getContentAsString();
        return json.readTree(body).get("data").get("orderNo").asString();
    }

    private long discountMerchantOf(String orderNo) throws Exception {
        return subOrderField(orderNo, "discountMerchant");
    }

    private long discountPlatformOf(String orderNo) throws Exception {
        return subOrderField(orderNo, "discountPlatform");
    }

    @Autowired
    private StoreOrderMapper subOrderMapper;

    private long subOrderField(String orderNo, String field) {
        var subs = ai.neargo.common.data.scope.DataScopeContext.executeWithoutScope(() ->
                subOrderMapper.selectList(com.baomidou.mybatisplus.core.toolkit.Wrappers
                        .<ai.neargo.shop.trade.entity.OrdSubOrder>lambdaQuery()
                        .eq(ai.neargo.shop.trade.entity.OrdSubOrder::getPayGroupNo, orderNo)));
        return subs.stream()
                .mapToLong(s -> "discountMerchant".equals(field)
                        ? nz(s.getDiscountMerchant()) : nz(s.getDiscountPlatform()))
                .sum();
    }

    private static long nz(Long v) {
        return v == null ? 0L : v;
    }

    /** 商家会话：走完整入驻 + 运营审核，与 BizDashboardAndReviewFlowTest 同一套 */
    private String merchant(String phone, String name) throws Exception {
        String user = login(phone);
        String body = mvc().perform(post("/mp/merchant/apply").header("Authorization", "Bearer " + user)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + name + "\",\"subject\":\"INDIVIDUAL_BIZ\","
                                + "\"contactName\":\"张三\",\"contactPhone\":\"13900000000\","
                                + "\"category\":\"食品\",\"serviceScope\":\"COMMUNITY\","
                                + "\"communityNos\":[\"CM001\"]}"))
                .andExpect(jsonPath("$.code").value(0))
                .andReturn().getResponse().getContentAsString();
        String applyNo = json.readTree(body).get("data").get("applyNo").asString();

        String bd = opsLogin();
        mvc().perform(post("/ops/merchant/apply/" + applyNo + "/audit")
                        .header("Authorization", "Bearer " + bd)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"approved\":true}"))
                .andExpect(jsonPath("$.code").value(0));
        // A7：/biz/** 只认 btk_，这里必须换 B 端令牌
        return TestLogin.merchantOwner(mvc(), json, otpStore, phone);
    }

    private String opsLogin() throws Exception {
        String body = mvc().perform(post("/ops/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"bd\",\"password\":\"bd123\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return json.readTree(body).get("data").get("token").asString();
    }

    private String saveCouponCampaign(String token, String name, long threshold, long off)
            throws Exception {
        return saveCouponCampaign(token, name, threshold, off, null);
    }

    private String saveCouponCampaign(String token, String name, long threshold, long off,
                                      String campaignNo) throws Exception {
        long now = System.currentTimeMillis();
        String no = campaignNo == null ? "" : ",\"campaignNo\":\"" + campaignNo + "\"";
        String body = mvc().perform(post("/biz/campaign").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"type\":\"COUPON\",\"name\":\"" + name + "\",\"startAt\":"
                                + (now - 1000L) + ",\"endAt\":" + (now + Duration.ofDays(7).toMillis())
                                + ",\"thresholdMinor\":" + threshold + ",\"discountMinor\":" + off
                                + ",\"goodsNos\":[]" + no + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn().getResponse().getContentAsString();
        return json.readTree(body).get("data").get("campaignNo").asString();
    }

    private void toggleCampaign(String token, String campaignNo, boolean running) throws Exception {
        mvc().perform(post("/biz/campaign/" + campaignNo + "/toggle")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"running\":" + running + "}"))
                .andExpect(status().isOk());
    }

    private JsonNode centerCoupons(String token) throws Exception {
        String body = mvc().perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .get("/mp/coupon").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return json.readTree(body).get("data");
    }

    private JsonNode findCoupon(JsonNode list, String title) {
        for (JsonNode c : list) {
            if (title.equals(c.get("title").asString())) return c;
        }
        return null;
    }

    private String login(String phone) throws Exception {
        return TestLogin.consumer(mvc(), json, otpStore, phone);
    }
}
