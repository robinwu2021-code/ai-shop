package ai.neargo.shop.food.service;

import java.util.List;

/** Backend source projection only; never creates a new order, payment, capture or refund key. */
public interface DiningTransactionRecoveryService {
    /** @param unreportedHandovers 上菜半小时后仍没报到零售的批次号，不计入前面四个数 */
    record Report(int claimed, int complete, int pending, int failed, List<String> unreportedHandovers) {
        public Report {
            unreportedHandovers = unreportedHandovers == null ? List.of() : List.copyOf(unreportedHandovers);
        }
        public Report(int claimed, int complete, int pending, int failed) {
            this(claimed, complete, pending, failed, List.of());
        }
    }
    Report recoverDue(int limit);
}
