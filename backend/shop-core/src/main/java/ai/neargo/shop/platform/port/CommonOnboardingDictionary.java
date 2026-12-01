package ai.neargo.shop.platform.port;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.platform.entity.SysLegalForm;
import ai.neargo.shop.spi.dict.DictItem;
import ai.neargo.shop.spi.dict.DictType;
import ai.neargo.shop.spi.dict.DictionarySource;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 从基础能力库读取供未登录用户选择的官方进件字典。 */
@Component
@ConditionalOnProperty(name = CommonOnboardingDictionary.FLAG, havingValue = "true")
public class CommonOnboardingDictionary implements DictionarySource {
    static final String FLAG = "shop.master-data.common-dictionary-enabled";
    private static final String SELECT = """
            SELECT tenant_no, item_code, name, name_i18n, attrs, sort_no, status
            FROM sys_dict_item
            WHERE tenant_no='MAIN' AND source='OFFICIAL' AND owner_entity_no IS NULL AND deleted=0 AND dict_type=?
            ORDER BY sort_no, id
            """;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public CommonOnboardingDictionary(@Qualifier(ModuleDataSources.COMMON_DATA_SOURCE) DataSource source,
                                      ObjectMapper json) {
        this.jdbc = new JdbcTemplate(source);
        this.json = json;
    }

    @Override
    public DictType type() {
        return DictType.ONBOARD_INDUSTRY;
    }

    @Override
    public List<DictItem> items() {
        return jdbc.query(SELECT, (row, index) -> {
            JsonNode attrs = attributes(row);
            boolean micro = attrs.path("wechat_micro_allowed").asBoolean(false)
                    || attrs.path("alipay_micro_allowed").asBoolean(false);
            String names = row.getString("name_i18n");
            Map<String, String> localized = names == null ? Map.of() : json.readValue(names, new TypeReference<>() {});
            return new DictItem(row.getString("tenant_no"), type(), row.getString("item_code"), null, null,
                    row.getString("name"), localized, row.getInt("sort_no"), "ENABLED".equals(row.getString("status")),
                    Map.of(DictItem.ATTR_MICRO_ALLOWED, micro));
        }, type().name());
    }

    public List<SysLegalForm> subjects() {
        return jdbc.query(SELECT, (row, index) -> {
            var subject = new SysLegalForm();
            var attrs = attributes(row);
            subject.setLegalForm(row.getString("item_code"));
            subject.setName(row.getString("name"));
            subject.setEnabled("ENABLED".equals(row.getString("status")));
            subject.setLegacySubject(attrs.path("legacy_subject").asString(null));
            subject.setSettleAccountType(attrs.path("settle_account_type").asString(null));
            subject.setNeedLicense(attrs.path("need_license").asBoolean(false));
            subject.setIndustryGated(attrs.path("industry_gated").asBoolean(false));
            return subject;
        }, "LEGAL_FORM");
    }

    private JsonNode attributes(ResultSet row) throws SQLException {
        String value = row.getString("attrs");
        return value == null ? json.createObjectNode() : json.readTree(value);
    }
}
