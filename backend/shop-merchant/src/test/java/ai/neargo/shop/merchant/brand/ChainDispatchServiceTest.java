package ai.neargo.shop.merchant.brand;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.merchant.chain.ChainDispatchService;
import ai.neargo.shop.merchant.chain.ChainDispatchService.DispatchApply;
import ai.neargo.shop.merchant.chain.ChainDispatchService.DispatchCreate;
import ai.neargo.shop.merchant.chain.impl.ChainDispatchServiceImpl;
import ai.neargo.shop.spi.product.GoodsQueryPort;
import java.util.List;
import java.util.Map;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/**
 * AC12 总部下发与门店套用（TDD-n_base四域落地 WP5 连锁部分；09-API设计 §5.2 / §5.3）。
 *
 * <p>下发对象 = 本连锁在用成员且门店生命周期 ACTIVE（停业店照收，关店不收）；按分组下发先拒；
 * 门店套用记套用人与保留项，撤回后不能再套用；新建与套用按幂等键重放。
 */
class ChainDispatchServiceTest {

    private ChainOpsFixture x;
    private GoodsQueryPort goods;
    private ChainDispatchService dispatches;

    @BeforeEach
    void setUp() throws Exception {
        x = new ChainOpsFixture();
        goods = mock(GoodsQueryPort.class);
        dispatches = new ChainDispatchServiceImpl(x.f.repo, x.f.scopes, x.resolver, new ObjectMapper(), goods);
    }

    private static DispatchCreate price(String scope, List<String> stores, boolean keepLocal) {
        return new DispatchCreate("PRICE", Map.of("items", List.of(Map.of("skuNo", "K1", "price", 1200))), scope,
                null, stores, null, keepLocal, "春季调价");
    }

