package ai.neargo.shop.platform.port;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.spi.dict.DictItem;
import ai.neargo.shop.pay.channel.port.CommonPayChannelBriefs;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import tools.jackson.databind.ObjectMapper;

class CommonOnboardingDictionaryTest {
    @Test
    void readsOnlyOfficialPlatformRowsAndPreservesAdmissionRules() {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:onboard_common;DB_CLOSE_DELAY=-1", "sa", "");
        var jdbc = new JdbcTemplate(ds);
        jdbc.execute("""
                create table sys_dict_item (id bigint, tenant_no varchar, dict_type varchar,
                item_code varchar, name varchar, name_i18n varchar, attrs varchar, sort_no int,
                status varchar, source varchar, deleted int, owner_entity_no varchar)
                """);
        jdbc.execute("""
                insert into sys_dict_item values
                (1,'MAIN','ONBOARD_INDUSTRY','A','A',null,'{"wechat_micro_allowed":1}',20,'ENABLED','OFFICIAL',0,null),
                (2,'MAIN','ONBOARD_INDUSTRY','B','B',null,'{}',10,'DISABLED','OFFICIAL',0,null),
                (3,'OTHER','ONBOARD_INDUSTRY','X','X',null,'{}',0,'ENABLED','OFFICIAL',0,null),
                (4,'MAIN','ONBOARD_INDUSTRY','Y','Y',null,'{}',0,'ENABLED','OFFICIAL',1,null),
                (5,'MAIN','LEGAL_FORM','PERSON','P',null,'{"legacy_subject":"P","industry_gated":1}',1,'ENABLED','OFFICIAL',0,null),
                (6,'MAIN','LEGAL_FORM','PRIVATE','P',null,'{}',1,'ENABLED','OFFICIAL',0,'E')
                """);
        jdbc.execute("alter table sys_dict_item add market varchar");
        jdbc.execute("alter table sys_dict_item add parent_code varchar");
        jdbc.execute("""
                insert into sys_dict_item (id,tenant_no,dict_type,item_code,name,attrs,sort_no,status,source,deleted,market,parent_code) values
                (7,'MAIN','PAY_CHANNEL','TW1','TW1','{}',1,'ENABLED','OFFICIAL',0,'TW',null),
                (8,'MAIN','PAY_CHANNEL','TEST','Test','{"test_channel":1}',2,'ENABLED','OFFICIAL',0,'TW',null),
                (9,'MAIN','PAY_PRODUCT','CARD','Card','{"pay_method":"CARD"}',1,'ENABLED','OFFICIAL',0,'TW','TW1')
                """);
        var channels = new CommonPayChannelBriefs(ds, new ObjectMapper(), "TW");
        assertThat(channels.enabled(null)).singleElement().satisfies(c -> {
            assertThat(c.payChannel()).isEqualTo("TW1");
            assertThat(c.payMethods()).containsExactly("CARD");
        });
        assertThat(channels.enabled("CN")).isEmpty();
        var dict = new CommonOnboardingDictionary(ds, new ObjectMapper());
        var industries = dict.items();
        assertThat(industries).extracting(DictItem::code).containsExactly("B", "A");
        assertThat(industries.get(0).enabled()).isFalse();
        assertThat(industries.get(1).attr(DictItem.ATTR_MICRO_ALLOWED)).isEqualTo("true");
        assertThat(dict.subjects()).singleElement().satisfies(s -> {
            assertThat(s.getLegacySubject()).isEqualTo("P");
            assertThat(s.getIndustryGated()).isTrue();
        });
    }
}
