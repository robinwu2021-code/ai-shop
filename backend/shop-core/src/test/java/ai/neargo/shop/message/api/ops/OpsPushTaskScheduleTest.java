package ai.neargo.shop.message.api.ops;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.common.GlobalExceptionHandler;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.message.entity.NotifyPushTask;
import ai.neargo.shop.message.notify.NotifyPushTaskService;
import ai.neargo.shop.spi.platform.AuditLogPort;
import java.time.LocalDateTime;
import java.util.List;
import java.util.TimeZone;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** 部署机 JVM 跑 UTC，运营按东八区选时间：到点判断拿存下的值与 {@code LocalDateTime.now()} 比，差一个时区就晚发 8 小时。 */
class OpsPushTaskScheduleTest {

    private final TimeZone original = TimeZone.getDefault();
    private final NotifyPushTaskService tasks = mock(NotifyPushTaskService.class);
    private final MockMvc mvc = MockMvcBuilders
            .standaloneSetup(new OpsPushTaskController(tasks, mock(AuditLogPort.class)))
            .setControllerAdvice(new GlobalExceptionHandler()).build();

    @BeforeEach
    void deployedLikeProduction() {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                LoginUser.merchant("ST-OPS", "运营"), null, List.of()));
        when(tasks.create(any(), any(), any(), any(), any(), any(), any())).thenReturn(task(null));
    }

    @AfterEach
    void restore() {
        TimeZone.setDefault(original);
        SecurityContextHolder.clearContext();
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({"2027-01-01T02:00:00.000Z", "2027-01-01T10:00:00+08:00", "2027-01-01T10:00", "2027-01-01T10:00:00"})
    @DisplayName("上午十点就是上午十点：带时区的按时刻，旧页面发来不带时区的按业务时区")
    void scheduledAtMeansTheMomentPicked(String raw) throws Exception {
        create(raw);

        var at = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(tasks).create(any(), any(), any(), any(), any(), at.capture(), any());
        assertThat(at.getValue()).isEqualTo(LocalDateTime.of(2027, 1, 1, 2, 0));
    }

    @Test
    @DisplayName("时间写错回「请求参数有误」，不建任务")
    void unreadableTimeIsABadRequest() throws Exception {
        create("明天上午").andExpect(jsonPath("$.code").value(10400));
        verify(tasks, never()).create(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("列表回的时间带时区，页面才不会按浏览器时区再解一次")
    void listedTimesCarryTheZone() throws Exception {
        when(tasks.list(null, 1, 20)).thenReturn(
                PageData.of(List.of(task(LocalDateTime.of(2027, 1, 1, 2, 0)), task(null)), 2, 1, 20));

        mvc.perform(get("/ops/push-tasks"))
                .andExpect(jsonPath("$.records[0].scheduledAt").value("2027-01-01T02:00:00Z"))
                .andExpect(jsonPath("$.records[1].scheduledAt").value(nullValue()));
    }

    private ResultActions create(String scheduledAt) throws Exception {
        return mvc.perform(post("/ops/push-tasks").contentType(MediaType.APPLICATION_JSON).content("""
                {"name":"n","audienceType":"ALL_APP_USER","title":"t","body":"b","scheduledAt":"%s"}
                """.formatted(scheduledAt)));
    }

    private static NotifyPushTask task(LocalDateTime scheduledAt) {
        var t = new NotifyPushTask();
        t.setTaskNo("NPT1");
        t.setName("n");
        t.setScheduledAt(scheduledAt);
        return t;
    }
}
