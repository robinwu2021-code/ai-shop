package ai.neargo.shop.trade.order.projection;

import ai.neargo.shop.spi.trade.IndustryBatchCollectionPort;
import ai.neargo.shop.spi.trade.IndustryBatchCollectionPort.Batch;
import ai.neargo.shop.spi.trade.IndustryBatchCollectionPort.Share;
import ai.neargo.shop.spi.trade.IndustryBatchCollectionPort.Status;
import ai.neargo.shop.trade.order.mapper.DineBatchMapper;
import ai.neargo.shop.trade.order.mapper.DineBatchMapper.TableFee;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 先吃后付的一批菜收清没有、收了多少：问餐饮（{@link IndustryBatchCollectionPort}），结帐单付清没有看零售自己的。
 * 餐饮可能在别的进程，{@link #ask} 不要在交易库的事务里调。
 */
@Component
public class DineBatchCollections {

    private final ObjectProvider<IndustryBatchCollectionPort> batches;
    private final DineBatchMapper mapper;

    public DineBatchCollections(ObjectProvider<IndustryBatchCollectionPort> batches, DineBatchMapper mapper) {
        this.batches = batches;
        this.mapper = mapper;
    }

    /** 餐饮没开时没有这个来源 */
    public boolean available() {
        return batches.getIfAvailable() != null;
    }

    /** 批次号 → 由哪几张结帐单收；餐饮不认得的批次（例如后付外带）不在里面 */
    public Map<String, Batch> ask(String entityNo, String storeNo, Collection<String> batchNos) {
        var port = batches.getObject();
        var result = new HashMap<String, Batch>();
        var all = List.copyOf(Set.copyOf(batchNos));
        for (int from = 0; from < all.size(); from += IndustryBatchCollectionPort.MAX_BATCHES) {
            var some = all.subList(from, Math.min(all.size(), from + IndustryBatchCollectionPort.MAX_BATCHES));
            port.collections(entityNo, storeNo, some).forEach(b -> result.put(b.batchNo(), b));
        }
        return result;
    }

    /**
     * 批次号 → 随它计的整桌附加费。附加费不在各批的金额里，一张结帐单只算一次，归它第一行菜的那一批。
     *
     * @param paid 零售已经付清、餐饮还在「收款中」的结帐单
     */
    public Map<String, List<TableFee>> tableFees(Collection<Batch> batches, Set<String> paid) {
        var bills = batches.stream().flatMap(b -> b.shares().stream())
                .filter(s -> s.status() == Status.SETTLED
                        || s.status() == Status.COLLECTING && paid.contains(s.storeOrderNo()))
                .map(Share::storeOrderNo).filter(Objects::nonNull).distinct().toList();
        return bills.isEmpty() ? Map.of()
                : mapper.tableFees(bills).stream().collect(Collectors.groupingBy(TableFee::batchNo));
    }

    /** 餐饮还在「收款中」、而零售这边已经付清的那几张结帐单 */
    public Set<String> paidBills(Collection<Batch> batches) {
        var collecting = batches.stream().flatMap(b -> b.shares().stream())
                .filter(s -> s.status() == Status.COLLECTING).map(Share::storeOrderNo).distinct().toList();
        return collecting.isEmpty() ? Set.of() : Set.copyOf(mapper.paidOrders(collecting));
    }
}
