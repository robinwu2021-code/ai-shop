package ai.neargo.shop.food.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.food.dto.OperationVO;
import ai.neargo.shop.food.dto.StationContracts.CreateStationReq;
import ai.neargo.shop.food.dto.StationContracts.GetStationVO;
import ai.neargo.shop.food.dto.StationContracts.ListSkuRoutesReq;
import ai.neargo.shop.food.dto.StationContracts.ReplaceStationRoutesReq;
import ai.neargo.shop.food.dto.StationContracts.SkuRouteStationVO;
import ai.neargo.shop.food.dto.StationContracts.SkuRouteVO;
import ai.neargo.shop.food.dto.StationContracts.StationMutationVO;
import ai.neargo.shop.food.dto.StationContracts.StationRouteInput;
import ai.neargo.shop.food.dto.StationContracts.StationRoutesVO;
import ai.neargo.shop.food.dto.StationContracts.StationVO;
import ai.neargo.shop.food.dto.StationContracts.UpdateStationReq;
import ai.neargo.shop.food.entity.FnbOperationReceipt;
import ai.neargo.shop.food.service.support.ConfigReceipts;
import ai.neargo.shop.food.entity.FnbStation;
import ai.neargo.shop.food.mapper.FoodMappers.StationMapper;
import ai.neargo.shop.food.policy.DishProfiles;
import ai.neargo.shop.food.policy.FoodCommandFingerprint;
import ai.neargo.shop.food.service.StationService;
import ai.neargo.shop.food.service.support.ReleasingIdempotency;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import ai.neargo.shop.spi.product.GoodsCatalogQueryPort;
import ai.neargo.shop.spi.product.InventoryProductPort;
import ai.neargo.shop.spi.product.industry.StationRoutePort;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** Store policy locks serialize route edits with station enablement; remote SKU facts precede local transactions. */
public class StationServiceImpl implements StationService {
    /** 商品接口一次最多查这么多件。 */
    private static final int BATCH = 256;
    private final StationMapper heads;
    private final StationRoutePort routes;
    private final ConfigReceipts actions;
    private final RequestIdempotencyPort idem;
    private final ObjectMapper json;
    private final GoodsCatalogQueryPort catalog;
    private final TransactionTemplate write;
    private final TransactionTemplate read;
    private final TransactionTemplate product;
    private DishProfiles dishes;
    private Supplier<InventoryProductPort> skus = () -> null;

    public StationServiceImpl(StationMapper heads, StationRoutePort routes, ConfigReceipts actions,
            RequestIdempotencyPort idem, ObjectMapper json,
            PlatformTransactionManager manager, PlatformTransactionManager productManager,
            GoodsCatalogQueryPort catalog) {
        this.heads=heads; this.routes=routes; this.actions=actions; this.idem = ReleasingIdempotency.wrap(idem);
        this.json=json; this.catalog=catalog;
        write=new TransactionTemplate(manager);
        write.setIsolationLevel(TransactionDefinition.ISOLATION_SERIALIZABLE);
        read=new TransactionTemplate(manager); read.setReadOnly(true);
        read.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        product=new TransactionTemplate(productManager);
    }

    /** 只有按店列分单要用：菜品清单与商品的 SKU。 */
    @Autowired(required = false)
    public void setSkuSources(DishProfiles dishes, ObjectProvider<InventoryProductPort> skus) {
        this.dishes = dishes;
        this.skus = skus::getIfAvailable;
    }

    @Override public StationMutationVO createStation(String entity,String store,String actor,
            CreateStationReq input,String key) {
        context(entity,store,actor,key);
        if(input==null) bad();
        var req=new CreateStationReq(name(input.name()),type(input.stationType()));
        String scope=FoodCommandFingerprint.scope("CREATE_STATION",entity,store);
        String hash=FoodCommandFingerprint.hash("create-station:v1",json.writeValueAsString(req));
        return command(key,scope,actor,hash,StationMutationVO.class,() -> {
            lockStore(entity,store);
            var row=new FnbStation(); row.setEntityNo(entity); row.setStoreNo(store);
            row.setStationNo(BizKey.next("FSTA")); row.setName(req.name()); row.setStationType(req.stationType());
            row.setEnabled(true); row.setVersion(0L); heads.insert(row);
            record(entity,store,actor,key,"CREATE_STATION",row.getStationNo(),0,null,view(row));
            return new StationMutationVO(row.getStationNo(),0,"DRAFT");
        });
    }

