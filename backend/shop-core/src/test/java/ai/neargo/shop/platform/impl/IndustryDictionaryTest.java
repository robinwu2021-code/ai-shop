package ai.neargo.shop.platform.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.platform.dto.IndustryVO;
import ai.neargo.shop.platform.port.CommonOnboardingDictionary;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import java.lang.reflect.Proxy;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/** n_base 上运营端「行业」管理读写 sys_dict_item 的进件行业（旧表 sys_industry 在 n_base 没有）。H2 按 n_base 实库列建表。 */
class IndustryDictionaryTest {

    private static final ObjectMapper JSON = JsonMapper.builder().build();

    private record Db(JdbcTemplate jdbc, IndustryServiceImpl service) { }

    private static Db db() {
        var source = new DriverManagerDataSource(
                "jdbc:h2:mem:dict_" + UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        var jdbc = new JdbcTemplate(source);
        jdbc.execute("""
                CREATE TABLE sys_dict_item (
                  id BIGINT AUTO_INCREMENT PRIMARY KEY, tenant_no VARCHAR(32), dict_type VARCHAR(32), item_code VARCHAR(32),
                  parent_code VARCHAR(32), item_level VARCHAR(16), name VARCHAR(64), name_i18n VARCHAR(2000), market VARCHAR(8),
                  attrs VARCHAR(2000), sort_no INT, status VARCHAR(10), source VARCHAR(16), owner_entity_no VARCHAR(32),
                  review_status VARCHAR(10), reject_reason VARCHAR(255), remark VARCHAR(255),
                  deleted TINYINT NOT NULL DEFAULT 0, version INT NOT NULL DEFAULT 0)""");
        jdbc.update("""
                INSERT INTO sys_dict_item(tenant_no,dict_type,item_code,name,attrs,sort_no,status,source) VALUES
                ('MAIN','ONBOARD_INDUSTRY','RETAIL','零售',
                 '{"points_forced": 0, "alipay_micro_allowed": 0, "wechat_micro_allowed": 1, "keep": "me"}',2,'ENABLED','OFFICIAL'),
                ('MAIN','ONBOARD_INDUSTRY','CATERING','餐饮',
                 '{"points_forced": 0, "alipay_micro_allowed": 0, "wechat_micro_allowed": 0}',1,'ENABLED','OFFICIAL'),
                ('MAIN','ONBOARD_INDUSTRY','ONLINE','线上',
                 '{"points_forced": 0, "alipay_micro_allowed": 0, "wechat_micro_allowed": 0}',3,'DISABLED','OFFICIAL'),
                ('MAIN','LEGAL_FORM','INDIVIDUAL','个体户','{}',1,'ENABLED','OFFICIAL')""");
        MerchantQueryPort merchants = (MerchantQueryPort) Proxy.newProxyInstance(MerchantQueryPort.class.getClassLoader(),
                new Class<?>[] {MerchantQueryPort.class}, (proxy, method, args) ->
                        method.getName().equals("countByIndustry") ? 0L : null);
        var dictionary = new CommonOnboardingDictionary(source, JSON);
        return new Db(jdbc, new IndustryServiceImpl(null, merchants, Optional.of(dictionary)));
    }

    // 读：按 sort_no 排，只读进件行业；准入、启用从 attrs / status 来
    @Test
    void listsOnboardIndustriesFromTheDictionary() {
        var db = db();
        assertThat(db.service().list()).extracting(IndustryVO::industry).containsExactly("CATERING", "RETAIL", "ONLINE");
        assertThat(db.service().enabled()).extracting(IndustryVO::industry).containsExactly("CATERING", "RETAIL");
        assertThat(db.service().registered("RETAIL")).isTrue();
        assertThat(db.service().registered("INDIVIDUAL")).isFalse();
        assertThat(db.service().microAllowed("RETAIL", "WECHAT")).isTrue();
        assertThat(db.service().microAllowed("RETAIL", "ALIPAY")).isFalse();
        assertThat(db.service().microAllowed("ONLINE", "WECHAT")).isFalse();
    }

    // 写：改的字段落到 status / attrs / remark，attrs 里其他键保留，version 递增
    @Test
    void opsChangesWriteBackIntoTheDictionaryRow() throws Exception {
        var db = db();
        db.service().setMicroAllowed("RETAIL", "ALIPAY", true, "支付宝放开小微");
        db.service().setPointsForced("RETAIL", true);
        db.service().setEnabled("ONLINE", true);

        Map<String, Object> retail = db.jdbc().queryForMap(
                "SELECT attrs, remark, status, version FROM sys_dict_item WHERE item_code='RETAIL'");
        var attrs = JSON.readTree((String) retail.get("attrs"));
        assertThat(attrs.path("alipay_micro_allowed").asInt()).isEqualTo(1);
        assertThat(attrs.path("wechat_micro_allowed").asInt()).isEqualTo(1);
        assertThat(attrs.path("points_forced").asInt()).isEqualTo(1);
        assertThat(attrs.path("keep").asString()).isEqualTo("me");
        assertThat(retail).containsEntry("remark", "支付宝放开小微").containsEntry("status", "ENABLED");
        assertThat(((Number) retail.get("version")).intValue()).isEqualTo(2);
        assertThat(db.jdbc().queryForObject("SELECT status FROM sys_dict_item WHERE item_code='ONLINE'", String.class))
                .isEqualTo("ENABLED");
        assertThat(db.service().microAllowed("RETAIL", "ALIPAY")).isTrue();
    }

    // 读出之后被别人改过：报冲突，不覆盖
    @Test
    void staleVersionIsRejected() {
        var db = db();
        var dictionary = new CommonOnboardingDictionary(
                (javax.sql.DataSource) db.jdbc().getDataSource(), JSON);
        var stale = dictionary.industries().get(0);
        db.jdbc().update("UPDATE sys_dict_item SET version=version+1 WHERE id=?", stale.getId());
        stale.setEnabled(false);
        assertThatThrownBy(() -> dictionary.saveIndustry(stale)).isInstanceOf(BizException.class);
        assertThat(db.jdbc().queryForObject("SELECT status FROM sys_dict_item WHERE id=?", String.class, stale.getId()))
                .isEqualTo("ENABLED");
    }
}
