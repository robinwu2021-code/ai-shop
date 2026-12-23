package ai.neargo.shop.paybridge;

import ai.neargo.job.api.JobDeclaration;
import ai.neargo.job.api.JobHandler;
import ai.neargo.job.api.JobInvocation;
import ai.neargo.job.api.JobResult;
import ai.neargo.shop.trade.dto.EntitlementRecoveryWork.Kind;
import java.util.EnumMap;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.stereotype.Component;

/**
 * 按原号恢复没走完的权益操作，由任务系统触发。
 *
 * <p>扫到哪只记在内存里，重启后从头扫，不会漏也不会重复处理：做完的不再是在途状态，没做完的按原号重试结果一样，
 * 扫到底自动回到开头。记它只为了让一批卡住的单不挡住后面的。
 */
@Component
@ConditionalOnProperty(name="shop.job.enabled",havingValue="true")
public class EntitlementRecoveryJob implements JobHandler {
    private final EntitlementRecoveryService recovery;
    private final EnumMap<Kind,Long> cursors=new EnumMap<>(Kind.class);
    public EntitlementRecoveryJob(EntitlementRecoveryService recovery) {
        this.recovery=recovery;
    }
    @Override public String name() { return "entitlement-recovery"; }
    @Bean public JobDeclaration entitlementRecoveryDeclaration() {
        return new JobDeclaration(name(),"权益及储值在途恢复","按原号恢复，未知保留；不自动实收或超时释放",
                "shop-app","30 */2 * * * *",true,90,120,true,true);
    }
    @Override public synchronized JobResult run(JobInvocation invocation) {
        int scanned=0,completed=0,deferred=0,failed=0;
        for(Kind kind:Kind.values()) {
            var result=recovery.recover("MAIN",kind,cursors.getOrDefault(kind,0L),100);
            cursors.put(kind,result.nextId());
            scanned+=result.scanned(); completed+=result.completed(); deferred+=result.deferred(); failed+=result.failed();
        }
        String detail="扫描%d，完成%d，待查%d，失败%d".formatted(scanned,completed,deferred,failed);
        return failed>0?JobResult.failed(detail,"ENTITLEMENT_RECOVERY_PENDING"):JobResult.ok(detail);
    }
}
