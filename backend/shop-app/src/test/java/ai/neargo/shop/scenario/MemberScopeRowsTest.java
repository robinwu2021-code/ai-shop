package ai.neargo.shop.scenario;

import javax.sql.DataSource;
import ai.neargo.shop.common.config.ModuleDataSources;
import static ai.neargo.shop.common.ErrorCode.MEMBER_ACCOUNT_REQUIRED;
import static ai.neargo.shop.common.ErrorCode.NOT_FOUND;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.spi.user.PersonPort;
import ai.neargo.shop.spi.member.PosSaleMemberPort;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.time.UtcTime;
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
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.ObjectMapper;

/**
 * 会员表里同一个人同时有主体行、品牌行、门店行时，主体口径的每一处只看到主体那一行
 * （TDD-会员模型合并-范围会员并入 AC3）。
 *
 * <p>范围行的主体号按约束留空；同一家门店号、同一个人，混不混得进来只看范围条件。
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

    /** 会员表所在的库；单独成源时与主库不是同一个（{@code SHOP_TEST_MEMBER_DB=separate}） */
    private JdbcTemplate jdbc;
    @Autowired MemberService members;
    @Autowired MemberLevelService levels;
    @Autowired MemberTagService tags;
    @Autowired OpsMemberService opsMembers;
    @Autowired MemberMapper memberMapper;
    @Autowired PosSaleMemberPort saleMembers;
    @Autowired PersonPort people;
    @Autowired ObjectMapper json;

    @Autowired
    void memberData(@Qualifier(ModuleDataSources.MEMBER_MARKETING_DATA_SOURCE) DataSource data) {
        jdbc = new JdbcTemplate(data);
    }

    @BeforeEach
    void seed() {
        jdbc.update("DELETE FROM mbr_member");
        jdbc.update("DELETE FROM mbr_member_tag");
        jdbc.update("DELETE FROM mbr_store_profile WHERE store_no='ST-SECOND'");
        row(ENTITY_MEMBER, MemberRows.ENTITY, ENTITY, PERSON, MbrMember.LEVEL_REGULAR);
        row(BRAND_MEMBER, ScopeCodes.BRAND, BRAND_NO, PERSON, null);
        row(STORE_MEMBER, ScopeType.STORE.name(), STORE, PERSON, null);
        // 只在品牌里有身份、没有主体行的人：主体口径一处都不该出现
        row(BRAND_ONLY_MEMBER, ScopeCodes.BRAND, BRAND_NO, "P-BRAND-ONLY", null);
    }

    private void row(String memberNo, String scopeType, String scopeNo, String personNo, String level) {
        LocalDateTime now = UtcTime.of(System.currentTimeMillis());
        jdbc.update("INSERT INTO mbr_member(tenant_no,member_no,scope_type,scope_no,entity_no,person_no,status,source,"
                + "level,first_store_no,last_order_at,joined_at,created_at,updated_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,"
                + "CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)", TENANT, memberNo, scopeType, scopeNo,
                MemberRows.ENTITY.equals(scopeType) ? ENTITY : null, personNo,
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
        assertThat(memberMapper.checkoutPerson(TENANT, ENTITY, STORE, BRAND_MEMBER)).isNull();

        jdbc.update("UPDATE mbr_member SET status='LEAD' WHERE member_no=?", ENTITY_MEMBER);
        assertThat(memberMapper.checkoutPerson(TENANT, ENTITY, STORE, ENTITY_MEMBER)).isEqualTo(PERSON);
        assertThat(memberMapper.posMemberPerson(TENANT, ENTITY, STORE, ENTITY_MEMBER)).as("储值仍不收").isNull();
    }

    /** 别的门店加过的会员，在这家店又加了一次、还没在这家店买过：档案只有人档号，名单和柜台都要认得他。 */
    @Test
    void memberAddedAgainAtAnotherStoreBelongsToItBeforeBuyingThere() {
        String other = "ST-SECOND";
        MemberQuery thatStore = json.readValue("{\"page\":1,\"size\":20,\"storeNo\":\"" + other + "\"}", MemberQuery.class);
        assertThat(members.list(ENTITY, thatStore).total()).isZero();
        assertThat(memberMapper.posMemberPerson(TENANT, ENTITY, other, ENTITY_MEMBER)).isNull();

        jdbc.update("INSERT INTO mbr_store_profile(tenant_no,store_profile_no,customer_no,store_no,first_seen_at,"
                + "created_at,updated_at) VALUES (?,?,?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",
                TENANT, "SP-SECOND", PERSON, other);

        assertThat(members.list(ENTITY, thatStore).records()).extracting(MemberVO::memberNo)
                .containsExactly(ENTITY_MEMBER);
        assertThat(memberMapper.posMemberPerson(TENANT, ENTITY, other, ENTITY_MEMBER)).isEqualTo(PERSON);
        assertThat(memberMapper.selectList(MemberRows.ofStore(ENTITY, other)))
                .extracting(MbrMember::getMemberNo).containsExactly(ENTITY_MEMBER);
        assertThat(memberMapper.snapshot(TENANT, ENTITY, other, null, null, null, 100))
                .extracting(MemberMapper.SnapshotRow::memberNo).containsExactly(ENTITY_MEMBER);
    }

    /** 本店的会员只是还没有顾客帐号，要说得清楚；号不对、不是本店的、已删除、已拉黑的照旧只说找不到 */
    @Test
    void onlyThisStoresMemberWithoutAnAccountIsNamedAsSuch() {
        String person = people.resolveOrCreateByPhone("13800138321").personNo();
        jdbc.update("UPDATE mbr_member SET person_no=? WHERE member_no=?", person, ENTITY_MEMBER);
        assertThat(refusal(ENTITY, STORE, ENTITY_MEMBER)).as("有效但没绑帐号").isEqualTo(MEMBER_ACCOUNT_REQUIRED);
        turn(MbrMember.LEAD);
        assertThat(refusal(ENTITY, STORE, ENTITY_MEMBER)).as("线索").isEqualTo(MEMBER_ACCOUNT_REQUIRED);

        assertThat(refusal(ENTITY, STORE, "M-NOBODY")).isEqualTo(NOT_FOUND);
        assertThat(refusal(ENTITY, "S-ELSEWHERE", ENTITY_MEMBER)).as("别家门店").isEqualTo(NOT_FOUND);
        assertThat(refusal("E-ELSEWHERE", STORE, ENTITY_MEMBER)).as("别家商家").isEqualTo(NOT_FOUND);
        assertThat(refusal(ENTITY, STORE, BRAND_MEMBER)).as("品牌那一行").isEqualTo(NOT_FOUND);
        jdbc.update("UPDATE mbr_member SET deleted=1 WHERE member_no=?", ENTITY_MEMBER);
        assertThat(refusal(ENTITY, STORE, ENTITY_MEMBER)).as("已删除").isEqualTo(NOT_FOUND);
        jdbc.update("UPDATE mbr_member SET deleted=0 WHERE member_no=?", ENTITY_MEMBER);
        turn(MbrMember.BLOCKED);
        assertThat(refusal(ENTITY, STORE, ENTITY_MEMBER)).as("已拉黑").isEqualTo(NOT_FOUND);
    }

    private void turn(String status) {
        jdbc.update("UPDATE mbr_member SET status=? WHERE member_no=?", status, ENTITY_MEMBER);
    }

    private ErrorCode refusal(String entity, String store, String member) {
        try {
            return saleMembers.userOf(TENANT, entity, store, member) == null ? MEMBER_ACCOUNT_REQUIRED : null;
        } catch (BizException refused) {
            return refused.errorCode();
        }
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

    @Test
    void sameScopeTakesOnePersonOnceAndScopeRowsCannotCarryAnEntity() {
        assertThatThrownBy(() -> row("M-DUP", ScopeCodes.BRAND, BRAND_NO, PERSON, null))
                .isInstanceOf(DuplicateKeyException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE mbr_member SET entity_no=? WHERE member_no=?", ENTITY, BRAND_MEMBER))
                // MySQL 的检查约束错误 Spring 归不到 DataIntegrityViolation，两种库都认的是约束名
                .isInstanceOf(DataAccessException.class).hasMessageMatching("(?is).*ck_mbr_member_scope.*");
        // 别的品牌里再有一行不冲突
        row("M-OTHER-BRAND", ScopeCodes.BRAND, "B-OTHER", PERSON, null);
    }

    @Test
    void claimActivatesLeadsOfEveryScopeButCountsAndUnblocksNothingElse() {
        jdbc.update("UPDATE mbr_member SET status=? WHERE member_no IN (?,?)", MbrMember.LEAD, ENTITY_MEMBER, BRAND_MEMBER);
        jdbc.update("UPDATE mbr_member SET status=? WHERE member_no=?", MbrMember.BLOCKED, STORE_MEMBER);

        assertThat(members.claimByPerson(PERSON)).as("返回值只数主体行").isEqualTo(1);

        assertThat(status(ENTITY_MEMBER)).isEqualTo(MbrMember.ACTIVE);
        assertThat(status(BRAND_MEMBER)).isEqualTo(MbrMember.ACTIVE);
        assertThat(status(STORE_MEMBER)).isEqualTo(MbrMember.BLOCKED);
    }

    /** 品牌行的会员号拿到主体口径的入口来改，一律当查无此人。 */
    @Test
    void entityWritesRejectScopeMemberNumbers() {
        assertThatThrownBy(() -> members.patch(ENTITY, BRAND_MEMBER, "改备注", MbrMember.BLOCKED))
                .isInstanceOf(BizException.class);
        assertThatThrownBy(() -> members.setReachOptOut(ENTITY, STORE_MEMBER, true)).isInstanceOf(BizException.class);
        assertThat(status(BRAND_MEMBER)).isEqualTo(MbrMember.ACTIVE);
    }

    /** 同一个人的几单同时回调：主体行只有一行。 */
    @Test
    void concurrentEnrollmentLeavesOneEntityRow() throws Exception {
        int threads = 4;
        var gate = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(threads)) {
            var joins = new ArrayList<Future<String>>();
            for (int i = 0; i < threads; i++) {
                joins.add(pool.submit(() -> {
                    gate.await();
                    return members.join(ENTITY, "P-CONCURRENT", null).getMemberNo();
                }));
            }
            gate.countDown();
            var numbers = new HashSet<String>();
            for (var join : joins) {
                numbers.add(join.get(30, TimeUnit.SECONDS));
            }
            assertThat(numbers).hasSize(1);
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mbr_member WHERE person_no='P-CONCURRENT'", Integer.class))
                .isEqualTo(1);
    }

    private String status(String memberNo) {
        return jdbc.queryForObject("SELECT status FROM mbr_member WHERE member_no=?", String.class, memberNo);
    }
}
