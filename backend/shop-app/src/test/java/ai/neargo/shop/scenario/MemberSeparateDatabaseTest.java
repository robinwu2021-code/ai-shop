package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.marketing.attribution.AttributionService;
import ai.neargo.shop.member.service.MemberService;
import ai.neargo.shop.member.service.MemberTagService;
import ai.neargo.shop.portal.service.CustomerReportingService;
import ai.neargo.shop.user.service.PersonService;
import java.nio.charset.StandardCharsets;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/**
 * 会员、标签、归因随会员营销句柄落到它自己的库（TDD-会员营销库收敛 P6-M1 / D1a）：
 * 句柄绑到另一个 H2 库，只在那个库建这些表，主库里同名旧表保持为空，数据必须只出现在会员营销库。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:member-sep-main;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "shop.inventory.datasource.url=jdbc:h2:mem:member-sep-inv;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "shop.modules.member-marketing.datasource=rights",
        "shop.datasources.rights.url=jdbc:h2:mem:member-sep-rights;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "shop.datasources.rights.username=sa", "shop.datasources.rights.password="})
@ActiveProfiles("test")
class MemberSeparateDatabaseTest {
    private static final String[] TABLES = {"mbr_member", "mbr_member_source", "mbr_store_profile", "mbr_tag",
            "mbr_member_tag", "mbr_segment", "mbr_setting", "mbr_level_rule", "mkt_attribution", "mkt_attribution_log", "mkt_attribution_rule", "mbr_reach_task", "mbr_reach_log"};
    @Autowired MemberService members;
    @Autowired MemberTagService tags;
    @Autowired AttributionService attribution;
    @Autowired PersonService persons;
    @Autowired ai.neargo.shop.member.service.MemberReachService reach;
    @Autowired ai.neargo.shop.member.service.OpsMemberService ops;
    @Autowired CustomerReportingService customers;
    @Autowired JdbcTemplate main;
    @Autowired @Qualifier(ModuleDataSources.MEMBER_MARKETING_DATA_SOURCE) DataSource memberData;
    private JdbcTemplate rights;
    private static int seq = 9000;

    @BeforeEach void memberTables() throws Exception {
        rights = new JdbcTemplate(memberData);
        String schema = new String(new ClassPathResource("schema-test.sql").getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        for (String table : TABLES) {
            int from = schema.indexOf("CREATE TABLE IF NOT EXISTS " + table + "\n");
            rights.execute(schema.substring(from, schema.indexOf(");", from) + 2));
        }
    }

    @Test void memberTagAndAttributionLiveOnlyInTheMemberMarketingDatabase() {
        String person = persons.resolveOrCreateByPhone("1360000" + (++seq)).getPersonNo();
        String entity = "M-SEP-" + seq;
        members.onOrderPaid("SUB-SEP-" + seq, "U" + seq, person, entity, "ST-1", 100, System.currentTimeMillis());
        String memberNo = members.find(entity, person).orElseThrow().getMemberNo();
        assertThat(members.detail(entity, memberNo)).isPresent();

        var tag = tags.create(entity, "沉睡", "OP");
        tags.tag(entity, List.of(memberNo), List.of(tag.tagNo()), List.of(), "OP");
        assertThat(tags.tagsOf(entity, memberNo)).extracting("tagNo").contains(tag.tagNo());

        attribution.report("U" + seq, new AttributionService.Clue(entity, null, null, "ST-1"));

        assertThat(rights.queryForObject("SELECT COUNT(*) FROM mbr_member WHERE member_no=?", Integer.class, memberNo)).isEqualTo(1);
        assertThat(main.queryForObject("SELECT COUNT(*) FROM mbr_member WHERE member_no=?", Integer.class, memberNo)).isZero();
        assertThat(rights.queryForObject("SELECT COUNT(*) FROM mbr_tag WHERE tag_no=?", Integer.class, tag.tagNo())).isEqualTo(1);
        assertThat(main.queryForObject("SELECT COUNT(*) FROM mbr_tag WHERE tag_no=?", Integer.class, tag.tagNo())).isZero();
        assertThat(rights.queryForObject("SELECT COUNT(*) FROM mkt_attribution WHERE user_no=?", Integer.class, "U" + seq)).isEqualTo(1);
        assertThat(main.queryForObject("SELECT COUNT(*) FROM mkt_attribution WHERE user_no=?", Integer.class, "U" + seq)).isZero();
        // 归因留痕与归因在同一个库、同一个事务（P6-A）
        assertThat(rights.queryForObject("SELECT COUNT(*) FROM mkt_attribution_log WHERE user_no=?", Integer.class, "U" + seq)).isEqualTo(1);
        assertThat(main.queryForObject("SELECT COUNT(*) FROM mkt_attribution_log WHERE user_no=?", Integer.class, "U" + seq)).isZero();
    }

    /** 运营端会员名单读会员营销库。详情的 SQL 只能在 MySQL 上跑，由 CustomerReportingMysqlTest 覆盖 */
    @Test void opsCustomerListReadsTheMemberMarketingDatabase() {
        String person = persons.resolveOrCreateByPhone("1350000" + (++seq)).getPersonNo();
        String entity = "M-SEP-" + seq;
        members.onOrderPaid("SUB-SEP-" + seq, "U" + seq, person, entity, "ST-1", 100, System.currentTimeMillis());

        var mine = new CustomerReportingService.Scope("MAIN", false, java.util.Set.of(entity));
        var page = customers.members(mine, new CustomerReportingService.Filter(null, null, null, 1, 20));
        assertThat(page.records()).extracting(CustomerReportingService.Person::personNo).containsExactly(person);
    }

    @Test void reachTaskAndLogLiveOnlyInTheMemberMarketingDatabase() {
        String person = persons.resolveOrCreateByPhone("1370000" + (++seq)).getPersonNo();
        String entity = "M-SEP-" + seq;
        persons.bindOnLogin("U" + seq, "1370000" + seq);
        members.onOrderPaid("SUB-SEP-" + seq, "U" + seq, person, entity, "ST-1", 100, System.currentTimeMillis() - 30L * 24 * 3600_000);
        var all = List.of(new ai.neargo.shop.spi.member.MemberQueryPort.AudienceItem(
                ai.neargo.shop.spi.member.MemberQueryPort.AudienceItem.ALL, "*"));
        String taskNo = reach.send(entity, all, "全部会员", "NOTICE", "新品", "来看看", "OP").taskNo();

        assertThat(rights.queryForObject("SELECT COUNT(*) FROM mbr_reach_task WHERE task_no=?", Integer.class, taskNo)).isEqualTo(1);
        assertThat(main.queryForObject("SELECT COUNT(*) FROM mbr_reach_task WHERE task_no=?", Integer.class, taskNo)).isZero();
        assertThat(rights.queryForObject("SELECT COUNT(*) FROM mbr_reach_log WHERE task_no=?", Integer.class, taskNo)).isEqualTo(1);
        assertThat(main.queryForObject("SELECT COUNT(*) FROM mbr_reach_log WHERE task_no=?", Integer.class, taskNo)).isZero();
    }
}
