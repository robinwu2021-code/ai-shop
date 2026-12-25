package ai.neargo.shop.platform.port;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.observability.MdcTasks;
import ai.neargo.shop.platform.entity.SysAuditLog;
import ai.neargo.shop.platform.mapper.PlatformMappers.AuditLogMapper;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** 审计写入线程只有一条、长期复用：每条审计带自己那次请求的号，不留给下一条。 */
class AuditLogRequestIdTest {

    @AfterEach
    void clear() {
        MDC.clear();
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @ParameterizedTest(name = "提交线程等写完={0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("连续几条审计各带各的请求号，按提交顺序写；写失败的那条也不串给下一条")
    void eachAuditKeepsItsOwnRequestId(boolean wait) throws Exception {
        List<String> seen = new CopyOnWriteArrayList<>();
        AuditLogMapper mapper = mock(AuditLogMapper.class);
        when(mapper.insert(any(SysAuditLog.class))).thenAnswer(call -> {
            SysAuditLog row = call.getArgument(0);
            seen.add(row.getTarget() + "=" + MDC.get(MdcTasks.REQUEST_ID));
            if ("T2".equals(row.getTarget())) {
                throw new IllegalStateException("写入失败");
            }
            return 1;
        });
        AuditLogPortImpl audit = new AuditLogPortImpl(mapper, wait);

        commitWith(audit, "T1", "rid-1");
        commitWith(audit, "T2", "rid-2");
        commitWith(audit, "T3", null);
        commitWith(audit, "T4", "rid-4");
        audit.destroy();   // 等队列写完

        assertThat(seen).containsExactly("T1=rid-1", "T2=rid-2", "T3=null", "T4=rid-4");
    }

    private static void commitWith(AuditLogPortImpl audit, String target, String requestId) {
        MDC.clear();
        if (requestId != null) {
            MDC.put(MdcTasks.REQUEST_ID, requestId);
        }
        TransactionSynchronizationManager.initSynchronization();
        audit.record("REQUEST_ID_TEST", target, "x");
        var callbacks = TransactionSynchronizationManager.getSynchronizations();
        TransactionSynchronizationManager.clearSynchronization();
        callbacks.forEach(TransactionSynchronization::afterCommit);
    }
}
