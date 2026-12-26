package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.PayModes;
import ai.neargo.shop.merchant.service.StoreShipSettingService;
import ai.neargo.shop.platform.PlatformConfigService;
import ai.neargo.shop.spi.fulfillment.ExpressPickupPort;
import ai.neargo.shop.trade.entity.OrdExpressPickup;
import ai.neargo.shop.trade.service.ExpressPickupService;
import ai.neargo.shop.trade.service.ExpressPickupService.PickupVO;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/**
 * 快递代下单（TDD-快递100商家寄件）的验收用例。
 *
 * <p>通道换成 {@link FakePort}：签名是 {@code GOOD} 才算验过，报文是 {@code 状态|运单号|运费分}。
 * 真实的签名与报文解析在 {@code Kuaidi100PickupGatewayTest} 里单独验。
 *
 * <p>数据全用自建的测试商家 {@link #ENTITY}，自建自删，不碰共享种子。
 */
@SpringBootTest
// 换了通道 bean = 另一个 Spring 上下文，要一套独立内存库（见 application-expresspickup.yml）
@ActiveProfiles({"test", "expresspickup"})
@DisplayName("快递代下单：下单、回调、取件回填运单号、运费记欠款")
class ExpressPickupFlowTest {

    static final String ENTITY = "M-EXP-T";
    static final String STORE = "ST-EXP-T";
    static final String SUB = "SUB-EXP-T1";
    static final String ORDER = "SO-EXP-T1";

    static final AtomicBoolean ENABLED = new AtomicBoolean(true);
    /** 假通道记下最近一次收到的环境与下单报文 —— 断言「走了哪个环境」「寄件人是谁」用 */
    static final AtomicReference<Boolean> LAST_SANDBOX = new AtomicReference<>();
    static final AtomicReference<ExpressPickupPort.CreateCmd> LAST_CREATE = new AtomicReference<>();

    /** 每次下单用的我方单号；下一次下单要回的结果（空 = 成功） */
    static final List<String> CREATED_NOS = new java.util.concurrent.CopyOnWriteArrayList<>();
    static final AtomicReference<ExpressPickupPort.Booked> NEXT_CREATE = new AtomicReference<>();

    @TestConfiguration
    static class FakeChannel {
        @Bean
        @Primary
        ExpressPickupPort fakeExpressPickupPort() {
            return new FakePort();
        }
    }

    static class FakePort implements ExpressPickupPort {
        @Override
        public boolean enabled() {
            return ENABLED.get();
        }

        @Override
        public List<String> carriers() {
            return List.of("ZTO", "YTO", "JD");
        }

        @Override
        public Optional<Quote> quote(String carrier, String from, String to, int weightG, boolean sandbox) {
            LAST_SANDBOX.set(sandbox);
            return switch (carrier) {
                case "ZTO" -> Optional.of(new Quote("ZTO", 900, 1500));
                case "YTO" -> Optional.of(new Quote("YTO", 700, 1500));
                default -> Optional.empty();   // 京东这条线不接 —— 报价单里不该出现它
            };
        }

        @Override
        public Booked create(CreateCmd cmd) {
            LAST_CREATE.set(cmd);
            LAST_SANDBOX.set(cmd.sandbox());
            CREATED_NOS.add(cmd.thirdOrderNo());
            Booked scripted = NEXT_CREATE.getAndSet(null);
            if (scripted != null) {
                return scripted;
            }
            return new Booked(true, "T-" + cmd.thirdOrderNo(), "O-" + cmd.thirdOrderNo(), null, "ok");
        }

        @Override
        public Booked cancel(String taskId, String orderId, String reason, boolean sandbox) {
            LAST_SANDBOX.set(sandbox);
            return new Booked(true, taskId, orderId, null, "ok");
        }

