package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ai.neargo.shop.auth.BizContextFilter;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.auth.TokenStore;
import ai.neargo.shop.auth.store.MemoryTokenStore;
import ai.neargo.shop.food.config.FoodWebAutoConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ContextConsumer;
import org.springframework.boot.test.context.assertj.AssertableWebApplicationContext;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.http.MediaType;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** 公休与特殊日期：查、改、照平常营业。门店取自会话，网址不带编号。 */
class FoodServiceCalendarApiTest {
    private static final String LIST = "/biz/x/food/calendar/list";
    private static final String UPDATE = "/biz/x/food/calendar/update";
    private static final String REMOVE = "/biz/x/food/calendar/remove";
    private static final String CLOSED =
            "{\"localDate\":\"2026-10-20\",\"mode\":\"CLOSED\",\"intervals\":[],\"version\":0}";
    private static final String DROP = "{\"localDate\":\"2026-10-20\",\"version\":1}";

    private final WebApplicationContextRunner runner = new WebApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(FoodWebAutoConfiguration.class))
            .withUserConfiguration(FoodPolicyApiTest.PolicyHost.class, FoodPolicyApiTest.PolicySecurity.class)
            .withPropertyValues("shop.food.enabled=true", "spring.profiles.active=api");

    @Test void listsUsualHoursTodayAndUpcomingDays() {
        runner.run(context -> call(context, "staff", null, LIST, null, "{}")
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.openHours").value("22:00-02:00"))
                .andExpect(jsonPath("$.data.today").value("2026-10-20"))
                .andExpect(jsonPath("$.data.days[0].localDate").value("2026-10-21"))
                .andExpect(jsonPath("$.data.days[0].mode").value("OPEN"))
                .andExpect(jsonPath("$.data.days[0].intervals[0]").value("22:00-23:00"))
                .andExpect(jsonPath("$.data.days[0].version").value(3)));
    }

    /** 待补证照的店在目录里查不到，照样能先设好；只是没有平常营业时间可显示。 */
    @Test void aStoreOutsideTheDirectoryStillLists() {
        runner.run(context -> {
            context.getBean(FoodPolicyApiTest.Calls.class).owner.set(null);
            call(context, "staff", null, LIST, null, "{}").andExpect(jsonPath("$.code").value(0))
                    .andExpect(jsonPath("$.data.openHours").isEmpty())
                    .andExpect(jsonPath("$.data.days.length()").value(1));
        });
    }

    @Test void savesAndRemovesWithOriginalIdentityAndResponseEnvelope() {
        runner.run(context -> {
            call(context, "staff", null, UPDATE, "calendar-original", CLOSED)
                    .andExpect(jsonPath("$.code").value(0)).andExpect(jsonPath("$.data.version").value(1));
            call(context, "staff", null, REMOVE, "calendar-original", DROP)
                    .andExpect(jsonPath("$.code").value(0)).andExpect(jsonPath("$.data.version").value(0));
        });
    }

    @Test void deniesForeignStoreHeaderAndInsufficientPermission() {
        runner.run(context -> {
            for (var each : new String[][] {{LIST, "{}"}, {UPDATE, CLOSED}, {REMOVE, DROP}}) {
                call(context, "staff", "OTHER", each[0], "calendar-original", each[1])
                        .andExpect(jsonPath("$.code").value(10403));
                call(context, "cashier", null, each[0], "calendar-original", each[1])
                        .andExpect(jsonPath("$.code").value(70006));
            }
        });
    }

    @Test void rejectsBadDateMissingKeyAndUnknownFields() {
        runner.run(context -> {
            call(context, "staff", null, UPDATE, "calendar-original", CLOSED.replace("2026-10-20", "bad-date"))
                    .andExpect(jsonPath("$.code").value(10400));
            call(context, "staff", null, UPDATE, null, CLOSED).andExpect(jsonPath("$.code").value(10400));
            call(context, "staff", null, REMOVE, null, DROP).andExpect(jsonPath("$.code").value(10400));
            for (var url : new String[] {UPDATE, REMOVE}) {
                call(context, "staff", null, url, "calendar-original",
                        (url.equals(UPDATE) ? CLOSED : DROP).replace("{", "{\"actorNo\":\"forged\","))
                        .andExpect(jsonPath("$.code").value(10400));
            }
            call(context, "staff", null, REMOVE, "calendar-original", "{\"localDate\":\"2026-10-20\",\"version\":0}")
                    .andExpect(jsonPath("$.code").value(10400));
        });
    }

    /** 旧网址没有调用方，已经拿掉。 */
    @Test void theNumberedUrlIsGone() {
        runner.run((ContextConsumer<AssertableWebApplicationContext>) context -> {
            var response = send(context, put("/biz/x/food/stores/A/calendar/2026-10-20"), "staff", null,
                    "calendar-original", CLOSED).andReturn().getResponse();
            assertThat(response.getContentAsString()).doesNotContain("SUCCEEDED");
        });
    }

    private static ResultActions call(AssertableWebApplicationContext context, String actor, String header, String url,
            String key, String body) throws Exception {
        return send(context, post(url), actor, header, key, body).andExpect(status().isOk());
    }

    private static ResultActions send(AssertableWebApplicationContext context, MockHttpServletRequestBuilder request,
            String actor, String header, String key, String body) throws Exception {
        String token = context.getBean(MemoryTokenStore.class)
                .issue(TokenStore.SessionData.of(LoginUser.merchant(actor, actor)));
        request.header("Authorization", "Bearer " + token).contentType(MediaType.APPLICATION_JSON).content(body);
        if (header != null) request.header(BizContextFilter.STORE_HEADER, header);
        if (key != null) request.header("Idempotency-Key", key);
        return MockMvcBuilders.webAppContextSetup(context).addFilters(context.getBean(FilterChainProxy.class)).build()
                .perform(request);
    }
}
