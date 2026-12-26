package ai.neargo.shop.food.scenario;

import org.mockito.Mockito;
import org.mockito.ArgumentMatchers;
import ai.neargo.shop.food.dto.ListReservationsQuery;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ai.neargo.shop.common.PageData;
import ai.neargo.shop.food.config.FoodWebAutoConfiguration;
import ai.neargo.shop.food.dto.ReservationVO;
import ai.neargo.shop.food.service.ReservationService;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.web.context.WebApplicationContext;

class ReservationApiTest {
    final WebApplicationContextRunner runner=new WebApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(FoodWebAutoConfiguration.class))
            .withUserConfiguration(FoodPolicyApiTest.PolicyHost.class,CheckApiTest.Security.class)
            .withBean(ReservationService.class,() -> {
                var service=Mockito.mock(ReservationService.class);
                Mockito.when(service.listReservations(ArgumentMatchers.anyString(),
                        ArgumentMatchers.anyString(),ArgumentMatchers.any())).thenAnswer(call -> {
                    String entity=call.getArgument(0),store=call.getArgument(1);
                    ListReservationsQuery query=call.getArgument(2);
                    assertThat(entity).isEqualTo("E");assertThat(store).isEqualTo("A");
                    assertThat(query.from()).isEqualTo(Instant.parse("2026-10-21T12:00:00Z"));
                    return PageData.of(List.of(new ReservationVO("R1",2,query.from(),query.to(),"CONFIRMED",null,null,0L,"王","0912",query.to(),"靠窗")),1,1,20);
                });
                return service;
            }).withPropertyValues("shop.food.enabled=true","spring.profiles.active=api");
    @Test void queryUsesOriginalStorePermissionsAndTypedDates() {
        runner.run(c -> {
            var helper=new CheckApiTest();var mvc=helper.mvc(c);var auth=helper.auth(c,"staff");
            var request=get("/biz/x/food/stores/A/reservations").header("Authorization",auth)
                    .param("from","2026-10-21T12:00:00Z").param("to","2026-10-21T14:00:00Z");
            mvc.perform(request).andExpect(status().isOk()).andExpect(jsonPath("$.data.records[0].reservationNo").value("R1"))
                    .andExpect(jsonPath("$.data.records[0].contactRef").value("王"))
                    .andExpect(jsonPath("$.data.records[0].contactPhone").value("0912"))
                    .andExpect(jsonPath("$.data.records[0].note").value("靠窗"))
                    .andExpect(jsonPath("$.data.records[0].noShowFrom").exists());
            mvc.perform(get("/biz/x/food/stores/A/reservations").header("Authorization",auth)).andExpect(jsonPath("$.code").value(10400));
            mvc.perform(get("/biz/x/food/stores/A/reservations").header("Authorization",helper.auth(c,"denied"))
                    .param("from","2026-10-21T12:00:00Z").param("to","2026-10-21T14:00:00Z"))
                    .andExpect(jsonPath("$.code").value(70006));
            mvc.perform(get("/biz/x/food/stores/A/reservations").header("Authorization",auth).header("X-Store-No","B")
                    .param("from","2026-10-21T12:00:00Z").param("to","2026-10-21T14:00:00Z"))
                    .andExpect(jsonPath("$.code").value(10403));
        });
    }
    /** 电话：市话、分机、国际格式都收，不带也收；字母、不到 3 位数字、太长的回 10400 */
    @Test void phoneFormatIsCheckedAtTheEdge() {
        runner.run(c -> {
            var helper=new CheckApiTest();var mvc=helper.mvc(c);var auth=helper.auth(c,"staff");
            String body="{\"partySize\":2,\"startAt\":\"2026-12-30T12:00:00Z\",\"endAt\":\"2026-12-30T13:00:00Z\","
                    +"\"contactRef\":\"王\",\"tables\":[{\"tableNo\":\"T\",\"version\":0}]%s}";
            for(String phone:List.of("0912345678","+886 912-345-678","(02)2345-6789#12","")) mvc.perform(create(auth,
                    body.formatted(",\"contactPhone\":\""+phone+"\""))).andExpect(jsonPath("$.code").value(0));
            mvc.perform(create(auth,body.formatted(""))).andExpect(jsonPath("$.code").value(0));
            for(String phone:List.of("0912abc678","12","---","1".repeat(33))) mvc.perform(create(auth,
                    body.formatted(",\"contactPhone\":\""+phone+"\""))).andExpect(jsonPath("$.code").value(10400));
        });
    }
    /** 备注最多 200 字，空的也收（表示清掉） */
    @Test void noteLengthIsCheckedAtTheEdge() {
        runner.run(c -> {
            var helper=new CheckApiTest();var mvc=helper.mvc(c);var auth=helper.auth(c,"staff");
            String body="{\"partySize\":2,\"startAt\":\"2026-12-30T12:00:00Z\",\"endAt\":\"2026-12-30T13:00:00Z\","
                    +"\"contactRef\":\"王\",\"tables\":[{\"tableNo\":\"T\",\"version\":0}],\"note\":\"%s\"}";
            for(String note:List.of("","对花生过敏","字".repeat(200)))
                mvc.perform(create(auth,body.formatted(note))).andExpect(jsonPath("$.code").value(0));
            mvc.perform(create(auth,body.formatted("字".repeat(201)))).andExpect(jsonPath("$.code").value(10400));
        });
    }
    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder create(String auth,String body) {
        return org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/biz/x/food/stores/A/reservations")
                .header("Authorization",auth).header("Idempotency-Key","K1")
                .contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(body);
    }
    @Test void offAndOpsDoNotExposeReservations() {
        for(String setting:List.of("shop.food.migration.mode=off","spring.profiles.active=ops")) runner.withPropertyValues(setting)
                .run(c -> mvc404(c));
    }
    void mvc404(WebApplicationContext c) throws Exception {
        var helper=new CheckApiTest();helper.mvc(c).perform(get("/biz/x/food/stores/A/reservations")
                .header("Authorization",helper.auth(c,"staff"))).andExpect(status().isNotFound());
    }
}
