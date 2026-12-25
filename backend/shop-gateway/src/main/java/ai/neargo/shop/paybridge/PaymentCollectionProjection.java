package ai.neargo.shop.paybridge;

import ai.neargo.shop.auth.BizIdentityResolver;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.event.OutboxConsumer;
import ai.neargo.shop.event.SysOutbox;
import ai.neargo.shop.message.MessageService;
import ai.neargo.shop.message.entity.MsgMessage;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.spi.user.PaymentCollectionFactsPort;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.Collection;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import javax.sql.DataSource;

/**
 * 收款回执的站内信投影：给主体下有 PAY_ORDER_VIEW 的账号发「收款成功」，回写回执 projected_at。
 * 实时播报不在这里，{@link PaymentCollectionStream} 直接读收款回执（TDD-收款播报与站内信拆分）。
 */
public final class PaymentCollectionProjection implements OutboxConsumer {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final ObjectMapper json;
    private final MessageService messages;
    private final BizIdentityResolver identities;
    private final Clock clock;
    private final MarketPort markets;
    /** 收款提醒的收件人（主体下在用的账号）在平台基础库：经商户域端口 */
    private final PaymentCollectionFactsPort facts;

    public PaymentCollectionProjection(
            DataSource ds,
            PlatformTransactionManager manager,
            ObjectMapper json,
            MessageService messages,
            BizIdentityResolver identities,
            MarketPort markets,
            Clock clock,
            PaymentCollectionFactsPort facts) {
        jdbc = new JdbcTemplate(ds);
        transaction = new TransactionTemplate(manager);
        this.json = json;
        this.messages = messages;
        this.identities = identities;
        this.markets = markets;
        this.clock = clock;
        this.facts = facts;
    }

    @Override
    public String handlerId() {
        return "merchant-collection-message";
    }

    @Override
    public boolean supports(String type) {
        return PaymentCollectionWork.TYPE.equals(type);
    }

    @Override
    public void consume(SysOutbox event) {
        String receipt = json.readTree(event.getPayload()).path("receiptNo").asString();
        transaction.executeWithoutResult(
                status -> {
                    var row =
                            jdbc.queryForMap(
                                    "SELECT * FROM payment_collection_receipt WHERE receipt_no=?"
                                            + " FOR UPDATE",
                                    receipt);
                    if (row.get("projected_at") != null) return;
                    Notice notice = notice(row);
                    PaymentCollectionFact fact = notice.fact();
                    String entity = notice.entity(), store = notice.store();
                    for (LoginUser user : recipients(notice)) {
                        // 站内信归通知模块（它自己的库与事务），按 dedup 键幂等；这里不再碰站内信表
                        messages.pushTo(
                                MsgMessage.RECEIVER_STAFF,
                                user.userNo(),
                                MessageService.TRADE,
                                Notice.TITLE,
                                notice.body(),
                                notice.link(),
                                "COLLECT:"
                                        + fact.eventId()
                                        + ":"
                                        + user.subjectKind()
                                        + ":"
                                        + user.userNo(),
                                new MessageService.BizRef("PAYMENT", fact.payOrderNo(), store, entity));
                    }
                    jdbc.update(
                            "UPDATE payment_collection_receipt SET projected_at=? WHERE"
                                    + " receipt_no=?",
                            clock.millis(),
                            receipt);
                });
    }

    /** 一笔收款要说的话；站内信与推送用同一份。 */
    record Notice(PaymentCollectionFact fact, String entity, String store, String body) {
        static final String TITLE = "收款成功";

        String link() {
            return "/pages/payment-order/index?payOrderNo=" + fact.payOrderNo() + "&store=" + store;
        }
    }

    Notice notice(String receiptNo) {
        return notice(jdbc.queryForMap("SELECT * FROM payment_collection_receipt WHERE receipt_no=?", receiptNo));
    }

    private Notice notice(Map<String, Object> row) {
        var fact = json.readValue((String) row.get("payload"), PaymentCollectionFact.class);
        var market = markets.find(fact.market()).orElseThrow();
        if (!market.currency().equals(fact.currency()))
            throw new IllegalStateException("payment currency mismatch");
        return new Notice(fact, (String) row.get("entity_no"), (String) row.get("store_no"), fact.currency() + " "
                + BigDecimal.valueOf(fact.paidMinor(), market.currencyScale()).toPlainString());
    }

    /** 主体下在这家店有 PAY_ORDER_VIEW 的账号。 */
    Collection<LoginUser> recipients(Notice notice) {
        var out = new TreeMap<String, LoginUser>();
        facts.activeAccounts(notice.entity()).forEach(account -> {
            if (account.mchAccountNo() != null)
                add(out, LoginUser.merchant(account.mchAccountNo(), ""), notice.entity(), notice.store());
            if (account.userNo() != null)
                add(out, LoginUser.merchantByUser(account.userNo(), ""), notice.entity(), notice.store());
        });
        return out.values();
    }

    private void add(Map<String, LoginUser> out, LoginUser user, String entity, String store) {
        var ctx = identities.resolveStrict(user, store);
        if (entity.equals(ctx.merchantNo())
                && ctx.hasStoreAccess(store)
                && ctx.withStore(store).can(BizPerms.PAY_ORDER_VIEW))
            out.put(scope(user, entity, store), user);
    }

    public static String scope(LoginUser user, String entity, String store) {
        // Length framing prevents any identifier delimiter collision.
        return Stream.of(
                        // Historical stream namespace, kept so issued cursors stay valid; the stream of a
                        // user and store carries results of every accepted payment environment.
                        "SANDBOX",
                        user.tenantNo(),
                        user.subjectKind().name(),
                        user.userNo(),
                        entity,
                        store)
                .map(s -> s.length() + ":" + s)
                .collect(Collectors.joining());
    }
}
