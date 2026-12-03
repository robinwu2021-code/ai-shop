package ai.neargo.shop.platform.mapper;

import com.baomidou.mybatisplus.core.toolkit.PluginUtils;
import com.baomidou.mybatisplus.extension.plugins.inner.InnerInterceptor;
import java.sql.Connection;
import java.util.List;
import java.util.regex.Pattern;
import org.apache.ibatis.executor.statement.StatementHandler;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 违禁词表按库选（TDD-违禁词换到服务库）：旧版全量库是 {@code sys_banned_word}，服务库 n_service 是设计表
 * {@code risk_banned_word}。两张表列完全相同，只差名字，所以只把 {@link PlatformMappers.BannedWordMapper} 的 SQL 换表名。
 * 配成 {@code sys_banned_word} 或不配时不改写。
 */
@Component("bannedWordTableInterceptor")
@ConditionalOnProperty(name = "shop.risk.banned-word-table")
public class BannedWordTable implements InnerInterceptor {
    static final String LEGACY = "sys_banned_word", DESIGN = "risk_banned_word";
    private static final String MAPPER = PlatformMappers.BannedWordMapper.class.getName() + ".";
    private static final Pattern NAME = Pattern.compile("(?i)\\bsys_banned_word\\b");

    private final boolean design;

    public BannedWordTable(@Value("${shop.risk.banned-word-table}") String table) {
        String name = table == null ? "" : table.trim();
        if (!List.of(LEGACY, DESIGN).contains(name)) {
            throw new IllegalStateException("shop.risk.banned-word-table=" + table + " 不认识：只能是 " + List.of(LEGACY, DESIGN));
        }
        this.design = DESIGN.equals(name);
    }

    @Override
    public void beforePrepare(StatementHandler handler, Connection connection, Integer transactionTimeout) {
        if (!design) {
            return;
        }
        var statement = PluginUtils.mpStatementHandler(handler);
        if (!statement.mappedStatement().getId().startsWith(MAPPER)) {
            return;
        }
        var bound = statement.mPBoundSql();
        bound.sql(NAME.matcher(bound.sql()).replaceAll(DESIGN));
    }
}
