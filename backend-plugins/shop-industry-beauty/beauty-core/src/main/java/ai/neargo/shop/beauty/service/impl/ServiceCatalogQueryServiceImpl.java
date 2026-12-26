package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.beauty.BeautyTenant;
import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.beauty.dto.PublicServiceBriefVO;
import ai.neargo.shop.beauty.dto.PublicServiceListVO;
import ai.neargo.shop.beauty.dto.PublicServiceVO;
import ai.neargo.shop.beauty.dto.PublicSalesCatalogVO;
import ai.neargo.shop.beauty.dto.ServiceSalesVO;
import ai.neargo.shop.spi.product.StoreSalesCatalogPort;
import ai.neargo.shop.beauty.dto.PublicStoreVO;
import ai.neargo.shop.beauty.dto.PublishServiceDefinitionVersionReq;
import ai.neargo.shop.beauty.dto.PublishStorePolicyVersionReq;
import ai.neargo.shop.beauty.dto.ServiceDetailQuery;
import ai.neargo.shop.beauty.dto.ServiceDetailVO;
import ai.neargo.shop.beauty.entity.BtyStorePolicy;
import ai.neargo.shop.beauty.entity.BtyStorePolicyVersion;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.service.ServiceCatalogQueryService;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.spi.product.ServiceCatalogFactsInternalApi;
import ai.neargo.shop.spi.product.ServiceCatalogFactsPort;
import ai.neargo.shop.spi.product.ServiceDefinitionPort;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;

/** Fetches remote owner facts before a short, consistent read of private, effective beauty snapshots. */
public class ServiceCatalogQueryServiceImpl implements ServiceCatalogQueryService {
    private final BeautyMappers.StorePolicyMapper policies;
    private final BeautyMappers.StorePolicyVersionMapper policyVersions;
    private final ServiceDefinitions definitions;
    private final ObjectProvider<ServiceCatalogFactsPort> facts;
    private final StorePrices prices;
    private final ObjectMapper json;

    public ServiceCatalogQueryServiceImpl(BeautyMappers.StorePolicyMapper policies,
            BeautyMappers.StorePolicyVersionMapper policyVersions, ServiceDefinitions definitions,
            ObjectProvider<ServiceCatalogFactsPort> facts, StorePrices prices, ObjectMapper json) {
        this.policies = policies;
        this.policyVersions = policyVersions;
        this.definitions = definitions;
        this.facts = facts;
        this.prices = prices;
        this.json = json;
    }

    @Override
    public PublicStoreVO getPublicStore(String storeNo) {
        outsideTransaction();
        new ServiceCatalogFactsInternalApi.StoreLookup(storeNo);
        var store = facts.getObject().store(storeNo);
        validateStore(storeNo, store);
        Instant now = Instant.now();
        var market = prices.market(store.entityNo());
        return read(() -> publicStore(store, market, now));
    }

    @Override
    public PublicServiceVO getPublicService(String skuNo, ServiceDetailQuery query) {
        return detail(null, null, skuNo, query).service();
    }

    @Override
    public PublicServiceListVO listPublicServices(String storeNo) {
        outsideTransaction();
        var found = facts.getObject().services(storeNo);
        validateStore(storeNo, found.store());
        if (!"ACTIVE".equals(found.store().status())) { throw BizException.of(ErrorCode.NOT_FOUND); }
        Instant now = Instant.now();
        var market = prices.market(found.store().entityNo());
        // 默认行的 SKU 号是空串，覆盖行是它自己的
        var published = new HashMap<List<String>, ServiceDefinitions.Snapshot>();
        definitions.list(found.store().entityNo(), storeNo, now)
                .forEach(each -> published.put(List.of(each.definitionNo(), each.skuNo()), each));
        var catalog = found.store().catalog();
        var places = new HashMap<String, StoreSalesCatalogPort.Entry>();
        if (catalog.configured()) {
            catalog.definition().entries().forEach(entry -> places.put(entry.skuNo(), entry));
        }
        var rows = new ArrayList<PublicServiceBriefVO>();
        for (var item : found.services()) {
            // 标价 0 元的约不了，见 BeautyReasons.SERVICE_PRICE_ZERO
            if (item.priceMinor() == 0) { continue; }
            var definition = published.getOrDefault(List.of(item.goodsNo(), item.skuNo()),
                    published.get(List.of(item.goodsNo(), ServiceDefinitionPort.DEFAULT_SKU)));
            if (definition == null || !definition.active()) { continue; }
            var entry = places.get(item.skuNo());
            rows.add(new PublicServiceBriefVO(item.skuNo(), item.goodsNo(), item.title(), item.spec(), item.cover(),
                    item.priceMinor(), definition.duration().minutes(), entry == null ? null : entry.groupKey(),
                    entry == null ? List.of() : entry.windows()));
        }
        if (catalog.configured()) {
            var groups = catalog.definition().groups().stream().map(StoreSalesCatalogPort.Group::key).toList();
            var entries = catalog.definition().entries();
            rows.sort(Comparator.<PublicServiceBriefVO>comparingInt(row ->
                            row.groupKey() == null ? groups.size() : groups.indexOf(row.groupKey()))
                    .thenComparingInt(row -> entries.indexOf(places.get(row.skuNo()))));
        }
        return read(() -> new PublicServiceListVO(publicStore(found.store(), market, now), rows));
    }

    @Override
    public ServiceDetailVO getService(String entityNo, String currentStoreNo, String actorNo,
            String skuNo, ServiceDetailQuery query) {
        // 主体、门店、操作人与查询已由接入边界给出（当前上下文或内部协议记录），这里只核对门店一致
        if (!currentStoreNo.equals(query.storeNo())) { throw BizException.of(ErrorCode.FORBIDDEN); }
        return detail(entityNo, currentStoreNo, skuNo, query);
    }

