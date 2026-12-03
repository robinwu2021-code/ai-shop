package ai.neargo.shop.platform.mapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.platform.entity.SysBannedWord;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.OptimisticLockerInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** TDD-违禁词换到服务库：违禁词 Mapper 在服务库读写设计表 risk_banned_word。真跑 MyBatis-Plus 生成的 SQL（H2 MySQL 模式）。 */
class BannedWordTableTest {

    /** n_service.risk_banned_word 实库列（12-03 核对，与旧表 sys_banned_word 列相同） */
    private static String ddl(String table) {
        return "CREATE TABLE " + table + " (id BIGINT AUTO_INCREMENT PRIMARY KEY, tenant_no VARCHAR(32), word VARCHAR(64),"
                + " reason VARCHAR(128), enabled TINYINT, deleted TINYINT NOT NULL DEFAULT 0, version BIGINT NOT NULL DEFAULT 0,"
                + " created_at DATETIME, created_by VARCHAR(64), updated_at DATETIME, updated_by VARCHAR(64))";
    }

    private record Db(JdbcTemplate jdbc, PlatformMappers.BannedWordMapper words) { }

    private static Db db(String table) throws Exception {
        var source = new DriverManagerDataSource(
                "jdbc:h2:mem:bw_" + UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        var jdbc = new JdbcTemplate(source);
        jdbc.execute(ddl(table));
        var config = new MybatisConfiguration();
        config.setMapUnderscoreToCamelCase(true);
        config.addMapper(PlatformMappers.BannedWordMapper.class);
        var global = new GlobalConfig();
        global.setBanner(false);
        global.setDbConfig(new GlobalConfig.DbConfig());
        global.getDbConfig().setLogicDeleteField("deleted");
        var interceptor = new MybatisPlusInterceptor();
        interceptor.addInnerInterceptor(new BannedWordTable(table));
        interceptor.addInnerInterceptor(new PaginationInnerInterceptor());
        interceptor.addInnerInterceptor(new OptimisticLockerInnerInterceptor());   // 与生产链一致（实体带 @Version）
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setConfiguration(config);
        factory.setGlobalConfig(global);
        factory.setPlugins(interceptor);
        return new Db(jdbc, new SqlSessionTemplate(factory.getObject()).getMapper(PlatformMappers.BannedWordMapper.class));
    }

    private static SysBannedWord word(String text) {
        var w = new SysBannedWord();
        w.setWord(text);
        w.setReason("测试");
        w.setEnabled(true);
        w.setTenantNo("MAIN");
        w.setCreatedAt(LocalDateTime.now());
        w.setUpdatedAt(LocalDateTime.now());
        return w;
    }

    // 配成设计表：增、查、改、删都落在 risk_banned_word
    @Test
    void designTableCarriesInsertSelectUpdateAndDelete() throws Exception {
        var db = db("risk_banned_word");
        db.words().insert(word("违禁"));
        db.words().insert(word("假货"));
        assertThat(db.words().selectList(Wrappers.<SysBannedWord>lambdaQuery().eq(SysBannedWord::getEnabled, true)))
                .extracting(SysBannedWord::getWord).containsExactlyInAnyOrder("违禁", "假货");

        var first = db.words().selectOne(Wrappers.<SysBannedWord>lambdaQuery().eq(SysBannedWord::getWord, "违禁"));
        first.setEnabled(false);
        db.words().updateById(first);
        db.words().deleteById(db.words().selectOne(
                Wrappers.<SysBannedWord>lambdaQuery().eq(SysBannedWord::getWord, "假货")).getId());

        assertThat(db.jdbc().queryForList("SELECT word FROM risk_banned_word WHERE enabled=1 AND deleted=0", String.class))
                .isEmpty();
        assertThat(db.jdbc().queryForObject("SELECT COUNT(*) FROM risk_banned_word", Integer.class)).isEqualTo(2);
    }

    // 不配或配旧名：SQL 不动，照旧读写 sys_banned_word
    @Test
    void legacyNameLeavesTheSqlAlone() throws Exception {
        var db = db("sys_banned_word");
        db.words().insert(word("违禁"));
        assertThat(db.words().selectList(Wrappers.lambdaQuery())).extracting(SysBannedWord::getWord).containsExactly("违禁");
    }

    // 白名单以外的值拒绝启动
    @Test
    void unknownTableIsRejected() {
        for (String bad : List.of("", "risk_banned_word;drop", "SYS_BANNED")) {
            assertThatThrownBy(() -> new BannedWordTable(bad)).isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("shop.risk.banned-word-table");
        }
    }
}
