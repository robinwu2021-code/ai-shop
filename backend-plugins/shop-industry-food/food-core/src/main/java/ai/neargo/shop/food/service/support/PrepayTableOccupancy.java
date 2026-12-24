package ai.neargo.shop.food.service.support;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.port.PrepayTableCarts;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 先付桌的占用历史（餐饮行业库-表清单 §9.1）：第一次下单写一行，再下单顺延，没付成就结束并直接空闲，
 * 用餐时长到了结束并转待清。
 *
 * <p>占用在行业库、批次在交易库，不能一起提交，所以不记增减，只问「这张桌现在还有没有在用餐的先付批次」再把占用
 * 改成对应的样子（{@link #settle}）。下单、作废批次之后各调一次，漏掉的由后台扫描补上；重复执行结果一样。
 */
public final class PrepayTableOccupancy {
    private static final Logger LOG = LoggerFactory.getLogger(PrepayTableOccupancy.class);

    private final PrepayDiningBatches batches;
    private final TableOccupancyOperations tables;
    private final Supplier<PrepayTableCarts> carts;
    private final AtomicLong occupancyCursor = new AtomicLong();
    private final AtomicLong batchCursor = new AtomicLong();

    public PrepayTableOccupancy(PrepayDiningBatches batches, TableOccupancyOperations tables,
            Supplier<PrepayTableCarts> carts) {
        this.batches = batches;
        this.tables = tables;
        this.carts = carts;
    }

    private Supplier<PrepayTableTransfer> transfers = () -> null;

    /** 装上后，换桌之后才落在原桌的单跟到新桌，不把待清的原桌重新占上。 */
    public PrepayTableOccupancy withTransfers(Supplier<PrepayTableTransfer> transfers) {
        this.transfers = transfers;
        return this;
    }

    private Supplier<EmptyPrepayChecks> checks = () -> null;

    /** 装上后，预约、候位入座的先付桌付了款，占用从那张空帐单转给先付单。 */
    public PrepayTableOccupancy withChecks(Supplier<EmptyPrepayChecks> checks) {
        this.checks = checks;
        return this;
    }

    /** 批次提交之后调：不让占用没写成影响已经成功的下单或撤单，下一轮扫描会补。 */
    public void afterBatchChanged(String entity, String store, String frozenRequest) {
        String tableNo = PrepayDiningBatches.tableOf(frozenRequest);
        if (tableNo == null) {
            return;
        }
        try {
            settle(entity, store, tableNo);
        } catch (RuntimeException later) {
            LOG.warn("FOOD prepay occupancy deferred: {} {}", tableNo, later.toString());
        }
    }

    /** 按批次把这张桌的先付占用改对；有改动返回真。 */
    public boolean settle(String entity, String store, String tableNo) {
        return DataScopeContext.executeWithoutScope(() -> {
            var dining = batches.dining(entity, store, tableNo);
            boolean occupied = tables.prepayOccupied(entity, tableNo);
            if (!dining.isEmpty()) {
                if (occupied) {
                    return false;
                }
                var transfer = transfers.get();
                if (transfer != null && transfer.follow(entity, store, tableNo)) {
                    return true;
                }
                if (takeSeat(entity, store, tableNo, dining)) {
                    return true;
                }
                var first = dining.getFirst();
                tables.openPrepay(entity, store, tableNo, first.getBatchNo(), first.getAcceptedAt(),
                        () -> !batches.dining(entity, store, tableNo).isEmpty());
                return true;
            }
            if (!occupied) {
                return false;
            }
            String reason = tables.endPrepay(entity, store, tableNo, row -> {
                if (!batches.dining(entity, store, tableNo).isEmpty()) {
                    return null;
                }
                return batches.acceptedSince(entity, store, tableNo, row.getStartedAt()) ? "EXPIRED" : "COMPENSATED";
            });
            var open = "EXPIRED".equals(reason) ? carts.get() : null;
            if (open != null) {
                open.closeOpen(entity, store, tableNo, "SYSTEM");
            }
            return reason != null;
        });
    }

    /**
     * 桌上坐着一张空的先付帐单（预约到店、候位入座）、客人已经付了款：作废空帐单，占用接着算这桌先付客人的。
     * 没付款之前不动，付不成时桌还是他们的。先作废帐单（交易库）再改占用（行业库），中断了由后台扫描接着做。
     */
    private boolean takeSeat(String entity, String store, String tableNo, List<FnbOrderBatch> dining) {
        var empty = checks.get();
        var seat = empty == null ? null : tables.soleSeat(entity, tableNo);
        // 入座之前下的单是上一桌客人的
        var paid = seat == null ? null : dining.stream()
                .filter(b -> "ACCEPTED".equals(b.getStatus()) && b.getCreatedAt() != null
                        && !b.getCreatedAt().isBefore(seat.getStartedAt()))
                .findFirst().orElse(null);
        if (paid == null || !empty.closeEmpty(entity, store, seat.getCheckNo())) {
            return false;
        }
        tables.seatToPrepay(entity, store, seat, paid.getBatchNo());
        return true;
    }

    /** 后台扫描：到时的结束；有在用餐的批次却没有占用的（上线前的旧单、下单后没写成的）补上。返回改了的桌数。 */
    public int recover(int limit) {
        return DataScopeContext.executeWithoutScope(() -> {
            int changed = 0;
            var open = tables.prepayAfter(occupancyCursor.get(), limit);
            occupancyCursor.set(open.size() < limit ? 0 : open.getLast().id());
            for (var row : open) {
                changed += row.storeNo() != null && settled(row.entityNo(), row.storeNo(), row.tableNo()) ? 1 : 0;
            }
            var recent = batches.candidatesAfter(batchCursor.get(), limit);
            batchCursor.set(recent.size() < limit ? 0 : recent.getLast().getId());
            for (var batch : recent) {
                String tableNo = PrepayDiningBatches.tableOf(batch);
                // 待清、已经有人坐的桌不补：客人已经走了，或占着的是别的来源
                if (tableNo != null && idle(batch.getEntityNo(), batch.getStoreNo(), tableNo)) {
                    changed += settled(batch.getEntityNo(), batch.getStoreNo(), tableNo) ? 1 : 0;
                } else if (tableNo != null && seated(batch.getEntityNo(), batch.getStoreNo(), tableNo)) {
                    changed++;
                } else if (tableNo != null && transfers.get() != null) {
                    changed += transfers.get().follow(batch.getEntityNo(), batch.getStoreNo(), tableNo) ? 1 : 0;
                }
            }
            return changed;
        });
    }

    private boolean seated(String entity, String store, String tableNo) {
        try {
            return takeSeat(entity, store, tableNo, batches.dining(entity, store, tableNo));
        } catch (RuntimeException later) {
            LOG.warn("FOOD prepay seat skipped: {} {}", tableNo, later.toString());
            return false;
        }
    }

    private boolean idle(String entity, String store, String tableNo) {
        var rows = tables.tableRows(entity, store, List.of(tableNo));
        return rows.size() == 1 && "IDLE".equals(rows.getFirst().getTurnoverState());
    }

    private boolean settled(String entity, String store, String tableNo) {
        try {
            return settle(entity, store, tableNo);
        } catch (RuntimeException later) {
            LOG.warn("FOOD prepay occupancy skipped: {} {}", tableNo, later.toString());
            return false;
        }
    }
}
