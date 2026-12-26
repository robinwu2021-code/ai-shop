package ai.neargo.shop.message.api.ops;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

import ai.neargo.shop.common.GlobalExceptionHandler;
import ai.neargo.shop.message.MessageService;
import ai.neargo.shop.message.entity.SysNotifyLog;
import ai.neargo.shop.message.mapper.MessageMappers.NotifyLogMapper;
import ai.neargo.shop.message.notify.impl.NotifyLogServiceImpl;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.AbstractWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import java.time.LocalDateTime;
import java.util.List;
import java.util.TimeZone;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** 发送记录按业务日切、时间带时区，与同页的站内信一致；部署机 JVM 跑 UTC。 */
class OpsNotifyLogDayTest {

    private final TimeZone original = TimeZone.getDefault();
    private final NotifyLogMapper logs = mock(NotifyLogMapper.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new OpsNotifyLogController(
                    new NotifyLogServiceImpl(logs, null, null, null, null, null, null, null, null, null, false),
                    mock(MessageService.class), null, null, null, null, null))
            .setControllerAdvice(new GlobalExceptionHandler()).build();

    @BeforeEach
    void deployedLikeProduction() {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), SysNotifyLog.class);
        var row = new SysNotifyLog();
        row.setNotifyNo("N1");
        row.setCreatedAt(LocalDateTime.of(2026, 12, 25, 16, 30));
        when(logs.selectPage(any(), any())).thenReturn(new Page<SysNotifyLog>(1, 20, 1).setRecords(List.of(row)));
    }

    @AfterEach
    void restore() {
        TimeZone.setDefault(original);
    }

    @Test
    @DisplayName("★ 26 日指东八区的 26 日：25 日 16:00 到 26 日 16:00（UTC）")
    void daysAreBusinessDays() throws Exception {
        mvc.perform(get("/ops/notify-logs?from=2026-12-26&to=2026-12-26"))
                .andExpect(jsonPath("$.records[0].createdAt").value("2026-12-25T16:30:00Z"));

        AbstractWrapper<?, ?, ?> query = mockingDetails(logs).getInvocations().iterator().next().getArgument(1);
        assertThat(query.getSqlSegment()).contains("created_at");
        assertThat(query.getParamNameValuePairs().values()).containsExactlyInAnyOrder(
                LocalDateTime.of(2026, 12, 25, 16, 0), LocalDateTime.of(2026, 12, 26, 16, 0));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/ops/notify-logs?from=2026-13-01", "/ops/notify-logs?to=26/12/2026",
            "/ops/inapp-messages?from=2026-13-01", "/ops/inapp-messages?to=yesterday"})
    @DisplayName("日期填错回「请求参数有误」，不是系统错误")
    void unreadableDayIsABadRequest(String url) throws Exception {
        mvc.perform(get(url)).andExpect(jsonPath("$.code").value(10400));
    }

    @Test
    @DisplayName("日期留空等于没填")
    void blankDayMeansNoFilter() throws Exception {
        mvc.perform(get("/ops/notify-logs?from=&to=")).andExpect(jsonPath("$.records.length()").value(1));
    }
}
