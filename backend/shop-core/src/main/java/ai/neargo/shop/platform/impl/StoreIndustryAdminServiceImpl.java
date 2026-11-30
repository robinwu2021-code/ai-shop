package ai.neargo.shop.platform.impl;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.config.PlatformJdbcConfiguration;
import ai.neargo.shop.platform.StoreIndustryAdminService;
import ai.neargo.shop.platform.port.DictItemNames;
import ai.neargo.shop.spi.dict.DictItem;
import tools.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 子行业写 {@code sys_dict_item}（{@code BUSINESS_TYPE / SUB}，上级 = 经营类型），挂 {@code common} 句柄。
 *
 * <p>新建：先锁上级经营类型那一行（同一经营类型下的新建因此串行），编码在本字典类型内已存在即冲突 ——
 * 设计注释写了「同一字典类型内唯一」但 DDL 还没有唯一键（TDD-基础能力库对齐 §3 Q4）。更新带版本号。
 */
@Service
public class StoreIndustryAdminServiceImpl implements StoreIndustryAdminService {

    private static final String COLUMNS = "item_code,parent_code,name,name_i18n,sort_no,status,version";

    private final JdbcTemplate common;
    private final ObjectMapper json;

    public StoreIndustryAdminServiceImpl(@Qualifier(PlatformJdbcConfiguration.COMMON_JDBC_TEMPLATE) JdbcTemplate common,
            ObjectMapper json) {
        this.common = common;
        this.json = json;
    }

    @Override
    public List<View> list(String tenantNo) {
        return common.query("SELECT " + COLUMNS + " FROM sys_dict_item WHERE tenant_no=? AND dict_type='BUSINESS_TYPE' "
                + "AND deleted=0 ORDER BY COALESCE(parent_code,item_code),parent_code IS NOT NULL,sort_no,item_code",
                this::view, tenantNo);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.COMMON_TX_MANAGER)
    public View save(String tenantNo, String operatorNo, Save c) {
        // 用上级的真实编码：MySQL 按业务键查询不分大小写，组树时按编码精确关联
        String parent = common.queryForList("SELECT item_code FROM sys_dict_item WHERE tenant_no=? AND dict_type='BUSINESS_TYPE' "
                        + "AND item_level='TYPE' AND item_code=? AND deleted=0 FOR UPDATE", String.class, tenantNo, c.industryCode())
                .stream().findFirst().orElseThrow(() -> BizException.of(ErrorCode.NOT_FOUND));
        String names = DictItemNames.format(json, c.nameZh(), c.nameTw(), c.nameEn());
        String status = c.enabled() ? "ENABLED" : "DISABLED";
        if (c.expectedVersion() == null) {
            if (common.queryForObject("SELECT COUNT(*) FROM sys_dict_item WHERE tenant_no=? AND dict_type='BUSINESS_TYPE' "
                    + "AND item_code=? AND deleted=0", Integer.class, tenantNo, c.subIndustryCode()) > 0) {
                // 原编码已存在：让并发或未知结果的创建者刷新原行，不覆盖另一人的配置
                throw BizException.of(ErrorCode.CONFLICT);
            }
            common.update("INSERT INTO sys_dict_item(tenant_no,dict_type,item_code,parent_code,item_level,name,name_i18n,"
                            + "sort_no,status,source,deleted,version,created_at,created_by,updated_at,updated_by) "
                            + "VALUES(?,'BUSINESS_TYPE',?,?,'SUB',?,?,?,?,'OFFICIAL',0,0,CURRENT_TIMESTAMP,?,CURRENT_TIMESTAMP,?)",
                    tenantNo, c.subIndustryCode(), parent, c.nameZh(), names, c.sort(), status, operatorNo, operatorNo);
        } else if (common.update("UPDATE sys_dict_item SET name=?,name_i18n=?,sort_no=?,status=?,version=version+1,"
                        + "updated_at=CURRENT_TIMESTAMP,updated_by=? WHERE tenant_no=? AND dict_type='BUSINESS_TYPE' "
                        + "AND item_level='SUB' AND parent_code=? AND item_code=? AND version=? AND deleted=0",
                c.nameZh(), names, c.sort(), status, operatorNo, tenantNo, parent, c.subIndustryCode(), c.expectedVersion()) != 1) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        return common.queryForObject("SELECT " + COLUMNS + " FROM sys_dict_item WHERE tenant_no=? AND dict_type='BUSINESS_TYPE' "
                + "AND parent_code=? AND item_code=? AND deleted=0", this::view, tenantNo, parent, c.subIndustryCode());
    }

    private View view(ResultSet r, int row) throws SQLException {
        String parent = r.getString("parent_code");
        String code = r.getString("item_code");
        String industry = parent == null ? code : parent;
        var names = DictItemNames.parse(json, r.getString("name_i18n"));
        return new View(industry, parent == null ? "" : code, industry, r.getString("name"),
                names.get(DictItem.LANG_ZH_TW), names.get(DictItem.LANG_EN), r.getInt("sort_no"), "ENABLED".equals(r.getString("status")),
                r.getLong("version"));
    }
}
