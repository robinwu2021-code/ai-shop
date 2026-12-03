package ai.neargo.shop.platform.perm.mapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.platform.perm.entity.SysRoleMember;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** TDD-运营角色表名可配：角色成员 Mapper 在 n_base 上读写 sys_grant。真跑 MyBatis-Plus 生成的 SQL（H2 MySQL 模式）。 */
class RoleMemberTableTest {

    private static final String GRANT = """
            CREATE TABLE sys_grant (
              id BIGINT AUTO_INCREMENT PRIMARY KEY, end_code VARCHAR(8) NOT NULL, subject_no VARCHAR(32) NOT NULL,
              grant_type VARCHAR(16), role_code VARCHAR(32) NOT NULL, point_code VARCHAR(32), scope_no VARCHAR(32),
              status VARCHAR(10), granted_by VARCHAR(32), granted_at BIGINT, revoked_by VARCHAR(32), revoked_at DATETIME,
              tenant_no VARCHAR(32) NOT NULL, deleted TINYINT NOT NULL DEFAULT 0, version INT NOT NULL DEFAULT 0,
              created_at DATETIME DEFAULT CURRENT_TIMESTAMP, created_by VARCHAR(32),
              updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, updated_by VARCHAR(32))""";

    private record Db(JdbcTemplate jdbc, PermMappers.RoleMemberMapper members) { }

    private static Db db(String table, String ddl) throws Exception {
        var source = new DriverManagerDataSource(
                "jdbc:h2:mem:rm_" + UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        var jdbc = new JdbcTemplate(source);
        jdbc.execute(ddl);
        var config = new MybatisConfiguration();
        config.setMapUnderscoreToCamelCase(true);
        config.addMapper(PermMappers.RoleMemberMapper.class);
        var global = new GlobalConfig();
        global.setBanner(false);
        global.setDbConfig(new GlobalConfig.DbConfig());
        global.getDbConfig().setLogicDeleteField("deleted");
        var interceptor = new MybatisPlusInterceptor();
        interceptor.addInnerInterceptor(new RoleMemberTable(table));
        interceptor.addInnerInterceptor(new PaginationInnerInterceptor());
        var factory = new com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setConfiguration(config);
        factory.setGlobalConfig(global);
        factory.setPlugins(interceptor);
        var session = new SqlSessionTemplate(factory.getObject());
        return new Db(jdbc, session.getMapper(PermMappers.RoleMemberMapper.class));
    }

    private static SysRoleMember member(String staff, String role) {
        var m = new SysRoleMember();
        m.setEndCode("OPS");
        m.setSubjectNo(staff);
        m.setRoleCode(role);
        m.setGrantedBy("SF0");
        m.setGrantedAt(1L);
        return m;
    }

    // AC2：查询只读角色类授权；新增补 grant_type / status / tenant_no；撤销记 REVOKED 并不再可见
    @Test
    void designTableCarriesSelectCountPageInsertAndRevoke() throws Exception {
        var db = db("sys_grant", GRANT);
        db.jdbc().update("INSERT INTO sys_grant(end_code,subject_no,grant_type,role_code,status,tenant_no) "
                + "VALUES ('OPS','SF1','ROLE','ADMIN','ACTIVE','MAIN'),"
                + "('OPS','SF1','POINT','-','ACTIVE','MAIN'),"          // 直授功能点不是角色
                + "('OPS','SF2',NULL,'AUDITOR','ACTIVE','MAIN')");       // 旧行没写 grant_type 也算角色

        var all = db.members().selectList(Wrappers.<SysRoleMember>lambdaQuery()
                .eq(SysRoleMember::getEndCode, "OPS").orderByAsc(SysRoleMember::getId));
        assertThat(all).extracting(SysRoleMember::getRoleCode).containsExactly("ADMIN", "AUDITOR");
        assertThat(db.members().selectCount(Wrappers.<SysRoleMember>lambdaQuery()
                .eq(SysRoleMember::getSubjectNo, "SF1"))).isEqualTo(1);
        assertThat(db.members().selectPage(new Page<>(1, 10), Wrappers.lambdaQuery()).getTotal()).isEqualTo(2);

        db.members().insert(member("SF3", "OPERATOR"));
        Map<String, Object> added = db.jdbc().queryForMap(
                "SELECT grant_type, status, tenant_no FROM sys_grant WHERE subject_no='SF3'");
        assertThat(added).containsEntry("grant_type", "ROLE").containsEntry("status", "ACTIVE")
                .containsEntry("tenant_no", "MAIN");

        db.members().deleteById(all.get(0).getId());
        Map<String, Object> revoked = db.jdbc().queryForMap(
                "SELECT deleted, status, revoked_at FROM sys_grant WHERE id=?", all.get(0).getId());
        assertThat(((Number) revoked.get("deleted")).intValue()).isEqualTo(1);
        assertThat(revoked).containsEntry("status", "REVOKED");
        assertThat(revoked.get("revoked_at")).isNotNull();
        assertThat(db.members().selectList(Wrappers.lambdaQuery())).extracting(SysRoleMember::getSubjectNo)
                .containsExactlyInAnyOrder("SF2", "SF3");
    }

    // AC1：配成旧名时 SQL 不动，照旧读写 sys_role_member
    @Test
    void legacyNameLeavesTheSqlAlone() throws Exception {
        var db = db("sys_role_member", """
                CREATE TABLE sys_role_member (
                  id BIGINT AUTO_INCREMENT PRIMARY KEY, end_code VARCHAR(8), subject_no VARCHAR(32), role_code VARCHAR(32),
                  scope_no VARCHAR(32), granted_by VARCHAR(32), granted_at BIGINT, tenant_no VARCHAR(32),
                  deleted TINYINT NOT NULL DEFAULT 0, version INT DEFAULT 0, created_at DATETIME, created_by VARCHAR(32),
                  updated_at TIMESTAMP, updated_by VARCHAR(32))""");
        db.members().insert(member("SF1", "ADMIN"));
        assertThat(db.members().selectList(Wrappers.lambdaQuery())).extracting(SysRoleMember::getRoleCode)
                .containsExactly("ADMIN");
    }

    // AC3：白名单以外的值拒绝启动
    @Test
    void unknownTableIsRejected() {
        for (String bad : List.of("", "sys_grant;drop", "SYS_ROLE")) {
            assertThatThrownBy(() -> new RoleMemberTable(bad)).isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("shop.perm.role-member-table");
        }
    }
}
