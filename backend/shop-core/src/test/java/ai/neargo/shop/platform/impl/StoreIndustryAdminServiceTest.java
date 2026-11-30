package ai.neargo.shop.platform.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.platform.StoreIndustryAdminService.Save;
import ai.neargo.shop.platform.StoreIndustryAdminService.View;
import ai.neargo.shop.platform.port.DictItemTable;
import tools.jackson.databind.ObjectMapper;
import jakarta.validation.Validation;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

/** TDD-基础能力库对齐 §2.2 1b 续二 K5：运营端维护子行业，写 {@code sys_dict_item}。 */
class StoreIndustryAdminServiceTest {

    final DriverManagerDataSource ds = DictItemTable.dataSource();
    final JdbcTemplate jdbc = new JdbcTemplate(ds);
    final ObjectMapper json = new ObjectMapper();
    final StoreIndustryAdminServiceImpl service = new StoreIndustryAdminServiceImpl(jdbc, json);
    final TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));

    StoreIndustryAdminServiceTest() throws Exception {
        DictItemTable.create(jdbc);
        DictItemTable.insert(jdbc, "MAIN", "RETAIL", null, "零售", "{\"zh-CN\":\"零售\",\"zh-TW\":\"零售\",\"en\":\"Retail\"}", 1, true);
    }

    Save command(String industry, String sub, boolean enabled, Long version) {
        return new Save(industry, sub, "便利店", "便利商店", "Convenience", 10, enabled, version, "维护");
    }

    BizException failure(Save command) {
        return (BizException) org.assertj.core.api.Assertions.catchThrowable(
                () -> tx.execute(s -> service.save("MAIN", "OPS1", command)));
    }

    @Test
    void createDisableAndRestoreSubIndustryWriteDictItemWithVersions() throws Exception {
        var created = tx.execute(s -> service.save("MAIN", "OPS1", command("RETAIL", "RETAIL_CVS", true, null)));
        assertThat(created).isEqualTo(new View("RETAIL", "RETAIL_CVS", "RETAIL",
                "便利店", "便利商店", "Convenience", 10, true, 0));

        var disabled = tx.execute(s -> service.save("MAIN", "OPS1", command("RETAIL", "RETAIL_CVS", false, 0L)));
        assertThat(disabled.enabled()).isFalse();
        assertThat(disabled.version()).isEqualTo(1);
        var restored = tx.execute(s -> service.save("MAIN", "OPS2", command("RETAIL", "RETAIL_CVS", true, 1L)));
        assertThat(restored.version()).isEqualTo(2);
        assertThat(restored.enabled()).isTrue();

        var row = jdbc.queryForMap("SELECT dict_type,item_level,parent_code,name,name_i18n,status,source,created_by,"
                + "updated_by FROM sys_dict_item WHERE item_code='RETAIL_CVS'");
        assertThat(row).containsEntry("dict_type", "BUSINESS_TYPE").containsEntry("item_level", "SUB")
                .containsEntry("parent_code", "RETAIL").containsEntry("name", "便利店")
                .containsEntry("status", "ENABLED").containsEntry("source", "OFFICIAL")
                .containsEntry("created_by", "OPS1").containsEntry("updated_by", "OPS2");
        assertThat(json.readValue(row.get("name_i18n").toString(), Map.class))
                .isEqualTo(Map.of("zh-CN", "便利店", "zh-TW", "便利商店", "en", "Convenience"));

        assertThat(service.list("MAIN")).extracting(v -> v.industryCode() + ":" + v.subIndustryCode() + ":" + v.businessTypeCode())
                .containsExactly("RETAIL::RETAIL", "RETAIL:RETAIL_CVS:RETAIL");
    }

    @Test
    void staleVersionDuplicateCodeAndMissingParentAreRejected() {
        tx.execute(s -> service.save("MAIN", "OPS1", command("RETAIL", "RETAIL_CVS", true, null)));
        tx.execute(s -> service.save("MAIN", "OPS1", command("RETAIL", "RETAIL_CVS", false, 0L)));

        assertThat(failure(command("RETAIL", "RETAIL_CVS", true, 0L)).errorCode()).isEqualTo(ErrorCode.CONFLICT);
        assertThat(failure(command("RETAIL", "RETAIL_CVS", true, null)).errorCode()).isEqualTo(ErrorCode.CONFLICT);
        // 编码在同一字典类型内唯一：子行业不能占用经营类型的编码
        assertThat(failure(command("RETAIL", "RETAIL", true, null)).errorCode()).isEqualTo(ErrorCode.CONFLICT);
        assertThat(failure(command("FOOD", "FOOD_CAFE", true, null)).errorCode()).isEqualTo(ErrorCode.NOT_FOUND);
        assertThat(service.list("OTHER")).isEmpty();
        assertThat(service.list("MAIN").get(1).enabled()).isFalse();
    }

    /** 顶层（经营类型）归商城维护：子行业码必填，由统一输入校验拦下 */
    @Test
    void topLevelRowsCannotBeSavedHere() {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            assertThat(factory.getValidator().validate(command("RETAIL", "", true, null)))
                    .extracting(v -> v.getPropertyPath().toString()).containsOnly("subIndustryCode");
            assertThat(factory.getValidator().validate(command("RETAIL", "RETAIL_CVS", true, null))).isEmpty();
        }
    }

    @Test
    void nativeChildUsesCanonicalParentCodeAfterCaseInsensitiveLookup() {
        Assumptions.assumeTrue(DictItemTable.NATIVE_URL != null, "MySQL case-insensitive business keys");
        var child = tx.execute(s -> service.save("MAIN", "OPS1", command("retail", "RETAIL_CVS", true, null)));
        assertThat(child.industryCode()).isEqualTo("RETAIL");
        assertThat(jdbc.queryForObject("SELECT parent_code FROM sys_dict_item WHERE item_code='RETAIL_CVS'", String.class))
                .isEqualTo("RETAIL");
    }

    /** 原在商户模块的同名测试里，与行业表无关、随类搬来：V655 只修菜单分配，不改权限 */
    @Test
    void nativeMenuMigrationPreservesAuthoritiesAndRepairsOnlyMenuAssignments() throws Exception {
        Assumptions.assumeTrue(DictItemTable.NATIVE_URL != null, "native MySQL menu migration");
        jdbc.execute("DROP TABLE IF EXISTS sys_function_point");
        jdbc.execute("DROP TABLE IF EXISTS sys_role_point");
        jdbc.execute("CREATE TABLE sys_function_point(point_code varchar(80) primary key,function_code varchar(80),name varchar(100),group_name varchar(100),href varchar(200),ui_perm_code varchar(100),perm_code varchar(100),backend_status varchar(32),ui_ready int,matrix_code varchar(32),point_type varchar(24),gated_by varchar(100),sort int,created_at datetime,updated_at datetime)");
        jdbc.execute("CREATE TABLE sys_role_point(role_code varchar(80),point_code varchar(80),end_code varchar(24),created_at datetime,updated_at datetime,UNIQUE(role_code,point_code,end_code))");
        for (String code : List.of("INDUSTRY", "SCOPE", "AUTHCODE")) {
            jdbc.update("INSERT INTO sys_function_point(point_code,perm_code) VALUES(?,?)", "OPS_SYSTEM__TAB_" + code, "system:param:read");
            jdbc.update("INSERT INTO sys_role_point(role_code,point_code,end_code) VALUES('TECH_OPS',?,'OPS')", "OPS_SYSTEM__TAB_" + code);
        }
        jdbc.update("INSERT INTO sys_function_point(point_code,perm_code) VALUES('READ_I','system:industry:read'),('READ_P','product:category:read')");
        jdbc.update("INSERT INTO sys_role_point(role_code,point_code,end_code) VALUES('COMMUNITY_OPS','READ_I','OPS'),('PRODUCT_OPS','READ_P','OPS')");
        var before = authorities();
        String migration = Files.readString(Path.of("../shop-app/src/main/resources/db/migration/V655__ops_store_industry_maintenance.sql")).replaceAll("(?m)^--.*$", "");
        for (int repeat = 0; repeat < 2; repeat++) {
            for (String part : migration.split(";")) if (!part.isBlank()) jdbc.execute(part);
            assertThat(authorities()).isEqualTo(before);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM sys_role_point WHERE role_code='TECH_OPS' AND point_code LIKE 'OPS_SYSTEM__TAB_%'", Integer.class)).isZero();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM sys_role_point WHERE role_code='COMMUNITY_OPS' AND point_code IN ('OPS_SYSTEM__TAB_INDUSTRY','OPS_SYSTEM__TAB_SCOPE')", Integer.class)).isEqualTo(2);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM sys_role_point WHERE role_code='PRODUCT_OPS' AND point_code='OPS_SYSTEM__TAB_AUTHCODE'", Integer.class)).isEqualTo(1);
        }
    }

    List<String> authorities() {
        return jdbc.queryForList("SELECT DISTINCT CONCAT(g.role_code,':',p.perm_code) FROM sys_role_point g JOIN sys_function_point p ON p.point_code=g.point_code WHERE g.role_code<>'SUPER_ADMIN' ORDER BY 1", String.class);
    }
}
