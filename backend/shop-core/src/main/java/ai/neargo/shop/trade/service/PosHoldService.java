package ai.neargo.shop.trade.service;

import java.util.List;

public interface PosHoldService {
    record Counter(String entity, String store, String actor) {}
    record Item(String skuNo, int quantity, long unitPriceMinor) {}
    record Line(String skuNo, String title, int quantity, long unitPriceMinor) {}
    record Ticket(String holdNo, String currency, long amountMinor, List<Line> lines, String status) {}
    record Receipt(String storeOrderNo, String recordNo, long amountMinor) {}

    Ticket park(Counter counter, String key, String currency, List<Item> items);
    List<Ticket> list(Counter counter);
    Ticket claim(Counter counter, String holdNo, String token);
    void release(Counter counter, String holdNo, String token);
    Receipt pay(Counter counter, String holdNo, String token, long amountMinor, String currency);
}
