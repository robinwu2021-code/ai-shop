package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizContextFilter;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.LivePermResolver;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.auth.MerchantTokenAuthFilter;
import ai.neargo.shop.auth.PermChecker;
import ai.neargo.shop.auth.TokenStore;
import ai.neargo.shop.auth.store.MemoryTokenStore;
import ai.neargo.shop.common.ApiResponseWrapper;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.GlobalExceptionHandler;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.food.config.FoodWebAutoConfiguration;
import ai.neargo.shop.food.dto.BusinessCloseContracts.CarryList;
import ai.neargo.shop.food.dto.DiningPickupContracts.VerifyPickupReq;
import ai.neargo.shop.food.service.BusinessCloseService;
import ai.neargo.shop.food.service.BusinessReturnApprovalService;
import ai.neargo.shop.food.service.BusinessReturnService;
import ai.neargo.shop.food.service.CatalogService;
import ai.neargo.shop.food.service.CheckRegroupService;
import ai.neargo.shop.food.service.CheckService;
import ai.neargo.shop.food.service.DiningCheckoutService;
import ai.neargo.shop.food.service.DiningOrderService;
import ai.neargo.shop.food.service.DiningPickupVerificationService;
import ai.neargo.shop.food.service.DiningSessionService;
import ai.neargo.shop.food.service.FoodPrintService;
import ai.neargo.shop.food.service.KitchenTaskService;
import ai.neargo.shop.food.service.SalesRestrictionService;
import ai.neargo.shop.food.service.StationService;
import ai.neargo.shop.food.service.StoreOperationService;
import ai.neargo.shop.food.service.OrderExceptionService;
import ai.neargo.shop.food.service.TableService;
import ai.neargo.shop.spi.merchant.StaffOperatorPort;
import ai.neargo.shop.spi.merchant.StoreStaffPort;
import ai.neargo.shop.spi.user.StoreDirectoryPort;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import tools.jackson.databind.json.JsonMapper;

/** 餐饮角色能做什么、不能做什么：角色的权限取自模板种子，判断走控制器上真实的注解。 */
class FoodRolePermissionTest {
    private static final int OK = 0;
    private static final int BAD_REQUEST = 10400;
    /** 过了权限、到了日结服务 */
    private static final int REACHED = 10404;
    private static final int NO_PERMISSION = 70006;
    private static final Path SEED = Path.of(
            "../../../backend/shop-app/src/main/resources/db/n_base/V8__food_role_templates.sql");
    private static final Pattern POINT = Pattern.compile("'(FNB_[A-Z]+)' AS code,\\s*'([a-z:-]+)' AS perm");

