package ai.neargo.shop.beauty.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import ai.neargo.shop.beauty.service.impl.BeautyAudit.Action;
import ai.neargo.shop.spi.platform.AuditLogPort;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import tools.jackson.databind.json.JsonMapper;

/** 关键动作写进平台审计的样子（TDD-美业关键动作审计与金额权限）。 */
class BeautyAuditTest {
    private final AuditLogPort log = mock(AuditLogPort.class);

    private BeautyAudit audit(Map<String, Object> beans) {
        return new BeautyAudit(new StaticListableBeanFactory(beans).getBeanProvider(AuditLogPort.class),
                JsonMapper.builder().build());
    }

    @Test
    void recordsCodeReasonAndFactsWithoutEmptyValues() {
        audit(Map.of("log", log)).record(Action.WORK_ORDER_CANCEL, "E", "S", "W1", "不做了",
                BeautyAudit.facts("taskNo", "T1", "to", null));
        verify(log).record(eq("BEAUTY_WORK_ORDER_CANCEL"), eq("W1"), eq("撤單：不做了"), eq(true), isNull(),
                eq("{\"entityNo\":\"E\",\"storeNo\":\"S\",\"taskNo\":\"T1\"}"));
    }

    @Test
    void reasonIsOptional() {
        audit(Map.of("log", log)).record(Action.TASK_EXTEND, "E", "S", "W1", " ", Map.of());
        verify(log).record(eq("BEAUTY_TASK_EXTEND"), eq("W1"), eq("改預計結束時間"), eq(false), isNull(),
                eq("{\"entityNo\":\"E\",\"storeNo\":\"S\"}"));
    }

    /** 独立部署没有平台审计：不记，也不挡业务。 */
    @Test
    void nothingHappensWithoutThePlatformLog() {
        assertThatCode(() -> audit(Map.of()).record(Action.TASK_STOP, "E", "S", "W1", "r", Map.of()))
                .doesNotThrowAnyException();
    }

    /** 平台的动作码列宽 64。 */
    @Test
    void codesFitThePlatformColumn() {
        assertThat(Action.values()).allSatisfy(action -> assertThat(action.code()).startsWith("BEAUTY_")
                .hasSizeLessThanOrEqualTo(64));
    }
}
