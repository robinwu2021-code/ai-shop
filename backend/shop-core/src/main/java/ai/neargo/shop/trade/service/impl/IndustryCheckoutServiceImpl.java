package ai.neargo.shop.trade.service.impl;

import ai.neargo.shop.common.config.ModuleDataSources;
import org.springframework.beans.factory.annotation.Autowired;
import ai.neargo.shop.spi.pay.PaymentPort;
import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.Fulfillments;
import ai.neargo.shop.common.PayChannels;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanPort;
import ai.neargo.shop.spi.dict.DictType;
import ai.neargo.shop.spi.dict.DictionaryPort;
import ai.neargo.shop.spi.inventory.InventoryReservationPort;
import ai.neargo.shop.spi.pay.PayChannelMasterPort;
import ai.neargo.shop.spi.settle.OrdinaryPaymentInitiationPort;
import ai.neargo.shop.spi.settle.OrdinaryPaymentPort;
import ai.neargo.shop.spi.settle.SettlePort;
import ai.neargo.shop.spi.trade.IndustryCheckoutPort.ChannelVO;
import ai.neargo.shop.spi.trade.IndustryCheckoutPort.PayCommand;
import ai.neargo.shop.spi.trade.IndustryCheckoutPort.PaymentVO;
import ai.neargo.shop.spi.trade.IndustryCheckoutPort.View;
import ai.neargo.shop.spi.trade.IndustryOrderPort.Identity;
import ai.neargo.shop.spi.trade.PricingSourceFacts;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.spi.user.MerchantQueryPort.PaymentRoute;
import ai.neargo.shop.spi.user.MerchantScopeFactsPort;
import ai.neargo.shop.spi.user.StoreDirectoryPort;
import ai.neargo.shop.spi.user.UserScopeFactsPort;
import ai.neargo.shop.trade.dto.PricingQuoteCommands;
import ai.neargo.shop.trade.entity.OrdIndustryOrderSource;
import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.TradeMappers.IndustryOrderSourceMapper;
import ai.neargo.shop.trade.order.mapper.PaymentMapper;
import ai.neargo.shop.trade.order.mapper.StoreOrderMapper;
import ai.neargo.shop.trade.order.service.lifecycle.PaymentResolutionService;
import ai.neargo.shop.trade.service.IndustryCheckoutService;
import ai.neargo.shop.trade.service.OrderService;
import ai.neargo.shop.trade.service.PriceQuoteService;
import ai.neargo.shop.trade.stock.IndustryStockHolds;
import ai.neargo.shop.trade.stock.IndustryStockOwnerRouter;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.LocalDateTime;
import java.time.Instant;
import java.util.Optional;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** One frozen original payment attempt; uncertainty is queried and never converted into another dispatch or channel. */
@Service
public class IndustryCheckoutServiceImpl implements IndustryCheckoutService {
    private static final Logger log = LoggerFactory.getLogger(IndustryCheckoutServiceImpl.class);
    private final IndustryOrderSourceMapper bindings;
    private final PaymentMapper payments;
    private final StoreOrderMapper subOrders;
    private final PriceQuoteService quotes;
    private final MerchantQueryPort merchants;
    private final MerchantScopeFactsPort ownerScopes;
    private final StoreDirectoryPort stores;
    private final UserScopeFactsPort users;
    private final PayChannelMasterPort channels;
    private final ObjectProvider<OrdinaryPaymentPort> paymentProviders;
    private final ObjectProvider<OrdinaryPaymentInitiationPort> initiationProviders;
    private final ObjectProvider<InventoryReservationPort> inventoryProviders;
    private final OrderService orders;
    private final PaymentResolutionService resolutions;
    private final IndustryStockHolds holds;
    private final PlatformTransactionManager transactionManager;
    private final JsonMapper json = JsonMapper.builder().build();
    @Value("${shop.inventory.stock-authority:PLATFORM}") private String stockAuthority;

