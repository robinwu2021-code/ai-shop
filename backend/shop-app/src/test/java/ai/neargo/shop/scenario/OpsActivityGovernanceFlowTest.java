package ai.neargo.shop.scenario;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.promotion.dto.ActivityVOs.ActivityDraft;
import ai.neargo.shop.promotion.entity.PmtActivity;
import ai.neargo.shop.promotion.service.ActivityService;
import ai.neargo.shop.store.entity.PrdGoods;
import ai.neargo.shop.store.mapper.GoodsMappers.GoodsMapper;
import ai.neargo.shop.support.TestLogin;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * 运营端「活动」页读的是新模型（TDD-旧活动接口下线）。
 *
 * <p>旧活动（{@code mkt_campaign}）的管理接口下线后，运营看商家活动、停商家活动只剩
 * {@code /ops/promotion/activities} 这一条路，页面要的门店、起止、商品范围都得在应答里。
 */
@SpringBootTest
@ActiveProfiles("test")
class OpsActivityGovernanceFlowTest {

    private static final long DAY = 86_400_000L;
    private static int seq = 8300;

    @Autowired private WebApplicationContext context;
    @Autowired private ObjectMapper json;
    @Autowired private ActivityService activityService;
    @Autowired private GoodsMapper goodsMapper;
    @Autowired @Qualifier("requestMappingHandlerMapping") private RequestMappingHandlerMapping mappings;

    private MockMvc mvc() {
        return MockMvcBuilders.webAppContextSetup(context)
                .apply(org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity())
                .build();
    }

    @Test
    @DisplayName("★★ 旧活动的管理接口一个不剩：/biz/campaign*、/ops/campaign*")
    void legacyCampaignEndpointsAreGone() {
        List<String> left = mappings.getHandlerMethods().keySet().stream()
                .flatMap(info -> info.getPatternValues().stream())
                .filter(path -> path.equals("/biz/campaign") || path.startsWith("/biz/campaign/")
                        || path.startsWith("/ops/campaign/") || path.equals("/ops/campaigns")
                        || path.startsWith("/ops/campaigns/"))
                .toList();
        assertThat(left).isEmpty();
    }

    @Test
    @DisplayName("★★ 活动列表带门店、起止、商品范围；停止要四个字以上的原因，停了就是已结束")
    void listCarriesScheduleAndGoodsScopeAndStopEndsTheActivity() throws Exception {
        String entity = "M-OPSGOV-" + (++seq);
        String goodsNo = goods(entity);
        long now = System.currentTimeMillis();
        long startAt = now - 1000;
        long endAt = now + DAY;
        String activityNo = activityService.save(entity, new ActivityDraft(null, "运营治理测试 " + seq, "CLEAR", null,
                PmtActivity.TRIGGER_GOODS, null, null,
                PmtActivity.BENEFIT_PRICE, 1L, null, null,
                PmtActivity.ONE_OFF, startAt, endAt, null,
                50, null, List.of(), List.of(goodsNo)), "OP").activityNo();
        activityService.setStatus(entity, activityNo, PmtActivity.RUNNING);

        String ops = TestLogin.admin(mvc(), json);
        JsonNode row = row(ops, entity, activityNo);
        assertThat(row.get("status").asString()).isEqualTo(PmtActivity.RUNNING);
        assertThat(row.get("triggerType").asString()).isEqualTo(PmtActivity.TRIGGER_GOODS);
        assertThat(row.get("benefitType").asString()).isEqualTo(PmtActivity.BENEFIT_PRICE);
        assertThat(row.get("startAt").asLong()).isEqualTo(startAt);
        assertThat(row.get("endAt").asLong()).isEqualTo(endAt);
        assertThat(row.get("goodsCount").asInt()).isEqualTo(1);
        assertThat(row.get("categoryCount").asInt()).isZero();
        assertThat(row.get("storeNo").isNull()).as("没限定门店 = 全主体").isTrue();

        assertThat(stop(ops, activityNo, "太短")).as("原因不足四个字").isEqualTo(10400);
        assertThat(row(ops, entity, activityNo).get("status").asString()).isEqualTo(PmtActivity.RUNNING);

        assertThat(stop(ops, activityNo, "门槛写成了零")).isZero();
        JsonNode stopped = row(ops, entity, activityNo);
        assertThat(stopped.get("status").asString()).isEqualTo(PmtActivity.ENDED);
        assertThat(stopped.get("endedReason").asString()).isEqualTo(PmtActivity.ENDED_MANUAL);
        assertThat(stopped.get("goodsCount").asInt()).as("停了之后商品范围还看得见").isEqualTo(1);

        assertThat(stop(ops, activityNo, "再停一次试试")).as("已结束的不能再停").isNotZero();
    }

    private JsonNode row(String ops, String entity, String activityNo) throws Exception {
        String body = mvc().perform(get("/ops/promotion/activities").param("entityNo", entity)
                        .header("Authorization", "Bearer " + ops))
                .andReturn().getResponse().getContentAsString();
        JsonNode root = json.readTree(body);
        assertThat(root.get("code").asInt()).isZero();
        for (JsonNode row : root.get("data")) {
            if (activityNo.equals(row.get("activityNo").asString())) {
                return row;
            }
        }
        throw new AssertionError("活动不在运营列表里：" + activityNo);
    }

    private int stop(String ops, String activityNo, String reason) throws Exception {
        String body = mvc().perform(post("/ops/promotion/activities/" + activityNo + "/stop")
                        .header("Authorization", "Bearer " + ops)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(java.util.Map.of("reason", reason))))
                .andReturn().getResponse().getContentAsString();
        return json.readTree(body).get("code").asInt();
    }

    private String goods(String entityNo) {
        PrdGoods g = new PrdGoods();
        g.setGoodsNo("G-OPSGOV-" + (++seq));
        g.setEntityNo(entityNo);
        g.setTitle("运营治理测试货 " + seq);
        g.setType("STANDARD");
        g.setOnSale(1);
        g.setAuditStatus("APPROVED");
        DataScopeContext.executeWithoutScope(() -> goodsMapper.insert(g));
        return g.getGoodsNo();
    }
}