    private ServiceDetailVO detail(String entity, String storeNo, String skuNo, ServiceDetailQuery query) {
        outsideTransaction();
        new ServiceCatalogFactsInternalApi.ServiceLookup(query.storeNo(), skuNo);
        var product = facts.getObject().service(query.storeNo(), skuNo);
        if (product == null) { throw BizException.of(ErrorCode.NOT_FOUND); }
        validateStore(query.storeNo(), product.store());
        if (!"ACTIVE".equals(product.store().status()) || !skuNo.equals(product.skuNo())
                || product.goodsNo() == null || product.durationMin() < 1 || product.priceMinor() < 0) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        if (entity != null && (!entity.equals(product.store().entityNo())
                || !storeNo.equals(product.store().storeNo()))) { throw BizException.of(ErrorCode.FORBIDDEN); }
        var catalog = product.store().catalog();
        var entry = catalog.configured() ? catalog.definition().visibleEntry(skuNo) : null;
        if (catalog.configured() && entry == null) { throw BizException.of(ErrorCode.NOT_FOUND); }
        Instant now = Instant.now();
        var sales = catalog.configured()
                ? new ServiceSalesVO(catalog.versionNo(), entry.groupKey(), entry.position(),
                        catalog.definition().timezone(), entry.salesMode(), entry.windows(),
                        entry.saleableAt(now, catalog.definition().timezone()))
                : new ServiceSalesVO(null, null, 0, null, StoreSalesCatalogPort.SalesMode.UNRESTRICTED,
                        List.of(), true);
        // 服务定义归商品域：在美业的读事务之外取（TDD-美业域迁移新库 §2.8 P5）
        var definition = definitions.current(product.store().entityNo(), product.store().storeNo(), product.skuNo());
        if (definition == null || !definition.active() || definition.publishedAt().isAfter(now)
                || definition.duration().minutes() != product.durationMin()) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        var market = prices.market(product.store().entityNo());
        return read(() -> {
            var store = publicStore(product.store(), market, now);
            var service = new PublicServiceVO(product.store().storeNo(), product.skuNo(), product.goodsNo(),
                    product.title(), product.cover(), product.priceMinor(), definition.definitionVersionNo(),
                    definition.duration(), definition.notes(), store, sales,
                    product.spec());
            return new ServiceDetailVO(service, definition.definitionNo(), definition.revision());
        });
    }

    private PublicStoreVO publicStore(ServiceCatalogFactsPort.Store store, MarketPort.MarketBrief market,
            Instant now) {
        var head = policies.selectOne(BtyStorePolicy.beautyQuery()
                .eq(BtyStorePolicy::getTenantNo, BeautyTenant.NO).eq(BtyStorePolicy::getEntityNo, store.entityNo())
                .eq(BtyStorePolicy::getStoreNo, store.storeNo()).eq(BtyStorePolicy::getStatus, BtyStorePolicy.ACTIVE));
        if (head == null) { throw BizException.of(ErrorCode.NOT_FOUND); }
        var version = policyVersions.selectOne(BtyStorePolicyVersion.beautyQuery()
                .eq(BtyStorePolicyVersion::getTenantNo, BeautyTenant.NO)
                .eq(BtyStorePolicyVersion::getEntityNo, store.entityNo())
                .eq(BtyStorePolicyVersion::getPolicyNo, head.getPolicyNo())
                .le(BtyStorePolicyVersion::getEffectiveAt, LocalDateTime.ofInstant(now, ZoneOffset.UTC))
                .orderByDesc(BtyStorePolicyVersion::getEffectiveAt, BtyStorePolicyVersion::getRevisionIndex)
                .last("LIMIT 1"));
        if (version == null) { throw BizException.of(ErrorCode.NOT_FOUND); }
        var cancel = json.readValue(version.getCancelRule(), PublishStorePolicyVersionReq.CancellationRule.class);
        var modes = json.readValue(version.getAllowedModes(), String[].class);
        return new PublicStoreVO(store.storeNo(), store.name(), store.logo(), store.status(), store.openHours(),
                store.address(), version.getPolicyVersionNo(), version.getEffectiveAt().atOffset(ZoneOffset.UTC),
                new PublishStorePolicyVersionReq.Policy(version.getBookingAheadDays(), cancel, Set.of(modes)),
                store.catalog().configured() ? new PublicSalesCatalogVO(store.catalog().versionNo(),
                        store.catalog().validFrom(), store.catalog().definition().timezone(),
                        store.catalog().definition().groups().stream().filter(g -> g.visible()).toList())
                        : new PublicSalesCatalogVO(null, null, null, List.of()),
                market.currency(), market.timeZone(), store.publicPhone());
    }

    private void validateStore(String requested, ServiceCatalogFactsPort.Store store) {
        if (store == null || !requested.equals(store.storeNo()) || store.entityNo() == null
                || store.entityNo().isBlank() || store.catalog() == null
                || !store.entityNo().equals(store.catalog().entityNo())
                || !store.storeNo().equals(store.catalog().storeNo())
                || store.catalog().configured() && store.catalog().definition() == null
                || !("ACTIVE".equals(store.status()) || "READONLY".equals(store.status()))) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
    }
    private void outsideTransaction() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Catalog lookup must start outside a caller transaction");
        }
    }
    /**
     * 不开事务（清单 M1）：门店策略在行业库、定义在商品库，两库各读各的，没有一个事务能同时包住；
     * 原来那个可重复读事务开在交易句柄上，生产上一条读都没包到。
     */
    private <T> T read(Supplier<T> operation) {
        return DataScopeContext.executeWithoutScope(operation::get);
    }
}
