package ai.neargo.shop.platform.port;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.platform.entity.SysIndustry;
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
import tools.jackson.databind.node.ObjectNode;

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
    /** 进件行业的运营维护：按行读写（带 id、version），属性在 attrs 里 */
    private static final String INDUSTRIES = """
            SELECT id, version, tenant_no, item_code, name, attrs, sort_no, status, remark
            FROM sys_dict_item
            WHERE tenant_no='MAIN' AND source='OFFICIAL' AND owner_entity_no IS NULL AND deleted=0
              AND dict_type='ONBOARD_INDUSTRY'
            ORDER BY sort_no, id
            """;
    private static final String WECHAT_MICRO = "wechat_micro_allowed";
    private static final String ALIPAY_MICRO = "alipay_micro_allowed";
    private static final String POINTS_FORCED = "points_forced";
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

    /** 进件行业，形状同旧表 {@code sys_industry}，供运营端行业管理读 */
    public List<SysIndustry> industries() {
        return jdbc.query(INDUSTRIES, (row, index) -> {
            var industry = new SysIndustry();
            var attrs = attributes(row);
            industry.setId(row.getLong("id"));
            industry.setVersion(row.getLong("version"));
            industry.setTenantNo(row.getString("tenant_no"));
            industry.setIndustry(row.getString("item_code"));
            industry.setName(row.getString("name"));
            industry.setSort(row.getInt("sort_no"));
            industry.setEnabled("ENABLED".equals(row.getString("status")));
            industry.setWechatMicroAllowed(flag(attrs, WECHAT_MICRO));
            industry.setAlipayMicroAllowed(flag(attrs, ALIPAY_MICRO));
            industry.setPointsForced(flag(attrs, POINTS_FORCED));
            industry.setRemark(row.getString("remark"));
            return industry;
        });
    }

    /**
     * 写回运营改的启用、两个通道的小微准入、强制积分默认值与备注。attrs 里其他键原样保留；
     * 按读出时的 version 更新，期间被别人改过就报冲突，不覆盖。
     */
    public void saveIndustry(SysIndustry industry) {
        String current = jdbc.queryForObject("SELECT attrs FROM sys_dict_item WHERE id=?", String.class, industry.getId());
        ObjectNode attrs = current == null ? json.createObjectNode() : (ObjectNode) json.readTree(current);
        attrs.put(WECHAT_MICRO, Boolean.TRUE.equals(industry.getWechatMicroAllowed()) ? 1 : 0);
        attrs.put(ALIPAY_MICRO, Boolean.TRUE.equals(industry.getAlipayMicroAllowed()) ? 1 : 0);
        attrs.put(POINTS_FORCED, Boolean.TRUE.equals(industry.getPointsForced()) ? 1 : 0);
        int updated = jdbc.update("""
                UPDATE sys_dict_item SET status=?, attrs=?, remark=?, version=version+1
                WHERE id=? AND version=? AND dict_type='ONBOARD_INDUSTRY' AND deleted=0
                """, Boolean.TRUE.equals(industry.getEnabled()) ? "ENABLED" : "DISABLED", json.writeValueAsString(attrs),
                industry.getRemark(), industry.getId(), industry.getVersion());
        if (updated == 0) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        industry.setVersion(industry.getVersion() + 1);
    }

    /** 实库存 0/1，也认 true/false */
    private static boolean flag(JsonNode attrs, String key) {
        JsonNode value = attrs.path(key);
        return value.isNumber() ? value.asInt() != 0 : value.asBoolean(false);
    }

    private JsonNode attributes(ResultSet row) throws SQLException {
        String value = row.getString("attrs");
        return value == null ? json.createObjectNode() : json.readTree(value);
    }
}
