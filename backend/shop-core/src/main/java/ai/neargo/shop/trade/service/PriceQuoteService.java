package ai.neargo.shop.trade.service;

import ai.neargo.shop.trade.dto.PricingQuoteCommands.Context;
import ai.neargo.shop.trade.dto.PricingQuoteCommands.QuoteVO;
import ai.neargo.shop.trade.dto.PricingQuoteCommands.SaveReq;
import ai.neargo.shop.trade.entity.OrdCheckoutConfirmation;
import ai.neargo.shop.trade.entity.OrdCheckoutLine;
import ai.neargo.shop.trade.entity.OrdCheckoutOperation;
import ai.neargo.shop.trade.entity.OrdCheckoutQuote;
import java.util.List;

/** Internal immutable evidence store. Transport authorization and actual source admission precede this service. */
public interface PriceQuoteService {
    QuoteVO save(Context context, SaveReq request, String idempotencyKey);
    QuoteVO get(Context context, String quoteNo);
    QuoteVO retain(Context context, String quoteNo, String originalReference);
    QuoteVO supersede(Context context, String quoteNo, String replacementQuoteNo);

    // —— 结账（TDD-结账报价收口 §2.2）：交易库报价表的唯一入口；不开事务，随调用方事务 ——

    /** 按调用方与操作号取结账操作（当前报价）；没有返回 null */
    OrdCheckoutOperation checkoutOperation(String caller, String operationNo);

    /** 同上并加行锁（FOR UPDATE） */
    OrdCheckoutOperation lockCheckoutOperation(String caller, String operationNo);

    /** 同 {@link #checkoutOperation}，且买家须是 {@code buyerNo} */
    OrdCheckoutOperation checkoutOperationForBuyer(String caller, String operationNo, String buyerNo);

    /** 按准备键（调用方 + 主体 + 门店 + 键哈希）取结账操作 */
    OrdCheckoutOperation checkoutOperationByPrepareKey(String caller, String entityNo, String storeNo, String keyHash);

    /** 按已下的订单号取结账操作 */
    OrdCheckoutOperation checkoutOperationByOrder(String orderNo);

    /** 首写结账操作；同操作重复首写抛 {@link org.springframework.dao.DuplicateKeyException} */
    int openCheckoutOperation(OrdCheckoutOperation operation);

    /** 按主键与版本更新结账操作，返回影响行数 */
    int saveCheckoutOperation(OrdCheckoutOperation operation);

    OrdCheckoutQuote checkoutQuote(String quoteNo);

    OrdCheckoutQuote lockCheckoutQuote(String quoteNo);

    int addCheckoutQuote(OrdCheckoutQuote quote);

    int saveCheckoutQuote(OrdCheckoutQuote quote);

    /** 按确认号取买家确认（不加锁） */
    OrdCheckoutConfirmation checkoutConfirmation(String confirmationNo);

    OrdCheckoutConfirmation lockCheckoutConfirmation(String confirmationNo);

    int addCheckoutConfirmation(OrdCheckoutConfirmation confirmation);

    int saveCheckoutConfirmation(OrdCheckoutConfirmation confirmation);

    /** 结账操作的原始行，按订单行 id 升序 */
    List<OrdCheckoutLine> checkoutLines(String caller, String operationNo);

    int addCheckoutLine(OrdCheckoutLine line);
}