        /**
         * 与真网关同形：认单标识只取「签名覆盖到的」那部分。param 第 4 段是签名里的 orderId，
         * 缺省时取与这个 taskId 配对的那张（create 签发的 T-x ↔ O-x）—— 即一条合法回调；
         * 用例要伪造「签名里是别的单、表单 taskId 指向受害单」时显式给第 4 段。
         */
        @Override
        public Optional<Callback> parseCallback(String taskId, String sign, String param) {
            if (!"GOOD".equals(sign)) {
                return Optional.empty();
            }
            String[] f = param.split("\\|", -1);
            String signedOrderId = f.length > 3 ? f[3]
                    : taskId != null && taskId.startsWith("T-") ? "O-" + taskId.substring(2) : null;
            return Optional.of(new Callback(null, signedOrderId, Integer.parseInt(f[0]),
                    f[1].isEmpty() ? null : f[1], null, f[2].isEmpty() ? null : Long.parseLong(f[2]),
                    null, "王师傅", "13800000000", "msg", f.length > 4 ? f[4] : null));
        }
    }

    @Autowired private ExpressPickupService service;
    @Autowired private PlatformConfigService platformConfig;
    @Autowired private StoreShipSettingService shipSetting;
    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    void seed() {
        ENABLED.set(true);
        LAST_SANDBOX.set(null);
        LAST_CREATE.set(null);
        CREATED_NOS.clear();
        NEXT_CREATE.set(null);
        // 独立内存库（expresspickup profile），拨开关不影响别的测试类；每条用例从「关」开始
        platformConfig.saveFeatureFlag(PayModes.EXPRESS_TEST_MODE_FLAG, false, 0, "TEST");
        cleanup();
        jdbc.update("insert into mch_store(entity_no, store_no, name, address, is_default, created_at, updated_at)"
                + " values (?, ?, '快递测试店', '山西省运城市盐湖区解放路 1 号', 1, now(), now())", ENTITY, STORE);
        jdbc.update("insert into mch_account(mch_account_no, entity_no, is_owner, login_phone, created_at, updated_at)"
                + " values ('MA-EXP-T', ?, 1, '13900000001', now(), now())", ENTITY);
        jdbc.update("insert into ord_pay_group(pay_group_no,user_no,status,pay_amount,goods_amount,currency,tenant_no,"
                + "created_at,updated_at) values (?, 'U-EXP-T', 'PAID', 1000, 1000, 'CNY', 'MAIN', now(), now())",
                ORDER);
        jdbc.update("insert into stl_payment(payment_no,direction,order_no,user_no,amount_minor,currency,status,"
                + "pay_channel,trade_no,out_trade_no,tenant_no,created_at,updated_at)"
                + " values ('PAY-EXP-T','PAY',?,'U-EXP-T',1000,'CNY','SUCCESS','WECHAT','TX-EXP-T',"
                + "'OUT-EXP-T','MAIN',now(),now())", ORDER);
        jdbc.update("insert into ord_store_order(store_order_no, pay_group_no, user_no, entity_no, store_no, fulfillment, status,"
                + " pay_amount,receiver_name, receiver_phone, receiver_address, created_at, updated_at)"
                + " values (?, ?, 'U-EXP-T', ?, ?, 'EXPRESS', 'WAIT_FULFILL', 1000, '张三', '13700000000',"
                + " '广东省深圳市南山区科技园 8 号', now(), now())", SUB, ORDER, ENTITY, STORE);
        jdbc.update("insert into ord_item(store_order_no, pay_group_no, goods_no, sku_no, title, created_at, updated_at)"
                + " values (?, ?, 'G-EXP', 'SK-EXP', '五得利五星特精小麦粉 25kg 家用通用面粉', now(), now())", SUB, ORDER);
    }

    @AfterEach
    void cleanup() {
        jdbc.update("delete from ord_express_pickup where entity_no=?", ENTITY);
        jdbc.update("delete from ord_status_log where sub_order_no=?", SUB);
        jdbc.update("delete from ord_item where store_order_no=?", SUB);
        jdbc.update("delete from ord_store_order where store_order_no=?", SUB);
        jdbc.update("delete from stl_payment where order_no=?", ORDER);
        jdbc.update("delete from ord_pay_group where pay_group_no=?", ORDER);
        jdbc.update("delete from mch_debt_txn where entity_no=?", ENTITY);
        jdbc.update("delete from mch_debt where entity_no=?", ENTITY);
        jdbc.update("delete from mch_account where entity_no=?", ENTITY);
        jdbc.update("delete from mch_store where entity_no=?", ENTITY);
    }

