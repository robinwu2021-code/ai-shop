package ai.neargo.shop.food.service.impl;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.food.entity.FnbReturn;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.food.dto.CustomerBatchVO;
import ai.neargo.shop.food.dto.DiningBatchSummaryVO;
import ai.neargo.shop.food.dto.DiningBatchSummaryVO.OriginalBindingVO;
import ai.neargo.shop.food.dto.ListDiningBatchesQuery;
import ai.neargo.shop.food.mapper.DiningBatchQueryMapper;
import ai.neargo.shop.food.policy.OrderedSummary;
import ai.neargo.shop.food.service.DiningBatchQueryService;
import ai.neargo.shop.spi.trade.IndustryOrderPort;
import ai.neargo.shop.spi.user.StoreCardQueryPort;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** A separate repeatable-read transaction keeps count, source page and both bounded detail sets consistent. */
public class DiningBatchQueryServiceImpl implements DiningBatchQueryService {
    private final DiningBatchQueryMapper batches;
    private final StoreCardQueryPort stores;
    private final TransactionTemplate read;

    public DiningBatchQueryServiceImpl(DiningBatchQueryMapper batches,StoreCardQueryPort stores,
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager manager) {
        this.batches=batches; this.stores=stores; read=new TransactionTemplate(manager);
        read.setReadOnly(true); read.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }
    @Override public PageData<DiningBatchSummaryVO> list(String entity,String store,String actor,
            ListDiningBatchesQuery input) {
        key(entity); key(store); key(actor);
        var card=stores.cards(List.of(store)).get(store);
        if(card==null || !entity.equals(card.entityNo())) throw BizException.of(ErrorCode.FORBIDDEN);
        var query=input==null?new ListDiningBatchesQuery(null,null,null,null,null,null,null):input;
        int page=query.page()==null?1:query.page(),size=query.size()==null?20:query.size();
        if(page<1 || page>10000 || size<1 || size>100) bad();
        if(query.checkNo()!=null) key(query.checkNo());
        if(query.originalCheckNo()!=null) key(query.originalCheckNo());
        if(query.status()!=null && !Set.of("PREPARED","PLACING","UNKNOWN","BOUND","ACCEPTED",FnbReturn.CANCEL_PENDING,
                "CANCELLED","FAILED").contains(query.status())) bad();
        if(query.orderSource()!=null && !Set.of("POS","WAITER","KIOSK","QR","H5","APP")
                .contains(query.orderSource())) bad();
        if(query.businessDate()!=null && (query.businessDate().getYear()<1000 || query.businessDate().getYear()>9999))
            bad();
        if(TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Batch listing requires its own repeatable-read snapshot");
        return read.execute(tx -> {
            List<DiningBatchQueryMapper.MembershipRow> candidates = null;
            List<String> filter = null;
            if (query.checkNo() != null) {
                var owners = batches.checkCandidates(entity, store, List.of(query.checkNo()));
                candidates = batches.visible(entity, store, owners);
                filter = candidates.stream().filter(pair -> query.checkNo().equals(pair.checkNo()))
                        .map(DiningBatchQueryMapper.MembershipRow::batchNo).distinct().toList();
                if (filter.isEmpty()) return PageData.of(List.of(), 0, page, size);
            }
            // 只按当前账单查时，归属结果已经过门店与有效性校验，无需再用整批编号做一次计数。
            boolean currentOnly = filter != null && query.originalCheckNo() == null && query.status() == null
                    && query.businessDate() == null && query.orderSource() == null;
            long total = currentOnly ? filter.size() : batches.count(entity, store, query, filter);
            var rows=batches.page(entity,store,query,filter,(long)(page-1)*size,size);
            if(rows.size()>size || total<rows.size()) throw BizException.of(ErrorCode.CONFLICT);
            if(rows.isEmpty()) return PageData.of(List.of(),total,page,size);
            var numbers=rows.stream().map(DiningBatchQueryMapper.SourceRow::batchNo).toList();
            var selected = Set.copyOf(numbers);
            var memberships = candidates == null ? batches.currentChecks(entity, store, numbers)
                    : candidates.stream().filter(pair -> selected.contains(pair.batchNo())).toList();
            var bindings=batches.bindings(entity,store,numbers);
            if(memberships.size()>10000 || bindings.size()>10000) throw BizException.of(ErrorCode.CONFLICT);
            var current=memberships.stream().collect(Collectors.groupingBy(DiningBatchQueryMapper.MembershipRow::batchNo,
                    Collectors.mapping(DiningBatchQueryMapper.MembershipRow::checkNo,Collectors.toList())));
            // 当前桌与原桌不同就已有移动证据。相同或目标不可见时仍须查显式归属（包括同桌拆份）。
            var authoritative = new HashSet<String>();
            for (var row : rows) {
                if (current.getOrDefault(row.batchNo(), List.of()).stream()
                        .anyMatch(check -> !check.equals(row.originalCheckNo()))) {
                    authoritative.add(row.batchNo());
                }
            }
            var uncertain = numbers.stream().filter(number -> !authoritative.contains(number)).toList();
            if (!uncertain.isEmpty()) authoritative.addAll(batches.authoritative(entity, uncertain));
            var original=bindings.stream().collect(Collectors.groupingBy(DiningBatchQueryMapper.BindingRow::batchNo,
                    Collectors.mapping(k -> new OriginalBindingVO(k.bindingNo(),k.paymentRootNo(),k.storeOrderNo(),
                            k.bindingStatus()),Collectors.toList())));
            var records=rows.stream().map(row -> { var ordered=OrderedSummary.read(row.frozenRequest());
                return new DiningBatchSummaryVO(row.batchNo(),row.storeNo(),row.originalCheckNo(),
                    current.getOrDefault(row.batchNo(),List.of()).stream().distinct().sorted().toList(),
                    authoritative.contains(row.batchNo()), row.status(), row.orderSource(), row.businessDate(),
                    row.fulfillment(),
                    row.payMode(),row.quoteNo(),row.quoteHash(),UtcTime.instant(row.createdAt()),UtcTime.instant(row.acceptedAt()),
                    UtcTime.instant(row.scheduledAt()),row.version(),original.getOrDefault(row.batchNo(),List.of()),
                    table(row.tableNo(),ordered.tableNo()),ordered.quotedAmountMinor(),ordered.currency(),ordered.items(),
                    ordered.partyName()); }).toList();
            return PageData.of(records,total,page,size);
        });
    }
    private Supplier<IndustryOrderPort> orders=() -> null;
    /** 顾客列表要零售订单状态；没装时那一列为空。 */
    public DiningBatchQueryServiceImpl withOrders(Supplier<IndustryOrderPort> orders) {
        this.orders=orders; return this;
    }
    @Override public PageData<CustomerBatchVO> listMine(String buyer,int page,int size) {
        key(buyer);
        if(page<1 || page>10000 || size<1 || size>50) bad();
        record Page(long total,List<DiningBatchQueryMapper.MineRow> rows) { }
        // 顾客本人的单跨门店，按买家号取；归属就是这个条件，不套登录者的门店范围
        var found=DataScopeContext.executeWithoutScope(() -> read.execute(tx -> new Page(batches.countMine(buyer),
                batches.pageMine(buyer,(long)(page-1)*size,size))));
        if(found.rows().isEmpty()) return PageData.of(List.of(),found.total(),page,size);
        var cards=stores.cards(found.rows().stream().map(DiningBatchQueryMapper.MineRow::storeNo).distinct().toList());
        var statuses=statuses(buyer,found.rows().stream().map(DiningBatchQueryMapper.MineRow::orderNo)
                .filter(Objects::nonNull).distinct().toList());
        return PageData.of(found.rows().stream().map(row -> {
            var ordered=OrderedSummary.read(row.frozenRequest());
            var card=cards.get(row.storeNo());
            return new CustomerBatchVO(row.batchNo(),row.storeNo(),card==null?null:card.storeName(),
                    table(row.tableNo(),ordered.tableNo()),
                    row.fulfillment(),row.status(),row.orderNo()==null?null:statuses.get(row.orderNo()),
                    ordered.quotedAmountMinor(),ordered.currency(),UtcTime.instant(row.createdAt()),ordered.items());
        }).toList(),found.total(),page,size);
    }
    /** 零售暂时读不到不挡列表：顾客点进单子时会再读一次。 */
    private Map<String,String> statuses(String buyer,List<String> numbers) {
        var port=orders.get();
        if(port==null || numbers.isEmpty()) return Map.of();
        try {
            return port.statuses("MAIN",buyer,numbers);
        } catch(RuntimeException unavailable) {
            LOG.warn("order statuses unavailable for a customer batch list",unavailable);
            return Map.of();
        }
    }
    private static final Logger LOG=LoggerFactory.getLogger(DiningBatchQueryServiceImpl.class);
    /** 现在的桌：换过桌的以批次上的为准，早先没记的退到下单时的 */
    private static String table(String current,String ordered) { return current==null?ordered:current; }
    private static void key(String value) {
        if(value==null || value.isBlank() || value.length()>32 || !value.equals(value.strip())
                || value.codePoints().anyMatch(Character::isISOControl)) bad();
    }
    private static void bad() { throw BizException.of(ErrorCode.BAD_REQUEST); }
}
