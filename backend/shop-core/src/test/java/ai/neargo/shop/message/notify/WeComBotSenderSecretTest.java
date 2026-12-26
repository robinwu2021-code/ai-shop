package ai.neargo.shop.message.notify;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import ai.neargo.shop.message.entity.SysNotifyLog;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.ObjectMapper;

/** 群机器人地址自带密钥：发送失败时不能随异常文字进日志或 {@code sys_notify_log}。 */
class WeComBotSenderSecretTest {

    private static final String KEY = "fake-secret-for-test";

    @Test
    @DisplayName("★★★ 库里存着坏地址时，失败记录只留异常类型，不带地址和密钥")
    void malformedAddressNeverLeaks() {
        // 两种地址分别在 URI.create 与 HttpRequest 构造时抛错，异常文字都带整条地址；都到不了网络
        for (String bad : new String[]{"https://qyapi.weixin.qq.com/cgi-bin/webhook/send?key=" + KEY + " x",
                "qyapi.weixin.qq.com/send?key=" + KEY}) {
            Logger logger = (Logger) LoggerFactory.getLogger(WeComBotSender.class);
            ListAppender<ILoggingEvent> lines = new ListAppender<>();
            lines.start();
            logger.addAppender(lines);
            NotifyLogWriter writer = mock(NotifyLogWriter.class);
            try {
                assertThat(new WeComBotSender(new ObjectMapper(), writer, "")
                        .sendMarkdown(SysNotifyLog.BIZ_TEST, "**x**", bad)).isFalse();
            } finally {
                logger.detachAppender(lines);
            }
            ArgumentCaptor<String> error = ArgumentCaptor.forClass(String.class);
            verify(writer).write(eq(SysNotifyLog.WEBHOOK), eq(SysNotifyLog.BIZ_TEST), any(), any(), any(),
                    eq(SysNotifyLog.FAILED), error.capture(), any(), any(), eq("WECOM"));
            assertThat(error.getValue()).isEqualTo("IllegalArgumentException");
            assertThat(lines.list).isNotEmpty()
                    .allSatisfy(e -> assertThat(e.getFormattedMessage()).doesNotContain(KEY).doesNotContain("qyapi"));
        }
    }
}
