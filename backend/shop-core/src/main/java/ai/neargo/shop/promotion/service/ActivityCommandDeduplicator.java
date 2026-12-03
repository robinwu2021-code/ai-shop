package ai.neargo.shop.promotion.service;

import ai.neargo.shop.promotion.dto.ActivityActor;
import ai.neargo.shop.promotion.entity.PmtCommandDedup;
import ai.neargo.shop.promotion.mapper.PmtCommandDedupMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.Optional;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/** Command replay in the main database, scoped to actor and owner; joins the caller's main transaction. */
@Component
public class ActivityCommandDeduplicator extends CommandDedupSupport {
    private final PmtCommandDedupMapper commands;
    public ActivityCommandDeduplicator(PmtCommandDedupMapper commands, ObjectMapper json) {
        super(json);
        this.commands = commands;
    }

    @Transactional(transactionManager = "transactionManager", propagation = Propagation.MANDATORY)
    public <T> T execute(ActivityActor actor, String operation, String key, Object payload,
                         String resourceNo, Class<T> type, Supplier<T> action) {
        return run(actor, operation, key, payload, resourceNo, type, action);
    }

    /** Read an already committed reply before remote preflight; mutable owner facts cannot invalidate a retry. */
    public <T> Optional<T> replay(ActivityActor actor, String operation, String key, Object payload, Class<T> type) {
        return lookup(actor, operation, key, payload, type);
    }

    @Override int claim(PmtCommandDedup row) { return commands.claim(row); }
    @Override PmtCommandDedup lock(String tenant, String operation, String key) { return commands.lock(tenant, operation, key); }
    @Override int complete(long id, String tenant, String response) { return commands.complete(id, tenant, response); }
    @Override PmtCommandDedup find(String tenant, String operation, String key) {
        return commands.selectOne(Wrappers.<PmtCommandDedup>lambdaQuery().eq(PmtCommandDedup::getTenantNo, tenant)
                .eq(PmtCommandDedup::getOperationKind, operation).eq(PmtCommandDedup::getRequestKey, key));
    }
}
