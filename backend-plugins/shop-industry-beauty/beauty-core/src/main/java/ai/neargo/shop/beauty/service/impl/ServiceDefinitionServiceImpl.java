package ai.neargo.shop.beauty.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.beauty.dto.PublishServiceDefinitionVersionReq;
import ai.neargo.shop.beauty.dto.ServiceDefinitionQuery;
import ai.neargo.shop.beauty.dto.ServiceDefinitionVO;
import ai.neargo.shop.beauty.dto.ServiceDefinitionVersionVO;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.service.ServiceDefinitionService;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.idem.IdempotencyScope;
import ai.neargo.shop.spi.product.ServiceProductFactsPort;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 美业的服务定义发布与查询。定义本身归商品域（TDD-美业域迁移新库 §2.8 P5），经 {@link ServiceDefinitions} 读写；
 * 发布入口留在美业，美业的幂等键作为商品侧的操作号（{@code source_ref}），重放回到同一版本。
 *
 * <p>防重只在商品库一处（清单 H3）：不再写主库 {@code sys_idempotent}——那张回执与商品库的定义不在一个事务里，
 * 失败时占位不释放，24 小时内同键重试都被当成并发请求拒绝。同键改了内容的，由「回来的版本是不是这次请求发的」拒绝。
 */
public class ServiceDefinitionServiceImpl implements ServiceDefinitionService {
    private final ServiceDefinitions definitions;
    private final ObjectProvider<ServiceProductFactsPort> products;

    public ServiceDefinitionServiceImpl(ServiceDefinitions definitions,
            ObjectProvider<ServiceProductFactsPort> products) {
        this.definitions = definitions;
        this.products = products;
    }

    @Override
    public ServiceDefinitionVersionVO publishDefinitionVersion(String entityNo, String currentStoreNo, String actorNo,
            PublishServiceDefinitionVersionReq req, String idempotencyKey) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Definition publication must start outside a caller transaction");
        }
        identity("PUBLISH_DEFINITION", entityNo, currentStoreNo, actorNo);
        String key = IdempotencyScope.requireKey(idempotencyKey);
        if (req == null) { throw BizException.of(ErrorCode.BAD_REQUEST); }
        ServiceProductFactsPort.Fact product;
        try {
            product = products.getObject().get(entityNo, currentStoreNo, req.skuNo());
        } catch (RuntimeException unavailable) {
            // 商品事实暂时取不到：已经发成功的那一版仍按重放回答（客户端没收到回应时会重试），否则照样失败
            var replay = DataScopeContext.executeWithoutScope(() -> definitions.byVersion(entityNo, currentStoreNo,
                    req.skuNo(), ServiceDefinitions.versionNo(Math.toIntExact(req.expectedRevision() + 1))));
            if (replay != null && replay.hash().equals(definitions.hash(req))) { return view(replay); }
            throw unavailable;
        }
        validateProduct(entityNo, currentStoreNo, req, product);
        ServiceDefinitions.Snapshot published;
        try {
            published = DataScopeContext.executeWithoutScope(() ->
                    definitions.publish(entityNo, currentStoreNo, actorNo, req, IdempotencyScope.requestHash(key)));
        } catch (DuplicateKeyException | ConcurrencyFailureException conflict) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        // 新发的一版必然是「期望版本 + 1、内容即本次请求」；同键重放回到原版本，内容不同（改了内容复用旧键）就拒绝
        if (published.revision() != req.expectedRevision() + 1 || !published.hash().equals(definitions.hash(req))) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        return view(published);
    }

    private static ServiceDefinitionVersionVO view(ServiceDefinitions.Snapshot published) {
        return new ServiceDefinitionVersionVO(published.definitionNo(), published.definitionVersionNo(),
                published.revision(), published.hash());
    }

    /** 时长归服务定义（发布后镜像到商品），这里只核归属与技能引用。 */
    private void validateProduct(String entity, String store, PublishServiceDefinitionVersionReq req,
            ServiceProductFactsPort.Fact product) {
        if (product == null) { throw BizException.of(ErrorCode.NOT_FOUND); }
        if (!entity.equals(product.entityNo()) || !store.equals(product.storeNo())
                || !req.skuNo().equals(product.skuNo())) { throw BizException.of(ErrorCode.FORBIDDEN); }
        if (req.requirements().stream().anyMatch(row -> row.skillGoodsNo() != null
                && !row.skillGoodsNo().equals(product.goodsNo()))) { throw BizException.of(ErrorCode.BAD_REQUEST); }
    }

    @Override
    public PageData<ServiceDefinitionVO> listDefinitions(String entityNo, String currentStoreNo, String actorNo,
            ServiceDefinitionQuery query) {
        identity("LIST_DEFINITIONS", entityNo, currentStoreNo, actorNo);
        if (query == null || query.page() < 1 || query.size() < 1 || query.size() > 100
                || query.skuNo() != null && (query.skuNo().isBlank() || query.skuNo().length() > 32)) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        if (query.storeNo() != null && !currentStoreNo.equals(query.storeNo())) {
            throw BizException.of(ErrorCode.FORBIDDEN);
        }
        Instant at = query.at() == null ? Instant.now() : query.at().toInstant();
        List<ServiceDefinitions.Snapshot> rows = definitions.list(entityNo, currentStoreNo, at).stream()
                .filter(ServiceDefinitions.Snapshot::active).toList();
        if (query.skuNo() != null) {
            // 某个 SKU：有覆盖行用覆盖行，否则用默认行（商品号由覆盖行或唯一的默认行给出）
            var own = rows.stream().filter(row -> query.skuNo().equals(row.skuNo())).findFirst();
            rows = own.isPresent() ? List.of(own.get()) : List.of();
            if (own.isEmpty()) {
                var current = definitions.current(entityNo, currentStoreNo, query.skuNo());
                if (current != null && current.active() && !current.publishedAt().isAfter(at)) {
                    rows = List.of(current);
                }
            }
        }
        // revision 给「现在」的版本号（下一次发布的期望版本），effectiveRevision 给 at 时刻生效的那一版
        Map<String, Long> heads = new java.util.HashMap<>();
        for (var head : definitions.list(entityNo, currentStoreNo, LATEST)) {
            heads.merge(head.definitionNo(), head.revision(), Math::max);
        }
        long from = (long) (query.page() - 1) * query.size();
        var page = rows.stream().skip(from).limit(query.size())
                .map(row -> view(currentStoreNo, row, heads.getOrDefault(row.definitionNo(), row.revision()))).toList();
        return new PageData<>(page, rows.size(), query.page(), query.size());
    }

    /** 「现在」：取各商品最新一版用的时刻上界。 */
    private static final Instant LATEST = Instant.parse("9999-12-31T00:00:00Z");

    private ServiceDefinitionVO view(String store, ServiceDefinitions.Snapshot row, long head) {
        return new ServiceDefinitionVO(row.definitionNo(), store, row.skuNo(), head,
                row.definitionVersionNo(), row.revision(), row.publishedAt().atOffset(ZoneOffset.UTC),
                row.duration(), row.inputs(), row.hash(), row.notes());
    }

    private String identity(String operation, String entity, String store, String actor) {
        if (actor == null || actor.isBlank()) { throw BizException.of(ErrorCode.BAD_REQUEST); }
        return IdempotencyScope.endpoint("BEAUTY", operation, entity, store);
    }
}
