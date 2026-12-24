package ai.neargo.shop.commercebridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.commerce.api.common.ActorContext;
import ai.neargo.commerce.api.common.RawPrincipalIdentity;
import ai.neargo.commerce.api.common.SubjectKind;
import ai.neargo.commerce.api.foundation.FoundationAuthorityPort;
import ai.neargo.commerce.api.foundation.FoundationQueryFacade.BusinessType;
import ai.neargo.shop.spi.pay.MarketPort;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.sql.DataSource;

/**
 * platstore {@code d79dd97} 起不再提供建店用的几个查询，回的是没有 {@code msg} 的 404（回文取自真实启动的服务）。
 * 后端要当成「商城没给结果」，用本地行业，不能让商户选不到行业。
 */
class PlatstoreRemovedQueriesTest {
    private static final Map<String, Object> GONE = Map.of("timestamp", "2026-12-24T02:17:24.285Z", "status", 404,
            "error", "Not Found", "path", "/internal/platform-mall/v1/queries/business-types");
    private static final List<BusinessType> LOCAL = List.of(new BusinessType("FOOD", "餐饮", 0));

    private final PlatstoreMallClient client = mock(PlatstoreMallClient.class);
    private final PlatstoreCalls calls = new PlatstoreCalls(client);
    private final PlatstoreStores stores =
            new PlatstoreStores(calls, mock(DataSource.class), mock(MarketPort.class));

    PlatstoreRemovedQueriesTest() {
        when(client.send(any(), any(), any(), any(), any(), any()))
                .thenReturn(new PlatstoreMallClient.Reply(404, JsonMapper.builder().build().valueToTree(GONE)));
    }

    @Test
    @DisplayName("★★ 商城删掉经营类型查询后，建店仍列出本地行业")
    void storeSetupFallsBackToLocalIndustries() {
        var actor = new ActorContext("MAIN", SubjectKind.ACCOUNT, "U1", "session",
                new RawPrincipalIdentity("MERCHANT", "MCH", "U1"));
        var authority = mock(FoundationAuthorityPort.class);
        when(authority.account(any(), any())).thenReturn(Instant.now().plusSeconds(600));
        var foundation = new PlatstoreFoundation(calls, stores, null, authority, (a, catalog) -> Set.of(),
                Clock.systemUTC(), () -> LOCAL);
        assertThat(foundation.businessTypes(actor)).isEqualTo(LOCAL);
    }

    @Test
    @DisplayName("★★ 商城删掉建店核对与开通地址后，店照样建得成")
    void storeIsStillCreated() {
        assertThat(stores.offers("FOOD")).isTrue();
        assertThatCode(() -> stores.created("S1")).doesNotThrowAnyException();
    }
}