    @Override public StationMutationVO updateStation(String entity,String store,String number,String actor,
            UpdateStationReq input,String key) {
        context(entity,store,actor,key); id(number);
        if(input==null || input.enabled()==null) bad();
        version(input.version());
        var req=new UpdateStationReq(input.version(),name(input.name()),type(input.stationType()),input.enabled());
        String scope=FoodCommandFingerprint.scope("UPDATE_STATION",entity,store);
        String hash=FoodCommandFingerprint.hash("update-station:v1",number,json.writeValueAsString(req));
        return command(key,scope,actor,hash,StationMutationVO.class,() -> {
            lockStore(entity,store); var row=head(entity,store,number,true);
            if(!req.version().equals(row.getVersion())) conflict();
            var before=view(row); row.setName(req.name()); row.setStationType(req.stationType());
            row.setEnabled(req.enabled());
            if(heads.updateById(row)!=1) conflict();
            record(entity,store,actor,key,"UPDATE_STATION",number,row.getVersion(),before,view(row));
            return new StationMutationVO(number,row.getVersion(),"DRAFT");
        });
    }

    @Override public GetStationVO getStation(String entity,String store,String number) {
        queryContext(entity,store); id(number);
        return DataScopeContext.executeWithoutScope(() ->
                read.execute(tx -> new GetStationVO(view(head(entity,store,number,false)))));
    }
    @Override public PageData<StationVO> listStations(String entity,String store,Integer inputPage,Integer inputSize) {
        queryContext(entity,store); int page=inputPage==null?1:inputPage; int size=inputSize==null?20:inputSize;
        if(page<1 || size<1 || size>100) bad();
        return DataScopeContext.executeWithoutScope(() -> read.execute(tx -> {
            var result=heads.selectPage(new Page<FnbStation>(page,size),Wrappers.<FnbStation>lambdaQuery()
                    .eq(FnbStation::getEntityNo,entity).eq(FnbStation::getStoreNo,store)
                    .orderByAsc(FnbStation::getStationNo));
            return PageData.of(result.getRecords().stream().map(StationServiceImpl::view).toList(),
                    result.getTotal(),page,size);
        }));
    }
    @Override public OperationVO replaceRoutes(String entity,String store,String sku,String actor,
            ReplaceStationRoutesReq input,String key) {
        context(entity,store,actor,key); id(sku);
        var req=normalize(input);
        String scope=FoodCommandFingerprint.scope("REPLACE_STATION_ROUTES",entity,store);
        String hash=FoodCommandFingerprint.hash("station-routes:v1",sku,json.writeValueAsString(req));
        var replay=completed(key,scope,actor,hash,OperationVO.class);
        if(replay.isPresent()) return replay.get();
        var fact=catalog.getSku(entity,store,sku);
        if(fact==null || !entity.equals(fact.entityNo()) || !store.equals(fact.storeNo())
                || !sku.equals(fact.skuNo()) || fact.goodsNo()==null || fact.goodsNo().isBlank() || fact.version()<0) {
            throw new IllegalStateException("Invalid original SKU identity");
        }
        // 工位与操作记录在行业库、路由在商品库：路由先提交，记录随外层行业事务提交；路由没写成时两边都回滚
        return command(key,scope,actor,hash,OperationVO.class,() -> {
            lockStore(entity,store);
            return product.execute(tx -> replace(entity,store,fact.goodsNo(),sku,actor,req,key));
        });
    }
    private OperationVO replace(String entity,String store,String goods,String sku,String actor,
            ReplaceStationRoutesReq req,String key) {
        var old=routes.routesOfSku(entity,store,sku,true);
        long current=counter(old);
        if(current!=req.version()) conflict();
        for(var target:req.routes()) {
            var row=heads.selectOne(Wrappers.<FnbStation>lambdaQuery().eq(FnbStation::getEntityNo,entity)
                    .eq(FnbStation::getStoreNo,store).eq(FnbStation::getStationNo,target.stationNo())
                    .last("FOR UPDATE"));
            if(row==null || !Boolean.TRUE.equals(row.getEnabled())) bad();
        }
        // A never-configured empty relation is a durable idempotent no-op at version zero.
        long next=old.isEmpty() && req.routes().isEmpty()?0:current+1;
        routes.replace(entity,store,goods,sku,next,req.routes().stream()
                .map(r -> new StationRoutePort.Route(sku,r.stationNo(),r.taskRole(),next,true)).toList());
        var after=new StationRoutesVO(sku,next,req.routes());
        String operation=record(entity,store,actor,key,"REPLACE_STATION_ROUTES",sku,next,routeView(sku,old),after);
        return new OperationVO(operation,"SUCCEEDED",next,sku);
    }
    @Override
    public PageData<SkuRouteVO> listSkuRoutes(String entity, String store, ListSkuRoutesReq req) {
        queryContext(entity, store);
        int page = req == null || req.page() == null ? 1 : req.page();
        int size = req == null || req.size() == null ? 20 : req.size();
        if (page < 1 || size < 1 || size > 100) bad();
        var rows = dishSkus(entity, store);
        Map<String, List<StationRoutePort.Route>> assigned = Map.of();
        if (req != null && Boolean.TRUE.equals(req.unassignedOnly())) {
            // 要先知道全部 SKU 分没分，才能算出总数和页
            assigned = routesBySku(entity, store, rows);
            var known = assigned;
            rows = rows.stream().filter(row -> known.getOrDefault(row.skuNo(), List.of()).stream()
                    .noneMatch(StationRoutePort.Route::active)).toList();
        }
        var shown = rows.stream().skip((long) (page - 1) * size).limit(size).toList();
        var routed = assigned.isEmpty() ? routesBySku(entity, store, shown) : assigned;
        var stations = stations(entity, store, shown.stream()
                .flatMap(row -> routed.getOrDefault(row.skuNo(), List.of()).stream())
                .filter(StationRoutePort.Route::active).map(StationRoutePort.Route::stationNo).distinct().toList());
        return PageData.of(shown.stream()
                .map(row -> skuRoute(row, routed.getOrDefault(row.skuNo(), List.of()), stations)).toList(),
                rows.size(), page, size);
    }

