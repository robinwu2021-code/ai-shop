package ai.neargo.secret.boot;

import com.baomidou.mybatisplus.core.handlers.MetaObjectHandler;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import org.apache.ibatis.reflection.MetaObject;

/**
 * 宿主没有（唯一的）{@link MetaObjectHandler} 时用的审计列填充：时间一律 UTC（见 DDL 注释），操作人记 {@code SYSTEM}，
 * 谁做的另记在密钥事件与访问日志里。
 */
final class SecretAuditFill implements MetaObjectHandler {

    private static final String OPERATOR = "SYSTEM";

    @Override
    public void insertFill(MetaObject metaObject) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        strictInsertFill(metaObject, "createdAt", LocalDateTime.class, now);
        strictInsertFill(metaObject, "updatedAt", LocalDateTime.class, now);
        strictInsertFill(metaObject, "createdBy", String.class, OPERATOR);
        strictInsertFill(metaObject, "updatedBy", String.class, OPERATOR);
        strictInsertFill(metaObject, "deleted", Integer.class, 0);
        strictInsertFill(metaObject, "version", Long.class, 0L);
    }

    @Override
    public void updateFill(MetaObject metaObject) {
        strictUpdateFill(metaObject, "updatedAt", LocalDateTime.class, LocalDateTime.now(ZoneOffset.UTC));
        strictUpdateFill(metaObject, "updatedBy", String.class, OPERATOR);
    }
}
