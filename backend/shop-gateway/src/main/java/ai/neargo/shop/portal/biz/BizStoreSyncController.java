package ai.neargo.shop.portal.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizContextFilter;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.store.SnapshotCursor;
import ai.neargo.shop.spi.store.StoreSnapshotSource;
import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 手持收银机离线同步：员工名册与门店快照（TDD-手持收银机离线同步-第一批）。
 *
 * <p>路径不带编号（09-API设计 §0.6）：门店取 {@code X-Store-No}；带了 {@code storeNo} 查询串就必须与请求头相同。
 */
@Profile("api")
@RestController
public class BizStoreSyncController {
    /** 增量窗口往回多看 5 秒，吸收应用与库之间的时钟差；重复行由端上 upsert 吸收。 */
    private static final long OVERLAP_SECONDS = 5;

    private final StoreStaffRoster roster;
    private final ai.neargo.shop.merchant.service.DeviceBindingService devices;
    private final Map<String, StoreSnapshotSource> sources;

    /**
     * 新版 Pocket 的最低版本号（{@code X-App-Version}）。低于它、或没带版本头的，名册按旧形状给（并存期兼容）；
     * 不配则一律旧形状。由 Pocket 出正式包时定；新版普及后连同 {@link StoreStaffRoster#legacyRoster} 一起删。
     */
    private final String newRosterMinVersion;

    public BizStoreSyncController(StoreStaffRoster roster, List<StoreSnapshotSource> sources,
                                  ai.neargo.shop.merchant.service.DeviceBindingService devices,
                                  @org.springframework.beans.factory.annotation.Value(
                                          "${shop.pos.staff-roster.new-min-version:}") String newRosterMinVersion) {
        this.roster = roster;
        this.newRosterMinVersion = newRosterMinVersion == null ? "" : newRosterMinVersion.trim();
        this.devices = devices;
        this.sources = sources.stream().collect(Collectors.toUnmodifiableMap(StoreSnapshotSource::kind, Function.identity()));
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record SnapshotPage(List<Object> items, String nextCursor, String syncToken) {}

    @PreAuthorize("@perm.memberOfSelectedStore(#store)")
    @GetMapping("/biz/store/staff-roster")
    public Object staffRoster(
            @RequestHeader(BizContextFilter.STORE_HEADER) String store,
            @RequestParam(required = false) String storeNo,
            @RequestHeader(value = "X-Device-Id", required = false) @jakarta.validation.constraints.Size(max = 64) String deviceId,
            @RequestHeader(value = "X-App-Version", required = false) String appVersion,
            org.springframework.web.context.request.WebRequest web) {
        sameStore(store, storeNo);
        String tenant = SecurityUtils.requireUser().tenantNo();
        if (!newRosterClient(appVersion)) return roster.legacyRoster(tenant, BizContext.requireMerchantNo(), store);
        // 离线 PIN 资料只给绑在本店的设备（06 号契约 §6.6 第 3 点）；没带设备号或不是本店的设备照常给名册、不带资料
        boolean bound = deviceId != null && devices.boundTo(tenant, deviceId, store);
        var body = roster.roster(tenant, BizContext.requireMerchantNo(), store, bound);
        // ETag（If-None-Match 命中回 304、不带响应体）：带不带离线资料内容不同，所以把它算进去
        if (web.checkNotModified("\"" + body.version() + (bound ? "-d" : "") + "\"")) return null;
        return body;
    }

    /** 版本识别同 {@code ClientVersionGateFilter}（{@link ai.neargo.shop.platform.AppVersions}）；没带或认不出按旧版 */
    boolean newRosterClient(String appVersion) {
        return !newRosterMinVersion.isEmpty() && appVersion != null
                && ai.neargo.shop.platform.AppVersions.isVersion(appVersion)
                && ai.neargo.shop.platform.AppVersions.compare(appVersion, newRosterMinVersion) >= 0;
    }

    /**
     * 四类快照各一条字面路径（类别不是编号，不做路径变量：09-API设计 §0.6 把路径变量一律当编号）。
     * 由请求路径的最后一段决定取哪一类。
     */
    @PreAuthorize("@perm.memberOfSelectedStore(#store) and @apiActionGuard.check()")
    @GetMapping({"/biz/store/snapshots/members", "/biz/store/snapshots/beauty-services",
            "/biz/store/snapshots/beauty-products", "/biz/store/snapshots/dine-menu"})
    public SnapshotPage snapshot(@RequestHeader(BizContextFilter.STORE_HEADER) String store,
                                 jakarta.servlet.http.HttpServletRequest request,
                                 @RequestParam(required = false) String storeNo,
                                 @RequestParam(required = false) String cursor,
                                 @RequestParam(required = false) String since,
                                 @RequestParam(defaultValue = "200") int limit) {
        sameStore(store, storeNo);
        String uri = request.getRequestURI();
        String kind = uri.substring(uri.lastIndexOf('/') + 1);
        var source = sources.get(kind);
        // 使用与来源解析相同的路径片段，建单不能下载整店会员。
        if ("members".equals(kind) && !BizContext.current().can(BizPerms.CUSTOMER)) {
            throw BizException.of(ErrorCode.BIZ_ROLE_FORBIDDEN, BizPerms.labelOf(BizPerms.CUSTOMER));
        }
        if (source == null) throw BizException.of(ErrorCode.NOT_FOUND);
        if (limit < 1 || limit > 500) throw BizException.of(ErrorCode.BAD_REQUEST);

        LocalDateTime scanStart;
        LocalDateTime watermark;
        StoreSnapshotSource.Window window;
        if (cursor != null) {
            var p = SnapshotCursor.decodeCursor(cursor);
            scanStart = p.scanStart();
            watermark = p.since();
            window = new StoreSnapshotSource.Window(watermark, p.lastChangedAt(), p.lastKey());
        } else {
            scanStart = LocalDateTime.now().withNano(0);
            watermark = since == null ? null : SnapshotCursor.decodeSince(since).minusSeconds(OVERLAP_SECONDS);
            window = new StoreSnapshotSource.Window(watermark, null, null);
        }
        var scope = new StoreSnapshotSource.Scope(SecurityUtils.requireUser().tenantNo(),
                BizContext.requireMerchantNo(), store);
        var rows = source.page(scope, window, limit + 1);
        boolean more = rows.size() > limit;
        var page = more ? rows.subList(0, limit) : rows;
        List<Object> items = page.stream().map(StoreSnapshotSource.Row::item).toList();
        if (!more) return new SnapshotPage(items, null, SnapshotCursor.syncToken(scanStart));
        var last = page.get(page.size() - 1);
        return new SnapshotPage(items, SnapshotCursor.cursor(scanStart, watermark, last.changedAt(), last.key()), null);
    }

    private static void sameStore(String header, String query) {
        if (query != null && !query.equals(header)) throw BizException.of(ErrorCode.FORBIDDEN);
    }
}