    private record DishSku(String skuNo, String goodsNo, String title, String spec, String dishKind) { }

    /** 本店的菜品 SKU，按商品、SKU 编号排；SKU 在各市场各有一行，只取一次。 */
    private List<DishSku> dishSkus(String entity, String store) {
        var source = skus.get();
        if (dishes == null || source == null) throw new IllegalStateException("SKU source is unavailable");
        var result = new ArrayList<DishSku>();
        for (var chunk : chunks(dishes.all(entity))) {
            var kinds = new HashMap<String, String>();
            chunk.forEach(dish -> kinds.put(dish.goodsNo(), dish.dishKind()));
            // 别家门店的商品查不出来，自然不进列表
            var titles = new HashMap<String, String>();
            catalog.getGoodsBatch(entity, store, List.copyOf(kinds.keySet()))
                    .forEach(goods -> titles.put(goods.goodsNo(), goods.title()));
            var seen = new HashSet<String>();
            if (titles.isEmpty()) continue;
            source.skusOfGoods(titles.keySet()).stream()
                    .filter(sku -> titles.containsKey(sku.goodsNo()) && seen.add(sku.skuNo()))
                    .map(sku -> new DishSku(sku.skuNo(), sku.goodsNo(), titles.get(sku.goodsNo()), sku.spec(),
                            kinds.get(sku.goodsNo())))
                    .sorted(Comparator.comparing(DishSku::goodsNo).thenComparing(DishSku::skuNo))
                    .forEach(result::add);
        }
        return result;
    }

    private Map<String, List<StationRoutePort.Route>> routesBySku(String entity, String store, List<DishSku> rows) {
        var result = new HashMap<String, List<StationRoutePort.Route>>();
        for (var goods : chunks(rows.stream().map(DishSku::goodsNo).distinct().toList())) {
            for (var route : routes.routesOfGoods(entity, store, goods)) {
                result.computeIfAbsent(route.skuNo(), sku -> new ArrayList<>()).add(route);
            }
        }
        return result;
    }

    private Map<String, FnbStation> stations(String entity, String store, List<String> numbers) {
        if (numbers.isEmpty()) return Map.of();
        return DataScopeContext.executeWithoutScope(() -> read.execute(tx -> heads.selectList(
                Wrappers.<FnbStation>lambdaQuery().eq(FnbStation::getEntityNo, entity)
                        .eq(FnbStation::getStoreNo, store).in(FnbStation::getStationNo, numbers))))
                .stream().collect(Collectors.toMap(FnbStation::getStationNo, Function.identity()));
    }

    private static SkuRouteVO skuRoute(DishSku row, List<StationRoutePort.Route> rows,
            Map<String, FnbStation> stations) {
        var view = routeView(row.skuNo(), rows);
        return new SkuRouteVO(row.skuNo(), row.goodsNo(), row.title(), row.spec(), row.dishKind(), view.version(),
                view.routes().stream().map(route -> {
                    var station = stations.get(route.stationNo());
                    return new SkuRouteStationVO(route.stationNo(), station == null ? null : station.getName(),
                            route.taskRole(), station != null && Boolean.TRUE.equals(station.getEnabled()));
                }).toList());
    }

    private static <T> List<List<T>> chunks(List<T> values) {
        var result = new ArrayList<List<T>>();
        for (int start = 0; start < values.size(); start += BATCH) {
            result.add(values.subList(start, Math.min(start + BATCH, values.size())));
        }
        return result;
    }

    @Override public StationRoutesVO getRoutes(String entity,String store,String sku) {
        queryContext(entity,store); id(sku);
        return routeView(sku,routes.routesOfSku(entity,store,sku,false));
    }