    public IndustryCheckoutServiceImpl(
            IndustryOrderSourceMapper bindings, PaymentMapper payments, StoreOrderMapper subOrders,
            PriceQuoteService quotes, MerchantQueryPort merchants, MerchantScopeFactsPort ownerScopes,
            StoreDirectoryPort stores, UserScopeFactsPort users, PayChannelMasterPort channels,
            ObjectProvider<OrdinaryPaymentPort> paymentProviders,
            ObjectProvider<OrdinaryPaymentInitiationPort> initiationProviders,
            ObjectProvider<InventoryReservationPort> inventoryProviders, OrderService orders,
            PaymentResolutionService resolutions, IndustryStockHolds holds,
            @Qualifier(ModuleDataSources.TRADE_TX_MANAGER) PlatformTransactionManager transactionManager) {
        this.bindings = bindings;
        this.payments = payments;
        this.subOrders = subOrders;
        this.quotes = quotes;
        this.merchants = merchants;
        this.ownerScopes = ownerScopes;
        this.stores = stores;
        this.users = users;
        this.channels = channels;
        this.paymentProviders = paymentProviders;
        this.initiationProviders = initiationProviders;
        this.inventoryProviders = inventoryProviders;
        this.orders = orders;
        this.resolutions = resolutions;
        this.holds = holds;
        this.transactionManager = transactionManager;
    }

    private IndustryStockOwnerRouter stockOwners;
    @Autowired(required = false)
    public void stockOwnerRouter(IndustryStockOwnerRouter router) { this.stockOwners = router; }

