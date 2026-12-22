package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.member.dto.MemberVOs.MemberQuery;
import ai.neargo.shop.member.dto.MemberVOs.MemberVO;
import ai.neargo.shop.member.dto.MemberVOs.OpsMemberVO;
import ai.neargo.shop.member.entity.MbrMember;
import ai.neargo.shop.member.mapper.MemberMappers.MemberMapper;
import ai.neargo.shop.member.mapper.MemberRows;
import ai.neargo.shop.member.service.MemberLevelService;
import ai.neargo.shop.member.service.MemberService;
import ai.neargo.shop.member.service.MemberTagService;
import ai.neargo.shop.member.service.OpsMemberService;
import ai.neargo.shop.spi.org.ScopeCodes;
import ai.neargo.shop.spi.org.ScopeRef;
import ai.neargo.shop.spi.org.ScopeType;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.ObjectMapper;

/**
 * 会员表里同一个人同时有主体行、品牌行、门店行时，主体口径的每一处只看到主体那一行
 * （TDD-会员模型合并-范围会员并入 AC3）。
 *
 * <p>范围行故意带着同一个主体号：定下来的做法是范围行的 {@code entity_no} 留空，这里按最容易混进来的情形测
 * （迁移中间态、脏数据），留空时只会更安全。
 * 现在的唯一键（租户、主体、人档）不许这样的三行并存，所以用自己的库并先把它摘掉；新唯一键是第二期的事。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:member-scope-rows-main;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "shop.inventory.datasource.url=jdbc:h2:mem:member-scope-rows-inv;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "shop.person.phone-key=YWktc2hvcC10ZXN0LWtleS0zMmJ5dGVzLSEhYWFhYSE="})
@ActiveProfiles("test")
class MemberScopeRowsTest {
    private static final String TENANT = "MAIN";
    private static final String ENTITY = "E-SCOPE-ROWS";
    private static final String STORE = "S-SCOPE-ROWS";
    private static final String BRAND_NO = "B-SCOPE-ROWS";
    private static final String PERSON = "P-SCOPE-ROWS";
    private static final String ENTITY_MEMBER = "M-ENTITY";
    private static final String BRAND_MEMBER = "M-BRAND";
    private static final String STORE_MEMBER = "M-STORE";
    private static final String BRAND_ONLY_MEMBER = "M-BRAND-ONLY";
    private static final List<String> ALL = List.of(ENTITY_MEMBER, BRAND_MEMBER, STORE_MEMBER, BRAND_ONLY_MEMBER);

    @Autowired JdbcTemplate jdbc;
    @Autowired MemberService members;
    @Autowired MemberLevelService levels;
    @Autowired MemberTagService tags;
    @Autowired OpsMemberService opsMembers;
    @Autowired MemberMapper memberMapper;
    @Autowired ObjectMapper json;

    @BeforeEach
    void seed() {
        jdbc.execute("ALTER TABLE mbr_member DROP CONSTRAINT IF EXISTS uk_mbr_member_person");
        jdbc.update("DELETE FROM mbr_member");
        jdbc.update("DELETE FROM mbr_member_tag");
        row(ENTITY_MEMBER, MemberRows.ENTITY, ENTITY, PERSON, MbrMember.LEVEL_REGULAR);
        row(BRAND_MEMBER, ScopeCodes.BRAND, BRAND_NO, PERSON, null);
        row(STORE_MEMBER, ScopeType.STORE.name(), STORE, PERSON, null);
        // 只在品牌里有身份、没有主体行的人：主体口径一处都不该出现
        row(BRAND_ONLY_MEMBER, ScopeCodes.BRAND, BRAND_NO, "P-BRAND-ONLY", null);
    }

    private void row(String memberNo, String scopeType, String scopeNo, String personNo, String level) {
        long now = System.currentTimeMillis();
        jdbc.update("INSERT INTO mbr_member(tenant_no,member_no,scope_type,scope_no,entity_no,person_no,status,source,"
                + "level,first_store_no,last_order_at,joined_at,created_at,updated_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,"
                + "CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)", TENANT, memberNo, scopeType, scopeNo, ENTITY, personNo,
                MbrMember.ACTIVE, MbrMember.SOURCE_ORDER, level, STORE, now, now);
    }

    @Test
    void entityConstantIsTheStoredCodeOfTheEntityScope() {
        assertThat(MemberRows.ENTITY).isEqualTo(ScopeCodes.encode(ScopeType.ENTITY));
        assertThat(MemberRows.ENTITY_SQL).isEqualTo("scope_type = '" + ScopeCodes.encode(ScopeType.ENTITY) + "'");
    }

    @Test
    void entityRosterCountsAndLookupsSeeOnlyTheEntityRow() {
        MemberQuery everyone = json.readValue("{\"page\":1,\"size\":20}", MemberQuery.class);

        var page = members.list(ENTITY, everyone);
        assertThat(page.total()).isEqualTo(1);
        assertThat(page.records()).extracting(MemberVO::memberNo).containsExactly(ENTITY_MEMBER);
        assertThat(members.match(ENTITY, everyone.unpaged())).containsExactly(ENTITY_MEMBER);

        // 不带范围条件时这里是三行，selectOne 直接抛「结果不唯一」
        assertThat(members.find(ENTITY, PERSON)).map(MbrMember::getMemberNo).contains(ENTITY_MEMBER);
        assertThat(members.find(ENTITY, "P-BRAND-ONLY")).isEmpty();

        var stats = members.stats(ENTITY, null);
        assertThat(stats.newCount() + stats.regularCount() + stats.loyalCount() + stats.sleepingCount()).isEqualTo(1);

        assertThat(members.detail(ENTITY, ENTITY_MEMBER)).isPresent();
        assertThat(members.detail(ENTITY, BRAND_MEMBER)).isEmpty();
    }

    @Test
    void levelRecomputeLeavesScopeRowsAlone() {
        var result = levels.recompute(System.currentTimeMillis());

        assertThat(result.scanned()).isEqualTo(1);
        assertThat(jdbc.queryForList("SELECT member_no FROM mbr_member WHERE level IS NULL ORDER BY member_no",
                String.class)).containsExactly(BRAND_MEMBER, BRAND_ONLY_MEMBER, STORE_MEMBER);
    }

    @Test
    void taggingCountsOnlyTheEntityRowAsThisMerchantsMember() {
        var tag = tags.create(ENTITY, "熟客", "TEST");

        assertThat(tags.batch(ENTITY, ALL, tag.tagNo(), true, false, "TEST").matched()).isEqualTo(1);
    }

    @Test
    void posSnapshotAndLookupSeeOnlyTheEntityRow() {
        assertThat(memberMapper.snapshot(TENANT, ENTITY, STORE, null, null, null, 100))
                .extracting(MemberMapper.SnapshotRow::memberNo).containsExactly(ENTITY_MEMBER);
        assertThat(memberMapper.posMemberPerson(TENANT, ENTITY, STORE, ENTITY_MEMBER)).isEqualTo(PERSON);
        assertThat(memberMapper.posMemberPerson(TENANT, ENTITY, STORE, BRAND_MEMBER)).isNull();
    }

    @Test
    void opsMemberPageListsOnlyEntityRows() {
        var page = opsMembers.members(ENTITY, null, 1, 20);

        assertThat(page.total()).isEqualTo(1);
        assertThat(page.records()).extracting(OpsMemberVO::memberNo).containsExactly(ENTITY_MEMBER);
        assertThat(opsMembers.members(null, null, 1, 20).total()).isEqualTo(1);
    }

    @Test
    void scopeRowsAreReachableThroughTheirOwnScope() {
        assertThat(memberMapper.selectList(MemberRows.ofScope(new ScopeRef(ScopeType.GROUP, BRAND_NO))))
                .extracting(MbrMember::getMemberNo).containsExactlyInAnyOrder(BRAND_MEMBER, BRAND_ONLY_MEMBER);
        assertThat(memberMapper.selectList(MemberRows.ofScope(new ScopeRef(ScopeType.STORE, STORE))))
                .extracting(MbrMember::getMemberNo).containsExactly(STORE_MEMBER);
        assertThat(memberMapper.selectList(MemberRows.ofScope(new ScopeRef(ScopeType.ENTITY, ENTITY))))
                .extracting(MbrMember::getMemberNo).containsExactly(ENTITY_MEMBER);
    }
}