    private static final String DAY = "{\"businessDate\":\"2026-12-22\",\"currency\":\"TWD\"}";
    private static final Call CATALOG = get("/biz/x/food/stores/A/catalog");
    private static final Call STATIONS = get("/biz/x/food/stores/A/stations");
    private static final Call STATION = get("/biz/x/food/stores/A/stations/ST1");
    private static final Call RESTRICTIONS = get("/biz/x/food/stores/A/sales-restrictions");
    private static final Call POLICY = post("/biz/x/food/store-policy/get", "{}");
    private static final Call POLICY_BY_PATH = get("/biz/x/food/stores/A/policy");
    private static final Call WAITING = post("/biz/x/food/session/waiting/list", "{}");
    private static final Call REJECT = post("/biz/x/food/session/reject", "{\"sessionNo\":\"S1\",\"version\":0}");
    private static final Call AUTHORIZE = post("/biz/x/food/session/authorize",
            "{\"checkNo\":\"C1\",\"sessionNo\":\"S1\",\"version\":0}");
    private static final Call OPEN = post("/biz/x/food/check/open", """
            {"tableNos":["T1"],"partySize":2,"payMode":"POSTPAY","tableVersions":[{"tableNo":"T1","version":0}],
             "sharingMode":"EXCLUSIVE","seats":[]}""");
    private static final Call PLACE = post("/biz/x/food/batch/place", """
            {"cartNo":"CART1","version":0,"quoteNo":"Q1","confirmationDigest":"%s","payMode":"POSTPAY"}"""
            .formatted("a".repeat(64)));
    private static final Call SERVE = post("/biz/x/food/tasks/TASK1:serve", "{\"version\":0,\"qty\":1}");
    private static final Call BATCH_FIRE = post("/biz/x/food/task/batch/fire",
            "{\"tasks\":[{\"taskNo\":\"T1\",\"version\":0},{\"taskNo\":\"T2\",\"version\":3}]}");
    private static final Call LOSS_REMAKE = post("/biz/x/food/task/loss-remake/create",
            "{\"taskNo\":\"T1\",\"version\":0,\"qty\":1,\"reason\":\"打翻了\"}");
    private static final Call REQUEST_RETURN = post("/biz/x/food/batches/B1/business-returns",
            "{\"batchVersion\":0,\"lines\":[{\"foodLineNo\":\"L1\",\"qty\":1}],\"reason\":\"太咸\"}");
    private static final Call APPROVE_RETURN = post("/biz/x/food/return/approve", "{\"returnNo\":\"R1\",\"version\":0}");
    private static final Call RETRY_REFUND = post("/biz/x/food/return/refund/retry", "{\"returnNo\":\"R1\"}");
    private static final Call CANCEL_RETURN = post("/biz/x/food/return/cancel",
            "{\"returnNo\":\"R1\",\"version\":0,\"reason\":\"点错\"}");
    private static final Call CHECKOUT = post("/biz/x/food/checks/checkout", "{\"checkNo\":\"C1\"}");
    private static final Call CANCEL_CHECKOUT = post("/biz/x/food/settlement/cancel",
            "{\"settlementNo\":\"SET1\",\"version\":0,\"reason\":\"加菜\"}");
    private static final Call QUOTE = post("/biz/x/food/check/quote", "{\"checkNo\":\"C1\"}");
    private static final Call BATCH_QUOTE = post("/biz/x/food/batch/settlement/quote", "{\"batchNo\":\"B1\",\"version\":0}");
    private static final Call PRE_BILL = post("/biz/x/food/check/print", "{\"checkNo\":\"C1\"}");
    private static final Call SETTLEMENT = get("/biz/x/food/settlements/SET1");
    private static final Call SOLD_OUT = post("/biz/x/food/stores/A/sales-restrictions",
            "{\"skuNo\":\"SKU1\",\"mode\":\"SOLD_OUT\",\"reason\":\"卖完\"}");
    private static final Call CREATE_STATION = post("/biz/x/food/stores/A/stations",
            "{\"name\":\"热厨\",\"stationType\":\"HOT\"}");
    private static final Call ROUTES = get("/biz/x/food/stores/A/sku-routes/SKU1");
    private static final Call PUBLISH_POLICY = post("/biz/x/food/store-policy/create", """
            {"timezone":"Asia/Shanghai","cutoverMinute":240,"effectiveFrom":"2026-10-22T12:00:00Z",
             "payPolicy":"POSTPAY","capabilities":[],"version":7}""");

    private static final Call CANCEL_CHECK = post("/biz/x/food/check/cancel",
            "{\"checkNo\":\"C1\",\"version\":0,\"reason\":\"客人走了\"}");
    private static final List<Call> REGROUP = List.of(
            post("/biz/x/food/check/merge", """
                    {"source":{"checkNo":"C2","version":1},"target":{"checkNo":"C1","version":2},"reason":"拼桌"}"""),
            post("/biz/x/food/check/line/split", """
                    {"source":{"checkNo":"C1","version":2},"target":{"checkNo":"C2","version":1},"reason":"分开付",
                    "items":[{"foodLineNo":"L1","qty":1}]}"""));
    private static final Call ONE_TABLE = post("/biz/x/food/table/occupancy/list", "{\"tableNo\":\"T1\"}");
    private static final Call ALL_TABLES = post("/biz/x/food/table/occupancy/list", "{}");
    private static final Call DAY_REPORT = post("/biz/x/food/business-day/report/get", DAY);
    private static final List<Call> CLOSE_DAY = List.of(
            post("/biz/x/food/business-day/open", "{\"businessDate\":\"2026-12-22\"}"),
            post("/biz/x/food/business-day/close/preview", DAY),
            post("/biz/x/food/business-day/close/confirm",
                    "{\"closeNo\":\"CL1\",\"snapshotHash\":\"%s\"}".formatted("a".repeat(64))));
    private static final Call ADJUST_CLOSE = post("/biz/x/food/business-day/close/adjust", """
            {"originalCloseNo":"CL1","currentDayNo":"D2","coreReference":"R1","reason":"补记","approverNo":"SF2"}""");

    private static final Call ADJUSTMENTS =
            post("/biz/x/food/business-day/close-adjustment/list", "{\"closeNo\":\"CL1\"}");
    private static final Call APPROVERS = post("/biz/x/food/business-day/close-approver/list", "{}");

