package ai.neargo.shop.support;

import java.util.Map;

/**
 * 冻结的旧库迁移里的表名 → 现在装这批图片的表名，列名没变。
 *
 * <p>旧库迁移不能改，回收扫描登记的又是新表，两边对照时按这张表换算。表再改名只改这里。
 */
public final class RenamedMediaTables {

    public static final Map<String, String> CURRENT = Map.of(
            "prd_spu_std", "prd_standard_goods",
            "mkt_group_buy", "pmt_group",
            "mkt_request", "rfq_request");

    private RenamedMediaTables() {
    }

    public static String currentName(String table) {
        return CURRENT.getOrDefault(table, table);
    }
}
