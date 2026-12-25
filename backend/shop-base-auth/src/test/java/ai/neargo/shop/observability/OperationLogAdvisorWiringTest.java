package ai.neargo.shop.observability;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.DefaultTransactionStatus;

/** 独立服务只 {@code @Import} 切面、不扫描商城的包，也要写出这一行，而且在事务结束之后。 */
class OperationLogAdvisorWiringTest {

    @Test
    @DisplayName("只 @Import 切面：提交之后写一行 OK，带请求号")
    void worksWithoutTheMallHost() {
        var logger = (Logger) LoggerFactory.getLogger("operation");
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try (var context = new AnnotationConfigApplicationContext(StandaloneService.class);
             var ignored = MdcTasks.requestScope("req-1")) {
            context.getBean(Operations.class).apply();
            assertThat(StandaloneService.linesAtCommit).as("提交时还没写").isZero();
            assertThat(appender.list).singleElement().satisfies(e -> assertThat(e.getFormattedMessage())
                    .startsWith("op event=standalone.apply outcome=OK elapsedMs=").endsWith("rid=req-1 bizCode=null"));
        } finally {
            logger.detachAppender(appender);
            MDC.clear();
        }
    }

    @Configuration
    @EnableTransactionManagement
    @Import(OperationLogAdvisor.class)
    static class StandaloneService {
        static int linesAtCommit = -1;

        @Bean
        Operations operations() {
            return new Operations();
        }

        @Bean
        PlatformTransactionManager transactionManager() {
            return new AbstractPlatformTransactionManager() {
                @Override protected Object doGetTransaction() { return new Object(); }
                @Override protected void doBegin(Object transaction, TransactionDefinition definition) { }
                @Override protected void doCommit(DefaultTransactionStatus status) {
                    var root = (Logger) LoggerFactory.getLogger("operation");
                    var lines = (ListAppender<ILoggingEvent>) root.iteratorForAppenders().next();
                    linesAtCommit = lines.list.size();
                }
                @Override protected void doRollback(DefaultTransactionStatus status) { }
            };
        }
    }

    public static class Operations {
        @Transactional
        @OperationLog("standalone.apply")
        public void apply() {
        }
    }
}
