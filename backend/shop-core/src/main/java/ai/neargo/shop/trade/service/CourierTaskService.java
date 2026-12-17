package ai.neargo.shop.trade.service;

import java.util.List;

public interface CourierTaskService {
    record Task(String storeOrderNo, String status) {}
    List<Task> tasks(String entity, String store, String actor);
    void complete(String entity, String store, String actor, String number);
}
