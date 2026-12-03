package ai.neargo.shop.merchant.booking.port;

import ai.neargo.shop.merchant.booking.policy.RsvPlatformJoin;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.merchant.dto.ResourceCommandScopeRow;
import ai.neargo.shop.merchant.booking.policy.ResourceOccupationGuard;
import ai.neargo.shop.merchant.booking.mapper.BookingMappers.ResourceMapper;
import ai.neargo.shop.merchant.booking.mapper.BookingReadTables;
import ai.neargo.shop.spi.resource.ResourceFactsPort;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Canonical identity plus current anonymous actual use; neither grants capacity admission or qualification. */
@Component
public class ResourceFactsPortImpl implements ResourceFactsPort {
    private final ResourceMapper resources;
    private final ResourceOccupationGuard occupations;
    private final RsvResourceCapacityRead canonical;
    private final RsvPlatformJoin platform;

    public ResourceFactsPortImpl(ResourceMapper resources, ResourceOccupationGuard occupations,
            ObjectProvider<RsvResourceCapacityRead> canonical, RsvPlatformJoin platform) {
        this.occupations = occupations;
        this.platform = platform;
        this.resources = resources;
        this.canonical = canonical.getIfAvailable();
    }

    @Override
    public List<ResourceFact> getBatch(Query query) {
        Objects.requireNonNull(query, "query");
        return DataScopeContext.executeWithoutScope(() -> canonical == null ? load(query)
                : canonical.snapshot(() -> BookingReadTables.read(() -> load(query))));
    }

    private List<ResourceFact> load(Query query) {
        var at = LocalDateTime.ofInstant(query.at(), ZoneOffset.UTC);
        var rows = platform.effectiveFacts(query.tenantNo(), query.entityNo(), query.storeNo(),
                resources.selectActiveByNos(query.tenantNo(), query.entityNo(), query.resourceNos()), at);
        if (rows.size() > 200) {
            throw new IllegalStateException("too many effective resource facts");
        }
        Map<String, Long> actual = canonical == null ? Map.of() : canonical.actualUsed(query.tenantNo(),
                query.entityNo(), rows.stream().map(row -> row.resourceNo()).distinct().toList(), at);
        var identities = new HashSet<String>();
        List<ResourceFact> result = new ArrayList<>();
        for (var row : rows) {
            if (!identities.add(row.resourceNo())) {
                throw new IllegalStateException("ambiguous effective resource employment");
            }
            result.add(new ResourceFact(row.resourceNo(), Type.valueOf(row.resourceType()), row.storeNo(),
                    row.personnelNo(), row.name(), row.capacity(), row.openOccupied(),
                    canonical == null ? occupations.currentUsed(
                            new ResourceCommandScopeRow(row.tenantNo(), row.entityNo(), row.sourceStoreNo()),
                            row.resourceNo(), at) : actual.getOrDefault(row.resourceNo(), 0L)));
        }
        return List.copyOf(result);
    }
}