    @Override public View get(Identity identity, String orderNo) {
        outside(); var bound = bound(identity, orderNo);
        return view(bound, false);
    }
    @Override public View pay(PayCommand command) {
        outside(); if (command == null) throw bad();
        var bound = bound(command.identity(), command.orderNo());
        confirmation(bound, command);
        if (payable(bound.order()) && takenAtCounter(bound)) {
            // 打开过付款页的先查一次：可能刚好付成
            var seen = bound.binding().getPaymentOutTradeNo() == null ? null
                    : queryPayment(command.identity(), command.orderNo());
            if (seen != null && !OrdOrder.WAIT_PAY.equals(seen.orderStatus())) return seen;
            throw BizException.of(ErrorCode.ORDER_PAY_AT_COUNTER);
        }
        if (bound.binding().getPaymentState() != null) {
            if (!Objects.equals(bound.binding().getPaymentChannel(), command.payChannel())
                    && !(PayChannels.FREE.equals(bound.binding().getPaymentChannel()) && bound.order().getPayAmount() == 0)) {
                throw conflict();
            }
            if (!"OPENING".equals(bound.binding().getPaymentState()) && !"OPEN".equals(bound.binding().getPaymentState())) {
                var seen = queryPayment(command.identity(), command.orderNo());
                if (!reopen(command)) return seen;
                bound = bound(command.identity(), command.orderNo());
            }
        } else {
            var request = paymentRequest(bound, command.payChannel());
            var sub = bound.sub();
            readCommitted(() -> {
                if (onlineCheckout != null) onlineCheckout.requireNotTaken(sub);
                var locked = binding(command.identity(), command.orderNo(), true);
                if (locked.getPaymentState() == null) {
                    locked.setPaymentChannel(request.payChannel()); locked.setPaymentRequestJson(json.writeValueAsString(request));
                    locked.setPaymentState("OPENING"); touch(locked);
                } else if (!request.payChannel().equals(locked.getPaymentChannel())) throw conflict();
                return null;
            });
            bound = bound(command.identity(), command.orderNo());
        }
        var request = frozen(bound);
        // 登记到一半后订单被取消或已付：不再为它建支付单或发起
        if (!payable(bound.order())) return queryPayment(command.identity(), command.orderNo());
        if (bound.binding().getPaymentOutTradeNo() == null) {
            // This retries only PAY's idempotent ledger-open, never a gateway dispatch.
            openPayOrder(bound, request);
            var attempt = payment().open(request); matched(bound, attempt);
            String outTradeNo = attempt.outTradeNo();
            String openedState = "SUCCESS".equals(attempt.status()) ? "SUCCESS" : "OPEN";
            transaction(() -> {
                var locked = binding(command.identity(), command.orderNo(), true);
                if (!"OPENING".equals(locked.getPaymentState()) || locked.getPaymentOutTradeNo() != null
                        && !outTradeNo.equals(locked.getPaymentOutTradeNo())) throw conflict();
                locked.setPaymentOutTradeNo(outTradeNo); locked.setPaymentState(openedState); touch(locked); return null;
            });
        }
        boolean dispatch = transaction(() -> {
            var locked = binding(command.identity(), command.orderNo(), true);
            if (!"OPEN".equals(locked.getPaymentState())) return false;
            locked.setPaymentState(OrdIndustryOrderSource.DISPATCHING); touch(locked); return true;
        });
        if (!dispatch) return queryPayment(command.identity(), command.orderNo());
        var original = bound(command.identity(), command.orderNo());
        try {
            var result = command.returnUrl() == null ? initiation().initiateIndustry(frozen(original))
                    : initiation().initiateIndustry(frozen(original), command.returnUrl());
            if (result == null || !Objects.equals(original.binding().getPaymentOutTradeNo(), result.outTradeNo())
                    || !Objects.equals(original.binding().getPaymentChannel(), result.payChannel())) throw conflict();
            transaction(() -> {
                var locked = binding(command.identity(), command.orderNo(), true);
                if (!OrdIndustryOrderSource.DISPATCHING.equals(locked.getPaymentState())) throw conflict();
                locked.setPaymentState(result.success() ? "READY" : "UNKNOWN");
                locked.setPayParamsJson(result.success() && result.payParams() != null
                        ? json.writeValueAsString(result.payParams()) : null);
                // Existing gateway contract carries no real parameter expiry: never invent or renew one.
                locked.setParamsExpiresAt(null); touch(locked); return null;
            });
        } catch (RuntimeException uncertain) {
            transaction(() -> {
                var locked = binding(command.identity(), command.orderNo(), true);
                if (OrdIndustryOrderSource.DISPATCHING.equals(locked.getPaymentState())) { locked.setPaymentState("UNKNOWN"); touch(locked); }
                return null;
            });
            return view(bound(command.identity(), command.orderNo()), false);
        }
        return queryPayment(command.identity(), command.orderNo());
    }
    /**
     * 查过仍未付、订单还能付：支付侧保证重发不会多一笔时，让同一笔回到待发起，重取它的参数。
     * 否则（旧接口）维持只发一次。
     */
    private boolean reopen(PayCommand command) {
        if (!initiation().replaySafe()) return false;
        var current = bound(command.identity(), command.orderNo());
        if (!payable(current.order())) return false;
        return transaction(() -> {
            var locked = binding(command.identity(), command.orderNo(), true);
            if (locked.getPaymentOutTradeNo() == null || !Set.of("READY", "UNKNOWN").contains(locked.getPaymentState())) return false;
            locked.setPaymentState("OPEN"); touch(locked); return true;
        });
    }
    private static boolean payable(OrdOrder order) {
        return OrdOrder.WAIT_PAY.equals(order.getStatus()) && order.getPayDeadlineAt() != null
                && order.getPayDeadlineAt() > System.currentTimeMillis();
    }
    @Override public View queryPayment(Identity identity, String orderNo) {
        outside(); var bound = bound(identity, orderNo);
        String outTradeNo = bound.binding().getPaymentOutTradeNo();
        if (outTradeNo == null || "OPEN".equals(bound.binding().getPaymentState())) return view(bound, false);
        var reference = new OrdinaryPaymentPort.Reference(orderNo, identity.buyerNo(), outTradeNo);
        // Refresh is executed by the actual PAY owner (embedded or remote), including its channel verification.
        var lookup = payment().refresh(reference);
        if (lookup == null || !lookup.found() || lookup.payment() == null) return unknown(bound);
        matched(bound, lookup.payment());
        var attempt = lookup.payment();
        if (!"SUCCESS".equals(attempt.status())) {
            if ("CLOSED".equals(attempt.status())) state(identity, orderNo, "CLOSED");
            // PENDING does not prove UNPAID or NOT_FOUND; retain the original uncertainty and any actual parameters.
            return view(bound(identity, orderNo), false);
        }
        if (!"SUCCESS".equals(attempt.status()) || attempt.tradeNo() == null || attempt.tradeNo().isBlank()) return unknown(bound);
        // Callback-equivalent projection begins outside our metadata transactions and retains original owner checks.
        orders.markPaid(orderNo, attempt.payChannel(), attempt.tradeNo());
        // 店员已当面收齐：线上这笔不算数、会自动退回，不能当成这张单的付款
        if (paidAtCounter(bound(identity, orderNo).order())) {
            state(identity, orderNo, "CLOSED");
            return view(bound(identity, orderNo), false);
        }
        state(identity, orderNo, "SUCCESS");
        return view(bound(identity, orderNo), true);
    }
    private static boolean paidAtCounter(OrdOrder order) {
        return order.getPayTradeNo() != null
                && order.getPayTradeNo().startsWith(StoreOrderSettlementService.COUNTER_TRADE_PREFIX);
    }
    @Override public View finalizeCheckout(Identity identity, String orderNo) {
        // Food acceptance is conditional on this exact successful receipt and the inventory owner's actual allocation.
        return queryPayment(identity, orderNo);
    }
    @Override public boolean counterPaidReady(Identity identity, String orderNo) {
        outside(); var bound = bound(identity, orderNo);
        if (!OrdOrder.PAID.equals(bound.order().getStatus()) || !OrdSubOrder.PAID.contains(bound.sub().getStatus())
                || !paidAtCounter(bound.order())) return false;
        // 库存不归库存服务管时，收款与扣减同事务，收清即已扣
        if (!"INVENTORY".equals(stockAuthority) || allocated(bound)) return true;
        // 收款后的库存确认是异步的；这里补确认同一份预占（幂等），免得厨房等到下一轮扫描
        try {
            // 按需求计划占料的单（餐饮配方菜）确认它自己的计划；按单号确认不认计划，会把整单当成没占到
            if (bound.binding().getDemandPlanSnapshot() != null) {
                if (stockOwners == null) return false;
                var plan = plan(bound);
                stockOwners.exact(bound.binding().getInventoryOwner(), plan, 2).allocatePaid(plan.scope());
                return allocated(bound);
            }
            var candidates = inventoryProviders.orderedStream().limit(2).toList();
            if (candidates.size() != 1) return false;
            candidates.getFirst().allocatePaid(new InventoryReservationPort.Scope(
                    identity.tenantNo(), identity.entityNo(), bound.order().getPayGroupNo()));
        } catch (RuntimeException unavailable) {
            log.warn("当面收清后确认库存未成，稍后再试：order={} reason={}", orderNo, unavailable.toString());
            return false;
        }
        return allocated(bound);
    }
    private SettlePort.PaymentOpen paymentRequest(Bound bound, String requested) {
        var identity = bound.identity(); var order = bound.order();
        // 库存不归库存服务管时，只收建单时没扣库存的单（首店-库存归谁管 §3 C1）
        if (!"INVENTORY".equals(stockAuthority) && !holds.nothing(bound.binding())) throw unsupported();
        if (!OrdOrder.WAIT_PAY.equals(order.getStatus()) || order.getPayDeadlineAt() == null
                || order.getPayDeadlineAt() <= System.currentTimeMillis()
                || resolutions.view(order.getPayGroupNo(), identity.buyerNo()) != null) throw conflict();
        var prior = payment().success(new OrdinaryPaymentPort.OrderReference(order.getPayGroupNo(), identity.buyerNo()));
        if (prior == null || prior.found()) throw conflict();
        if (!ownerScopes.entityActive(identity.tenantNo(), identity.entityNo())
                || !ownerScopes.storesOwned(identity.tenantNo(), identity.entityNo(), Set.of(identity.storeNo()))
                || users.findActive(identity.tenantNo(), identity.buyerNo()).isEmpty()) throw unsupported();
        var card = stores.cards(List.of(identity.storeNo())).get(identity.storeNo());
        if (card == null || !card.active() || !identity.entityNo().equals(card.entityNo())) throw unsupported();
        merchants.find(identity.entityNo()).filter(m -> m.canSell() && m.canReceive()).orElseThrow(IndustryCheckoutServiceImpl::unsupported);
        var cap = merchants.payCapabilityOf(identity.entityNo(), identity.storeNo());
        if (cap == null || cap.wouldExceed(order.getPayAmount())) throw unsupported();
        String market = merchants.marketOf(identity.entityNo());
        if (market == null || market.isBlank()) throw unsupported();
        var payable = channels.payableChannels(market);
        if (payable == null) throw unsupported();
        String selected = requested;
        if (order.getPayAmount() == 0) selected = PayChannels.FREE;
        if (selected == null || selected.isBlank()) throw bad();
        PaymentRoute route;
        if (PayChannels.FREE.equals(selected)) {
            if (order.getPayAmount() != 0) throw unsupported();
            route = payable.stream().filter(ch -> Objects.equals(order.getCurrency(), channels.currencyOf(ch)))
                    .map(ch -> merchants.paymentRouteOf(identity.entityNo(), identity.storeNo(), ch))
                    .flatMap(Optional::stream).findFirst().orElseThrow(IndustryCheckoutServiceImpl::unsupported);
        } else {
            if (!payable.contains(selected) || !Objects.equals(order.getCurrency(), channels.currencyOf(selected))) throw unsupported();
            route = merchants.paymentRouteOf(identity.entityNo(), identity.storeNo(), selected)
                    .orElseThrow(IndustryCheckoutServiceImpl::unsupported);
        }
        if (!identity.entityNo().equals(route.merchantNo()) || !identity.storeNo().equals(route.storeNo())
                || route.payMerchantNo() == null || route.payMerchantNo().isBlank()
                || route.subMerchantId() == null || route.subMerchantId().isBlank()
                || route.accountVersion() == null || route.accountVersion().isBlank()
                || route.fundsPath() == null || !Set.of("DIRECT", "AGGREGATED").contains(route.fundsPath())
                || !PayChannels.FREE.equals(selected) && !selected.equals(route.channel())) throw unsupported();
        return new SettlePort.PaymentOpen(order.getPayGroupNo(), identity.buyerNo(), identity.entityNo(), selected,
                order.getPayAmount(), "订单 " + order.getPayGroupNo(), order.getCurrency(),
                List.of(new SettlePort.PaymentStore(bound.sub().getStoreOrderNo(), route)));
    }
    /** 餐饮结账也先建支付单（TDD-支付服务-I3支付单退款流水 S3）：门店是这张账单所属的门店 */
    private void openPayOrder(Bound bound, SettlePort.PaymentOpen request) {
        PaymentPort port = paymentPorts == null ? null : paymentPorts.getIfAvailable();
        if (port == null || request.stores().isEmpty()) return;
        if (onlinePayments != null) {
            // 订单改造 C7：餐饮先付也走线上收款统一入口
            onlinePayments.open(request.orderNo(), request.stores().get(0).route().storeNo(), true,
                    request.amountMinor(), request.currency(), request.subject(), null);
            return;
        }
        merchants.payStoreOf(request.stores().get(0).route().storeNo()).ifPresent(s -> port.createPayment(
                new PaymentPort.InternalCreatePaymentCmd(PaymentPort.legacyBizType(true), request.orderNo(), request.orderNo(),
                        s.storeId(), s.storeName(), s.entityName(), s.market(), request.amountMinor(),
                        request.currency(), request.subject(), System.currentTimeMillis() + 15 * 60_000L,
                        s.fundsPath())));
    }

