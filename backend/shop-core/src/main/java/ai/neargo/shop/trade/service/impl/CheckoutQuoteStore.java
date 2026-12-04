package ai.neargo.shop.trade.service.impl;

import ai.neargo.shop.trade.entity.OrdCheckoutConfirmation;
import ai.neargo.shop.trade.entity.OrdCheckoutLine;
import ai.neargo.shop.trade.entity.OrdCheckoutOperation;
import ai.neargo.shop.trade.entity.OrdCheckoutQuote;
import ai.neargo.shop.trade.mapper.CheckoutMappers;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * 结账报价的存取（TDD-结账报价收口 §2.2）。只经 {@link ai.neargo.shop.trade.service.PriceQuoteService} 暴露，别处不得注入。
 *
 * <p>R2c ②：先原样落旧表 {@code ord_checkout_operation/_quote/_confirmation/_line}，行为与调用方直接用 Mapper 时一致；
 * R2c ④ 换成 {@code ord_price_quote(_line)}，调用方不再改。
 */
@Component
public class CheckoutQuoteStore {
    private final CheckoutMappers.OperationMapper operations;
    private final CheckoutMappers.QuoteMapper quotes;
    private final CheckoutMappers.ConfirmationMapper confirmations;
    private final CheckoutMappers.LineMapper lines;

    public CheckoutQuoteStore(CheckoutMappers.OperationMapper operations, CheckoutMappers.QuoteMapper quotes,
            CheckoutMappers.ConfirmationMapper confirmations, CheckoutMappers.LineMapper lines) {
        this.operations = operations;
        this.quotes = quotes;
        this.confirmations = confirmations;
        this.lines = lines;
    }

    OrdCheckoutOperation operation(String caller, String operationNo) {
        return operations.find(caller, operationNo);
    }

    OrdCheckoutOperation lockOperation(String caller, String operationNo) {
        return operations.lock(caller, operationNo);
    }

    OrdCheckoutOperation operationForBuyer(String caller, String operationNo, String buyerNo) {
        return operations.findForBuyer(caller, operationNo, buyerNo);
    }

    OrdCheckoutOperation operationByPrepareKey(String caller, String entityNo, String storeNo, String keyHash) {
        return operations.findPrepareKey(caller, entityNo, storeNo, keyHash);
    }

    OrdCheckoutOperation operationByOrder(String orderNo) {
        return operations.selectOne(Wrappers.<OrdCheckoutOperation>lambdaQuery()
                .eq(OrdCheckoutOperation::getTenantNo, "MAIN")
                .eq(OrdCheckoutOperation::getOrderNo, orderNo));
    }

    int openOperation(OrdCheckoutOperation operation) {
        return operations.insert(operation);
    }

    int saveOperation(OrdCheckoutOperation operation) {
        return operations.updateById(operation);
    }

    OrdCheckoutQuote quote(String quoteNo) {
        return quotes.find(quoteNo);
    }

    OrdCheckoutQuote lockQuote(String quoteNo) {
        return quotes.lock(quoteNo);
    }

    int addQuote(OrdCheckoutQuote quote) {
        return quotes.insert(quote);
    }

    int saveQuote(OrdCheckoutQuote quote) {
        return quotes.updateById(quote);
    }

    OrdCheckoutConfirmation confirmation(String confirmationNo) {
        return confirmations.selectOne(Wrappers.<OrdCheckoutConfirmation>lambdaQuery()
                .eq(OrdCheckoutConfirmation::getTenantNo, "MAIN")
                .eq(OrdCheckoutConfirmation::getConfirmationNo, confirmationNo)
                .eq(OrdCheckoutConfirmation::getDeleted, 0)
                .last("limit 1"));
    }

    OrdCheckoutConfirmation lockConfirmation(String confirmationNo) {
        return confirmations.lock(confirmationNo);
    }

    int addConfirmation(OrdCheckoutConfirmation confirmation) {
        return confirmations.insert(confirmation);
    }

    int saveConfirmation(OrdCheckoutConfirmation confirmation) {
        return confirmations.updateById(confirmation);
    }

    List<OrdCheckoutLine> lines(String caller, String operationNo) {
        return lines.selectList(Wrappers.<OrdCheckoutLine>lambdaQuery()
                .eq(OrdCheckoutLine::getTenantNo, "MAIN")
                .eq(OrdCheckoutLine::getCaller, caller)
                .eq(OrdCheckoutLine::getOperationNo, operationNo)
                .orderByAsc(OrdCheckoutLine::getOrderItemId));
    }

    int addLine(OrdCheckoutLine line) {
        return lines.insert(line);
    }
}
