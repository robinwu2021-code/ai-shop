package ai.neargo.shop.trade.order.refund.service.impl;

import ai.neargo.shop.trade.order.StoreOrderValues;
import ai.neargo.shop.trade.order.entity.OrdRefundExecution;
import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.spi.points.PointsRefundPort;
import ai.neargo.shop.spi.settle.SettlePort;
import ai.neargo.shop.spi.settle.SettlePort.RefundEvidence;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.order.mapper.OrderPointsBindingMapper;
import ai.neargo.shop.trade.order.mapper.OrderPointsRefundBindingMapper;
import ai.neargo.shop.trade.order.mapper.PaymentMapper;
import ai.neargo.shop.trade.order.mapper.RefundExecutionMapper;
import ai.neargo.shop.trade.order.mapper.RefundLedgerMapper;
import ai.neargo.shop.trade.order.refund.model.LedgerResult;
import ai.neargo.shop.trade.order.refund.model.RefundPlan;
import ai.neargo.shop.trade.order.refund.policy.LineShares;
import ai.neargo.shop.trade.order.refund.port.impl.MybatisRefundLedgerStore;
import ai.neargo.shop.trade.order.refund.service.RefundExecutionService;
import ai.neargo.shop.trade.order.refund.service.RefundLedger;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/** Holds source capacity without calling a bank; all source changes commit in the platform transaction. */
@Service("orderPointsRefundExecutionService")
@Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER)
public class RefundExecutionServiceImpl implements RefundExecutionService {
    private final RefundExecutionMapper store;
    private final RefundLedgerMapper ledgerStore;
    private final PaymentMapper orders;
    private final OrderPointsRefundBindingMapper pointsRefunds;
    private final OrderPointsBindingMapper pointsBindings;
    private final SettlePort settle;
    private final ai.neargo.shop.trade.order.refund.service.RefundObligationService obligations;
    private final ai.neargo.shop.spi.platform.PlatformSwitchPort flags;
    private final boolean closureEnabled;
    private final ObjectMapper json=new ObjectMapper();
    public RefundExecutionServiceImpl(RefundExecutionMapper store,RefundLedgerMapper mapper,SettlePort settle,
                                      PaymentMapper orders,OrderPointsRefundBindingMapper pointsRefunds,
                                      OrderPointsBindingMapper pointsBindings,
                                      ai.neargo.shop.trade.order.refund.service.RefundObligationService obligations,
                                      ai.neargo.shop.spi.platform.PlatformSwitchPort flags,
                                      @org.springframework.beans.factory.annotation.Value("${shop.refund.closure.enabled:false}") boolean closureEnabled) {
        this.obligations=obligations; this.flags=flags; this.closureEnabled=closureEnabled;
        this.store=store; this.ledgerStore=mapper; this.settle=settle; this.orders=orders;
        this.pointsRefunds=pointsRefunds;
        this.pointsBindings=pointsBindings;
    }
    @Override public Execution inspect(String as) {
        return DataScopeContext.executeWithoutScope(() -> {
            if (store.execution(as)==null) { return null; }
            var head=locked(as);
            return new Execution(preparation(head),snapshot(head).plan(),(String)head.get("cash_payment_no"));
        });
    }
    @Override public List<String> pendingNos(int limit) {
        return DataScopeContext.executeWithoutScope(() -> {
            require(limit>0 && limit<=1000,"REFUND_EXECUTION_LIMIT_INVALID");
            var nos=store.pendingNos(limit);
            long now=System.currentTimeMillis();
            for (String as:nos) { store.attempted(as,now); }
            return nos;
        });
    }
    @Override public Preparation prepare(String as,RefundPlan plan) {
        return DataScopeContext.executeWithoutScope(() -> {
            require(as!=null && !as.isBlank() && plan!=null,"REFUND_EXECUTION_INPUT_INVALID");
            var sub=store.lockSub(plan.subOrderNo());
            require(sub!=null,"REFUND_EXECUTION_SOURCE_UNKNOWN");
            require(!StoreOrderValues.Admission.MANUAL_OFFLINE.equals(sub.getAdmissionKind()),"MANUAL_SERVICE_FINANCIAL_CONFLICT");
            var prior=store.lockExecution(as);
            if (prior!=null) {
                require(snapshot(prior).plan().equals(plan),"REFUND_EXECUTION_INPUT_CONFLICT");
                require(!"ABORTED".equals(prior.get("state")),"REFUND_EXECUTION_ABORTED");
                return preparation(prior);
            }
            var afterSale=store.lockAfterSale(as);
            require(afterSale!=null && plan.subOrderNo().equals(afterSale.getStoreOrderNo())
                    && sub.getUserNo().equals(afterSale.getUserNo()),"REFUND_EXECUTION_SUBJECT_MISMATCH");
            require("REFUNDING".equals(afterSale.getStatus()) && "CASH".equals(afterSale.getRefundMode()),
                    "REFUND_EXECUTION_SOURCE_NOT_READY");
            long approved=afterSale.getApprovedMinor()==null?afterSale.getRefundMinor():afterSale.getApprovedMinor();
            require(plan.totalMinor()==approved,"REFUND_EXECUTION_APPROVAL_MISMATCH");
            capacity(sub,store.items(plan.subOrderNo()),plan);
            var root=orders.selectOne(Wrappers.<OrdOrder>lambdaQuery()
                    .eq(OrdOrder::getPayGroupNo,sub.getPayGroupNo()).last("LIMIT 1"));
            String currency=pointsIntegrated(sub)
                    ? root.getCurrency() : settle.paymentCurrency(sub.getPayGroupNo());
            require(currency!=null && !currency.isBlank(),"REFUND_EXECUTION_CURRENCY_UNKNOWN");
            require(sub.getStoreNo()!=null && !sub.getStoreNo().isBlank(),"REFUND_EXECUTION_STORE_REQUIRED");
            var frozen=new Snapshot(as,sub.getPayGroupNo(),sub.getUserNo(),sub.getStoreNo(),currency,plan);
            String payload=json.writeValueAsString(frozen);
            store.create(as,plan.subOrderNo(),hash(payload),payload);
            boolean versioned=closureEnabled && obligations.hasScope(sub.getPayGroupNo());
            require(store.pinClosure(as,versioned?2:1,versioned && flags.bool("refund.return-coupon",true))==1,
                    "REFUND_CLOSURE_PROTOCOL_CONFLICT");
            return preparation(store.execution(as));
        });
    }
    @Override public CashIntent beginCash(String as) {
        return DataScopeContext.executeWithoutScope(() -> {
            var head=locked(as);
            require(List.of("PREPARED","CASH_OPENING","CASH_PENDING",OrdRefundExecution.CASH_CONFIRMED,"COMMITTED")
                    .contains(head.get("state")),"REFUND_EXECUTION_PHASE_CONFLICT");
            var saved=snapshot(head);
            if ("PREPARED".equals(head.get("state"))) {
                var sub=store.lockSub(saved.plan().subOrderNo());
                long net=saved.plan().totalMinor();
                if(pointsIntegrated(sub)) {
                    var binding=pointsDecision(as,saved.plan().subOrderNo());
                    require("CASH_AUTHORIZED".equals(binding.get("phase")),
                            "REFUND_EXECUTION_POINTS_CONFIRMATION_REQUIRED");
                    var prep=pointsPreparation(binding);
                    require(prep!=null && prep.netCashMinor()>0
                            && pointsCommand(binding).businessCashMinor()==saved.plan().totalMinor(),
                            "REFUND_EXECUTION_POINTS_CONFIRMATION_REQUIRED");
                    net=prep.netCashMinor();
                }
                change(head,"CASH_OPENING",null,net,null);
            }
            return new CashIntent(as,saved.plan().subOrderNo(),number(store.execution(as),"net_cash_minor"));
        });
    }
    @Override public void bindCash(String as,String payment,long net) {
        bindCash(as,payment,net,null);
    }
    @Override public void bindCash(String as,String payment,long net,RefundEvidence evidence) {
        DataScopeContext.executeWithoutScope(() -> {
            var head=locked(as);
            require(payment!=null && !payment.isBlank(),"REFUND_EXECUTION_CASH_REQUIRED");
            // Offset/zero-cash plans need their points revision and completion evidence in the subsequent wiring task.
            var saved=snapshot(head);
            var sub=store.lockSub(saved.plan().subOrderNo());
            if(pointsIntegrated(sub)) {
                var binding=pointsDecision(as,saved.plan().subOrderNo());
                require("CASH_AUTHORIZED".equals(binding.get("phase"))
                        && pointsPreparation(binding)!=null
                        && net==pointsPreparation(binding).netCashMinor(),
                        "REFUND_EXECUTION_POINTS_CONFIRMATION_REQUIRED");
            } else {
                require(net==saved.plan().totalMinor(),"REFUND_EXECUTION_CASH_PLAN_UNSUPPORTED");
            }
            require(net>0,"REFUND_EXECUTION_CASH_PLAN_UNSUPPORTED");
            if (head.get("cash_payment_no")!=null) {
                require(payment.equals(head.get("cash_payment_no")) && net==number(head,"net_cash_minor"),
                        "REFUND_EXECUTION_CASH_CONFLICT");
                return null;
            }
            require("CASH_OPENING".equals(head.get("state")),"REFUND_EXECUTION_PHASE_CONFLICT");
            matchingIntent(head,evidence==null?settle.refundEvidence(payment):evidence,net);
            change(head,"CASH_PENDING",payment,net,null);
            return null;
        });
    }
    @Override public void confirmCash(String as) { confirmCash(as,null); }
    @Override public void confirmCash(String as,RefundEvidence evidence) {
        DataScopeContext.executeWithoutScope(() -> {
            var head=locked(as);
            require(List.of("CASH_PENDING",OrdRefundExecution.CASH_CONFIRMED,"COMMITTED").contains(head.get("state")),
                    "REFUND_EXECUTION_PHASE_CONFLICT");
            verified(head,evidence);
            if ("CASH_PENDING".equals(head.get("state"))) {
                change(head,OrdRefundExecution.CASH_CONFIRMED,(String)head.get("cash_payment_no"),number(head,"net_cash_minor"),null);
            }
            return null;
        });
    }
    @Override public void completeZeroCash(String as) {
        DataScopeContext.executeWithoutScope(() -> {
            var head=locked(as);
            var saved=snapshot(head);
            var sub=store.lockSub(saved.plan().subOrderNo());
            require(pointsIntegrated(sub),"REFUND_EXECUTION_ZERO_CASH_NOT_POINTS");
            var binding=pointsDecision(as,saved.plan().subOrderNo());
            var prep=pointsPreparation(binding);
            require(prep!=null && prep.netCashMinor()==0
                    && pointsCommand(binding).businessCashMinor()==saved.plan().totalMinor()
                    && "POINTS_CONFIRMED".equals(binding.get("phase"))
                    && head.get("cash_payment_no")==null,
                    "REFUND_EXECUTION_POINTS_CONFIRMATION_REQUIRED");
            if(OrdRefundExecution.CASH_CONFIRMED.equals(head.get("state")) || "COMMITTED".equals(head.get("state"))) {
                require(number(head,"net_cash_minor")==0,"REFUND_EXECUTION_CASH_CONFLICT");
                return null;
            }
            require("PREPARED".equals(head.get("state")),"REFUND_EXECUTION_PHASE_CONFLICT");
            change(head,OrdRefundExecution.CASH_CONFIRMED,null,0L,null);
            return null;
        });
    }
    @Override public LedgerResult commit(String as) {
        return DataScopeContext.executeWithoutScope(() -> {
            var head=locked(as);
            if ("COMMITTED".equals(head.get("state"))) {
                return json.readValue((String)head.get("result_json"),LedgerResult.class);
            }
            require(OrdRefundExecution.CASH_CONFIRMED.equals(head.get("state")),"REFUND_EXECUTION_NOT_CONFIRMED");
            var sub=store.lockSub((String)head.get("sub_order_no"));
            if(pointsIntegrated(sub)) {
                require("POINTS_CONFIRMED".equals(pointsDecision(as,sub.getStoreOrderNo()).get("phase")),
                        "REFUND_EXECUTION_POINTS_CONFIRMATION_REQUIRED");
            } else {
                verified(head,null);
            }
            var plan = snapshot(head).plan();
            var result = new RefundLedger(new MybatisRefundLedgerStore(ledgerStore, as)).record(plan);
            for (var line : plan.lines()) {
                ledgerStore.recordCouponReturn(as, plan.subOrderNo(), line.itemId(), line.qty());
            }
            change(head,"COMMITTED",(String)head.get("cash_payment_no"),number(head,"net_cash_minor"),
                    json.writeValueAsString(result));
            return result;
        });
    }
    @Override public void release(String as) {
        DataScopeContext.executeWithoutScope(() -> {
            var head=locked(as);
            if ("ABORTED".equals(head.get("state"))) { return null; }
            require("PREPARED".equals(head.get("state")) && head.get("cash_payment_no")==null,
                    "REFUND_EXECUTION_RELEASE_UNSAFE");
            require(pointsRefunds.find(as)==null || "ABORTED".equals(pointsRefunds.find(as).get("phase")),
                    "REFUND_EXECUTION_RELEASE_UNSAFE");
            require(!settle.hasRefundForAfterSale(as),"REFUND_EXECUTION_RELEASE_UNSAFE");
            change(head,"ABORTED",null,null,null);
            return null;
        });
    }
    @Override public void abortCompensated(String as, PointsRefundPort.RefundRecoveryStatus proof) {
        DataScopeContext.executeWithoutScope(() -> {
            var head = locked(as);
            if ("ABORTED".equals(head.get("state"))) return null;
            var saved = snapshot(head);
            var binding = pointsDecision(as, saved.plan().subOrderNo());
            require(proof != null && "ABORTED".equals(proof.state())
                    && as.equals(proof.afterSaleNo())
                    && saved.plan().subOrderNo().equals(proof.subOrderNo())
                    && (OrdRefundExecution.COMPENSATED_PENDING_OPERATOR.equals(binding.get("phase"))
                        || OrdRefundExecution.CASH_FAILED_PENDING_OPERATOR.equals(binding.get("phase")))
                    && proof.collectionRequired()
                        == OrdRefundExecution.COMPENSATED_PENDING_OPERATOR.equals(binding.get("phase"))
                    && proof.compensationSucceeded() == proof.collectionRequired()
                    && "CASH_PENDING".equals(head.get("state"))
                    && proof.cashRefundPaymentNo() != null
                    && proof.cashRefundPaymentNo().equals(head.get("cash_payment_no"))
                    && proof.netCashMinor() == number(head, "net_cash_minor"),
                    "REFUND_EXECUTION_COMPENSATION_PROOF_INVALID");
            var cash = settle.refundEvidence(proof.cashRefundPaymentNo());
            require(cash != null && List.of("FAILED", "CLOSED").contains(cash.status())
                    && cash.verifiedAt() == null && cash.verifiedMinor() == null,
                    "REFUND_EXECUTION_CASH_OUTCOME_UNKNOWN");
            matchingIntent(head, cash, proof.netCashMinor());
            change(head, "ABORTED", proof.cashRefundPaymentNo(), proof.netCashMinor(), null);
            return null;
        });
    }
    private void capacity(OrdSubOrder sub,List<OrdItem> items,RefundPlan plan) {
        require(plan.freightMinor()>=0 && plan.totalMinor()>0,"REFUND_EXECUTION_INPUT_INVALID");
        var shares=LineShares.of(sub,items);
        Map<Long,Long> reservedMoney=new HashMap<>();
        Map<Long,Long> reservedQty=new HashMap<>();
        long reservedFreight=0;
        long reservedTotal=0;
        for (var open:store.open(sub.getStoreOrderNo())) {
            var prior=snapshot(open).plan();
            reservedFreight=Math.addExact(reservedFreight,prior.freightMinor());
            reservedTotal=Math.addExact(reservedTotal,prior.totalMinor());
            for (var line:prior.lines()) {
                reservedMoney.merge(line.itemId(),line.amountMinor(),Math::addExact);
                reservedQty.merge(line.itemId(),(long)line.qty(),Math::addExact);
            }
        }
        var ids=new HashSet<Long>();
        for (var line:plan.lines()) {
            require(line.qty()>=0 && line.amountMinor()>=0 && ids.add(line.itemId()),"REFUND_EXECUTION_LINES_INVALID");
            var item=items.stream().filter(i -> i.getId()==line.itemId()).findFirst().orElse(null);
            require(item!=null,"REFUND_EXECUTION_LINES_INVALID");
            require(Math.addExact(Math.addExact((long)nz(item.getRefundedQty()),line.qty()),
                    reservedQty.getOrDefault(line.itemId(),0L))<=item.getQty(),"REFUND_EXECUTION_CAPACITY_EXCEEDED");
            require(Math.addExact(Math.addExact(nz(item.getRefundedMinor()),line.amountMinor()),
                    reservedMoney.getOrDefault(line.itemId(),0L))<=shares.get(line.itemId()),
                    "REFUND_EXECUTION_CAPACITY_EXCEEDED");
        }
        long goodsRefunded=items.stream().mapToLong(i -> nz(i.getRefundedMinor())).sum();
        long freightRefunded=Math.subtractExact(nz(sub.getRefundedMinor()),goodsRefunded);
        require(freightRefunded>=0 && Math.addExact(Math.addExact(freightRefunded,reservedFreight),plan.freightMinor())
                <=nz(sub.getFreightAmount()),"REFUND_EXECUTION_CAPACITY_EXCEEDED");
        require(Math.addExact(Math.addExact(nz(sub.getRefundedMinor()),reservedTotal),plan.totalMinor())
                <=nz(sub.getPayAmount()),"REFUND_EXECUTION_CAPACITY_EXCEEDED");
    }
    private void verified(Map<String,Object> head,RefundEvidence supplied) {
        var proof=supplied==null?settle.refundEvidence((String)head.get("cash_payment_no")):supplied;
        require(proof!=null && "SUCCESS".equals(proof.status()) && proof.verifiedAt()!=null
                && proof.verifiedMinor()!=null && proof.providerNo()!=null,"REFUND_CASH_NOT_CONFIRMED");
        long net=number(head,"net_cash_minor");
        matchingIntent(head,proof,net);
        require(proof.verifiedMinor()==net,"REFUND_CASH_EVIDENCE_MISMATCH");
    }
    private void matchingIntent(Map<String,Object> head,RefundEvidence proof,long net) {
        var original=snapshot(head);
        require(proof!=null && "REFUND".equals(proof.direction())
                && original.afterSaleNo().equals(proof.afterSaleNo())
                && original.plan().subOrderNo().equals(proof.subOrderNo()) && original.userNo().equals(proof.userNo())
                && original.currency().equals(proof.currency()) && proof.amountMinor()==net,
                "REFUND_CASH_EVIDENCE_MISMATCH");
    }
    private Map<String,Object> locked(String as) {
        var initial=store.execution(as);
        require(initial!=null,"REFUND_EXECUTION_UNKNOWN");
        var child = store.lockSub((String) initial.get("sub_order_no"));
        require(
                child != null && !StoreOrderValues.Admission.MANUAL_OFFLINE.equals(child.getAdmissionKind()),
                "MANUAL_SERVICE_FINANCIAL_CONFLICT");
        return store.lockExecution(as);
    }
    private void change(Map<String,Object> head,String next,String payment,Long net,String result) {
        require(store.change((String)head.get("after_sale_no"),number(head,"version"),(String)head.get("state"),
                next,payment,net,result)==1,"REFUND_EXECUTION_PHASE_CONFLICT");
    }
    private Snapshot snapshot(Map<String,Object> row) {
        return json.readValue((String)row.get("payload_json"),Snapshot.class);
    }
    private Preparation preparation(Map<String,Object> row) {
        var saved=snapshot(row);
        return new Preparation(saved.afterSaleNo(),saved.plan().subOrderNo(),(String)row.get("input_hash"),
                (String)row.get("state"),saved.plan().totalMinor());
    }
    private boolean pointsIntegrated(OrdSubOrder sub) {
        // A mixed-store root can contain both participating and detached children.
        return sub!=null && sub.getStoreOrderNo()!=null
                && pointsBindings.binding(sub.getStoreOrderNo())!=null;
    }
    private Map<String,Object> pointsDecision(String afterSaleNo,String subOrderNo) {
        var row=pointsRefunds.find(afterSaleNo);
        require(row!=null && subOrderNo.equals(row.get("sub_order_no")),
                "REFUND_EXECUTION_POINTS_CONFIRMATION_REQUIRED");
        return row;
    }
    private PointsRefundPort.RefundPreparation pointsPreparation(Map<String,Object> row) {
        return row.get("preparation_json")==null?null:json.readValue((String)row.get("preparation_json"),
                PointsRefundPort.RefundPreparation.class);
    }
    private PointsRefundPort.RefundCommand pointsCommand(Map<String,Object> row) {
        return json.readValue((String)row.get("command_json"),PointsRefundPort.RefundCommand.class);
    }
    private String hash(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch (NoSuchAlgorithmException failure) { throw new IllegalStateException(failure); }
    }
    private long number(Map<String,Object> row,String key) { return ((Number)row.get(key)).longValue(); }
    private long nz(Long value) { return value==null?0:value; }
    private int nz(Integer value) { return value==null?0:value; }
    private void require(boolean valid,String message) {
        if (!valid) { throw new IllegalArgumentException(message); }
    }
    /** Source subject and refund plan are preserved independently of mutable product and payment settings. */
    public record Snapshot(String afterSaleNo,String orderNo,String userNo,String storeNo,String currency,
                           RefundPlan plan) { }
}
