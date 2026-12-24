package ai.neargo.shop.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import ai.neargo.shop.common.config.ModuleDataSources;
import javax.sql.DataSource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.ObjectMapper;

/**
 * 老场景的真实收款：经 {@code /mp/order/{no}/pay} 向（假）near-pay 发起，顾客付完后由付款页回查
 * {@code /mp/order/{no}/pay-result} 转已支付 —— 与线上独立支付服务的链路一致，商户路由与业务服务不变。
 */
public final class CashReceiptFixture {
    private final JdbcTemplate jdbc;
    private final MockMvc mvc;
    private final ObjectMapper json;
    private final FakeNearPay nearPay;

    public CashReceiptFixture(WebApplicationContext context) {
        jdbc = new JdbcTemplate(context.getBean(ModuleDataSources.TRADE_DATA_SOURCE, DataSource.class));
        json = context.getBean(ObjectMapper.class);
        nearPay = context.getBean(FakeNearPay.class);
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    public void pay(String token, String parent) throws Exception {
        String response = mvc.perform(post("/mp/order/" + parent + "/pay")
                .header("Authorization", "Bearer " + token).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(response).path("code").asInt()).as(response).isZero();
        if ("PAID".equals(status(parent))) {
            return;
        }
        assertThat(nearPay.markPaid(parent)).as("near-pay 有待支付的收款").isNotNull();
        String result = mvc.perform(get("/mp/order/" + parent + "/pay-result")
                .header("Authorization", "Bearer " + token)).andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(result).path("code").asInt()).as(result).isZero();
        assertThat(status(parent)).isEqualTo("PAID");
    }

    private String status(String order) {
        return jdbc.queryForObject("select status from ord_pay_group where pay_group_no=?", String.class, order);
    }
}
