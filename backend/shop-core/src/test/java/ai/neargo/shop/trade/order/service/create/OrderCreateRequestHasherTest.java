package ai.neargo.shop.trade.order.service.create;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.trade.service.OrderService.CreateOrderCommand;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;

/** 请求指纹认的是「同一个键、同一单」：加字段不能让换包前后的重试变成冲突。 */
class OrderCreateRequestHasherTest {
    private final OrderCreateRequestHasher hasher = new OrderCreateRequestHasher(JsonMapper.builder().build());

    private static CreateOrderCommand command(String priceDigest) {
        return new CreateOrderCommand(List.of(), "EXPRESS", null, "ADDR", null, null, null, null, "WECHAT", "MP", null, null,
                false, Map.of("S1", "CUT"), null, null, priceDigest);
    }

    /** 两个数按加 {@code priceDigest} 之前的十六个字段另外算的，不是抄这里的输出 */
    @Test
    void aRequestWithoutADigestHashesAsItDidBeforeTheFieldExisted() {
        assertThat(hasher.hash(command(null))).isEqualTo("8448c21ab2a47cc083680b9c879a722bd3c638ebebbcd1bc0e54122cf35c1ae6");
        assertThat(ReflectionTestUtils.<String>invokeMethod(ORDERS, "pointsRequestHash", "U1", command(null))).isEqualTo("de80c76913ebcafe748dab354443af56242e760f8f3cdd57cb479e95a0482600");
    }

    @Test
    void aDigestIsPartOfTheRequest() {
        assertThat(hasher.hash(command("a"))).isNotEqualTo(hasher.hash(command("b"))).isNotEqualTo(hasher.hash(command(null)));
    }

    private static final Class<?> ORDERS;

    static {
        try {
            ORDERS = Class.forName("ai.neargo.shop.trade.service.impl.OrderServiceImpl");
        } catch (ClassNotFoundException e) {
            throw new ExceptionInInitializerError(e);
        }
    }
}
