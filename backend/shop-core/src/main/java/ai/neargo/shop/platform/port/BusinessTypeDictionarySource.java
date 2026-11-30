package ai.neargo.shop.platform.port;

import ai.neargo.shop.common.config.PlatformJdbcConfiguration;
import ai.neargo.shop.spi.dict.DictItem;
import ai.neargo.shop.spi.dict.DictType;
import ai.neargo.shop.spi.dict.DictionarySource;
import tools.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 经营类型与子行业的来源：基础能力库 {@code sys_dict_item} 的 {@code BUSINESS_TYPE}（TDD-基础能力库对齐 §2.2 1b 续二）。
 *
 * <p>顶层是经营类型（{@code TYPE}，商城维护），子行业挂在下面（{@code SUB}，运营端「门店行业」维护）。
 * 含停用；按经营类型分组，组内顶层在前、子行业按排序。表在 {@code common} 句柄上，未绑定时即主库。
 */
@Component
public class BusinessTypeDictionarySource implements DictionarySource {

    private final JdbcTemplate common;
    private final ObjectMapper json;

    public BusinessTypeDictionarySource(@Qualifier(PlatformJdbcConfiguration.COMMON_JDBC_TEMPLATE) JdbcTemplate common,
            ObjectMapper json) {
        this.common = common;
        this.json = json;
    }

    @Override
    public DictType type() {
        return DictType.BUSINESS_TYPE;
    }

    @Override
    public List<DictItem> items() {
        return common.query("SELECT tenant_no,item_code,parent_code,item_level,name,name_i18n,sort_no,status "
                        + "FROM sys_dict_item WHERE dict_type='BUSINESS_TYPE' AND deleted=0 "
                        + "ORDER BY COALESCE(parent_code,item_code),parent_code IS NOT NULL,sort_no,item_code",
                (r, i) -> new DictItem(r.getString("tenant_no"), DictType.BUSINESS_TYPE, r.getString("item_code"),
                        r.getString("parent_code"), r.getString("item_level"), r.getString("name"),
                        DictItemNames.parse(json, r.getString("name_i18n")), r.getInt("sort_no"),
                        "ENABLED".equals(r.getString("status")), Map.of()));
    }
}
