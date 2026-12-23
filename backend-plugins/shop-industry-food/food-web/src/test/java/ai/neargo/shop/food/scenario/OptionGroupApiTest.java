package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.auth.TokenStore;
import ai.neargo.shop.auth.store.MemoryTokenStore;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.food.dto.SetConfigStatusReq;
import ai.neargo.shop.food.config.FoodWebAutoConfiguration;
import ai.neargo.shop.food.dto.CreateOptionGroupReq;
import ai.neargo.shop.food.dto.ReplaceOptionGroupItemsReq;
import ai.neargo.shop.food.dto.OptionGroupMutationVO;
import ai.neargo.shop.food.dto.UpdateOptionGroupReq;
import ai.neargo.shop.food.dto.CreateOptionGroupResultVO;
import ai.neargo.shop.food.dto.ListOptionGroupsQuery;
import ai.neargo.shop.food.dto.OptionGroupConfigVO;
import ai.neargo.shop.food.dto.OptionGroupResultVO;
import ai.neargo.shop.food.service.OptionGroupService;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/** Verifies the original auth, ownership and response envelope before reaching configuration service. */
class OptionGroupApiTest {
    private static final String ROOT = "/biz/x/food/stores/A/option-groups";
    private static final String BODY = "{\"name\":\"糖度\",\"minQty\":0,\"maxQty\":1}";
    private final WebApplicationContextRunner runner = new WebApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(FoodWebAutoConfiguration.class))
            .withUserConfiguration(FoodPolicyApiTest.PolicyHost.class, DishApiTest.Security.class, Host.class)
            .withPropertyValues("shop.food.enabled=true", "spring.profiles.active=api");

    @Test void createsAndQueriesUsingTrustedStoreEntityActorAndGoodsPermission() {
        runner.run(c -> {
            var mvc = mvc(c); var auth = token(c, "staff");
            mvc.perform(post(ROOT).header("Authorization", auth).header("Idempotency-Key", "original")
                    .contentType(MediaType.APPLICATION_JSON).content(BODY))
                    .andExpect(jsonPath("$.code").value(0)).andExpect(jsonPath("$.data.configNo").value("OG"));
            mvc.perform(get(ROOT).header("Authorization", auth))
                    .andExpect(jsonPath("$.data.total").value(1))
                    .andExpect(jsonPath("$.data.records[0].kind").value("OPTION_GROUP"));
            mvc.perform(get(ROOT + "/OG").header("Authorization", auth))
                    .andExpect(jsonPath("$.data.config.data.name").value("糖度"));
            assertThat(c.getBean(Calls.class).count).hasValue(3);
        });
    }

    @Test void rejectsForgedFieldsMissingKeyAndInvalidAmountsWithoutCallingService() {
        runner.run(c -> {
            var mvc = mvc(c); var auth = token(c, "staff");
            for (String body : List.of(BODY.replace("\"name\"", "\"entityNo\":\"OTHER\",\"name\""),
                    BODY.replace("\"name\"", "\"price\":1,\"name\""), BODY.replace(":0", ":-1"),
                    BODY.replace(":1", ":0.0000001"), BODY.replace("糖度", " "))) {
                mvc.perform(post(ROOT).header("Authorization", auth).header("Idempotency-Key", "original")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                        .andExpect(jsonPath("$.code").value(10400));
            }
            mvc.perform(post(ROOT).header("Authorization", auth).contentType(MediaType.APPLICATION_JSON).content(BODY))
                    .andExpect(jsonPath("$.code").value(10400));
            assertThat(c.getBean(Calls.class).count).hasValue(0);
        });
    }

    @Test void rejectsStoreMismatchMissingPermissionAndUnknownOrDuplicateQueryFields() {
        runner.run(c -> {
            var mvc = mvc(c); var auth = token(c, "staff");
            for (String path : List.of(ROOT, ROOT + "/OG")) {
                mvc.perform(get(path).header("Authorization", token(c, "cashier")))
                        .andExpect(jsonPath("$.code").value(70006));
                mvc.perform(get(path.replace("/A/", "/B/")).header("Authorization", auth))
                        .andExpect(jsonPath("$.code").value(10403));
                mvc.perform(get(path).header("Authorization", auth).param("entityNo", "OTHER"))
                        .andExpect(jsonPath("$.code").value(10400));
            }
            mvc.perform(get(ROOT).header("Authorization", auth).param("page", "1", "2"))
                    .andExpect(jsonPath("$.code").value(10400));
            mvc.perform(get(ROOT).header("Authorization", auth).param("size", "101"))
                    .andExpect(jsonPath("$.code").value(10400));
            mvc.perform(post(ROOT).header("Authorization", token(c, "cashier"))
                    .header("Idempotency-Key", "original").contentType(MediaType.APPLICATION_JSON).content(BODY))
                    .andExpect(jsonPath("$.code").value(70006));
            assertThat(c.getBean(Calls.class).count).hasValue(0);
        });
    }

    @Test void replacesItemsWithTrustedCurrentStoreAndRejectsForgedNestedFields() {
        runner.run(c -> {
            var mvc = mvc(c); var auth = token(c, "staff");
            String body = "{\"version\":0,\"items\":[],\"goodsNos\":[],"
                    + "\"selectionRules\":{\"mutexSets\":[],\"requires\":[]}}";
            String path = "/biz/x/food/option-groups/OG/items";
            mvc.perform(put(path).header("Authorization", auth).header("Idempotency-Key", "original")
                    .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(jsonPath("$.data.configNo").value("OG"))
                    .andExpect(jsonPath("$.data.version").value(1));
            mvc.perform(put(path).header("Authorization", token(c, "cashier"))
                    .header("Idempotency-Key", "original").contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(jsonPath("$.code").value(70006));
            mvc.perform(put(path).header("Authorization", auth).header("Idempotency-Key", "original")
                    .contentType(MediaType.APPLICATION_JSON).content(body.replace("\"mutexSets\"", "\"price\":1,\"mutexSets\"")))
                    .andExpect(jsonPath("$.code").value(10400));
            assertThat(c.getBean(Calls.class).count).hasValue(1);
        });
    }

    @Test void updatesGroupByBodyNumberInTrustedCurrentStore() {
        runner.run(c -> {
            var mvc = mvc(c); var auth = token(c, "staff");
            String path = "/biz/x/food/option-group/update";
            String body = "{\"configNo\":\"OG\",\"version\":3,\"name\":\"甜度\",\"minQty\":0,\"maxQty\":2}";
            mvc.perform(post(path).header("Authorization", auth).header("Idempotency-Key", "original")
                    .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(jsonPath("$.data.configNo").value("OG"))
                    .andExpect(jsonPath("$.data.version").value(4));
            mvc.perform(post(path).header("Authorization", token(c, "cashier"))
                    .header("Idempotency-Key", "original").contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(jsonPath("$.code").value(70006));
            for (String bad : List.of(body.replace("\"version\":3,", ""), body.replace("\"OG\"", "\" \""),
                    body.replace("\"name\"", "\"entityNo\":\"OTHER\",\"name\""))) {
                mvc.perform(post(path).header("Authorization", auth).header("Idempotency-Key", "original")
                        .contentType(MediaType.APPLICATION_JSON).content(bad))
                        .andExpect(jsonPath("$.code").value(10400));
            }
            mvc.perform(post(path).header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                    .content(body)).andExpect(jsonPath("$.code").value(10400));
            assertThat(c.getBean(Calls.class).count).hasValue(1);
        });
    }

    @Test void disablesByBodyNumberInTrustedCurrentStore() {
        runner.run(c -> {
            var mvc = mvc(c); var auth = token(c, "staff");
            String path = "/biz/x/food/option-group/status/update";
            String body = "{\"configNo\":\"OG\",\"version\":0,\"status\":\"DISABLED\",\"reason\":\"停售\"}";
            mvc.perform(post(path).header("Authorization", auth).header("Idempotency-Key", "original")
                    .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(jsonPath("$.data.configNo").value("OG"));
            mvc.perform(post(path).header("Authorization", token(c, "cashier"))
                    .header("Idempotency-Key", "original").contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(jsonPath("$.code").value(70006));
            mvc.perform(post(path).header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                    .content(body)).andExpect(jsonPath("$.code").value(10400));
            for (String bad : List.of(body.replace("停售", " "), body.replace("\"version\":0,", ""),
                    body.replace("\"reason\"", "\"storeNo\":\"B\",\"reason\""))) {
                mvc.perform(post(path).header("Authorization", auth).header("Idempotency-Key", "original")
                        .contentType(MediaType.APPLICATION_JSON).content(bad))
                        .andExpect(jsonPath("$.code").value(10400));
            }
            assertThat(c.getBean(Calls.class).count).hasValue(1);
        });
    }

    private String token(WebApplicationContext c, String actor) {
        return "Bearer " + c.getBean(MemoryTokenStore.class)
                .issue(TokenStore.SessionData.of(LoginUser.merchant(actor, actor)));
    }
    private MockMvc mvc(WebApplicationContext c) {
        return MockMvcBuilders.webAppContextSetup(c).addFilters(c.getBean(FilterChainProxy.class)).build();
    }
    static class Calls { final AtomicInteger count = new AtomicInteger(); }
    @Configuration(proxyBeanMethods = false)
    static class Host {
        @Bean Calls optionGroupCalls() { return new Calls(); }
        @Bean OptionGroupService optionGroupService(Calls calls) {
            return new OptionGroupService() {
                @Override public OptionGroupMutationVO setStatusOptionGroup(String entity, String store, String actor,
                        SetConfigStatusReq req, String key) {
                    assertThat(actor).isEqualTo("staff"); assertThat(req.configNo()).isEqualTo("OG");
                    scope(entity, store);
                    return new OptionGroupMutationVO(req.configNo(), req.version() + 1);
                }
                private void scope(String entity, String store) {
                    assertThat(entity).isEqualTo("E"); assertThat(store).isEqualTo("A");
                    calls.count.incrementAndGet();
                }
                private OptionGroupConfigVO group() {
                    return new OptionGroupConfigVO("OG", "OPTION_GROUP", 0, "DRAFT",
                            new OptionGroupConfigVO.Data("糖度", BigDecimal.ZERO, BigDecimal.ONE, null,
                                    Map.of(), List.of()));
                }
                @Override public OptionGroupMutationVO replaceOptionGroupItems(String entity, String store,
                        String group, String actor, ReplaceOptionGroupItemsReq req, String key) {
                    scope(entity, store); assertThat(group).isEqualTo("OG");
                    assertThat(actor).isEqualTo("staff"); assertThat(key).isEqualTo("original");
                    return new OptionGroupMutationVO(group, req.version() + 1);
                }
                @Override public OptionGroupMutationVO updateOptionGroup(String entity, String store,
                        String actor, UpdateOptionGroupReq req, String key) {
                    scope(entity, store);
                    assertThat(actor).isEqualTo("staff"); assertThat(key).isEqualTo("original");
                    return new OptionGroupMutationVO(req.configNo(), req.version() + 1);
                }
                @Override public CreateOptionGroupResultVO createOptionGroup(String entity, String store,
                        String actor, CreateOptionGroupReq req, String key) {
                    scope(entity, store);
                    assertThat(actor).isEqualTo("staff"); assertThat(key).isEqualTo("original");
                    return new CreateOptionGroupResultVO("OG", 0, "DRAFT");
                }
                @Override public OptionGroupResultVO getOptionGroup(String entity, String store, String config) {
                    scope(entity, store); assertThat(config).isEqualTo("OG"); return new OptionGroupResultVO(group());
                }
                @Override public PageData<OptionGroupConfigVO> listOptionGroups(String entity, String store,
                        ListOptionGroupsQuery query) {
                    scope(entity, store); return PageData.of(List.of(group()), 1, 1, 20);
                }
            };
        }
    }
}
