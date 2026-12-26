package ai.neargo.shop.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import ai.neargo.shop.community.api.ops.OpsCommunityController;
import ai.neargo.shop.fulfillment.api.ops.OpsDispatchController;
import ai.neargo.shop.fulfillment.api.ops.OpsLogisticsController;
import ai.neargo.shop.message.api.ops.OpsNotifyController;
import ai.neargo.shop.message.api.ops.OpsNotifyLogController;
import ai.neargo.shop.message.api.ops.OpsPushTaskController;
import ai.neargo.shop.message.api.ops.OpsTicketController;
import ai.neargo.shop.platform.api.ops.OpsMerchantApplyController;
import ai.neargo.shop.platform.api.ops.OpsPlatformController;
import ai.neargo.shop.product.api.ops.OpsCategoryController;
import ai.neargo.shop.product.api.ops.OpsContentSlotController;
import ai.neargo.shop.product.api.ops.OpsGoodsController;
import ai.neargo.shop.product.api.ops.OpsReviewController;
import ai.neargo.shop.product.api.ops.OpsSkuController;
import ai.neargo.shop.promotion.api.ops.OpsGroupController;
import ai.neargo.shop.promotion.api.ops.OpsMarketingController;
import ai.neargo.shop.risk.api.ops.OpsRiskController;
import ai.neargo.shop.trade.api.ops.OpsAfterSaleController;
import ai.neargo.shop.trade.api.ops.OpsInvoiceRequestController;
import ai.neargo.shop.trade.api.ops.OpsQuoteController;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** 按库分页的运营列表：调用方要多大的页都行的话，一次请求就能把整张表读进内存。 */
class OpsPageSizeCapTest {

    static Stream<Arguments> pagedByTheDatabase() {
        return Stream.of(Arguments.of(OpsNotifyLogController.class, "/ops/notify-logs"),
                Arguments.of(OpsNotifyLogController.class, "/ops/inapp-messages"),
                Arguments.of(OpsPushTaskController.class, "/ops/push-tasks"),
                Arguments.of(OpsMerchantApplyController.class, null),
                Arguments.of(OpsPlatformController.class, "/ops/audit-log"),
                Arguments.of(OpsPlatformController.class, "/ops/merchant/apply/search"),
                Arguments.of(OpsGoodsController.class, null),
                Arguments.of(OpsSkuController.class, "/ops/skus"),
                Arguments.of(OpsRiskController.class, null),
                Arguments.of(OpsInvoiceRequestController.class, null));
    }

    @ParameterizedTest
    @MethodSource("pagedByTheDatabase")
    @DisplayName("★ 一页最多 100 条，小于 1 按 1 条；没超的原样传下去")
    void pageSizeIsCapped(Class<?> controller, String path) throws Exception {
        List<Method> lists = Arrays.stream(controller.getMethods()).filter(m -> path == null
                ? pageAt(m) >= 0 : pageAt(m) >= 0 && Arrays.asList(paths(m)).contains(path)).toList();
        assertThat(lists).as("%s %s", controller.getSimpleName(), path).isNotEmpty();
        for (Method list : lists) {
            assertThat(sizeSeenBelow(controller, list, 100_000)).as(list.getName()).isEqualTo(100);
            assertThat(sizeSeenBelow(controller, list, 37)).as(list.getName()).isEqualTo(37);
            assertThat(sizeSeenBelow(controller, list, 0)).as(list.getName()).isEqualTo(1);
            assertThat(sizeSeenBelow(controller, list, -1)).as(list.getName()).isEqualTo(1);
        }
    }

    static Stream<Arguments> cutInMemory() {
        return Stream.of(Arguments.of(OpsCommunityController.class, 200), Arguments.of(OpsDispatchController.class, 200),
                Arguments.of(OpsLogisticsController.class, 200), Arguments.of(OpsNotifyController.class, 200),
                Arguments.of(OpsTicketController.class, 200), Arguments.of(OpsContentSlotController.class, 200),
                Arguments.of(OpsReviewController.class, 200), Arguments.of(OpsGroupController.class, 200),
                Arguments.of(OpsMarketingController.class, 200), Arguments.of(OpsAfterSaleController.class, 200),
                Arguments.of(OpsQuoteController.class, 200), Arguments.of(OpsCategoryController.class, 1000));
    }

    @ParameterizedTest
    @MethodSource("cutInMemory")
    @DisplayName("★ 整表取出再切页的列表也有上限；类目树一次取齐，放到 1000")
    void inMemoryPageSizeIsCapped(Class<?> controller, int max) throws Exception {
        List<Method> lists = Arrays.stream(controller.getMethods())
                .filter(m -> pageAt(m) >= 0 && m.getReturnType() == PageData.class).toList();
        assertThat(lists).as(controller.getSimpleName()).isNotEmpty();
        for (Method list : lists) {
            assertThat(sizeReturned(controller, list, 100_000)).as(list.getName()).isEqualTo(max);
            assertThat(sizeReturned(controller, list, 37)).as(list.getName()).isEqualTo(37);
            assertThat(sizeReturned(controller, list, -1)).as(list.getName()).isEqualTo(1);
        }
    }

    private static long sizeReturned(Class<?> controller, Method list, int asked) throws Exception {
        var constructor = controller.getConstructors()[0];
        Object[] beans = Arrays.stream(constructor.getParameterTypes()).map(type -> (Object) mock(type)).toArray();
        return ((PageData<?>) list.invoke(constructor.newInstance(beans), arguments(list, asked))).size();
    }

    /** 最后两个参数是 page、size 的查询 */
    private static int pageAt(Method m) {
        var types = m.getParameterTypes();
        return types.length >= 2 && paths(m).length > 0 && number(types[types.length - 1])
                && number(types[types.length - 2]) ? types.length - 2 : -1;
    }

    private static String[] paths(Method m) {
        var get = m.getAnnotation(org.springframework.web.bind.annotation.GetMapping.class);
        return get == null ? new String[0] : get.value();
    }

    private static boolean number(Class<?> type) {
        return type == long.class || type == int.class;
    }

    /** 用替身装出控制器，看它往下传的最后一个数 */
    private static long sizeSeenBelow(Class<?> controller, Method list, int asked) throws Exception {
        var seen = new ArrayList<Long>();
        var constructor = controller.getConstructors()[0];
        Object[] beans = Arrays.stream(constructor.getParameterTypes()).map(type -> mock(type, call -> {
            Object[] args = call.getArguments();
            if (args.length >= 2) {
                Arrays.stream(args).filter(Number.class::isInstance).reduce((a, b) -> b)
                        .ifPresent(n -> seen.add(((Number) n).longValue()));
            }
            return call.getMethod().getReturnType() == PageData.class ? PageData.of(List.of(), 0, 1, 1)
                    : org.mockito.Answers.RETURNS_DEFAULTS.answer(call);
        })).toArray();
        list.invoke(constructor.newInstance(beans), arguments(list, asked));
        return seen.getLast();
    }

    private static Object[] arguments(Method list, int asked) {
        Object[] args = Arrays.stream(list.getParameterTypes()).map(t -> t == long.class ? (Object) 1L
                : t == int.class ? (Object) 1 : t == boolean.class ? (Object) false : null).toArray();
        args[args.length - 1] = list.getParameterTypes()[args.length - 1] == long.class ? (Object) (long) asked : asked;
        return args;
    }
}