    private <T> T command(String key,String scope,String actor,String hash,Class<T> type,
            Supplier<T> action) {
        var replay=completed(key,scope,actor,hash,type);
        if(replay.isPresent()) return replay.get();
        try { return DataScopeContext.executeWithoutScope(() ->
                idem.execute(key,scope,actor,hash,type,() -> write.execute(tx -> action.get()))); }
        catch(ConcurrencyFailureException | DuplicateKeyException failure) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }
    private <T> Optional<T> completed(String key,String scope,String actor,String hash,Class<T> type) {
        return read.execute(tx -> idem.findCompleted(key,scope,actor,hash,type));
    }
    private void lockStore(String entity,String store) {
        if(heads.lockStore(entity,store).isEmpty()) throw BizException.of(ErrorCode.NOT_FOUND);
    }
    private FnbStation head(String entity,String store,String number,boolean lock) {
        var q=Wrappers.<FnbStation>lambdaQuery().eq(FnbStation::getEntityNo,entity)
                .eq(FnbStation::getStoreNo,store).eq(FnbStation::getStationNo,number);
        if(lock) q.last("FOR UPDATE");
        var row=heads.selectOne(q); if(row==null) throw BizException.of(ErrorCode.NOT_FOUND); return row;
    }
    private static StationVO view(FnbStation row) {
        return new StationVO(row.getStationNo(),row.getVersion(),"DRAFT",row.getStoreNo(),row.getName(),
                row.getStationType(),Boolean.TRUE.equals(row.getEnabled()),row.getPublishedRevisionNo());
    }
    private static long counter(List<StationRoutePort.Route> rows) {
        long v=rows.stream().mapToLong(StationRoutePort.Route::routeVersion).max().orElse(0);
        if(v<0 || v==Long.MAX_VALUE) conflict(); return v;
    }
    private static StationRoutesVO routeView(String sku,List<StationRoutePort.Route> rows) {
        return new StationRoutesVO(sku,counter(rows),rows.stream()
                .filter(StationRoutePort.Route::active)
                .map(r -> new StationRouteInput(r.stationNo(),r.taskRole()))
                .sorted(Comparator.comparing(StationRouteInput::taskRole).thenComparing(StationRouteInput::stationNo))
                .toList());
    }
    private String record(String entity,String store,String actor,String key,String action,String number,
            long version,Object before,Object after) {
        var audit=new FnbOperationReceipt(); audit.setEntityNo(entity); audit.setStoreNo(store);
        audit.setOperationNo(BizKey.next("FACT")); audit.setObjectType("STATION"); audit.setObjectNo(number);
        audit.setAction(action); audit.setOperatorNo(actor);
        audit.setRequestNo(FoodCommandFingerprint.hash(FoodCommandFingerprint.scope(action,entity,store),key));
        if(before!=null) audit.setRequestHash(FoodCommandFingerprint.hash(json.writeValueAsString(before)));
        audit.setResultHash(FoodCommandFingerprint.hash(json.writeValueAsString(after))); actions.record(audit);
        return audit.getOperationNo();
    }
    public static ReplaceStationRoutesReq normalize(ReplaceStationRoutesReq req) {
        if(req==null || req.routes()==null || req.routes().size()>100) bad(); version(req.version());
        var seen=new HashSet<StationRouteInput>();
        for(var r:req.routes()) {
            if(r==null) bad(); id(r.stationNo());
            if(r.taskRole()==null || !Set.of("MAKE","ASSEMBLE","PACK").contains(r.taskRole()) || !seen.add(r)) bad();
        }
        return new ReplaceStationRoutesReq(req.version(),req.routes().stream()
                .sorted(Comparator.comparing(StationRouteInput::taskRole).thenComparing(StationRouteInput::stationNo))
                .toList());
    }
    private static String name(String value) {
        if(value==null || value.isBlank() || value.trim().length()>64) bad(); return value.trim();
    }
    private static String type(String value) {
        if(value==null || !Set.of("HOT","COLD","BAR","PACK").contains(value)) bad(); return value;
    }
    private static void version(Long version) { if(version==null || version<0 || version==Long.MAX_VALUE) bad(); }
    private static void id(String value) {
        if(value==null || value.isBlank() || value.length()>32 || !value.equals(value.trim())) bad();
    }
    private static void context(String entity,String store,String actor,String key) {
        queryContext(entity,store); id(actor); if(key==null || key.isBlank() || key.length()>128) bad();
    }
    private static void queryContext(String entity,String store) {
        id(entity); id(store);
        if(TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Station operations cannot join an existing transaction");
    }
    private static void bad() { throw BizException.of(ErrorCode.BAD_REQUEST); }
    private static void conflict() { throw BizException.of(ErrorCode.CONFLICT); }
}
