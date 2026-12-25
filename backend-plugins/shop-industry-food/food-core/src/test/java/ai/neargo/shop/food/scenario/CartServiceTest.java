package ai.neargo.shop.food.scenario;

import ai.neargo.shop.food.service.support.DiningPostpayCheckout;
import ai.neargo.shop.food.service.support.RowTimes;
import ai.neargo.shop.food.mapper.FoodMappers.TableTokenMapper;
import ai.neargo.shop.food.service.DiningSessionService;
import ai.neargo.shop.food.service.impl.DiningSessionServiceImpl;
import ai.neargo.shop.food.spi.FoodCartChanged;
import java.io.IOException;
import java.util.ArrayList;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.TimeoutException;

import java.util.regex.Pattern;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.io.ClassPathResource;

import java.util.concurrent.TimeUnit;

import java.util.concurrent.CountDownLatch;

import java.util.concurrent.Executors;

import ai.neargo.shop.common.ErrorCode;

import ai.neargo.shop.common.BizException;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.assertj.core.groups.Tuple.tuple;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.food.dto.AuthorizeCartSessionReq;
import ai.neargo.shop.food.dto.CartAccess;
import ai.neargo.shop.food.dto.CartResultVO;
import ai.neargo.shop.food.dto.CartVersionReq;
import ai.neargo.shop.food.dto.CatalogItemVO;
import ai.neargo.shop.food.dto.CatalogMenuVO;
import ai.neargo.shop.food.dto.CatalogQuery;
import ai.neargo.shop.food.dto.CatalogSkuVO;
import ai.neargo.shop.food.dto.CatalogVO;
import ai.neargo.shop.food.dto.CreateCartReq;
import ai.neargo.shop.food.dto.CreateCustomerCartReq;
import ai.neargo.shop.food.dto.DishPresentation;
import ai.neargo.shop.food.dto.DishVO;
import ai.neargo.shop.food.dto.MeasurementPolicy;
import ai.neargo.shop.food.dto.OrderLineInput;
import ai.neargo.shop.food.dto.ReplaceCartLineReq;
import ai.neargo.shop.food.entity.FnbCheck;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.entity.FnbOrderLine;
import ai.neargo.shop.food.entity.FnbSettlement;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderLineMapper;
import ai.neargo.shop.food.mapper.FoodMappers.SettlementMapper;
import ai.neargo.shop.food.service.impl.FoodTableViewServiceImpl;
import ai.neargo.shop.food.dto.SessionCommands;
import ai.neargo.shop.food.dto.StoreOperationPolicyResultVO;
import ai.neargo.shop.food.dto.StoreTradingOptions;
import ai.neargo.shop.food.service.StoreOperationService;
import ai.neargo.shop.food.service.DiningOrderService;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import ai.neargo.shop.food.entity.FnbCheckCart;
import ai.neargo.shop.food.entity.FnbOperationReceipt;
import ai.neargo.shop.food.entity.FnbCheckCartItem;
import ai.neargo.shop.food.entity.FnbGuestSession;
import ai.neargo.shop.food.entity.FnbCourse;
import ai.neargo.shop.food.entity.FnbSeat;
import ai.neargo.shop.food.entity.FnbTable;
import ai.neargo.shop.food.entity.FnbTableArea;
import ai.neargo.shop.food.entity.FnbTableOccupancy;
import ai.neargo.shop.food.mapper.FoodMappers.OperationReceiptMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CheckCartItemMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CheckCartMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CheckMapper;
import ai.neargo.shop.food.mapper.FoodMappers.GuestSessionMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CourseMapper;
import ai.neargo.shop.food.mapper.FoodMappers.SeatMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableAreaMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableOccupancyMapper;
import ai.neargo.shop.food.service.CatalogService;
import ai.neargo.shop.food.service.impl.CheckCartServiceImpl;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import ai.neargo.shop.spi.user.StoreDirectoryPort.StoreCard;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;