    private static final List<Call> CARRY = List.of(
            post("/biz/x/food/business-day/carry/create", """
                    {"closeNo":"CL1","exceptionNo":"X1","version":0,"ownerNo":"SF2","nextDayNo":"D2","reason":"等回执"}"""),
            post("/biz/x/food/business-day/carry/approve", "{\"closeNo\":\"CL1\",\"exceptionNo\":\"X1\",\"version\":1}"));

    private static final Call OPEN_CARRIES = post("/biz/x/food/business-day/carry/list", "{}");
    private static final Call CHECK_CARRY = post("/biz/x/food/business-day/carry/check", "{\"exceptionNo\":\"X1\"}");

    private static final Call CARRY_OWNERS = post("/biz/x/food/business-day/carry-owner/list", "{}");

    private static final Call EXCEPTIONS = post("/biz/x/food/order-exception/list", "{}");
    private static final Call HANDLE_EXCEPTION = post("/biz/x/food/order-exception/resolve",
            "{\"exceptionNo\":\"F1\",\"version\":0,\"action\":\"RETRY\"}");

    private static final List<Call> OPENED_READS =
            List.of(CATALOG, STATIONS, STATION, RESTRICTIONS, POLICY, POLICY_BY_PATH);

    private final WebApplicationContextRunner runner = new WebApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration.class,
                    FoodWebAutoConfiguration.class))
            .withUserConfiguration(Host.class)
            .withPropertyValues("shop.food.enabled=true", "spring.profiles.active=api");

    @Test
    @DisplayName("服务员：开台、点菜、上菜、入桌、申请退菜、发起结账、打预结单都行；批准退菜、改菜单与门店设定不行")
    void waiter() {
        verify("FNB_WAITER", OPENED_READS, OK);
        verify("FNB_WAITER", List.of(OPEN, PLACE, SERVE, BATCH_FIRE, WAITING, AUTHORIZE, REJECT, REQUEST_RETURN, CHECKOUT, QUOTE,
                BATCH_QUOTE, CANCEL_CHECKOUT, SETTLEMENT, PRE_BILL), OK);
        verify("FNB_WAITER", List.of(APPROVE_RETURN, RETRY_REFUND, CANCEL_RETURN), NO_PERMISSION);
        verify("FNB_WAITER", List.of(SOLD_OUT, CREATE_STATION, ROUTES, PUBLISH_POLICY), NO_PERMISSION);
        // 先付的钱服务员能收刷卡与扫码；现金登记要另一个权限，不给
        assertThat(seeded("FNB_WAITER")).contains(BizPerms.PAY_COLLECT)
                .doesNotContain(BizPerms.CASH_RECEIVE, BizPerms.PRINT_READ, BizPerms.PRINT_REPRINT,
                        BizPerms.PRINT_RESOLVE, BizPerms.PRINT_DEVICE, BizPerms.INVOICE_READ, BizPerms.INVOICE_ISSUE,
                        BizPerms.INVOICE_VOID, BizPerms.PAY_ORDER_VIEW, BizPerms.PAY_REFUND,
                        BizPerms.PAY_OFFLINE_MANAGE);
    }

    @Test
    @DisplayName("收银员：看单看菜单、先付店开单、结账、打预结单都行；批准退菜、改菜单与门店设定不行")
    void cashier() {
        verify("FNB_CASHIER", OPENED_READS, OK);
        verify("FNB_CASHIER", List.of(OPEN, PLACE, CHECKOUT, CANCEL_CHECKOUT, QUOTE, BATCH_QUOTE, WAITING,
                PRE_BILL), OK);
        verify("FNB_CASHIER", List.of(APPROVE_RETURN, RETRY_REFUND, CANCEL_RETURN), NO_PERMISSION);
        verify(BizPerms.ORDER_VIEW, List.of(BATCH_FIRE), NO_PERMISSION);
        verify(BizPerms.VERIFY, List.of(CANCEL_CHECKOUT), NO_PERMISSION);
        verify("FNB_CASHIER", List.of(SOLD_OUT, CREATE_STATION, PUBLISH_POLICY), NO_PERMISSION);
        // 收款端点在支付模块，按权限码判断；这里核对收银员带齐了
        assertThat(seeded("FNB_CASHIER")).contains(BizPerms.PAY_COLLECT, BizPerms.CASH_RECEIVE, BizPerms.POS_SHIFT_OWN,
                BizPerms.PRINT_READ, BizPerms.PRINT_REPRINT, BizPerms.INVOICE_READ, BizPerms.INVOICE_ISSUE,
                BizPerms.PAY_ORDER_VIEW).doesNotContain(BizPerms.PRINT_RESOLVE, BizPerms.PRINT_DEVICE,
                BizPerms.INVOICE_VOID, BizPerms.PAY_REFUND, BizPerms.PAY_OFFLINE_MANAGE);
    }

    @Test
    @DisplayName("店长：服务员与收银员能做的都行，另加退菜审核、作废未收、门店设定、日结、全店用桌记录、改菜单与标停售；更正账不行")
    void manager() {
        verify("FNB_MANAGER", OPENED_READS, OK);
        verify("FNB_MANAGER", List.of(OPEN, PLACE, SERVE, BATCH_FIRE, WAITING, AUTHORIZE, REJECT, REQUEST_RETURN, CHECKOUT, QUOTE,
                BATCH_QUOTE, CANCEL_CHECKOUT, SETTLEMENT, PRE_BILL), OK);
        verify("FNB_MANAGER", List.of(APPROVE_RETURN, RETRY_REFUND, CANCEL_RETURN, CANCEL_CHECK, PUBLISH_POLICY,
                ONE_TABLE, ALL_TABLES, SOLD_OUT, CREATE_STATION, ROUTES), OK);
        verify("FNB_MANAGER", List.of(DAY_REPORT), REACHED);
        verify("FNB_MANAGER", CLOSE_DAY, REACHED);
        verify("FNB_MANAGER", List.of(ADJUST_CLOSE, APPROVERS), NO_PERMISSION);
        verify("FNB_MANAGER", List.of(ADJUSTMENTS), REACHED);
        verify("FNB_MANAGER", CARRY, REACHED);
        verify("FNB_MANAGER", List.of(CARRY_OWNERS), OK);
        assertThat(seeded("FNB_MANAGER")).containsAll(seeded("FNB_WAITER")).containsAll(seeded("FNB_CASHIER"))
                .contains(BizPerms.ORDER_REPRICE, BizPerms.POS_SHIFT_OTHERS, BizPerms.STOCK, BizPerms.PRINT_RESOLVE,
                        BizPerms.PRINT_DEVICE, BizPerms.INVOICE_VOID, BizPerms.PAY_REFUND, BizPerms.PAY_OFFLINE_MANAGE)
                .doesNotContain(BizPerms.FINANCE, BizPerms.CASH_REFUND, BizPerms.EXTERNAL_REFUND);
    }

    @Test
    @DisplayName("并台、拆单只有老板与店长行；收银员、服务员连服务都到不了，桌台与账单不会变")
    void onlyTheManagerMergesAndSplits() {
        verify("OWNER", REGROUP, OK);
        verify("FNB_MANAGER", REGROUP, OK);
        for (String actor : List.of("FNB_CASHIER", "FNB_WAITER", BizPerms.VERIFY)) {
            verify(actor, REGROUP, NO_PERMISSION, context -> verifyNoInteractions(context.getBean(CheckRegroupService.class)));
        }
    }

    @Test
    @DisplayName("订单异常：三个角色都看得到是哪一桌，处理只有店长行")
    void onlyTheManagerHandlesOrderExceptions() {
        for (String actor : List.of("FNB_WAITER", "FNB_CASHIER")) {
            verify(actor, List.of(EXCEPTIONS), OK);
            verify(actor, List.of(HANDLE_EXCEPTION), NO_PERMISSION);
        }
        verify("FNB_MANAGER", List.of(EXCEPTIONS, HANDLE_EXCEPTION), OK);
        verify(BizPerms.VERIFY, List.of(HANDLE_EXCEPTION), NO_PERMISSION);
        verify(BizPerms.AFTERSALE, List.of(HANDLE_EXCEPTION), OK);
    }

    @Test
    @DisplayName("发票设置、跨税别开票只归老板：三个角色都没有；种子里的码都是商家角色拿得到的")
    void invoiceSetupStaysWithTheOwner() {
        for (String template : List.of("FNB_WAITER", "FNB_CASHIER", "FNB_MANAGER")) {
            assertThat(seeded(template)).as(template)
                    .doesNotContain(BizPerms.INVOICE_SETUP, BizPerms.INVOICE_TAX_OVERRIDE)
                    .isSubsetOf(BizPerms.assignableCodes());
        }
    }

    @Test
    @DisplayName("日结：财务或店长都能关、能结转；服务员、收银员能看报表不能关也不能结转；更正只给财务")
    void closingTheDay() {
        for (String closer : List.of(BizPerms.FINANCE, BizPerms.STORE)) {
            verify(closer, CLOSE_DAY, REACHED);
            verify(closer, CARRY, REACHED);
            verify(closer, List.of(CARRY_OWNERS), OK);
        }
        verify(BizPerms.STORE, List.of(ADJUST_CLOSE, APPROVERS), NO_PERMISSION);
        verify(BizPerms.FINANCE, List.of(ADJUST_CLOSE), REACHED);
        verify(BizPerms.FINANCE, List.of(APPROVERS), OK);
        for (String staff : List.of("FNB_WAITER", "FNB_CASHIER")) {
            verify(staff, List.of(DAY_REPORT), REACHED);
            verify(staff, CLOSE_DAY, NO_PERMISSION);
            verify(staff, List.of(ADJUST_CLOSE, APPROVERS), NO_PERMISSION);
            verify(staff, List.of(ADJUSTMENTS), REACHED);
            verify(staff, CARRY, NO_PERMISSION);
            verify(staff, List.of(CARRY_OWNERS), NO_PERMISSION);
        }
    }

    @Test
    @DisplayName("留下来还没办完的：看得到订单的人都能看、能再查；能关日结的看全店，其余只看自己负责的")
    void whoSeesWhatIsStillOpen() {
        for (String actor : List.of("FNB_WAITER", "FNB_CASHIER", BizPerms.ORDER_VIEW)) {
            verify(actor, List.of(CHECK_CARRY), REACHED);
            assertThat(seesAllCarries(actor)).as(actor).isFalse();
        }
        assertThat(seesAllCarries("FNB_MANAGER")).isTrue();
        verify(BizPerms.VERIFY, List.of(OPEN_CARRIES, CHECK_CARRY), NO_PERMISSION);
    }

    private boolean seesAllCarries(String actor) {
        var all = new java.util.concurrent.atomic.AtomicBoolean();
        runner.run(context -> {
            var token = context.getBean(MemoryTokenStore.class)
                    .issue(TokenStore.SessionData.of(LoginUser.merchant(actor, actor)));
            var body = MockMvcBuilders.webAppContextSetup(context).addFilters(context.getBean(FilterChainProxy.class))
                    .build().perform(request(OPEN_CARRIES.method(), OPEN_CARRIES.path())
                            .header("Authorization", "Bearer " + token).contentType(MediaType.APPLICATION_JSON)
                            .content(OPEN_CARRIES.body())).andReturn().getResponse().getContentAsString();
            var answer = JsonMapper.shared().readTree(body);
            assertThat(answer.get("code").asInt()).as(actor).isEqualTo(OK);
            all.set(answer.get("data").get("all").asBoolean());
        });
        return all.get();
    }

    @Test
    @DisplayName("用桌记录：店员只能查一张桌，不带桌号的全店记录只给店长")
    void wholeStoreTableHistoryIsForTheManager() {
        for (String staff : List.of("FNB_WAITER", "FNB_CASHIER", BizPerms.ORDER_VIEW)) {
            verify(staff, List.of(ONE_TABLE), OK);
            verify(staff, List.of(ALL_TABLES, post("/biz/x/food/table/occupancy/list", "{\"tableNo\":\"\"}")),
                    NO_PERMISSION);
        }
    }

    @Test
    @DisplayName("待入桌列表与拒绝：分页参数、会话号、版本与防重键按契约校验")
    void waitingContract() {
        verify("FNB_WAITER", List.of(
                post("/biz/x/food/session/waiting/list", "{\"page\":0}"),
                post("/biz/x/food/session/waiting/list", "{\"size\":101}"),
                post("/biz/x/food/session/reject", "{\"version\":0}"),
                post("/biz/x/food/session/reject", "{\"sessionNo\":\"S1\"}")), BAD_REQUEST);
    }

    @Test
    @DisplayName("一次叫起几道菜：空的、缺任务号或缺版本的按契约拒绝")
    void batchFireContract() {
        verify("FNB_WAITER", List.of(
                post("/biz/x/food/task/batch/fire", "{}"),
                post("/biz/x/food/task/batch/fire", "{\"tasks\":[]}"),
                post("/biz/x/food/task/batch/fire", "{\"tasks\":[{\"version\":0}]}"),
                post("/biz/x/food/task/batch/fire", "{\"tasks\":[{\"taskNo\":\"T1\"}]}")), BAD_REQUEST);
    }

    @Test
    @DisplayName("报损并重做：库存与售后两样都要有，店长有；缺任务号、版本、份数或原因的按契约拒绝")
    void lossRemakeNeedsStockAndAfterSale() {
        verify("FNB_MANAGER", List.of(LOSS_REMAKE), OK);
        for (String lacking : List.of(BizPerms.STOCK, BizPerms.AFTERSALE, "FNB_WAITER", "FNB_CASHIER"))
            verify(lacking, List.of(LOSS_REMAKE), NO_PERMISSION);
        verify("FNB_MANAGER", List.of(
                post("/biz/x/food/task/loss-remake/create", "{\"version\":0,\"qty\":1,\"reason\":\"x\"}"),
                post("/biz/x/food/task/loss-remake/create", "{\"taskNo\":\"T1\",\"qty\":1,\"reason\":\"x\"}"),
                post("/biz/x/food/task/loss-remake/create", "{\"taskNo\":\"T1\",\"version\":0,\"reason\":\"x\"}"),
                post("/biz/x/food/task/loss-remake/create", "{\"taskNo\":\"T1\",\"version\":0,\"qty\":1}")),
                BAD_REQUEST);
    }

    @Test
    @DisplayName("原来只凭商品、门店、售后权限能用的照旧；彼此不串")
    void originalPermissionsStillWork() {
        verify(BizPerms.GOODS, List.of(CATALOG, STATIONS, STATION, RESTRICTIONS, SOLD_OUT, CREATE_STATION, ROUTES), OK);
        verify(BizPerms.GOODS, List.of(POLICY, POLICY_BY_PATH, REQUEST_RETURN, WAITING), NO_PERMISSION);
        verify(BizPerms.STORE, List.of(POLICY, POLICY_BY_PATH, PUBLISH_POLICY), OK);
        verify(BizPerms.STORE, List.of(CATALOG, STATIONS, STATION, RESTRICTIONS), NO_PERMISSION);
        verify(BizPerms.AFTERSALE, List.of(REQUEST_RETURN, APPROVE_RETURN, RETRY_REFUND, CANCEL_RETURN), OK);
    }

    @Test
    @DisplayName("只能看单的人能看谁在等，不能放人也不能拒绝；与餐饮无关的权限什么都读不到")
    void viewerCannotDecide() {
        verify(BizPerms.ORDER_VIEW, List.of(WAITING), OK);
        verify(BizPerms.ORDER_VIEW, List.of(AUTHORIZE, REJECT, OPEN, REQUEST_RETURN), NO_PERMISSION);
        verify(BizPerms.REVIEW, OPENED_READS, NO_PERMISSION);
        verify(BizPerms.REVIEW, List.of(WAITING, REJECT, REQUEST_RETURN), NO_PERMISSION);
    }

    @Test
    @DisplayName("发起结账：能建单就行；桌边服务与收款要两样都有，只有一样不行")
    void checkoutNeedsOrderCreateOrTableServiceWithCollect() {
        verify(BizPerms.ORDER_CREATE, List.of(CHECKOUT, QUOTE, BATCH_QUOTE), OK);
        verify(BizPerms.PAY_COLLECT, List.of(CHECKOUT, QUOTE, BATCH_QUOTE), NO_PERMISSION);
        verify(BizPerms.VERIFY, List.of(CHECKOUT, QUOTE, BATCH_QUOTE), NO_PERMISSION);
        verify(BizPerms.ORDER_VIEW, List.of(CHECKOUT, QUOTE, BATCH_QUOTE), NO_PERMISSION);
    }

    private static Call discounted(String path, String target, String manual) {
        return post(path, "{" + target + ",\"manual\":" + manual + "}");
    }

    @Test
    @DisplayName("结账打折：能改价的直接打；店员要带店长授权单；试算不用授权；原因与折扣形状必须对")
    void manualDiscountNeedsRepriceOrAGrant() {
        String off = "{\"kind\":\"AMOUNT\",\"amountMinor\":500,\"reason\":\"等太久\"}";
        String check = "/biz/x/food/checks/checkout", batch = "/biz/x/food/batch/settlement/create";
        String table = "\"checkNo\":\"C1\"", takeaway = "\"batchNo\":\"B1\",\"version\":0", grant = ",\"grantNo\":\"G1\"";
        assertThat(seeded("FNB_CASHIER")).doesNotContain(BizPerms.ORDER_REPRICE);
        verify("FNB_CASHIER", List.of(discounted(check, table, off), discounted(batch, takeaway, off)), NO_PERMISSION);
        verify("FNB_CASHIER", List.of(discounted("/biz/x/food/check/quote", table, off),
                discounted("/biz/x/food/batch/settlement/quote", takeaway, off),
                discounted(check, table + grant, off), discounted(batch, takeaway + grant, off)), OK);
        verify("PRICER", List.of(discounted(check, table, off), discounted(batch, takeaway, off)), OK);
        verify("PRICER", List.of(discounted(check, table, "{\"kind\":\"AMOUNT\",\"amountMinor\":500}"),
                discounted(check, table, "{\"kind\":\"AMOUNT\",\"payableRateBp\":9000,\"reason\":\"熟客\"}"),
                discounted(check, table, "{\"kind\":\"PERCENT\",\"payableRateBp\":10000,\"reason\":\"熟客\"}")),
                BAD_REQUEST);
    }

    private static Call pickup(String batch, String extra) {
        return post("/biz/x/food/batch/verify-pickup",
                "{\"batchNo\":\"" + batch + "\",\"expectedVersion\":0,\"verifyCode\":\"123456\"" + extra + "}");
    }

    @Test
    @DisplayName("交外带：付清的服务员、收银员凭取餐码就能交；没收清的只有带售后权限的店长能放行")
    void handingOverTakeawayNeedsAfterSaleOnlyWhenUnpaid() {
        var paid = pickup("PAID", "");
        var due = pickup("DUE", "");
        var release = pickup("DUE", ",\"allowUnpaid\":true,\"reason\":\"熟客\"");
        for (String staff : List.of("FNB_WAITER", "FNB_CASHIER")) {
            assertThat(seeded(staff)).doesNotContain(BizPerms.AFTERSALE);
            verify(staff, List.of(paid), OK);
            verify(staff, List.of(due), ErrorCode.FOOD_PICKUP_UNPAID.code());
            verify(staff, List.of(release), ErrorCode.FORBIDDEN.code());
        }
        verify("FNB_MANAGER", List.of(paid, release), OK);
        verify("FNB_MANAGER", List.of(due), ErrorCode.FOOD_PICKUP_UNPAID.code());
        verify(BizPerms.ORDER_VIEW, List.of(paid), NO_PERMISSION);
    }

    /** {@code actor} 是 {@code OWNER}、模板码或单个权限码。 */
    private void verify(String actor, List<Call> calls, int expected) {
        verify(actor, calls, expected, context -> { });
    }

    private void verify(String actor, List<Call> calls, int expected, Consumer<ApplicationContext> after) {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            var mvc = MockMvcBuilders.webAppContextSetup(context)
                    .addFilters(context.getBean(FilterChainProxy.class)).build();
            var token = context.getBean(MemoryTokenStore.class)
                    .issue(TokenStore.SessionData.of(LoginUser.merchant(actor, actor)));
            for (var call : calls) {
                assertThat(code(mvc, call, token)).as("%s → %s %s", actor, call.method(), call.path())
                        .isEqualTo(expected);
            }
            after.accept(context);
        });
    }

    private static int code(MockMvc mvc, Call call, String token) throws Exception {
        var builder = request(call.method(), call.path()).header("Authorization", "Bearer " + token)
                .header("Idempotency-Key", "key");
        if (call.body() != null) builder.contentType(MediaType.APPLICATION_JSON).content(call.body());
        var response = mvc.perform(builder).andReturn().getResponse();
        assertThat(response.getStatus()).as("%s %s", call.method(), call.path()).isEqualTo(200);
        var body = response.getContentAsString();
        // 服务是替身，返回空值时没有响应体：到了服务就是放行
        return body.isEmpty() ? OK : JsonMapper.shared().readTree(body).get("code").asInt();
    }

    private static Set<String> seeded(String template) {
        try {
            return POINT.matcher(Files.readString(SEED)).results().filter(m -> m.group(1).equals(template))
                    .map(m -> m.group(2)).collect(Collectors.toSet());
        } catch (IOException missing) {
            throw new IllegalStateException(missing);
        }
    }

    private static Call get(String path) {
        return new Call(HttpMethod.GET, path, null);
    }

    private static Call post(String path, String body) {
        return new Call(HttpMethod.POST, path, body);
    }

    private record Call(HttpMethod method, String path, String body) {
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @EnableWebSecurity
    @EnableMethodSecurity
    static class Host {
        @Bean
        MemoryTokenStore tokens() {
            return new MemoryTokenStore(Duration.ofMinutes(5));
        }

        @Bean("perm")
        PermChecker perm(ObjectProvider<LivePermResolver> resolver) {
            return new PermChecker(resolver);
        }

        @Bean
        GlobalExceptionHandler errors() {
            return new GlobalExceptionHandler();
        }

        @Bean
        ApiResponseWrapper wrapper() {
            return new ApiResponseWrapper();
        }

        @Bean
        SecurityFilterChain chain(HttpSecurity http, MemoryTokenStore tokens) throws Exception {
            var context = new BizContextFilter((actor, requested) -> new BizContext("E", Set.of(), Set.of(),
                    Set.of("A"), "A", "OWNER".equals(actor), Map.of(),
                    Map.of("A", actor.startsWith("FNB_") ? seeded(actor) : actor.equals("PRICER")
                            ? Set.of(BizPerms.ORDER_CREATE, BizPerms.ORDER_REPRICE) : Set.of(actor))));
            return http.csrf(csrf -> csrf.disable()).authorizeHttpRequests(auth -> auth.anyRequest().authenticated())
                    .addFilterBefore(new MerchantTokenAuthFilter(tokens), UsernamePasswordAuthenticationFilter.class)
                    .addFilterAfter(context, MerchantTokenAuthFilter.class).build();
        }

        @Bean
        StoreDirectoryPort stores() {
            var stores = mock(StoreDirectoryPort.class);
            when(stores.cards(anyCollection())).thenReturn(Map.of("A", new StoreDirectoryPort.StoreCard("A", "A", "E",
                    "", "ACTIVE", true, "", "", null, null, 0, 0)));
            return stores;
        }

        @Bean
        StaffOperatorPort operators() {
            return (merchantNo, principal, staffSession) -> "MCH-" + principal;
        }

        @Bean
        StoreStaffPort storeStaff() {
            return (merchantNo, storeNo, permCode) -> List.of(new StoreStaffPort.StoreStaff("SF2", "陈店长"));
        }

        @Bean
        CatalogService catalog() {
            return mock(CatalogService.class);
        }

        @Bean
        StationService stations() {
            return mock(StationService.class);
        }

        @Bean
        SalesRestrictionService restrictions() {
            return mock(SalesRestrictionService.class);
        }

        @Bean
        StoreOperationService policies() {
            return mock(StoreOperationService.class);
        }

        @Bean
        DiningSessionService sessions() {
            return mock(DiningSessionService.class);
        }

        @Bean
        CheckRegroupService regroups() {
            return mock(CheckRegroupService.class);
        }

        @Bean
        CheckService checks() {
            return mock(CheckService.class);
        }

        @Bean
        DiningOrderService orders() {
            return mock(DiningOrderService.class);
        }

        @Bean
        KitchenTaskService kitchen() {
            return mock(KitchenTaskService.class);
        }

        /** 收款这一关照 {@code UnpaidPickupServiceImpl.gate} 的次序：没说要放行先回「没收清」，说了再看权限。 */
        @Bean
        DiningPickupVerificationService pickups() {
            return mock(DiningPickupVerificationService.class, call -> {
                if (!"verify".equals(call.getMethod().getName())) return null;
                VerifyPickupReq req = call.getArgument(4);
                if ("PAID".equals(call.getArgument(3))) return null;
                if (!Boolean.TRUE.equals(req.allowUnpaid())) throw BizException.of(ErrorCode.FOOD_PICKUP_UNPAID);
                if (!call.<Boolean>getArgument(6)) throw BizException.of(ErrorCode.FORBIDDEN);
                return null;
            });
        }

        @Bean
        FoodPrintService prints() {
            return mock(FoodPrintService.class);
        }

        @Bean
        BusinessReturnService returns() {
            return mock(BusinessReturnService.class);
        }

        @Bean
        BusinessReturnApprovalService approvals() {
            return mock(BusinessReturnApprovalService.class);
        }

        @Bean
        OrderExceptionService exceptions() {
            var exceptions = mock(OrderExceptionService.class);
            when(exceptions.list(any(), any(), any())).thenReturn(PageData.of(List.of(), 0, 1, 20));
            return exceptions;
        }

        @Bean
        BusinessCloseService closes() {
            // 控制器要在日结单上补姓名，空值会出错：替身一律回「没有这张」，回这个码就是放行了
            return mock(BusinessCloseService.class, call -> {
                if (call.getMethod().getDeclaringClass() == Object.class) return "closes";
                if ("openCarries".equals(call.getMethod().getName()))
                    return new CarryList(call.getArgument(3), List.of());
                throw BizException.of(ErrorCode.NOT_FOUND);
            });
        }

        @Bean
        TableService tables() {
            var tables = mock(TableService.class);
            when(tables.listOccupancies(any(), any(), any())).thenReturn(PageData.of(List.of(), 0, 1, 20));
            return tables;
        }

        @Bean
        DiningCheckoutService checkout() {
            return mock(DiningCheckoutService.class);
        }
    }
}
