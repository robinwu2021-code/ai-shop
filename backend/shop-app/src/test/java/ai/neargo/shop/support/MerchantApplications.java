package ai.neargo.shop.support;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

/**
 * 测试建店脚手架的第一步：商家登录人提交入驻申请（TDD-商家端独立登录与员工帐号 W8）。
 *
 * <p>此前八十个测试类各抄一份「会员登录 → {@code POST /mp/merchant/apply}」。商家登录独立后会员不再能开店，
 * 那个端点也删了；这里走仍然存在的 {@code /biz/merchant/apply}，申请人就是之后登 B 端的那个人。
 * 令牌用 {@link TestLogin#merchantOwner} 取。
 */
public final class MerchantApplications {

    private MerchantApplications() {
    }

    /** 提交申请，返回申请单的响应体（{@code data.applyNo}）；提交不成功当场失败。 */
    public static String submit(MockMvc mvc, ObjectMapper json, String ownerToken, String applyJson) throws Exception {
        String body = trySubmit(mvc, ownerToken, applyJson);
        if (json.readTree(body).path("code").asInt(-1) != 0) {
            throw new AssertionError("提交入驻申请失败，响应：" + body);
        }
        return mine(mvc, ownerToken);
    }

    /** 提交申请，原样返回端点的响应体 —— 给断言错误码的用例。 */
    public static String trySubmit(MockMvc mvc, String ownerToken, String applyJson) throws Exception {
        return mvc.perform(post("/biz/merchant/apply").header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON).content(applyJson))
                .andReturn().getResponse().getContentAsString();
    }

    /** 本人最近一份申请单的响应体。 */
    public static String mine(MockMvc mvc, String ownerToken) throws Exception {
        return mvc.perform(get("/biz/merchant/apply").header("Authorization", "Bearer " + ownerToken))
                .andReturn().getResponse().getContentAsString();
    }
}