/** Actual owner, cart, audit and idempotency rows exercise the shared-draft boundary. */
class CartServiceTest extends FoodWriteGuardFixture {
    static final Instant NOW = Instant.parse("2026-10-22T04:00:00Z");
    /** {@code seating}：店员确认入桌已归入桌服务，这里用真的入桌服务把会话挂到预点单上。 */
    record State(Fixture f, CheckCartServiceImpl service, AtomicBoolean outage, AtomicBoolean fail,
            DiningSessionServiceImpl seating, SqlSessionTemplate template) { }
    void run(Consumer<State> test) {
        runner()
                // 按「无订阅者」语义验证（866e3870f）：这里登记自己的仅归档路由，不用共享夹具的测试订阅者
                .withPropertyValues("test.policy.subscriber=false")
                .withUserConfiguration(StorePolicyPublicationTest.Publication.class).run(c -> {
            var f = prepare(c); var template = c.getBean(SqlSessionTemplate.class);
            for (var type : List.of(CheckCartMapper.class, CheckCartItemMapper.class, CheckMapper.class,
                    GuestSessionMapper.class, SeatMapper.class, CourseMapper.class, TableOccupancyMapper.class,
                    TableAreaMapper.class, TableMapper.class)) template.getConfiguration().addMapper(type);
            for (var type : List.of(FnbOperationReceipt.class, FnbCheckCart.class, FnbCheckCartItem.class,
                    FnbCheck.class, FnbGuestSession.class,
                    FnbSeat.class, FnbCourse.class, FnbTableOccupancy.class, FnbTableArea.class, FnbTable.class)) create(f.sql(), type);
            f.sql().execute("CREATE UNIQUE INDEX ux_cart_no ON fnb_check_cart(cart_no)");
            // 与 V39 同一个生成列与唯一键：同一张桌只能有一辆开着或提交中的先付桌车
            // MySQL 那一路用 V1 原表，桌号列是 V39 加的
            if("true".equals(System.getenv("FOOD_TEST_DISPOSABLE")))
                f.sql().execute("ALTER TABLE fnb_check_cart ADD COLUMN table_no VARCHAR(64) NULL");
            f.sql().execute("ALTER TABLE fnb_check_cart ADD COLUMN open_table_no VARCHAR(255) GENERATED ALWAYS AS "
                    + "(CASE WHEN status IN ('OPEN','SUBMITTING') AND deleted=0 AND check_no IS NULL THEN table_no END)");
            f.sql().execute("CREATE UNIQUE INDEX uk_check_cart_open_table "
                    + "ON fnb_check_cart(entity_no,store_no,open_table_no)");
            f.sql().execute("CREATE UNIQUE INDEX ux_cart_line ON fnb_check_cart_item(cart_no,source_line_ref)");
            // Original placement guards and historical buyer reads use these durable source/binding facts.
            f.sql().execute("CREATE TABLE fnb_order_batch (tenant_no VARCHAR(32) DEFAULT 'MAIN',"
                    + "entity_no VARCHAR(32),store_no VARCHAR(32),cart_no VARCHAR(32),batch_no VARCHAR(32),"
                    + "buyer_no VARCHAR(32),status VARCHAR(24),pay_mode VARCHAR(16),fulfillment VARCHAR(16),cart_version BIGINT,"
                    + "deleted INT DEFAULT 0)");
            f.sql().execute("CREATE TABLE fnb_core_order_binding (tenant_no VARCHAR(32) DEFAULT 'MAIN',"
                    + "entity_no VARCHAR(32),batch_no VARCHAR(32),status VARCHAR(24),deleted INT DEFAULT 0)");
            f.sql().update("INSERT INTO fnb_check(entity_no,store_no,check_no,status,version,deleted) "
                    + "VALUES('E','A','CHECK','OPEN',0,0)");
            f.sql().update("INSERT INTO fnb_table_area(entity_no,store_no,area_no,status,version,deleted) "
                    + "VALUES('E','A','AREA','ACTIVE',0,0)");
            f.sql().update("INSERT INTO fnb_table(entity_no,store_no,area_no,table_no,status,version,deleted) "
                    + "VALUES('E','A','AREA','TABLE','ACTIVE',0,0)");
            f.sql().update("INSERT INTO fnb_table_occupancy(entity_no,check_no,table_no,ended_at,version,deleted) "
                    + "VALUES('E','CHECK','TABLE',NULL,0,0)");
            for (String session : List.of("G1", "G2", "G3")) {
                f.sql().update("INSERT INTO fnb_guest_session(entity_no,store_no,table_no,session_no,token_hash,"
                        + "scope,expires_at,version,deleted) VALUES('E','A','TABLE',?,?,?, ?,0,0)", session,
                        digest("secret-"+session), "[\"TABLE_MENU\"]",
                        // 购物车用固定时钟、入桌服务用真实时间：到期放到两边都还没到的时候
                        LocalDateTime.of(2099, 1, 1, 0, 0));
            }
            var outage = new AtomicBoolean(); var fail = new AtomicBoolean();
            CatalogService catalog = new CatalogService() {
                @Override public CatalogVO read(String e, String s, CatalogQuery q) {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                    if (outage.get()) throw new IllegalStateException("original offline");
                    return catalog(s,q.orderSource(),q.fulfillment());
                }
                @Override public CatalogVO guest(String s,String session,String access,String buyer) {
                    return read("E",s,new CatalogQuery("QR","DINE_IN",null));
                }
                @Override public CatalogVO publicCatalog(String s,String fulfillment) {
                    return read("E",s,new CatalogQuery("H5",fulfillment,null));
                }
            };
            var service = new CheckCartServiceImpl(template.getMapper(CheckCartMapper.class),
                    template.getMapper(CheckCartItemMapper.class),template.getMapper(CheckMapper.class),
                    template.getMapper(GuestSessionMapper.class),template.getMapper(SeatMapper.class),
                    template.getMapper(TableOccupancyMapper.class),template.getMapper(TableAreaMapper.class),
                    template.getMapper(TableMapper.class),
                    FoodAuditFault.failAfterInsert(c.getBean(OperationReceiptMapper.class),fail::get,"after-cart-audit"),
                    c.getBean(RequestIdempotencyPort.class),catalog,numbers -> Map.of("A",new StoreCard("A","Store","E",null,"ACTIVE",true,
                            null,null,null,null,0,0)),c.getBean(ObjectMapper.class),
                    c.getBean(PlatformTransactionManager.class),Clock.fixed(NOW,ZoneOffset.UTC));
            template.getConfiguration().addMapper(TableTokenMapper.class);
            var seating = new DiningSessionServiceImpl(template.getMapper(TableAreaMapper.class),
                    template.getMapper(TableMapper.class),template.getMapper(TableTokenMapper.class),
                    template.getMapper(GuestSessionMapper.class),c.getBean(OperationReceiptMapper.class),
                    c.getBean(RequestIdempotencyPort.class),c.getBean(PlatformTransactionManager.class));
            seating.setCheckReads(template.getMapper(CheckMapper.class),template.getMapper(TableOccupancyMapper.class));
            @SuppressWarnings("unchecked") var seatingProvider=(ObjectProvider<DiningSessionService>)mock(ObjectProvider.class);
            when(seatingProvider.getIfAvailable()).thenReturn(seating);
            service.setCourses(template.getMapper(CourseMapper.class));
            service.setSessionService(seatingProvider);
            test.accept(new State(f,service,outage,fail,seating,template));
        });
    }
    @Test void diningRoomAuthorityRequiresLiveOriginalPostpayCheckAndJoinsOwningTransaction() {
        run(t -> {
            t.f.sql().update("UPDATE fnb_check SET pay_mode='POSTPAY',service_state='OPEN' WHERE check_no='CHECK'");
            var cart=t.service.createCart("E","A","staff",new CreateCartReq("CHECK",null,null,"POS","DINE_IN",null),
                    "dining-cart").cart();
            t.f.tx().execute(tx -> { t.service.requireDiningRoomCart("E","A",cart.cartNo()); return null; });
            for(String state:List.of("SETTLING","RELEASED")) {
                t.f.sql().update("UPDATE fnb_check SET service_state=? WHERE check_no='CHECK'",state);
                assertThatThrownBy(() -> t.service.requireDiningRoomCart("E","A",cart.cartNo()))
                        .isInstanceOf(BizException.class);
            }
            t.f.sql().update("UPDATE fnb_check SET service_state='OPEN',pay_mode='PREPAY' WHERE check_no='CHECK'");
            assertThatThrownBy(() -> t.service.requireDiningRoomCart("E","A",cart.cartNo()))
                    .isInstanceOf(BizException.class);
            t.f.sql().update("UPDATE fnb_check SET pay_mode='POSTPAY',status='CLOSED' WHERE check_no='CHECK'");
            assertThatThrownBy(() -> t.service.requireDiningRoomCart("E","A",cart.cartNo()))
                    .isInstanceOf(BizException.class);
            assertThat(t.f.sql().queryForObject("SELECT COUNT(*) FROM fnb_order_batch",Integer.class)).isZero();
        });
    }
    @Test void diningRoomAuthorityKeepsOriginalCheckLockUntilPlacementTransactionCompletes() {
        run(t -> {
            t.f.sql().update("UPDATE fnb_check SET pay_mode='POSTPAY',service_state='OPEN' WHERE check_no='CHECK'");
            var cart=t.service.createCart("E","A","staff",new CreateCartReq("CHECK",null,null,"POS","DINE_IN",null),
                    "dining-cart").cart();
            try(var writer=Executors.newSingleThreadExecutor()) {
                var entered=new CountDownLatch(1);
                var pending=new AtomicReference<Future<Integer>>();
                t.f.tx().execute(tx -> {
                    t.service.requireDiningRoomCart("E","A",cart.cartNo());
                    pending.set(writer.submit(() -> { entered.countDown();
                        return t.f.sql().update("UPDATE fnb_check SET status='CLOSED' WHERE check_no='CHECK'"); }));
                    try { assertThat(entered.await(2,TimeUnit.SECONDS)).isTrue(); }
                    catch(InterruptedException failure) { Thread.currentThread().interrupt(); throw new IllegalStateException(failure); }
                    assertThatThrownBy(() -> pending.get().get(100,TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
                    return null;
                });
                try { assertThat(pending.get().get(2,TimeUnit.SECONDS)).isOne(); }
                catch(Exception failure) { throw new IllegalStateException(failure); }
            }
        });
    }
    /** 店员代客先付没有预点单也没有会话：堂食只有先付店能建、能改，外带哪种店都行；顾客自己的外带车店员改不了 */
    @Test void staffPrepaidCartNeedsNeitherCheckNorSessionButDineInOnlyInAPrepayStore() {
        run(t -> {
            var policy=mock(StoreOperationPolicyResultVO.class);
            var operation=mock(StoreOperationService.class);
            when(operation.getPolicy(any(),any(),any())).thenReturn(policy);
            when(policy.capabilities()).thenReturn(List.of(StoreTradingOptions.PREPAY_DINE_IN));
            @SuppressWarnings("unchecked")
            var provider=(ObjectProvider<StoreOperationService>)mock(ObjectProvider.class);
            when(provider.getIfAvailable()).thenReturn(operation);
            t.service.setPolicies(provider);
            var dineIn=new CreateCartReq(null,null,null,"POS","DINE_IN",null);

            when(policy.payPolicy()).thenReturn("POSTPAY");
            assertThatThrownBy(() -> t.service.createCart("E","A","staff",dineIn,"postpay"))
                    .isInstanceOf(BizException.class);
            // 外带不看门店的堂食付法
            assertThat(t.service.createCart("E","A","staff",new CreateCartReq(null,null,null,"POS","PICKUP",null),
                    "postpay-pickup").cart().fulfillment()).isEqualTo("PICKUP");

            when(policy.payPolicy()).thenReturn("PREPAY");
            var cart=t.service.createCart("E","A","staff",dineIn,"prepay").cart();
            assertThat(cart.checkNo()).isNull();
            assertThat(t.service.replaceLine("E","A",cart.cartNo(),"L1","staff",
                    new ReplaceCartLineReq(line("L1"),0L),"prepay-line").version()).isEqualTo(1L);

            when(policy.capabilities()).thenReturn(List.of());
            assertThatThrownBy(() -> t.service.createCart("E","A","staff",dineIn,"closed-dine-in"))
                    .isInstanceOf(BizException.class);
            assertThat(t.service.createCart("E","A","staff",new CreateCartReq(null,null,null,"POS","PICKUP",null),
                    "prepay-pickup").cart().fulfillment()).isEqualTo("PICKUP");

            t.f.sql().update("UPDATE fnb_check_cart SET buyer_no='U1' WHERE cart_no=?",cart.cartNo());
            assertThatThrownBy(() -> t.service.replaceLine("E","A",cart.cartNo(),"L1","staff",
                    new ReplaceCartLineReq(line("L1"),1L),"buyer-cart")).isInstanceOf(BizException.class);
        });
    }
    private static String status(State t,String cart) {
        return t.f.sql().queryForObject("SELECT status FROM fnb_check_cart WHERE cart_no=?",String.class,cart);
    }
    @Test void placementLockBelongsToOneRequestAndBlocksEditsUntilReleased() {
        run(t -> {
            String cart=cart(t);
            t.service.lockForPlacement("E","A",cart,0L,"staff","place-1");
            assertThat(status(t,cart)).isEqualTo("SUBMITTING");
            // 版本不动：批次冻结的就是锁车时的版本
            assertThat(t.f.sql().queryForObject("SELECT version FROM fnb_check_cart WHERE cart_no=?",Long.class,cart))
                    .isZero();
            // 同一个请求重试算同一次；别的请求抢不到；锁着的时候改不了车
            t.service.lockForPlacement("E","A",cart,0L,"staff","place-1");
            assertThatThrownBy(() -> t.service.lockForPlacement("E","A",cart,0L,"staff","place-2"))
                    .isInstanceOf(BizException.class);
            assertThatThrownBy(() -> t.service.replaceLine("E","A",cart,"L1","staff",
                    new ReplaceCartLineReq(line("L1"),0L),"edit-while-locked")).isInstanceOf(BizException.class);
            // 送厨没成：解锁后照常改；再解一次无事发生
            assertThat(t.service.unlockPlacement("E","A",cart,"staff")).isOne();
            assertThat(t.service.unlockPlacement("E","A",cart,"staff")).isZero();
            assertThat(t.service.replaceLine("E","A",cart,"L1","staff",new ReplaceCartLineReq(line("L1"),0L),"edit")
                    .version()).isEqualTo(1L);
            // 版本变了，拿旧版本来锁是冲突
            assertThatThrownBy(() -> t.service.lockForPlacement("E","A",cart,0L,"staff","place-3"))
                    .isInstanceOf(BizException.class);
            // 受理后关车：提交中 → 已关，重复调用不再动
            t.service.lockForPlacement("E","A",cart,1L,"staff","place-4");
            assertThat(t.service.closePlaced("E","A",cart,"staff")).isOne();
            assertThat(t.service.closePlaced("E","A",cart,"staff")).isZero();
            assertThat(status(t,cart)).isEqualTo("CLOSED");
        });
    }
    /** 送去零售后作废的：版本加一才能再送；端上拿送单时的版本还归档得掉，中间改过就不行 */
    @Test void refusedPlacementReopensUnderANewVersionThatTheSenderCanStillArchive() {
        run(t -> {
            String cart=cart(t);
            t.service.lockForPlacement("E","A",cart,0L,"staff","place-1");
            assertThatThrownBy(() -> t.service.archiveCart("E","A",cart,"staff",new CartVersionReq(0L),"early"))
                    .isInstanceOf(BizException.class);
            assertThat(t.service.reopenPlacement("E","A",cart,"SYSTEM")).isOne();
            assertThat(t.service.reopenPlacement("E","A",cart,"SYSTEM")).isZero();
            t.service.lockForPlacement("E","A",cart,1L,"staff","place-2");
            t.service.unlockPlacement("E","A",cart,"SYSTEM");
            assertThatThrownBy(() -> t.service.archiveCart("E","A",cart,"staff",new CartVersionReq(0L),"no-batch"))
                    .isInstanceOf(BizException.class);
            t.f.sql().update("INSERT INTO fnb_order_batch(entity_no,store_no,cart_no,batch_no,status,cart_version) "
                    + "VALUES('E','A',?,'B1','FAILED',0)",cart);
            t.service.archiveCart("E","A",cart,"staff",new CartVersionReq(0L),"after");
            assertThat(status(t,cart)).isEqualTo("CLOSED");
        });
    }
    /** 桌上的车锁在上一次送单里：再建车时先补查，收了场就把这辆车交出来 */
    @Test void creatingACartRechecksThePlacementThatStillHoldsIt() {
        run(t -> {
            var req=new CreateCartReq("CHECK",null,null,"POS","DINE_IN",null);
            var orders=mock(DiningOrderService.class);
            ((CheckCartServiceImpl) t.service).setOrders(new StaticListableBeanFactory(Map.of("orders",orders))
                    .getBeanProvider(DiningOrderService.class));
            String cart=t.service.createCart("E","A","staff",req,"open-1").cart().cartNo();
            verify(orders,never()).recheckPlacement(anyString(),anyString(),anyString());
            t.service.lockForPlacement("E","A",cart,0L,"staff","place-1");
            assertThatThrownBy(() -> t.service.createCart("E","A","other",req,"open-2"))
                    .isInstanceOf(BizException.class);
            doAnswer(call -> t.service.reopenPlacement("E","A",cart,"SYSTEM"))
                    .when(orders).recheckPlacement("E","A","CHECK");
            assertThat(t.service.createCart("E","A","other",req,"open-3").cart().cartNo()).isEqualTo(cart);
        });
    }

    /** 改车先拿到行、下单后到：下单等它提交，随后按版本不符拒绝，不会拿旧内容去送厨 */
    @Test void editHoldingTheCartRowWinsOverAPlacementOfTheOldVersion() {
        run(t -> {
            String cart=cart(t);
            try (var executor=Executors.newSingleThreadExecutor(); var edit=t.f.source().getConnection()) {
                edit.setAutoCommit(false);
                try (var update=edit.prepareStatement("UPDATE fnb_check_cart SET version=version+1 WHERE cart_no=?")) {
                    update.setString(1,cart);
                    assertThat(update.executeUpdate()).isOne();
                }
                var placement=executor.submit(() -> t.service.lockForPlacement("E","A",cart,0L,"staff","place-1"));
                assertThatThrownBy(() -> placement.get(300,TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
                edit.commit();
                assertThatThrownBy(() -> placement.get(5,TimeUnit.SECONDS))
                        .hasCauseInstanceOf(BizException.class)
                        .satisfies(e -> assertThat(((BizException) e.getCause()).errorCode())
                                .isEqualTo(ErrorCode.CONFLICT));
            } catch(java.sql.SQLException failure) { throw new IllegalStateException(failure); }
            assertThat(status(t,cart)).isEqualTo("OPEN");
            assertThat(t.f.sql().queryForObject("SELECT version FROM fnb_check_cart WHERE cart_no=?",Long.class,cart))
                    .isEqualTo(1L);
        });
    }
    @Test void staleSubmissionIsSettledByWhatHappenedToItsBatch() {
        run(t -> {
            String cart=cart(t);
            var later=NOW.plusSeconds(1);
            t.service.lockForPlacement("E","A",cart,0L,"staff","place-1");
            // 还没到时限的不动
            assertThat(t.service.settleStaleSubmissions(NOW.minusSeconds(1),50)).isZero();
            assertThat(status(t,cart)).isEqualTo("SUBMITTING");
            // 锁了车、批次没写成：退回开着
            assertThat(t.service.settleStaleSubmissions(later,50)).isOne();
            assertThat(status(t,cart)).isEqualTo("OPEN");
            // 同一个请求这时重试：回执还在，车被重新锁上
            t.service.lockForPlacement("E","A",cart,0L,"staff","place-1");
            assertThat(status(t,cart)).isEqualTo("SUBMITTING");
            // 批次还在途：不动，等下单那边的恢复作业
            t.f.sql().update("INSERT INTO fnb_order_batch(entity_no,store_no,cart_no,batch_no,status) "
                    + "VALUES('E','A',?,'B1','UNKNOWN')",cart);
            assertThat(t.service.settleStaleSubmissions(later,50)).isZero();
            assertThat(status(t,cart)).isEqualTo("SUBMITTING");
            // 先付堂食绑定了、还没付：车留在提交中，不关也不解锁（TDD-餐饮先付堂食 §2.2）
            t.f.sql().update("UPDATE fnb_order_batch SET status='BOUND',pay_mode='PREPAY',fulfillment='DINE_IN' "
                    + "WHERE batch_no='B1'");
            assertThat(t.service.settleStaleSubmissions(later,50)).isZero();
            assertThat(status(t,cart)).isEqualTo("SUBMITTING");
            // 批次已受理、关车那一步没做成：补关
            t.f.sql().update("UPDATE fnb_order_batch SET status='ACCEPTED' WHERE batch_no='B1'");
            assertThat(t.service.settleStaleSubmissions(later,50)).isOne();
            assertThat(status(t,cart)).isEqualTo("CLOSED");
        });
    }
    @Test void approvedGuestCanOrderWhileRejectedGuestCannot() {
        run(t -> {
            var order=new CreateCustomerCartReq("CHECK","G1","DINE_IN",null);
            assertThatThrownBy(() -> t.service.customerCreateCart("A",guest("G1"),order,"before"))
                    .isInstanceOf(BizException.class);
            t.seating.authorizeSession("E","A","CHECK","staff",new AuthorizeCartSessionReq("G1",0L),"grant");
            var cart=t.service.customerCreateCart("A",guest("G1"),order,"g1-create").cart();
            t.service.customerReplaceLine(cart.cartNo(),"L1",guest("G1"),new ReplaceCartLineReq(line("L1"),0L),"g1-add");

            t.seating.rejectSession("E","A","staff",new SessionCommands.Reject("G2",0L),"reject");
            assertThatThrownBy(() -> t.service.customerCreateCart("A",guest("G2"),
                    new CreateCustomerCartReq("CHECK","G2","DINE_IN",null),"g2-create"))
                    .isInstanceOfSatisfying(BizException.class,
                            e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.NOT_FOUND));
            assertThatThrownBy(() -> t.service.customerGetCart(cart.cartNo(),guest("G2")))
                    .isInstanceOf(BizException.class);
        });
    }
    @Test void prepaySessionsAtOneTableShareOneTableCart() {
        run(t -> {
            // 先付门店扫码入桌的会话：不挂预点单，能用桌车；G3 坐另一张桌
            t.f.sql().update("UPDATE fnb_guest_session SET scope='[\"TABLE_MENU\",\"TABLE_CART\"]'");
            t.f.sql().update("UPDATE fnb_guest_session SET table_no='OTHER' WHERE session_no='G3'");
            var first=t.service.customerCreateCart("A",guest("G1"),
                    new CreateCustomerCartReq(null,"G1","DINE_IN",null),"g1-create").cart();
            assertThat(first.orderSource()).isEqualTo("QR");
            assertThat(t.service.prepayTable("E","A",first.cartNo())).isEqualTo("TABLE");
            // 同桌第二个人建车拿到同一辆，能改、能看
            assertThat(t.service.customerCreateCart("A",guest("G2"),
                    new CreateCustomerCartReq(null,"G2","DINE_IN",null),"g2-create").cart().cartNo())
                    .isEqualTo(first.cartNo());
            var events=new ArrayList<FoodCartChanged>();
            t.service.setCartEvents((event,options) -> { events.add((FoodCartChanged) event); return null; });
            t.service.customerReplaceLine(first.cartNo(),"L1",guest("G2"),
                    new ReplaceCartLineReq(line("L1"),0L),"g2-add");
            // 没有预点单，事件带桌号，同桌的人才收得到
            assertThat(events).singleElement().satisfies(e -> {
                assertThat(e.checkNo()).isNull();
                assertThat(e.tableNo()).isEqualTo("TABLE");
            });
            assertThat(t.service.customerGetCart(first.cartNo(),guest("G1")).cart().lines()).hasSize(1);
            // 建车的人走了（会话过期），同桌的人照样能改
            t.f.sql().update("UPDATE fnb_guest_session SET revoked_at=CURRENT_TIMESTAMP WHERE session_no='G1'");
            t.service.customerReplaceLine(first.cartNo(),"L2",guest("G2"),
                    new ReplaceCartLineReq(line("L2"),1L),"g2-add-2");
            // 别桌的人看不到、建车是自己的一辆
            assertThatThrownBy(() -> t.service.customerGetCart(first.cartNo(),guest("G3")))
                    .isInstanceOf(BizException.class);
            assertThat(t.service.customerCreateCart("A",guest("G3"),
                    new CreateCustomerCartReq(null,"G3","DINE_IN",null),"g3-create").cart().cartNo())
                    .isNotEqualTo(first.cartNo());
        });
    }
    /** 同桌几个人同时第一次点菜：桌号加唯一键只让一辆进去，没抢到的重查一次拿到同一辆。 */
    @Test void simultaneousFirstCartsAtOneTableEndUpInOneCart() {
        run(t -> {
            tableCarts(t);
            try(var pool=Executors.newFixedThreadPool(2)) {
                var start=new CountDownLatch(1);
                var made=List.of("G1","G2").stream().map(who -> pool.submit(() -> {
                    start.await();
                    return tableCart(t,who,who+"-first");
                })).toList();
                start.countDown();
                assertThat(made.getFirst().get(15,TimeUnit.SECONDS)).isEqualTo(made.getLast().get(15,TimeUnit.SECONDS));
            } catch(Exception failure) { throw new AssertionError(failure); }
            assertThat(t.f.sql().queryForObject("SELECT COUNT(*) FROM fnb_check_cart WHERE table_no='TABLE'",
                    Integer.class)).isOne();
        });
    }
    /** 上一桌的人都走了（会话都失效），后来扫码的人不能看到他们没下单的菜。 */
    @Test void newcomersNeverSeeTheCartOfGuestsWhoLeft() {
        run(t -> {
            tableCarts(t);
            t.f.sql().update("UPDATE fnb_guest_session SET revoked_at=CURRENT_TIMESTAMP WHERE session_no='G3'");
            String old=tableCart(t,"G1","old");
            t.service.customerReplaceLine(old,"L1",guest("G1"),new ReplaceCartLineReq(line("L1"),0L),"old-line");
            // 还有同桌的人在：后来的人是来拼一起点的
            arrive(t,"G2",NOW.plusSeconds(60));
            assertThat(tableCart(t,"G2","joins")).isEqualTo(old);
            t.f.sql().update("UPDATE fnb_guest_session SET revoked_at=CURRENT_TIMESTAMP WHERE session_no='G1'");
            String fresh=tableCart(t,"G2","fresh");
            assertThat(fresh).isNotEqualTo(old);
            assertThat(t.service.customerGetCart(fresh,guest("G2")).cart().lines()).isEmpty();
            assertThat(cartStatus(t,old)).isEqualTo("CLOSED");
        });
    }
    @Test void guestWhoWasThereAllAlongKeepsTheCart() {
        run(t -> {
            tableCarts(t);
            t.f.sql().update("UPDATE fnb_guest_session SET revoked_at=CURRENT_TIMESTAMP WHERE session_no='G3'");
            arrive(t,"G2",NOW.minusSeconds(60));
            String cart=tableCart(t,"G1","first");
            t.f.sql().update("UPDATE fnb_guest_session SET revoked_at=CURRENT_TIMESTAMP WHERE session_no='G1'");
            assertThat(tableCart(t,"G2","second")).isEqualTo(cart);
        });
    }
    /** 先付用餐时长过了还没下单的车算上一桌的；没有门店设定时按 90 分钟。 */
    @Test void cartIdleBeyondTheDiningWindowIsReplaced() {
        run(t -> {
            tableCarts(t);
            String old=tableCart(t,"G1","old");
            t.f.sql().update("UPDATE fnb_check_cart SET updated_at=?",
                    RowTimes.local(NOW).minusMinutes(89));
            assertThat(tableCart(t,"G2","still")).isEqualTo(old);
            t.f.sql().update("UPDATE fnb_check_cart SET updated_at=?",
                    RowTimes.local(NOW).minusMinutes(90));
            assertThat(tableCart(t,"G2","after")).isNotEqualTo(old);
            assertThat(cartStatus(t,old)).isEqualTo("CLOSED");
        });
    }
    /** 清台、放台时关车：开着的关掉；正在下单的不动；下完还没付的也关，客人仍可在订单里付。 */
    @Test void clearingTheTableClosesItsCartUnlessAnOrderIsBeingPlaced() {
        run(t -> {
            tableCarts(t);
            String open=tableCart(t,"G1","open");
            assertThat(t.service.closeTableCarts("E","A","OTHER","staff")).isZero();
            assertThat(t.service.closeTableCarts("E","A","TABLE","staff")).isOne();
            assertThat(t.service.closeTableCarts("E","A","TABLE","staff")).isZero();
            assertThat(cartStatus(t,open)).isEqualTo("CLOSED");
            String next=tableCart(t,"G1","next");
            assertThat(next).isNotEqualTo(open);
            t.service.lockForPlacement("E","A",next,0L,"G1","lock");
            assertThat(t.service.closeTableCarts("E","A","TABLE","staff")).isZero();
            t.f.sql().update("INSERT INTO fnb_order_batch(entity_no,store_no,cart_no,batch_no,status,pay_mode,fulfillment)"
                    + " VALUES('E','A',?,'B1','PLACING','PREPAY','DINE_IN')",next);
            assertThat(t.service.closeTableCarts("E","A","TABLE","staff")).isZero();
            t.f.sql().update("UPDATE fnb_order_batch SET status='BOUND'");
            assertThat(t.service.closeTableCarts("E","A","TABLE","staff")).isOne();
            assertThat(tableCart(t,"G1","third")).isNotEqualTo(next);
        });
    }
    private static void tableCarts(State t) {
        t.f.sql().update("UPDATE fnb_guest_session SET scope='[\"TABLE_MENU\",\"TABLE_CART\"]'");
    }
    private String tableCart(State t,String who,String key) {
        return t.service.customerCreateCart("A",guest(who),new CreateCustomerCartReq(null,who,"DINE_IN",null),key)
                .cart().cartNo();
    }
    /** 会话的创建时间由公共填充按本机时区写。 */
    private static void arrive(State t,String who,Instant at) {
        t.f.sql().update("UPDATE fnb_guest_session SET created_at=? WHERE session_no=?",
                LocalDateTime.ofInstant(at,ZoneId.systemDefault()),who);
    }
    private static String cartStatus(State t,String cart) {
        return t.f.sql().queryForObject("SELECT status FROM fnb_check_cart WHERE cart_no=?",String.class,cart);
    }
    @Test void sessionWithoutTableCartScopeKeepsItsOwnCart() {
        run(t -> {
            // 先吃后付门店还没入单的会话（只有 TABLE_MENU）：原来的行为，车只属于自己
            var first=t.service.customerCreateCart("A",guest("G1"),
                    new CreateCustomerCartReq(null,"G1","DINE_IN",null),"g1-own").cart();
            assertThat(t.service.prepayTable("E","A",first.cartNo())).isNull();
            assertThat(t.service.customerCreateCart("A",guest("G2"),
                    new CreateCustomerCartReq(null,"G2","DINE_IN",null),"g2-own").cart().cartNo())
                    .isNotEqualTo(first.cartNo());
            assertThatThrownBy(() -> t.service.customerGetCart(first.cartNo(),guest("G2")))
                    .isInstanceOf(BizException.class);
        });
    }
    @Test void lineWritesLockOnlyTheCartAndStillRefuseAFrozenCheck() {
        run(t -> {
            String cart=cart(t);
            try(var writer=Executors.newSingleThreadExecutor()) {
                // 别的事务正拿着预点单那一行的锁（比如结帐、清台）：改车不排队，照常写完
                var done=t.f.tx().execute(tx -> {
                    t.f.sql().queryForList("SELECT check_no FROM fnb_check WHERE check_no='CHECK' FOR UPDATE");
                    var pending=writer.submit(() -> t.service.replaceLine("E","A",cart,"L1","staff",
                            new ReplaceCartLineReq(line("L1"),0L),"while-locked"));
                    try { return pending.get(5,TimeUnit.SECONDS); }
                    catch(Exception failure) { throw new IllegalStateException(failure); }
                });
                assertThat(done.version()).isEqualTo(1L);
            }
            // 预点单不再开着：改车被拒，车没有动
            t.f.sql().update("UPDATE fnb_check SET status='SETTLING' WHERE check_no='CHECK'");
            assertThatThrownBy(() -> t.service.replaceLine("E","A",cart,"L2","staff",
                    new ReplaceCartLineReq(line("L2"),1L),"while-settling")).isInstanceOf(BizException.class);
            assertThat(t.f.sql().queryForObject("SELECT version FROM fnb_check_cart WHERE cart_no=?",Long.class,cart))
                    .isEqualTo(1L);
        });
    }
    @Test void cartWithoutATableAsksSeatingForItsSessionAndARetryKeepsOne() {
        run(t -> {
            var owner=new CartAccess(null,null,"BUYER");
            var req=new CreateCustomerCartReq(null,null,"PICKUP",null);
            var first=t.service.customerCreateCart("A",owner,req,"online");
            assertThat(t.service.customerCreateCart("A",owner,req,"online").cart().cartNo())
                    .isEqualTo(first.cart().cartNo());
            assertThat(t.f.sql().queryForObject(
                    "SELECT COUNT(*) FROM fnb_guest_session WHERE buyer_no='BUYER' AND scope LIKE '%CART_H5%'",
                    Integer.class)).isOne();
            assertThat(t.f.sql().queryForObject("SELECT session_no FROM fnb_check_cart WHERE cart_no=?",String.class,
                    first.cart().cartNo())).isEqualTo(t.f.sql().queryForObject(
                    "SELECT session_no FROM fnb_guest_session WHERE buyer_no='BUYER'",String.class));
            // 建会话记在入桌名下
            assertThat(t.f.sql().queryForObject(
                    "SELECT COUNT(*) FROM fnb_operation_receipt WHERE action='START_BUYER_SESSION'",Integer.class)).isOne();
        });
    }
    static void create(JdbcTemplate sql,Class<?> type) {
        var info=TableInfoHelper.getTableInfo(type);
        if("true".equals(System.getenv("FOOD_TEST_DISPOSABLE"))
                && Set.of("fnb_check_cart","fnb_check_cart_item").contains(info.getTableName())) {
            try(var stream=new ClassPathResource(
                    "db/industry/food/V1__food_business_tables.sql").getInputStream()) {
                var ddl=Pattern.compile("CREATE TABLE `"+info.getTableName()
                        +"` \\(.*?\\) ENGINE=InnoDB[^;]*;",Pattern.DOTALL)
                        .matcher(new String(stream.readAllBytes(),StandardCharsets.UTF_8));
                assertThat(ddl.find()).isTrue(); sql.execute(ddl.group()); return;
            } catch(IOException failure) { throw new IllegalStateException(failure); }
        }
        var fields=info.getFieldList().stream().map(field -> {
            Class<?> java=field.getPropertyType();
            String data=java==Long.class?"BIGINT":java==Integer.class?"INT":java==LocalDateTime.class?"DATETIME(3)":
                    java==LocalDate.class?"DATE":java==BigDecimal.class?"DECIMAL(18,6)":java==byte[].class?
                    "VARBINARY(64)":java==Boolean.class?"BOOLEAN":"VARCHAR(255)";
            if(field.getColumn().equals("selection")) data="true".equals(System.getenv("FOOD_TEST_DISPOSABLE"))?
                    "JSON":"VARCHAR(100000)";
            if(field.getColumn().equals("cart_no") || field.getColumn().equals("source_line_ref")) data="VARCHAR(64)";
            if(Set.of("deleted","version").contains(field.getColumn())) data+=" DEFAULT 0";
            return field.getColumn()+" "+data;
        }).collect(Collectors.joining(","));
        sql.execute("CREATE TABLE "+info.getTableName()+" (id BIGINT AUTO_INCREMENT PRIMARY KEY,"+fields+")");
    }
    private static byte[] digest(String raw) {
        try { return MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8)); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
    private static CatalogVO catalog(String store,String source,String fulfillment) {
        var dish=new DishVO("GOODS","SINGLE",0,new DishPresentation(null,List.of(),List.of(),List.of(),List.of()),
                new MeasurementPolicy("EA","COUNT",0,null),0,0);
        var sku=new CatalogSkuVO("SKU","Cup",null,500L,"CNY","KNOWN",10,"KNOWN",true,false,
                null,true,false,null);
        return new CatalogVO(store,source,fulfillment,NOW,List.of(new CatalogMenuVO("MENU","REV",1L,"Menu",0,
                null,List.of())),List.of(new CatalogItemVO("MENU","ITEM","CAT","Tea","GOODS","Tea",null,
                        dish,List.of(),List.of(sku))));
    }
    private static OrderLineInput line(String ref) {
        return new OrderLineInput(ref,"MENU","ITEM","REV","GOODS","SKU",BigDecimal.ONE,null,null,List.of(),List.of());
    }
    private static String cart(State t) {
        return t.service.createCart("E","A","staff",new CreateCartReq("CHECK",null,null,"POS","DINE_IN",null),
                "create").cart().cartNo();
    }
    private static CartAccess guest(String session) { return new CartAccess(session,"secret-"+session,null); }
    /** 先付桌推算（TDD-餐饮先付堂食 §2.3 甲、第 4 步）：待付批次、90 分钟内受理、没过期的先付桌码会话。 */
    @Test void prepayDiningTablesAreDerivedFromPendingRecentBatchesAndLiveTableCartSessions() {
        run(t -> {
            var template = t.template();
            for (var type : List.of(OrderBatchMapper.class, OrderLineMapper.class, SettlementMapper.class))
                if (!template.getConfiguration().hasMapper(type)) template.getConfiguration().addMapper(type);
            t.f.sql().execute("DROP TABLE fnb_order_batch");
            create(t.f.sql(), FnbOrderBatch.class);
            String insert = "INSERT INTO fnb_order_batch(entity_no,store_no,check_no,batch_no,status,pay_mode,"
                    + "fulfillment,frozen_request,accepted_at,version,deleted) VALUES('E','A',?,?,?,?,'DINE_IN',?,?,0,0)";
            t.f.sql().update(insert, null, "PENDING", "BOUND", "PREPAY", "{\"tableNo\":\"T_PENDING\"}", null);
            t.f.sql().update(insert, null, "RECENT", "ACCEPTED", "PREPAY", "{\"tableNo\":\"T_RECENT\"}",
                    LocalDateTime.of(2026, 10, 22, 3, 0));
            t.f.sql().update(insert, null, "OLD", "ACCEPTED", "PREPAY", "{\"tableNo\":\"T_OLD\"}",
                    LocalDateTime.of(2026, 10, 22, 2, 0));
            t.f.sql().update(insert, null, "GONE", "CANCELLED", "PREPAY", "{\"tableNo\":\"T_GONE\"}", null);
            t.f.sql().update(insert, "CHECK", "POSTPAY_BATCH", "BOUND", "POSTPAY", "{\"tableNo\":\"T_CHECK\"}", null);
            // 会话：G1 是先付桌码会话（TABLE 桌）；G2、G3 只有看菜单的权限，不算
            t.f.sql().update("UPDATE fnb_guest_session SET scope='[\"TABLE_MENU\",\"TABLE_CART\"]' "
                    + "WHERE session_no='G1'");
            var views = new FoodTableViewServiceImpl(t.service, template.getMapper(CheckMapper.class),
                    template.getMapper(TableMapper.class), template.getMapper(GuestSessionMapper.class),
                    template.getMapper(CheckCartMapper.class), template.getMapper(OrderBatchMapper.class),
                    template.getMapper(OrderLineMapper.class), template.getMapper(SettlementMapper.class),
                    Clock.fixed(NOW, ZoneOffset.UTC));
            assertThat(views.prepayDiningTables("E", "A"))
                    .containsExactlyInAnyOrder("T_PENDING", "T_RECENT", "TABLE");
            t.f.sql().update("UPDATE fnb_guest_session SET revoked_at=CURRENT_TIMESTAMP WHERE session_no='G1'");
            assertThat(views.prepayDiningTables("E", "A")).containsExactlyInAnyOrder("T_PENDING", "T_RECENT");
            assertThat(views.prepayDiningTables("E", "OTHER_STORE")).isEmpty();
            // 门店设定把时长拉到 150 分钟：两小时前受理的也算；写错的设定按预设 90 分钟
            var policies = mock(StoreOperationService.class);
            when(policies.getPolicy(eq("E"), eq("A"), any())).thenReturn(new StoreOperationPolicyResultVO("P", "UTC",
                    240, "PREPAY", List.of(StoreTradingOptions.PREPAY_DINE_IN, "PREPAY_DINING_MINUTES:150"), 0));
            views.withPolicies(policies);
            assertThat(views.prepayDiningTables("E", "A")).containsExactlyInAnyOrder("T_PENDING", "T_RECENT", "T_OLD");
            assertThat(StoreTradingOptions.prepayDiningMinutes(List.of("PREPAY_DINING_MINUTES:x"))).isEqualTo(90);
            assertThat(StoreTradingOptions.prepayDiningMinutes(List.of("PREPAY_DINING_MINUTES:0"))).isEqualTo(90);
            assertThat(StoreTradingOptions.prepayDiningMinutes(null)).isEqualTo(90);
        });
    }
    /** 桌面同步（TDD-餐饮点餐事件与旁路 P3）：会话核验同看车；摘要只给自己看得到的车、这张单的批次与结帐单。 */
    @Test void tableViewFollowsTheCartRulesAndSummarisesTheCheck() {
        run(t -> {
            var template = t.template();
            for (var type : List.of(OrderBatchMapper.class, OrderLineMapper.class, SettlementMapper.class))
                template.getConfiguration().addMapper(type);
            t.f.sql().execute("DROP TABLE fnb_order_batch");
            for (var type : List.of(FnbOrderBatch.class, FnbOrderLine.class, FnbSettlement.class))
                create(t.f.sql(), type);
            t.f.sql().update("INSERT INTO fnb_order_batch(entity_no,store_no,check_no,batch_no,status,fulfillment,"
                    + "version,deleted) VALUES('E','A','CHECK','B1','ACCEPTED','DINE_IN',0,0)");
            for (String no : List.of("L1", "L2"))
                t.f.sql().update("INSERT INTO fnb_order_line(entity_no,batch_no,food_line_no,qty,version,deleted) "
                        + "VALUES('E','B1',?,1,0,0)", no);
            t.f.sql().update("INSERT INTO fnb_settlement(entity_no,store_no,settlement_no,quote_ref,status,version,"
                    + "deleted) VALUES('E','A','S1','CHECK:CHECK','COLLECTING',0,0)");
            String cart = cart(t);
            t.seating.authorizeSession("E","A","CHECK","staff",new AuthorizeCartSessionReq("G1",0L),"grant1");
            t.seating.authorizeSession("E","A","CHECK","staff",new AuthorizeCartSessionReq("G2",0L),"grant2");
            var views = new FoodTableViewServiceImpl(t.service, template.getMapper(CheckMapper.class),
                    template.getMapper(TableMapper.class), template.getMapper(GuestSessionMapper.class),
                    template.getMapper(CheckCartMapper.class), template.getMapper(OrderBatchMapper.class),
                    template.getMapper(OrderLineMapper.class), template.getMapper(SettlementMapper.class),
                    Clock.fixed(NOW, ZoneOffset.UTC));
            var seated = views.customerView(guest("G1"));
            assertThat(seated.checkNo()).isEqualTo("CHECK");
            assertThat(seated.tableNo()).isEqualTo("TABLE");
            assertThat(seated.checkStatus()).isEqualTo("OPEN");
            assertThat(seated.sessionCount()).isEqualTo(2);
            assertThat(seated.carts()).extracting(c -> c.cartNo()).containsExactly(cart);
            assertThat(seated.batches()).singleElement()
                    .satisfies(b -> assertThat(b.batchNo() + b.status() + b.lineCount()).isEqualTo("B1ACCEPTED2"));
            assertThat(seated.settlement().settlementNo()).isEqualTo("S1");
            assertThat(views.customerAccess(guest("G1")).checkNo()).isEqualTo("CHECK");
            // 整桌帐单：按会话自己的预点单去算；没入桌、凭证不对的一律未找到，不去算
            var checkout = mock(DiningPostpayCheckout.class);
            views.withBill(() -> checkout, () -> null);
            views.customerBill(guest("G1"));
            verify(checkout).bill(eq("E"), eq("A"), eq("CHECK"), any());
            assertThatThrownBy(() -> views.customerBill(guest("G3"))).isInstanceOf(BizException.class);
            assertThatThrownBy(() -> views.customerBill(new CartAccess("G1", "wrong", null)))
                    .isInstanceOf(BizException.class);
            t.f.sql().update("UPDATE fnb_check SET status='CLOSED' WHERE check_no='CHECK'");
            assertThatThrownBy(() -> views.customerBill(guest("G1"))).isInstanceOf(BizException.class);
            t.f.sql().update("UPDATE fnb_check SET status='OPEN' WHERE check_no='CHECK'");
            verifyNoMoreInteractions(checkout);
            // 还没入桌的会话：看不到桌上的共用车，也没有批次与结帐单；同桌没挂单的只有它自己
            var waiting = views.customerView(guest("G3"));
            assertThat(waiting.checkNo()).isNull();
            assertThat(waiting.carts()).isEmpty();
            assertThat(waiting.batches()).isEmpty();
            assertThat(waiting.sessionCount()).isEqualTo(1);
            assertThat(views.checkOfBatch("E", "B1")).isEqualTo("CHECK");
            assertThat(views.checkOfBatch("E", "NONE")).isNull();
            assertThat(views.fulfillmentOfBatch("E", "B1")).isEqualTo("DINE_IN");
            assertThat(views.fulfillmentOfBatch("E", "NONE")).isNull();
            // 凭证不对、会话撤了都认不出
            assertThatThrownBy(() -> views.customerAccess(new CartAccess("G1", "wrong", null)))
                    .isInstanceOf(BizException.class);
            t.f.sql().update("UPDATE fnb_guest_session SET revoked_at=CURRENT_TIMESTAMP WHERE session_no='G1'");
            assertThatThrownBy(() -> views.customerAccess(guest("G1"))).isInstanceOf(BizException.class);
            assertThat(views.customerView(guest("G2")).sessionCount()).isEqualTo(1);
            // 店员送单建的代客方不算同桌的人
            t.f.sql().update("UPDATE fnb_guest_session SET revoked_at=NULL,scope='[\"STAFF_PARTY\"]' WHERE session_no='G1'");
            assertThat(views.customerView(guest("G2")).sessionCount()).isEqualTo(1);
        });
    }
    /** 先付桌没有预点单：桌面视图列同桌共用的车、还在用餐的批次与金额；别桌的、过了用餐时长的、取消的不列。 */
    @Test void prepayTableViewListsTheSharedCartAndTheOrderedBatches() {
        run(t -> {
            var template = t.template();
            for (var type : List.of(OrderBatchMapper.class, OrderLineMapper.class, SettlementMapper.class))
                if (!template.getConfiguration().hasMapper(type)) template.getConfiguration().addMapper(type);
            t.f.sql().execute("DROP TABLE fnb_order_batch");
            for (var type : List.of(FnbOrderBatch.class, FnbOrderLine.class, FnbSettlement.class))
                create(t.f.sql(), type);
            tableCarts(t);
            t.f.sql().update("UPDATE fnb_guest_session SET table_no='OTHER' WHERE session_no='G3'");
            String cart = tableCart(t, "G1", "g1");
            String insert = "INSERT INTO fnb_order_batch(entity_no,store_no,batch_no,status,pay_mode,fulfillment,"
                    + "table_no,frozen_request,accepted_at,version,deleted) "
                    + "VALUES('E','A',?,?,'PREPAY','DINE_IN',?,?,?,0,0)";
            String frozen = "{\"tableNo\":\"%s\",\"quote\":{\"currency\":\"HKD\","
                    + "\"totals\":{\"receivableMinor\":%d}}}";
            var now = LocalDateTime.ofInstant(NOW, ZoneOffset.UTC);
            t.f.sql().update(insert, "PAID", "ACCEPTED", "TABLE", frozen.formatted("TABLE", 8800), now.minusMinutes(5));
            t.f.sql().update(insert, "UNPAID", "BOUND", "TABLE", frozen.formatted("TABLE", 1200), null);
            t.f.sql().update(insert, "LONG_AGO", "ACCEPTED", "TABLE", frozen.formatted("TABLE", 1), now.minusHours(5));
            t.f.sql().update(insert, "GONE", "CANCELLED", "TABLE", frozen.formatted("TABLE", 1), null);
            t.f.sql().update(insert, "NEXT_TABLE", "BOUND", "OTHER", frozen.formatted("OTHER", 1), null);
            t.f.sql().update("INSERT INTO fnb_order_line(entity_no,batch_no,food_line_no,qty,version,deleted) "
                    + "VALUES('E','PAID','L1',1,0,0)");
            var views = new FoodTableViewServiceImpl(t.service, template.getMapper(CheckMapper.class),
                    template.getMapper(TableMapper.class), template.getMapper(GuestSessionMapper.class),
                    template.getMapper(CheckCartMapper.class), template.getMapper(OrderBatchMapper.class),
                    template.getMapper(OrderLineMapper.class), template.getMapper(SettlementMapper.class),
                    Clock.fixed(NOW, ZoneOffset.UTC));
            // 同桌的 G2 没建过车，也看得到 G1 建的那辆
            var view = views.customerView(guest("G2"));
            assertThat(view.checkNo()).isNull();
            assertThat(view.carts()).extracting(c -> c.cartNo()).containsExactly(cart);
            assertThat(view.batches()).extracting(b -> b.batchNo(), b -> b.status(), b -> b.lineCount(),
                            b -> b.amountMinor(), b -> b.currency())
                    .containsExactly(tuple("PAID", "ACCEPTED", 1, 8800L, "HKD"),
                            tuple("UNPAID", "BOUND", 0, 1200L, "HKD"));
            assertThat(views.customerView(guest("G3")).carts()).isEmpty();
            // 只能看菜单的会话（先吃后付还没入单）看不到
            t.f.sql().update("UPDATE fnb_guest_session SET scope='[\"TABLE_MENU\"]' WHERE session_no='G2'");
            var menuOnly = views.customerView(guest("G2"));
            assertThat(menuOnly.carts()).isEmpty();
            assertThat(menuOnly.batches()).isEmpty();
        });
    }
    /** 移单、移菜把两张预点单开着的车作废（要在新车上重新报价）：作废的车不占位，两桌都要能再开车加菜。 */
    @Test void cartArchivedByACheckMoveDoesNotBlockTheNextCart() {
        run(t -> {
            var staff=new CreateCartReq("CHECK",null,null,"POS","DINE_IN",null);
            String first=cart(t);
            t.f.sql().update("UPDATE fnb_check_cart SET status='ARCHIVED',version=version+1 WHERE check_no='CHECK'"
                    + " AND status='OPEN'");
            var second=t.service.createCart("E","A","staff",staff,"after-move").cart();
            assertThat(second.cartNo()).isNotEqualTo(first);
            assertThat(second.status()).isEqualTo("OPEN");
            // 新车照旧一桌一辆；再移一次也不受前面作废的车影响
            assertThat(t.service.createCart("E","A","other",staff,"same-cart").cart().cartNo()).isEqualTo(second.cartNo());
            t.f.sql().update("UPDATE fnb_check_cart SET status='ARCHIVED',version=version+1 WHERE check_no='CHECK'"
                    + " AND status='OPEN'");
            assertThat(t.service.createCart("E","A","staff",staff,"after-second-move").cart().cartNo())
                    .isNotIn(first,second.cartNo());
        });
    }
    @Test void closingTheCartsOfACheckOnlyTouchesOpenOnesAndRepeatIsHarmless() {
        run(t -> {
            cart(t);
            String check=t.f.sql().queryForObject("SELECT check_no FROM fnb_check_cart",String.class);
            assertThat(t.service.closeCheckCarts("E","A","OTHER","staff")).isZero();
            assertThat(t.service.closeCheckCarts("E","A",check,"staff")).isOne();
            // 放台重试时再调一次：已经关掉的不再动
            assertThat(t.service.closeCheckCarts("E","A",check,"staff")).isZero();
            assertThat(t.f.sql().queryForList("SELECT status FROM fnb_check_cart",String.class)).containsExactly("CLOSED");
            assertThat(t.f.sql().queryForObject("SELECT version FROM fnb_check_cart",Long.class)).isEqualTo(1L);
        });
    }
    /** 分道上菜：道次要是这张预点单上还没关的，只有店员能排 */
    @Test void aLineMayOnlyJoinAnOpenCourseOfItsOwnCheckAndOnlyByStaff() {
        run(t -> {
            String cart=cart(t);
            t.f.sql().update("INSERT INTO fnb_course(entity_no,course_no,check_no,name,sequence_no,status,version,deleted)"
                    +" VALUES('E','MAIN','CHECK','主菜',2,'HELD',0,0),('E','DONE','CHECK','前菜',1,'CLOSED',0,0),"
                    +"('E','OTHER','CHECK-2','主菜',2,'HELD',0,0)");
            assertThat(t.service.replaceLine("E","A",cart,"L1","staff",
                    new ReplaceCartLineReq(inCourse("MAIN"),0L),"main").version()).isEqualTo(1L);
            assertThat(t.service.getCart("E","A",cart).cart().lines()).extracting(OrderLineInput::courseNo)
                    .containsExactly("MAIN");
            for (String wrong : List.of("DONE","OTHER","NONE"))
                assertThatThrownBy(() -> t.service.replaceLine("E","A",cart,"L1","staff",
                        new ReplaceCartLineReq(inCourse(wrong),1L),"to-"+wrong)).isInstanceOf(BizException.class);
        });
    }
    private static OrderLineInput inCourse(String course) {
        return new OrderLineInput("L1","MENU","ITEM","REV","GOODS","SKU",BigDecimal.ONE,null,course,List.of(),List.of());
    }
    @Test void lineReferenceLongerThanTheQuoteColumnIsRejectedWhenAddedButOldOnesCanStillBeRemoved() {
        run(t -> {
            String cart=cart(t);String fits="L".repeat(32);String tooLong="L".repeat(33);
            assertThat(t.service.replaceLine("E","A",cart,fits,"staff",new ReplaceCartLineReq(line(fits),0L),"fits")
                    .version()).isEqualTo(1L);
            assertThatThrownBy(() -> t.service.replaceLine("E","A",cart,tooLong,"staff",
                    new ReplaceCartLineReq(line(tooLong),1L),"long")).isInstanceOfSatisfying(BizException.class,
                            e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.BAD_REQUEST));
            // 收紧以前加进车里的长行号：看得到，也删得掉
            t.f.sql().update("UPDATE fnb_check_cart_item SET source_line_ref=? WHERE cart_no=?",tooLong,cart);
            assertThat(t.service.archiveLine("E","A",cart,tooLong,"staff",new CartVersionReq(1L),"drop").version())
                    .isEqualTo(2L);
        });
    }
    @Test void createsOneSharedCartAndKeepsSameSkuDifferentSourceLines() {
        run(t -> {
            String cart=cart(t);
            var second=t.service.createCart("E","A","other",
                    new CreateCartReq("CHECK",null,null,"WAITER", "DINE_IN",null),
                    "second-create");
            assertThat(second.cart().cartNo()).isEqualTo(cart);
            var events=new ArrayList<FoodCartChanged>();
            t.service.setCartEvents((event,options) -> { events.add((FoodCartChanged) event); return null; });
            var first=t.service.replaceLine("E","A",cart,"L1","staff",new ReplaceCartLineReq(line("L1"),0L),"line1");
            t.service.replaceLine("E","A",cart,"L2","other",new ReplaceCartLineReq(line("L2"),1L),"line2");
            assertThat(t.service.getCart("E","A",cart).cart().lines()).extracting(OrderLineInput::sourceLineRef)
                    .containsExactly("L1","L2");
            t.outage.set(true);
            assertThat(t.service.replaceLine("E","A",cart,"L1","staff",new ReplaceCartLineReq(line("L1"),0L),"line1"))
                    .isEqualTo(first);
            assertThat(t.f.sql().queryForObject("SELECT COUNT(*) FROM fnb_check_cart",Integer.class)).isEqualTo(1);
            // M10 P1：每次改行发一条「购物车变了」，带改完的版本；回放不再发
            assertThat(events).extracting(FoodCartChanged::cartNo,FoodCartChanged::action,FoodCartChanged::version)
                    .containsExactly(tuple(cart,"LINE_CHANGED",1L),
                            tuple(cart,"LINE_CHANGED",2L));
            assertThat(events).extracting(FoodCartChanged::tableNo).containsOnlyNulls();
        });
    }
    @Test void rejectsForeignStaleAndSubmittingWritesWithoutChangingDraft() {
        run(t -> {
            String cart=cart(t);
            assertThatThrownBy(() -> t.service.getCart("E","OTHER",cart)).isInstanceOf(BizException.class);
            t.service.replaceLine("E","A",cart,"L","staff",new ReplaceCartLineReq(line("L"),0L),"line");
            assertThatThrownBy(() -> t.service.replaceLine("E","A",cart,"L","other",
                    new ReplaceCartLineReq(line("L"),0L),"stale")).isInstanceOf(BizException.class);
            t.f.sql().update("UPDATE fnb_check_cart SET status='SUBMITTING'");
            assertThatThrownBy(() -> t.service.archiveLine("E","A",cart,"L","staff",new CartVersionReq(1L),"archive"))
                    .isInstanceOf(BizException.class);
            assertThatThrownBy(() -> t.service.archiveCart("E","A",cart,"staff",new CartVersionReq(1L),"close"))
                    .isInstanceOf(BizException.class);
            assertThat(t.service.getCart("E","A",cart).cart().lines()).hasSize(1);
        });
    }
    @Test void archivePreservesLineIdentityAndClosingPreservesRows() {
        run(t -> {
            String cart=cart(t);
            t.service.replaceLine("E","A",cart,"L","staff",new ReplaceCartLineReq(line("L"),0L),"add");
            t.service.archiveLine("E","A",cart,"L","staff",new CartVersionReq(1L),"remove");
            assertThat(t.service.getCart("E","A",cart).cart().lines()).isEmpty();
            t.service.replaceLine("E","A",cart,"L","other",new ReplaceCartLineReq(line("L"),2L),"readd");
            assertThat(t.f.sql().queryForObject("SELECT added_by FROM fnb_check_cart_item",String.class))
                    .isEqualTo("staff");
            t.service.archiveCart("E","A",cart,"staff",new CartVersionReq(3L),"close");
            assertThat(t.service.getCart("E","A",cart).cart().status()).isEqualTo("CLOSED");
            assertThat(t.f.sql().queryForObject("SELECT COUNT(*) FROM fnb_check_cart_item",Integer.class)).isEqualTo(1);
        });
    }
    @Test void tableMenuDoesNotGrantCartButStaffCanAuthorizeTwoGuestsToShare() {
        run(t -> {
            String cart=cart(t);
            assertThatThrownBy(() -> t.service.customerGetCart(cart,guest("G1"))).isInstanceOf(BizException.class);
            t.seating.authorizeSession("E","A","CHECK","staff",new AuthorizeCartSessionReq("G1",0L),"grant1");
            t.seating.authorizeSession("E","A","CHECK","staff",new AuthorizeCartSessionReq("G2",0L),"grant2");
            assertThat(t.service.customerCreateCart("A",guest("G1"),
                    new CreateCustomerCartReq("CHECK","G1","DINE_IN",null),"guest-create").cart().cartNo())
                    .isEqualTo(cart);
            t.service.customerReplaceLine(cart,"GUEST_LINE",guest("G2"),
                    new ReplaceCartLineReq(line("GUEST_LINE"),0L),"gadd");
            assertThat(t.service.customerGetCart(cart,guest("G1")).cart().lines()).hasSize(1);
            assertThatThrownBy(() -> t.service.customerGetCart(cart,guest("G3"))).isInstanceOf(BizException.class);
            t.f.sql().update("UPDATE fnb_guest_session SET revoked_at=CURRENT_TIMESTAMP WHERE session_no='G2'");
            assertThatThrownBy(() -> t.service.customerGetCart(cart,guest("G2"))).isInstanceOf(BizException.class);
        });
    }
    @Test void loggedInH5UsesRealBuyerAndRejectsAnotherBuyerWithoutCredential() {
        run(t -> {
            var owner=new CartAccess(null,null,"BUYER");
            var result=t.service.customerCreateCart("A",owner,
                    new CreateCustomerCartReq(null,null,"PICKUP",null),"online");
            assertThat(result.cart().orderSource()).isEqualTo("H5");
            assertThat(t.service.customerGetCart(result.cart().cartNo(),owner).cart().buyerNo()).isNull();
            assertThatThrownBy(() -> t.service.customerGetCart(result.cart().cartNo(),
                    new CartAccess(null,null,"OTHER")))
                    .isInstanceOf(BizException.class);
        });
    }
    @Test void failedAuditRollsBackCartVersionRowsAndReceipt() {
        run(t -> {
            String cart=cart(t);
            var tables=List.of("fnb_check_cart_item","fnb_operation_receipt","sys_idempotent");
            var before=tables.stream().map(x -> t.f.sql().queryForObject("SELECT COUNT(*) FROM "+x,
                    Long.class)).toList();
            t.fail.set(true);
            assertThatThrownBy(() -> t.service.replaceLine("E","A",cart,"L","staff",
                    new ReplaceCartLineReq(line("L"),0L),"fail")).isInstanceOf(IllegalStateException.class);
            assertThat(tables.stream().map(x -> t.f.sql().queryForObject("SELECT COUNT(*) FROM "+x,
                    Long.class)).toList())
                    .isEqualTo(before);
            assertThat(t.service.getCart("E","A",cart).cart().version()).isZero();
        });
    }
    @Test void guestOwnedSharedCartSurvivesFirstGuestsRevocation() {
        run(t -> {
            for(String guest:List.of("G1","G2")) t.seating.authorizeSession("E","A","CHECK","staff",
                    new AuthorizeCartSessionReq(guest,0L),"grant-"+guest);
            String cart=t.service.customerCreateCart("A",guest("G1"),
                    new CreateCustomerCartReq("CHECK","G1","DINE_IN",null),"shared").cart().cartNo();
            t.f.sql().update("UPDATE fnb_guest_session SET revoked_at=CURRENT_TIMESTAMP WHERE session_no='G1'");
            t.service.customerReplaceLine(cart,"L",guest("G2"),
                    new ReplaceCartLineReq(line("L"),0L),"second");
            assertThat(t.service.customerGetCart(cart,guest("G2")).cart().version()).isEqualTo(1);
        });
    }
    @Test void seatingWritesOnlyTheSessionAndRejectsStaleClosedOrForeignTargets() {
        run(t -> {
            var grant=t.seating.authorizeSession("E","A","CHECK","staff",new AuthorizeCartSessionReq("G1",0L),"grant");
            assertThat(grant.version()).isEqualTo(1L);
            // 同一个键重试：回执重放，不再改一次
            assertThat(t.seating.authorizeSession("E","A","CHECK","staff",new AuthorizeCartSessionReq("G1",0L),"grant"))
                    .isEqualTo(grant);
            assertThat(t.f.sql().queryForMap("SELECT check_no,scope,version FROM fnb_guest_session WHERE session_no='G1'"))
                    .containsEntry("CHECK_NO","CHECK").containsEntry("VERSION",1L)
                    .satisfies(row -> assertThat(String.valueOf(row.get("SCOPE"))).contains("CHECK_CART"));
            // 预点单、占台只读：版本没有被动过
            assertThat(t.f.sql().queryForObject("SELECT version FROM fnb_check WHERE check_no='CHECK'",Long.class)).isZero();
            // 版本对不上
            assertThatThrownBy(() -> t.seating.authorizeSession("E","A","CHECK","staff",
                    new AuthorizeCartSessionReq("G2",7L),"stale")).isInstanceOf(BizException.class).hasMessage("CONFLICT");
            // 会话所在的桌不在这张预点单名下
            t.f.sql().update("UPDATE fnb_table_occupancy SET ended_at=CURRENT_TIMESTAMP WHERE check_no='CHECK'");
            assertThatThrownBy(() -> t.seating.authorizeSession("E","A","CHECK","staff",
                    new AuthorizeCartSessionReq("G2",0L),"left")).isInstanceOf(BizException.class).hasMessage("CONFLICT");
            t.f.sql().update("UPDATE fnb_table_occupancy SET ended_at=NULL WHERE check_no='CHECK'");
            // 预点单已关
            t.f.sql().update("UPDATE fnb_check SET status='CLOSED' WHERE check_no='CHECK'");
            assertThatThrownBy(() -> t.seating.authorizeSession("E","A","CHECK","staff",
                    new AuthorizeCartSessionReq("G2",0L),"closed")).isInstanceOf(BizException.class).hasMessage("CONFLICT");
            assertThat(t.f.sql().queryForObject("SELECT check_no FROM fnb_guest_session WHERE session_no='G2'",
                    String.class)).isNull();
        });
    }
    @Test void emptiedTableRevokesOnlySessionsNotYetSeated() {
        run(t -> {
            t.seating.authorizeSession("E","A","CHECK","staff",new AuthorizeCartSessionReq("G1",0L),"grant");
            assertThat(t.seating.revokeUnseatedSessions("E","A","TABLE","staff")).isEqualTo(2);
            assertThat(t.seating.revokeUnseatedSessions("E","A","TABLE","staff")).isZero();
            assertThat(t.f.sql().queryForList("SELECT session_no FROM fnb_guest_session WHERE revoked_at IS NULL",
                    String.class)).containsExactly("G1");
        });
    }
    @Test void staffCannotAttachUnrelatedSessionToCheck() {
        run(t -> {
            assertThatThrownBy(() -> t.service.createCart("E","A","staff",
                    new CreateCartReq("CHECK","G1",null,"POS","DINE_IN",null),"unauthorized-bind"))
                    .isInstanceOf(BizException.class);
            assertThat(t.f.sql().queryForObject("SELECT COUNT(*) FROM fnb_check_cart",Integer.class)).isZero();
        });
    }
    @Test void concurrentCreationAndCasHaveOneWinner() {
        run(t -> {
            var pool=Executors.newFixedThreadPool(2);
            try {
                var start=new CountDownLatch(1);
                var requests=List.of("one","two").stream().map(key -> pool.submit(() -> {
                    start.await();
                    return t.service.createCart("E","A","staff",
                            new CreateCartReq("CHECK",null,null,"POS","DINE_IN",null),key).cart().cartNo();
                })).toList();
                start.countDown();
                String cart=requests.getFirst().get(15,TimeUnit.SECONDS);
                assertThat(requests.getLast().get(15,TimeUnit.SECONDS)).isEqualTo(cart);
                var race=new CountDownLatch(1);
                var writes=List.of("L1","L2").stream().map(ref -> pool.submit(() -> {
                    race.await();
                    try {
                        t.service.replaceLine("E","A",cart,ref,"staff",new ReplaceCartLineReq(line(ref),0L),ref);
                        return true;
                    } catch(BizException failure) {
                        assertThat(failure.errorCode()).isEqualTo(ErrorCode.CONFLICT);
                        return false;
                    }
                })).toList();
                race.countDown();
                assertThat(writes.getFirst().get(15,TimeUnit.SECONDS))
                        .isNotEqualTo(writes.getLast().get(15,TimeUnit.SECONDS));
                assertThat(t.service.getCart("E","A",cart).cart().lines()).hasSize(1);
            } catch(Exception failure) { throw new AssertionError(failure); }
            finally { pool.shutdownNow(); }
        });
    }

    @Test void departedTableMembershipCannotCreateReadEditOrReplaySharedCart() {
        run(t -> {
            t.seating.authorizeSession("E","A","CHECK","staff",new AuthorizeCartSessionReq("G1",0L),"grant");
            String cart=cart(t);
            t.service.customerReplaceLine(cart,"L",guest("G1"),new ReplaceCartLineReq(line("L"),0L),"accepted");
            // Transfer/partial-clear authority is current check/table membership, not a historic grant.
            t.f.sql().update("UPDATE fnb_table_occupancy SET ended_at=CURRENT_TIMESTAMP WHERE check_no='CHECK'");
            t.f.sql().update("INSERT INTO fnb_table_occupancy(entity_no,check_no,table_no,version,deleted) "
                    + "VALUES('E','OTHER_CHECK','TABLE',0,0)");
            assertThatThrownBy(() -> t.service.customerCreateCart("A",guest("G1"),
                    new CreateCustomerCartReq("CHECK","G1","DINE_IN",null),"after-transfer"))
                    .isInstanceOf(BizException.class).hasMessage("NOT_FOUND");
            assertThatThrownBy(() -> t.service.customerGetCart(cart,guest("G1")))
                    .isInstanceOf(BizException.class).hasMessage("NOT_FOUND");
            assertThatThrownBy(() -> t.service.customerReplaceLine(cart,"L",guest("G1"),
                    new ReplaceCartLineReq(line("L"),0L),"accepted"))
                    .isInstanceOf(BizException.class).hasMessage("NOT_FOUND");
            assertThatThrownBy(() -> t.service.customerArchiveLine(cart,"L",guest("G1"),
                    new CartVersionReq(1L),"after-transfer-remove"))
                    .isInstanceOf(BizException.class).hasMessage("NOT_FOUND");
            assertThat(t.service.getCart("E","A",cart).cart().version()).isEqualTo(1L);
        });
    }

}