    @Test
    @DisplayName("★★ AC1 报价按价升序；查不到价的那家不出现")
    void quotesSortedAndSkipUnquoted() {
        var qs = service.quotes(ENTITY, null, SUB, new BigDecimal("2.5"));
        assertThat(qs).extracting(ExpressPickupService.QuoteVO::carrier).containsExactly("YTO", "ZTO");
        assertThat(qs.get(0).carrierName()).isEqualTo("圆通速递");
    }

    @Test
    @DisplayName("★★★ AC2–AC5 下单 → 接单 → 取件：运单号回填到子单、运费记欠款；重复推送不多记")
    void pickupShipsOrderAndBooksFreight() {
        PickupVO p = service.create(ENTITY, null, SUB, "ZTO", new BigDecimal("2.5"));
        assertThat(p.status()).isEqualTo(OrdExpressPickup.CREATED);
        assertThat(p.weightG()).isEqualTo(2500);
        String task = "T-" + p.pickupNo();

        assertThatThrownBy(() -> service.create(ENTITY, null, SUB, "YTO", BigDecimal.ONE))
                .as("同一子单同时只能有一张进行中的取件单")
                .isInstanceOf(BizException.class).extracting("errorCode").isEqualTo(ErrorCode.EXPRESS_PICKUP_EXISTS);

        // 验签不过：什么都不落
        assertThat(service.onCallback(task, "BAD", "10|ZT001|510")).isFalse();
        assertThat(subStatus()).isEqualTo("WAIT_FULFILL");

        assertThat(service.onCallback(task, "GOOD", "1||")).isTrue();
        assertThat(service.latest(ENTITY, null, SUB).status()).isEqualTo(OrdExpressPickup.ACCEPTED);
        assertThat(subStatus()).as("接单还不是发货：取件前还可能取消").isEqualTo("WAIT_FULFILL");

        assertThat(service.onCallback(task, "GOOD", "10|ZT0001|510")).isTrue();
        assertThat(subStatus()).isEqualTo("FULFILLING");
        Map<String, Object> sub = jdbc.queryForMap(
                "select express_no, express_company from ord_store_order where store_order_no=?", SUB);
        assertThat(sub.get("express_no")).isEqualTo("ZT0001");
        assertThat(sub.get("express_company")).as("存微信码，与手填发货同一口径").isEqualTo("ZTO");
        assertThat(debt()).isEqualTo(510L);

        // 重复推送同一个数：不多记
        service.onCallback(task, "GOOD", "10|ZT0001|510");
        assertThat(debt()).isEqualTo(510L);

        // 改重：运费涨到 6 元，补记差额 90 分
        service.onCallback(task, "GOOD", "155|ZT0001|600");
        assertThat(debt()).isEqualTo(600L);
        assertThat(jdbc.queryForObject("select count(*) from mch_debt_txn where entity_no=? and source_type='EXPRESS'",
                Integer.class, ENTITY)).isEqualTo(2);

        // 晚到的旧推送不回退
        service.onCallback(task, "GOOD", "1||");
        assertThat(service.latest(ENTITY, null, SUB).status()).isEqualTo(OrdExpressPickup.PICKED);

        assertThatThrownBy(() -> service.cancel(ENTITY, null, SUB, false))
                .as("已取件不能取消")
                .isInstanceOf(BizException.class).extracting("errorCode").isEqualTo(ErrorCode.EXPRESS_NOT_CANCELLABLE);
    }

    @Test
    @DisplayName("★★★ 认单用签名里的 orderId：表单 taskId 指向别的单时不认，什么都不落")
    void callbackUsesSignedIdentifierNotFormTaskId() {
        PickupVO p = service.create(ENTITY, null, SUB, "ZTO", new BigDecimal("2.5"));
        String victimTask = "T-" + p.pickupNo();

        // 签名覆盖的是另一张单（攻击者自己的合法回调），表单 taskId 改成受害单
        assertThat(service.onCallback(victimTask, "GOOD", "10|ZT-EVIL|1|O-ATTACKER")).isFalse();
        assertThat(subStatus()).as("受害单不能被别人的回调推成已发货").isEqualTo("WAIT_FULFILL");
        assertThat(service.latest(ENTITY, null, SUB).status()).isEqualTo(OrdExpressPickup.CREATED);
        assertThat(debt()).isZero();

        // 签名里的 orderId 与表单 taskId 是同一张单：照常处理
        assertThat(service.onCallback(victimTask, "GOOD", "1||")).isTrue();
        assertThat(service.latest(ENTITY, null, SUB).status()).isEqualTo(OrdExpressPickup.ACCEPTED);
    }