    private static void code(ThrowingCallable call, ErrorCode code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class, e -> assertThat(e.errorCode()).isEqualTo(code));
    }

    private String create(DispatchCreate c, String key) {
        return String.valueOf(dispatches.create(x.f.owner, x.chain, c, key).get("dispatchNo"));
    }

    private List<String> targets(String no) {
        return x.f.jdbc.queryForList("SELECT store_no FROM mch_hq_release_store WHERE release_no=? AND status='PENDING' ORDER BY store_no",
                String.class, no);
    }

    @Test
    void allGoesToActiveLifecycleMembersIncludingPausedAndFranchise() {
        String no = create(price("ALL", null, false), "d1");
        assertThat(targets(no)).containsExactly("S1", "S2", "S3", "S5");
        var row = x.f.jdbc.queryForMap("SELECT chain_no,release_type,dispatch_scope,status,store_count,entity_no FROM mch_hq_release WHERE release_no=?", no);
        assertThat(row).containsEntry("chain_no", x.chain).containsEntry("release_type", "PRICE")
                .containsEntry("dispatch_scope", "ALL").containsEntry("status", "RELEASED").containsEntry("entity_no", "E1");
        assertThat(((Number) row.get("store_count")).intValue()).isEqualTo(4);
        assertThat(dispatches.list(x.f.owner, x.chain)).singleElement().satisfies(d -> assertThat(d)
                .containsEntry("dispatchNo", no).containsEntry("kind", "PRICE").containsEntry("pending", 4L).containsEntry("applied", 0L));
    }

    @Test
    void sameKeyReplaysAndChangedBodyConflicts() {
        String no = create(price("ALL", null, false), "same");
        assertThat(create(price("ALL", null, false), "same")).isEqualTo(no);
        code(() -> create(price("ALL", null, true), "same"), ErrorCode.CONFLICT);
        assertThat(x.f.jdbc.queryForObject("SELECT count(*) FROM mch_hq_release", Long.class)).isEqualTo(1);
    }

    @Test
    void storesScopeAcceptsOnlyTargetsAndGroupsResolveToMembers() {
        String no = create(price("STORES", List.of("S3", "S2"), false), "pick");
        assertThat(targets(no)).containsExactly("S2", "S3");
        code(() -> create(price("STORES", List.of("S3", "S6"), false), "outside"), ErrorCode.CHAIN_DISPATCH_STORE_NOT_TARGET);
        code(() -> create(price("STORES", List.of("S4"), false), "closed"), ErrorCode.CHAIN_DISPATCH_STORE_NOT_TARGET);
        code(() -> create(price("STORES", List.of(), false), "empty"), ErrorCode.BAD_REQUEST);
        // 分组 G1 = S2 + S4（S4 已关店不收）；按分组下发只发 S2，并记下分组号
        x.f.jdbc.update("INSERT INTO mch_store_group(tenant_no,group_no,chain_no,name) VALUES('MAIN','G1',?,'华东')", x.chain);
        x.f.jdbc.update("INSERT INTO mch_store_group_member(tenant_no,group_no,store_no) VALUES('MAIN','G1','S2'),('MAIN','G1','S4')");
        var groups = new DispatchCreate("PRICE", Map.of(), "GROUPS", List.of("G1"), null, null, false, null);
        String byGroup = create(groups, "groups");
        assertThat(targets(byGroup)).containsExactly("S2");
        assertThat(x.f.jdbc.queryForObject("SELECT group_nos FROM mch_hq_release WHERE release_no=?", String.class, byGroup)).contains("G1");
        var unknown = new DispatchCreate("PRICE", Map.of(), "GROUPS", List.of("G9"), null, null, false, null);
        code(() -> dispatches.preview(x.f.owner, x.chain, unknown), ErrorCode.NOT_FOUND);
        var none = new DispatchCreate("PRICE", Map.of(), "GROUPS", List.of(), null, null, false, null);
        code(() -> dispatches.preview(x.f.owner, x.chain, none), ErrorCode.BAD_REQUEST);
        assertThat(x.f.jdbc.queryForObject("SELECT count(*) FROM mch_hq_release", Long.class)).isEqualTo(2);
    }

    @Test
    void previewWritesNothingAndShowsSkippedAndLocalPrices() {
        when(goods.storePrices(eq(Map.of("E1", "S3")), anyList())).thenReturn(Map.of("K1", 990L));
        var preview = dispatches.preview(x.f.owner, x.chain, price("ALL", null, true));
        assertThat(preview).containsEntry("total", 4);
        @SuppressWarnings("unchecked") var stores = (List<Map<String, Object>>) preview.get("stores");
        assertThat(stores).extracting(s -> s.get("storeNo")).containsExactly("S1", "S2", "S3", "S5");
        assertThat(stores).filteredOn(s -> "S3".equals(s.get("storeNo"))).singleElement()
                .satisfies(s -> assertThat(s).containsEntry("localPriceSkus", 1));
        @SuppressWarnings("unchecked") var skipped = (List<Map<String, Object>>) preview.get("skipped");
        assertThat(skipped).singleElement().satisfies(s -> assertThat(s).containsEntry("storeNo", "S4").containsEntry("lifecycle", "CLOSED"));
        assertThat(x.f.jdbc.queryForObject("SELECT count(*) FROM mch_hq_release", Long.class)).isZero();
    }

    @Test
    void strangerCannotDispatchOrReadProgress() {
        code(() -> dispatches.create(x.f.other, x.chain, price("ALL", null, false), "x"), ErrorCode.NOT_FOUND);
        String no = create(price("ALL", null, false), "d1");
        code(() -> dispatches.progress(x.f.other, x.chain, no), ErrorCode.NOT_FOUND);
    }

    @Test
    void storeAppliesWithKeptItemsAndProgressCounts() {
        String no = create(price("ALL", null, true), "d1");
        assertThat(dispatches.storeList(x.f.owner, "S3")).singleElement()
                .satisfies(d -> assertThat(d).containsEntry("dispatchNo", no).containsEntry("status", "PENDING").containsEntry("title", "春季调价"));
        var detail = dispatches.storeDetail(x.f.owner, "S3", no);
        assertThat(detail).containsEntry("kind", "PRICE").containsEntry("keepLocalPrice", true);
        assertThat(detail.get("payload")).isEqualTo(Map.of("items", List.of(Map.of("skuNo", "K1", "price", 1200))));
        assertThat(x.f.jdbc.queryForObject("SELECT read_at FROM mch_hq_release_store WHERE release_no=? AND store_no='S3'", Object.class, no)).isNotNull();

        var applied = dispatches.apply(x.f.owner, "S3", new DispatchApply(no, List.of("K1")), "a1");
        assertThat(applied).containsEntry("status", "APPLIED").containsEntry("kept", List.of("K1"));
        assertThat(x.f.jdbc.queryForObject("SELECT applied_by FROM mch_hq_release_store WHERE release_no=? AND store_no='S3'", String.class, no))
                .isEqualTo("MCH:MA1");
        // 同键重放首次结果；换键再套用 → 已套用
        assertThat(dispatches.apply(x.f.owner, "S3", new DispatchApply(no, List.of("K1")), "a1")).containsEntry("status", "APPLIED");
        code(() -> dispatches.apply(x.f.owner, "S3", new DispatchApply(no, List.of()), "a2"), ErrorCode.CHAIN_DISPATCH_CLOSED);

        var progress = dispatches.progress(x.f.owner, x.chain, no);
        assertThat(progress).containsEntry("total", 4L).containsEntry("applied", 1L).containsEntry("pending", 3L).containsEntry("failed", 0L);
        // 催办只记在还没套用的店上
        assertThat(dispatches.nudge(x.f.owner, x.chain, no)).containsEntry("nudged", 3);
        assertThat(x.f.jdbc.queryForObject("SELECT nudged_at FROM mch_hq_release_store WHERE release_no=? AND store_no='S3'", Object.class, no)).isNull();
        assertThat(x.f.jdbc.queryForObject("SELECT nudged_at FROM mch_hq_release_store WHERE release_no=? AND store_no='S1'", Object.class, no)).isNotNull();
    }

    @Test
    void keepNeedsHeadquartersPermissionToKeepLocalPrices() {
        String no = create(price("ALL", null, false), "d1");
        code(() -> dispatches.apply(x.f.owner, "S1", new DispatchApply(no, List.of("K1")), "a1"), ErrorCode.BAD_REQUEST);
        assertThat(dispatches.apply(x.f.owner, "S1", new DispatchApply(no, null), "a2")).containsEntry("status", "APPLIED");
    }

    @Test
    void withdrawStopsPendingStoresAndIsRepeatable() {
        String no = create(price("ALL", null, false), "d1");
        assertThat(dispatches.withdraw(x.f.owner, x.chain, no)).containsEntry("status", "WITHDRAWN");
        assertThat(dispatches.withdraw(x.f.owner, x.chain, no)).containsEntry("status", "WITHDRAWN");
        assertThat(dispatches.storeList(x.f.owner, "S1")).singleElement().satisfies(d -> assertThat(d).containsEntry("status", "WITHDRAWN"));
        code(() -> dispatches.apply(x.f.owner, "S1", new DispatchApply(no, null), "a1"), ErrorCode.CHAIN_DISPATCH_CLOSED);
        code(() -> dispatches.nudge(x.f.owner, x.chain, no), ErrorCode.CHAIN_DISPATCH_CLOSED);
    }

    @Test
    void storesOutsideTheDispatchCannotSeeIt() {
        String no = create(price("STORES", List.of("S3"), false), "d1");
        code(() -> dispatches.storeDetail(x.f.owner, "S1", no), ErrorCode.NOT_FOUND);
        assertThat(dispatches.storeList(x.f.owner, "S1")).isEmpty();
        // 不在任何连锁的门店
        code(() -> dispatches.storeList(x.f.owner, "S6"), ErrorCode.CHAIN_NOT_FOUND_FOR_STORE);
    }
}