    @Autowired(required = false) private ObjectProvider<PaymentPort> paymentPorts;
    @Autowired(required = false) private ai.neargo.shop.trade.payment.OnlinePaymentService onlinePayments;

    /** 店员收过或正在收的单不让线上付；单测装配可为空 */
    @Autowired(required = false) private OnlineCheckoutGate onlineCheckout;

    @Autowired(required = false) private DictionaryPort dictionary;

    private Bound bound(Identity identity, String orderNo) {
        identity(identity); key(orderNo);
        var source = binding(identity, orderNo, false);
        if (!"BOUND".equals(source.getStatus()) || !"PREPAY".equals(source.getOrderMode())
                || source.getEconomicsHash() == null || source.getSourceSubjectNo() == null) throw conflict();
        var order = DataScopeContext.executeWithoutScope(() -> payments.selectOne(Wrappers.<OrdOrder>lambdaQuery()
                .eq(OrdOrder::getTenantNo, identity.tenantNo()).eq(OrdOrder::getPayGroupNo, orderNo)
                .eq(OrdOrder::getUserNo, identity.buyerNo()).eq(OrdOrder::getDeleted, 0)));
        var sub = DataScopeContext.executeWithoutScope(() -> subOrders.selectOne(Wrappers.<OrdSubOrder>lambdaQuery()
                .eq(OrdSubOrder::getTenantNo, identity.tenantNo()).eq(OrdSubOrder::getStoreOrderNo, source.getSubOrderNo())
                .eq(OrdSubOrder::getPayGroupNo, orderNo).eq(OrdSubOrder::getEntityNo, identity.entityNo())
                .eq(OrdSubOrder::getStoreNo, identity.storeNo()).eq(OrdSubOrder::getUserNo, identity.buyerNo())
                .eq(OrdSubOrder::getDeleted, 0)));
        if (order == null || sub == null || order.getPayAmount() == null || order.getPayAmount() < 0
                || !Objects.equals(order.getPayAmount(), sub.getPayAmount()) || !Integer.valueOf(2).equals(sub.getInventoryLifecycleVersion())
                || order.getCurrency() == null || !order.getCurrency().matches("[A-Z]{3}")) throw conflict();
        var quote = quotes.get(new PricingQuoteCommands.Context(identity.tenantNo(), identity.entityNo(), identity.storeNo(),
                source.getSourceSubjectNo(), identity.actorNo()), source.getQuoteNo());
        if (quote == null || !orderNo.equals(quote.retainedRef()) || !source.getEconomicsHash().equals(quote.economicsHash())) throw conflict();
        return new Bound(identity, source, order, sub);
    }
    private void confirmation(Bound bound, PayCommand command) {
        var source = bound.binding(); var ref = command.source();
        if (ref == null || !Objects.equals(source.getSourceSystem(), ref.sourceSystem())
                || !Objects.equals(source.getSourceType(), ref.sourceType()) || !Objects.equals(source.getSourceNo(), ref.sourceNo())
                || source.getSourceVersion() != ref.sourceVersion() || ref.scopeNo() != null
                || !Objects.equals(source.getQuoteNo(), command.quoteNo())
                || !Objects.equals(source.getConfirmationDigest(), command.confirmationDigest())) throw conflict();
    }
    private void matched(Bound bound, OrdinaryPaymentPort.Attempt attempt) {
        var source = bound.binding(); var request = frozen(bound);
        if (attempt == null || !bound.order().getPayGroupNo().equals(attempt.orderNo())
                || !bound.identity().buyerNo().equals(attempt.userNo()) || attempt.outTradeNo() == null || attempt.outTradeNo().isBlank()
                || source.getPaymentOutTradeNo() != null && !source.getPaymentOutTradeNo().equals(attempt.outTradeNo())
                // 收单 v2 不回主体，未发起时也没有渠道码：没回的不比；付成了必须有渠道码且一致
                || attempt.entityNo() != null && !request.entityNo().equals(attempt.entityNo())
                || !request.payChannel().equals(attempt.payChannel())
                        && (attempt.payChannel() != null || "SUCCESS".equals(attempt.status()))
                || attempt.amountMinor() == null || request.amountMinor() != attempt.amountMinor()
                || !request.currency().equals(attempt.currency())) throw conflict();
    }
    private View view(Bound bound, boolean receiptSuccess) {
        var source = bound.binding(); var order = bound.order();
        String status = Objects.requireNonNullElse(source.getPaymentState(), "NOT_STARTED");
        if (Set.of("OPENING", OrdIndustryOrderSource.DISPATCHING, "OPEN").contains(status)) status = "UNKNOWN";
        Map<String, Object> params = Map.of();
        if (source.getPayParamsJson() != null && Set.of("READY", "UNPAID").contains(status)
                && order.getPayDeadlineAt() != null && order.getPayDeadlineAt() > System.currentTimeMillis()) {
            params = json.readValue(source.getPayParamsJson(), new TypeReference<>() { });
        }
        boolean ready = receiptSuccess && OrdOrder.PAID.equals(order.getStatus()) && OrdSubOrder.PAID.contains(bound.sub().getStatus())
                && allocated(bound);
        return new View(order.getPayGroupNo(), source.getSubOrderNo(), source.getQuoteNo(), source.getSourceVersion(),
                source.getSourceHash(), source.getEconomicsHash(), source.getConfirmationDigest(), order.getStatus(),
                order.getCurrency(), order.getPayAmount(), order.getPayDeadlineAt(), channelViews(bound),
                new PaymentVO(source.getPaymentOutTradeNo(), source.getPaymentChannel(), status, params,
                        source.getParamsExpiresAt() == null ? null : Instant.ofEpochMilli(source.getParamsExpiresAt()).toString()), ready);
    }
    private List<ChannelVO> channelViews(Bound bound) {
        if (!OrdOrder.WAIT_PAY.equals(bound.order().getStatus())) return List.of();
        try {
            return catalogChannels(bound);
        } catch (RuntimeException unavailable) {
            // 支付方式取不到不影响看单、查单；发起付款时 paymentRequest 会重新核对
            log.warn("支付方式目录取不到：order={} reason={}", bound.order().getPayGroupNo(), unavailable.toString());
            return List.of();
        }
    }
    private List<ChannelVO> catalogChannels(Bound bound) {
        var result = new ArrayList<ChannelVO>();
        String market = merchants.marketOf(bound.identity().entityNo());
        var enabled = market == null ? null : channels.enabledChannels(market);
        var payable = market == null ? null : channels.payableChannels(market);
        if (enabled == null || payable == null) return List.of();
        boolean counter = takenAtCounter(bound);
        for (var channel : enabled) {
            boolean available = !counter && payable.contains(channel)
                    && Objects.equals(bound.order().getCurrency(), channels.currencyOf(channel))
                    && merchants.paymentRouteOf(bound.identity().entityNo(), bound.identity().storeNo(), channel).isPresent()
                    && (bound.binding().getPaymentChannel() == null || channel.equals(bound.binding().getPaymentChannel()));
            result.add(new ChannelVO(channel, available, available ? null
                    : counter ? ErrorCode.ORDER_PAY_AT_COUNTER.name() : "CHANNEL_OR_ORIGINAL_ATTEMPT_UNAVAILABLE",
                    available && dictionary != null ? dictionary.nameOf(DictType.PAY_CHANNEL, channel) : null));
        }
        return result;
    }
    private boolean allocated(Bound bound) {
        // 到店服务不占库存，没有回执可查
        if (Fulfillments.STORE_VERIFY.equals(bound.sub().getFulfillment())) return true;
        try {
            if (bound.binding().getDemandPlanSnapshot() != null) return planAllocated(bound);
            var expected = new HashMap<String, Integer>();
            holds.pieces(bound.binding()).forEach(p -> expected.merge(p.skuNo(), p.qty(), Math::addExact));
            // 整单都不记库存：没有占用，收清就是就绪
            if (expected.isEmpty()) return true;
            var candidates = inventoryProviders.orderedStream().limit(2).toList();
            if (candidates.size() != 1) return false;
            var scope = new InventoryReservationPort.Scope(bound.identity().tenantNo(), bound.identity().entityNo(), bound.order().getPayGroupNo());
            var actual = candidates.getFirst().query(scope);
            if (actual == null || !scope.equals(actual.scope()) || actual.lifecycleVersion() != 2 || !actual.paymentAcknowledged()
                    || !Set.of(InventoryReservationPort.State.ALLOCATED, InventoryReservationPort.State.PARTIALLY_COMMITTED,
                            InventoryReservationPort.State.COMMITTED).contains(actual.state())) return false;
            var received = new HashMap<String, Integer>();
            for (var line : actual.originalLines()) {
                if (!bound.sub().getStoreOrderNo().equals(line.fulfillmentRef())) return false;
                received.merge(line.skuNo(), line.qty(), Math::addExact);
            }
            return expected.equals(received);
        } catch (RuntimeException unavailable) { return false; }
    }
    private InventoryDemandPlanPort.Plan plan(Bound bound) {
        return json.readValue(bound.binding().getDemandPlanSnapshot(), InventoryDemandPlanPort.Plan.class);
    }
    /** 按需求计划占的单（餐饮配方菜占原料）：看计划有没有转为已付分配 */
    private boolean planAllocated(Bound bound) {
        if (stockOwners == null) return false;
        var plan = plan(bound);
        var actual = stockOwners.exact(bound.binding().getInventoryOwner(), plan, 2).query(plan.scope());
        return actual != null && plan.scope().equals(actual.scope()) && plan.planHash().equals(actual.planHash())
                && plan.planHash().equals(bound.binding().getDemandPlanHash())
                && plan.scope().externalRef().equals(bound.order().getPayGroupNo())
                && actual.lifecycleVersion() == 2 && "ALLOCATED".equals(actual.status());
    }
    private View unknown(Bound bound) { state(bound.identity(), bound.order().getPayGroupNo(), "UNKNOWN"); return view(bound(bound.identity(), bound.order().getPayGroupNo()), false); }
    private void state(Identity identity, String no, String state) {
        transaction(() -> {
            var source = binding(identity, no, true);
            // A concurrent channel query cannot erase an in-flight dispatch or its returned original parameters.
            if (!OrdIndustryOrderSource.DISPATCHING.equals(source.getPaymentState()) || "SUCCESS".equals(state)) {
                source.setPaymentState(state); touch(source);
            }
            return null;
        });
    }
    private SettlePort.PaymentOpen frozen(Bound bound) {
        if (bound.binding().getPaymentRequestJson() == null) throw conflict();
        var request = json.readValue(bound.binding().getPaymentRequestJson(), SettlePort.PaymentOpen.class);
        if (!bound.order().getPayGroupNo().equals(request.orderNo()) || !bound.identity().buyerNo().equals(request.userNo())
                || !bound.identity().entityNo().equals(request.entityNo()) || request.amountMinor() != bound.order().getPayAmount()
                || !bound.order().getCurrency().equals(request.currency())
                || !Objects.equals(bound.binding().getPaymentChannel(), request.payChannel()) || request.stores().size() != 1
                || !bound.sub().getStoreOrderNo().equals(request.stores().getFirst().subOrderNo())) throw conflict();
        return request;
    }
    private OrdIndustryOrderSource binding(Identity identity, String no, boolean lock) {
        var query = new QueryWrapper<OrdIndustryOrderSource>().eq("tenant_no", identity.tenantNo()).eq("entity_no", identity.entityNo())
                .eq("store_no", identity.storeNo()).eq("buyer_no", identity.buyerNo()).eq("actor_no", identity.actorNo())
                .eq("order_no", no).eq("deleted", 0);
        if (lock) query.last("FOR UPDATE");
        var value = DataScopeContext.executeWithoutScope(() -> bindings.selectOne(query));
        if (value == null) throw BizException.of(ErrorCode.NOT_FOUND); return value;
    }
    private void touch(OrdIndustryOrderSource source) {
        source.setUpdatedAt(LocalDateTime.now());
        if (bindings.updateById(source) != 1) throw conflict();
    }
    private boolean takenAtCounter(Bound bound) {
        return onlineCheckout != null && onlineCheckout.takenAtCounter(bound.sub());
    }
    /** 要在锁内看见别人刚提交的收款，不能用可重复读 */
    private void readCommitted(Supplier<?> action) {
        var template = new TransactionTemplate(transactionManager);
        template.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        template.execute(tx -> DataScopeContext.executeWithoutScope(action::get));
    }
    private <T> T transaction(Supplier<T> action) { return new TransactionTemplate(transactionManager).execute(tx -> DataScopeContext.executeWithoutScope(action)); }
    private OrdinaryPaymentPort payment() { var values = paymentProviders.orderedStream().limit(2).toList(); if (values.size() != 1) throw unsupported(); return values.getFirst(); }
    private OrdinaryPaymentInitiationPort initiation() { var values = initiationProviders.orderedStream().limit(2).toList(); if (values.size() != 1) throw unsupported(); return values.getFirst(); }
    private static void identity(Identity identity) {
        if (identity == null) throw bad();
        try { PricingSourceFacts.key(identity.tenantNo()); PricingSourceFacts.key(identity.entityNo()); PricingSourceFacts.key(identity.storeNo());
            PricingSourceFacts.key(identity.buyerNo()); PricingSourceFacts.key(identity.actorNo()); }
        catch (IllegalArgumentException invalid) { throw bad(); }
        if (!"MAIN".equals(identity.tenantNo()) || !identity.buyerNo().equals(identity.actorNo())) throw unsupported();
    }
    private static void key(String no) { try { PricingSourceFacts.key(no); } catch (IllegalArgumentException invalid) { throw bad(); } }
    private static void outside() { if (TransactionSynchronizationManager.isActualTransactionActive()) throw unsupported(); }
    private static BizException bad() { return BizException.of(ErrorCode.BAD_REQUEST); }
    private static BizException conflict() { return BizException.of(ErrorCode.CONFLICT); }
    private static BizException unsupported() { return BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED); }
    private record Bound(Identity identity, OrdIndustryOrderSource binding, OrdOrder order, OrdSubOrder sub) { }
}