    @Test
    @DisplayName("★★★ 并发叫件同一子单：只落一张取件单、只派一个快递员")
    void concurrentCreateBooksOnce() throws Exception {
        /*
         * 商家连点两下「叫快递」，或两个店员同时点。此前是「查有没有进行中的 → 落行」，
         * 中间没有锁：两个请求都查到「没有」，各落一行、各向通道下一单 —— 来两个快递员，
         * 运费记两笔。
         */
        int threads = 6;
        var start = new java.util.concurrent.CountDownLatch(1);
        var pool = java.util.concurrent.Executors.newFixedThreadPool(threads);
        var ok = new java.util.concurrent.atomic.AtomicInteger();
        var rejected = new java.util.concurrent.atomic.AtomicInteger();
        List<java.util.concurrent.Future<?>> futures = new java.util.ArrayList<>();
        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                start.await();
                try {
                    service.create(ENTITY, null, SUB, "ZTO", BigDecimal.ONE);
                    ok.incrementAndGet();
                } catch (BizException e) {
                    // 撞上时第一个请求可能还在等通道答复，那时说的是「还没收到回复」
                    assertThat(e.errorCode()).isIn(ErrorCode.EXPRESS_PICKUP_EXISTS, ErrorCode.EXPRESS_RESULT_UNKNOWN);
                    rejected.incrementAndGet();
                }
                return null;
            }));
        }
        start.countDown();
        for (var f : futures) {
            f.get(30, java.util.concurrent.TimeUnit.SECONDS);
        }
        pool.shutdown();

        assertThat(ok.get()).as("只能有一次叫件成功").isEqualTo(1);
        assertThat(rejected.get()).isEqualTo(threads - 1);
        assertThat(jdbc.queryForObject("select count(*) from ord_express_pickup where sub_order_no=?",
                Integer.class, SUB)).as("两行 = 通道那边派了两个快递员").isEqualTo(1);
    }

    @Test
    @DisplayName("★★ AC6 取件前可取消；取消后能重新叫")
    void cancelThenRebook() {
        service.create(ENTITY, null, SUB, "ZTO", BigDecimal.ONE);
        assertThat(service.cancel(ENTITY, null, SUB, false).status()).isEqualTo(OrdExpressPickup.CANCELLED);
        PickupVO again = service.create(ENTITY, null, SUB, "YTO", BigDecimal.ONE);
        assertThat(again.status()).isEqualTo(OrdExpressPickup.CREATED);
        assertThat(again.carrier()).isEqualTo("YTO");
    }

    @Test
    @DisplayName("★★ AC7 通道没开：直说没开通，不落任何取件单")
    void channelOffSaysSo() {
        ENABLED.set(false);
        assertThatThrownBy(() -> service.create(ENTITY, null, SUB, "ZTO", BigDecimal.ONE))
                .isInstanceOf(BizException.class).extracting("errorCode").isEqualTo(ErrorCode.EXPRESS_CHANNEL_OFF);
        assertThat(jdbc.queryForObject("select count(*) from ord_express_pickup where entity_no=?",
                Integer.class, ENTITY)).isZero();
    }

    @Test
    @DisplayName("★ AC2 门店没填地址：说清是寄件信息不全")
    void senderIncomplete() {
        jdbc.update("update mch_store set address=null where store_no=?", STORE);
        assertThatThrownBy(() -> service.create(ENTITY, null, SUB, "ZTO", BigDecimal.ONE))
                .isInstanceOf(BizException.class).extracting("errorCode").isEqualTo(ErrorCode.EXPRESS_SENDER_INCOMPLETE);
    }

    @Test
    @DisplayName("★ AC2 别家的单、非快递单、重量越界都拒")
    void guards() {
        assertThatThrownBy(() -> service.create("M-OTHER", null, SUB, "ZTO", BigDecimal.ONE))
                .isInstanceOf(BizException.class).extracting("errorCode").isEqualTo(ErrorCode.NOT_FOUND);
        assertThatThrownBy(() -> service.create(ENTITY, null, SUB, "ZTO", new BigDecimal("31")))
                .isInstanceOf(BizException.class).extracting("errorCode").isEqualTo(ErrorCode.BAD_REQUEST);
        jdbc.update("update ord_store_order set fulfillment='STORE_PICKUP' where store_order_no=?", SUB);
        assertThatThrownBy(() -> service.create(ENTITY, null, SUB, "ZTO", BigDecimal.ONE))
                .isInstanceOf(BizException.class).extracting("errorCode").isEqualTo(ErrorCode.ORDER_STATE_ILLEGAL);
    }

    @Test
    @DisplayName("★★★ §7 AC9/AC11 快递测试模式：下单、查价、取消都走测试环境；取件后照常回填运单号，但运费不记欠款")
    void testModeGoesSandboxAndBooksNoDebt() {
        platformConfig.saveFeatureFlag(PayModes.EXPRESS_TEST_MODE_FLAG, true, 0, "TEST");
        service.quotes(ENTITY, null, SUB, BigDecimal.ONE);
        assertThat(LAST_SANDBOX.get()).as("查价走测试环境").isTrue();
        PickupVO p = service.create(ENTITY, null, SUB, "ZTO", BigDecimal.ONE);
        assertThat(p.sandbox()).isTrue();
        assertThat(LAST_CREATE.get().sandbox()).isTrue();

        // 开关中途关掉：这一单仍按它下单时的环境走（取消要回同一个环境）
        platformConfig.saveFeatureFlag(PayModes.EXPRESS_TEST_MODE_FLAG, false, 0, "TEST");
        String task = "T-" + p.pickupNo();
        service.onCallback(task, "GOOD", "10|ZT-TEST-1|510");
        assertThat(subStatus()).as("测试单同样走完发货链路 —— 这正是要测的闭环").isEqualTo("FULFILLING");
        assertThat(debt()).as("测试环境的运费是假的，平台也没付 —— 不能记成商家欠款").isZero();
    }

    @Test
    @DisplayName("★★ §7 AC9 开关关着：走正式环境；取消回到下单时的环境")
    void prodModeGoesProd() {
        PickupVO p = service.create(ENTITY, null, SUB, "ZTO", BigDecimal.ONE);
        assertThat(p.sandbox()).isFalse();
        assertThat(LAST_CREATE.get().sandbox()).isFalse();
        platformConfig.saveFeatureFlag(PayModes.EXPRESS_TEST_MODE_FLAG, true, 0, "TEST");
        service.cancel(ENTITY, null, SUB, false);
        assertThat(LAST_SANDBOX.get()).as("开关后来拨开了，这一单的取消仍回正式环境").isFalse();
    }

    @Test
    @DisplayName("★★★ §7 AC12 发货设置覆盖寄件人；清空即回落门店名 / 店主手机 / 门店地址")
    void shipSettingOverridesSender() {
        shipSetting.save(ENTITY, STORE, new StoreShipSettingService.ShipSettingCmd(
                "虹选粮油仓", "0359-1234567", "山西省运城市盐湖区仓储路 8 号", "YTO", 5000));
        service.create(ENTITY, null, SUB, "ZTO", BigDecimal.ONE);
        var sender = LAST_CREATE.get().sender();
        assertThat(sender.name()).isEqualTo("虹选粮油仓");
        assertThat(sender.mobile()).isEqualTo("0359-1234567");
        assertThat(sender.address()).isEqualTo("山西省运城市盐湖区仓储路 8 号");

        var view = shipSetting.get(ENTITY, STORE);
        assertThat(view.carrier()).isEqualTo("YTO");
        assertThat(view.weightG()).isEqualTo(5000);
        assertThat(view.defaultSenderName()).as("placeholder 显示不填时会用的").isEqualTo("快递测试店");
        assertThat(view.defaultSenderPhone()).isEqualTo("13900000001");

        service.cancel(ENTITY, null, SUB, false);
        shipSetting.save(ENTITY, STORE, new StoreShipSettingService.ShipSettingCmd("", " ", null, null, null));
        service.create(ENTITY, null, SUB, "ZTO", BigDecimal.ONE);
        sender = LAST_CREATE.get().sender();
        assertThat(sender.name()).isEqualTo("快递测试店");
        assertThat(sender.mobile()).isEqualTo("13900000001");
        assertThat(sender.address()).isEqualTo("山西省运城市盐湖区解放路 1 号");
    }

    @Test
    @DisplayName("★ §7 AC12 发货设置的校验：电话格式、快递公司码、重量区间")
    void shipSettingValidates() {
        for (var bad : List.of(
                new StoreShipSettingService.ShipSettingCmd(null, "abc", null, null, null),
                new StoreShipSettingService.ShipSettingCmd(null, null, null, "NOPE", null),
                new StoreShipSettingService.ShipSettingCmd(null, null, null, null, 50_000))) {
            assertThatThrownBy(() -> shipSetting.save(ENTITY, STORE, bad))
                    .isInstanceOf(BizException.class).extracting("errorCode").isEqualTo(ErrorCode.BAD_REQUEST);
        }
        assertThatThrownBy(() -> shipSetting.get("M-OTHER", STORE))
                .isInstanceOf(BizException.class).extracting("errorCode").isEqualTo(ErrorCode.NOT_FOUND);
    }

    // ── §10 叫件结果未知 ──────────────────────────────────────────────────

    /** 叫一次件，通道没有给出答复；返回留下的那张取件单号 */
    private String bookWithUnknownResult() {
        NEXT_CREATE.set(ExpressPickupPort.Booked.unknown("timeout"));
        assertCode(() -> service.create(ENTITY, null, SUB, "ZTO", BigDecimal.ONE), ErrorCode.EXPRESS_RESULT_UNKNOWN);
        PickupVO p = service.latest(ENTITY, null, SUB);
        assertThat(p.status()).as("不能记成失败：对方可能已经收单").isEqualTo(OrdExpressPickup.CREATED);
        assertThat(p.unconfirmed()).isTrue();
        return p.pickupNo();
    }

    private void submittedMinutesAgo(int minutes) {
        jdbc.update("update ord_express_pickup set updated_at=? where sub_order_no=?",
                java.time.LocalDateTime.now().minusMinutes(minutes), SUB);
    }

    private static void assertCode(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, ErrorCode code) {
        assertThatThrownBy(call).isInstanceOf(BizException.class).extracting("errorCode").isEqualTo(code);
    }

    private int pickupRows() {
        return jdbc.queryForObject("select count(*) from ord_express_pickup where sub_order_no=?", Integer.class, SUB);
    }

    @Test
    @DisplayName("★★★ §10 AC31 结果未知后再点一次：用原单号确认，不产生第二次叫件")
    void unknownResultIsConfirmedWithTheSamePickupNo() {
        String no = bookWithUnknownResult();

        assertCode(() -> service.create(ENTITY, null, SUB, "ZTO", BigDecimal.ONE), ErrorCode.EXPRESS_RESULT_UNKNOWN);
        assertThat(CREATED_NOS).as("上一次请求可能还没结束，1 分钟内不再提交").containsExactly(no);

        submittedMinutesAgo(2);
        assertCode(() -> service.create(ENTITY, null, SUB, "YTO", BigDecimal.ONE), ErrorCode.EXPRESS_VERIFY_FIRST);
        assertThat(CREATED_NOS).as("换一家快递不是确认，是第二次叫件").containsExactly(no);

        PickupVO p = service.create(ENTITY, null, SUB, "ZTO", BigDecimal.ONE);
        assertThat(p.pickupNo()).isEqualTo(no);
        assertThat(p.unconfirmed()).isFalse();
        assertThat(CREATED_NOS).containsExactly(no, no);
        assertThat(pickupRows()).isEqualTo(1);
        assertThat(service.cancel(ENTITY, null, SUB, false).status()).isEqualTo(OrdExpressPickup.CANCELLED);
    }

    @Test
    @DisplayName("★★★ §10 AC31 确认时被拒不等于第一次没下单；超过通道去重期限不再提交")
    void confirmationNeverTurnsUnknownIntoFailure() {
        String no = bookWithUnknownResult();
        submittedMinutesAgo(2);
        NEXT_CREATE.set(ExpressPickupPort.Booked.fail("余额不足"));
        assertCode(() -> service.create(ENTITY, null, SUB, "ZTO", BigDecimal.ONE), ErrorCode.EXPRESS_VERIFY_FIRST);
        assertThat(service.latest(ENTITY, null, SUB).unconfirmed()).isTrue();

        submittedMinutesAgo(2);
        jdbc.update("update ord_express_pickup set created_at=? where sub_order_no=?",
                java.time.LocalDateTime.now().minusHours(48), SUB);
        assertCode(() -> service.create(ENTITY, null, SUB, "ZTO", BigDecimal.ONE), ErrorCode.EXPRESS_VERIFY_FIRST);
        assertThat(CREATED_NOS).as("过了去重期限，同一单号会重新下单").containsExactly(no, no);
    }

    @Test
    @DisplayName("★★★ §10 AC32 结果未知的单收到回调：按签名里的我方单号认上，之后照常推进")
    void callbackResolvesUnknownResult() {
        String no = bookWithUnknownResult();
        assertThat(service.onCallback("T-REAL", "GOOD", "1|||O-REAL|EP-OTHER")).as("别的单号不认").isFalse();
        assertThat(service.latest(ENTITY, null, SUB).unconfirmed()).isTrue();

        assertThat(service.onCallback("T-REAL", "GOOD", "1|||O-REAL|" + no)).isTrue();
        PickupVO p = service.latest(ENTITY, null, SUB);
        assertThat(p.status()).isEqualTo(OrdExpressPickup.ACCEPTED);
        assertThat(p.unconfirmed()).isFalse();

        // 后续回调不必再带我方单号；取件后发货、记运费
        assertThat(service.onCallback("T-REAL", "GOOD", "10|ZT0009|510|O-REAL")).isTrue();
        assertThat(subStatus()).isEqualTo("FULFILLING");
        assertThat(debt()).isEqualTo(510L);
    }

    @Test
    @DisplayName("★★★ §10 AC33 没声明已核实不能关闭；核实后关闭可以重新叫；之后来了回调仍认得原单")
    void unknownResultIsClosedOnlyAfterVerification() {
        String no = bookWithUnknownResult();
        assertCode(() -> service.cancel(ENTITY, null, SUB, false), ErrorCode.EXPRESS_VERIFY_FIRST);
        assertCode(() -> service.cancel(ENTITY, null, SUB, true), ErrorCode.EXPRESS_RESULT_UNKNOWN);

        submittedMinutesAgo(2);
        assertThat(service.cancel(ENTITY, null, SUB, true).status()).isEqualTo(OrdExpressPickup.CANCELLED);

        // 核实错了：对方其实收了单。回调一到就要看得见，不能悄悄丢掉
        assertThat(service.onCallback("T-REAL", "GOOD", "1|||O-REAL|" + no)).isTrue();
        assertThat(service.latest(ENTITY, null, SUB).status()).isEqualTo(OrdExpressPickup.ACCEPTED);
    }

    @Test
    @DisplayName("★★ §10 AC30 对方明确拒绝：照旧记失败，可以马上重新叫")
    void explicitRejectionStillFails() {
        NEXT_CREATE.set(ExpressPickupPort.Booked.fail("收件地址有误"));
        assertCode(() -> service.create(ENTITY, null, SUB, "ZTO", BigDecimal.ONE), ErrorCode.EXPRESS_PROVIDER_REJECTED);
        assertThat(service.latest(ENTITY, null, SUB).status()).isEqualTo(OrdExpressPickup.FAILED);
        assertThat(service.create(ENTITY, null, SUB, "YTO", BigDecimal.ONE).status()).isEqualTo(OrdExpressPickup.CREATED);
        assertThat(pickupRows()).isEqualTo(2);
    }

    private String subStatus() {
        return jdbc.queryForObject("select status from ord_store_order where store_order_no=?", String.class, SUB);
    }

    private long debt() {
        Long v = jdbc.query("select balance_minor from mch_debt where entity_no=?",
                rs -> rs.next() ? rs.getLong(1) : 0L, ENTITY);
        return v == null ? 0L : v;
    }
}
