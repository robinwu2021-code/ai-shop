package ai.neargo.shop.platform.port;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import ai.neargo.shop.spi.dict.DictItem;
import ai.neargo.shop.spi.dict.DictType;
import tools.jackson.databind.ObjectMapper;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

/** TDD-基础能力库对齐 §2.2 1b 续二 K4：经营类型树只从 {@code sys_dict_item} 读。 */
class BusinessTypeDictionarySourceTest {

    final JdbcTemplate jdbc = new JdbcTemplate(DictItemTable.dataSource());
    final BusinessTypeDictionarySource source = new BusinessTypeDictionarySource(jdbc, new ObjectMapper());

    BusinessTypeDictionarySourceTest() throws Exception {
        DictItemTable.create(jdbc);
    }

    @Test
    void readsTypesAndSubIndustriesIncludingDisabledGroupedByBusinessType() {
        DictItemTable.insert(jdbc, "MAIN", "RETAIL", null, "零售", "{\"zh-CN\":\"零售\",\"zh-TW\":\"零售\",\"en\":\"Retail\"}", 1, true);
        DictItemTable.insert(jdbc, "MAIN", "FOOD", null, "餐饮", "{\"zh-CN\":\"餐饮\",\"zh-TW\":\"餐飲\",\"en\":\"Food & beverage\"}", 2, true);
        DictItemTable.insert(jdbc, "MAIN", "FOOD_CAFE", "FOOD", "咖啡厅", "{\"zh-CN\":\"咖啡厅\",\"zh-TW\":\"咖啡廳\",\"en\":\"Cafe\"}", 60, false);
        DictItemTable.insert(jdbc, "MAIN", "FOOD_BREAKFAST", "FOOD", "早餐店", "{\"zh-CN\":\"早餐店\",\"zh-TW\":\"早餐店\"}", 10, true);
        DictItemTable.insert(jdbc, "MAIN", "RETAIL_CVS", "RETAIL", "便利店", null, 10, true);
        DictItemTable.insert(jdbc, "MAIN", "GONE", "FOOD", "已删", null, 1, true);
        jdbc.update("UPDATE sys_dict_item SET deleted=1 WHERE item_code='GONE'");
        jdbc.update("INSERT INTO sys_dict_item(tenant_no,dict_type,item_code,name,sort_no,status,deleted,version) "
                + "VALUES('MAIN','ONBOARD_INDUSTRY','CATERING','餐饮',1,'ENABLED',0,0)");

        var items = source.items();

        assertThat(source.type()).isEqualTo(DictType.BUSINESS_TYPE);
        assertThat(items).extracting(DictItem::code, DictItem::parentCode, DictItem::level, DictItem::enabled)
                .containsExactly(
                        tuple("FOOD", null, DictItem.LEVEL_TYPE, true),
                        tuple("FOOD_BREAKFAST", "FOOD", DictItem.LEVEL_SUB, true),
                        tuple("FOOD_CAFE", "FOOD", DictItem.LEVEL_SUB, false),
                        tuple("RETAIL", null, DictItem.LEVEL_TYPE, true),
                        tuple("RETAIL_CVS", "RETAIL", DictItem.LEVEL_SUB, true));
        var cafe = items.get(2);
        assertThat(cafe.tenantNo()).isEqualTo("MAIN");
        assertThat(cafe.sort()).isEqualTo(60);
        assertThat(cafe.displayName(Locale.TRADITIONAL_CHINESE)).isEqualTo("咖啡廳");
        assertThat(cafe.displayName(Locale.ENGLISH)).isEqualTo("Cafe");
        assertThat(items.get(4).displayName(Locale.ENGLISH)).isEqualTo("便利店");
    }
}
