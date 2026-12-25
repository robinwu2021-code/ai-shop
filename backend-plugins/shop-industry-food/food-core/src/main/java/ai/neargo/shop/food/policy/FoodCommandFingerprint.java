package ai.neargo.shop.food.policy;

import ai.neargo.shop.food.dto.CreatePolicyReq;
import ai.neargo.shop.food.dto.SaveCalendarReq;
import ai.neargo.shop.idem.IdempotencyScope;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** Length-prefixed semantic fields avoid raw-JSON ordering and ambiguous operation scope concatenation. */
public final class FoodCommandFingerprint {
    private FoodCommandFingerprint() { }

    /** Fits the existing endpoint column while keeping store and entity boundaries unambiguous. */
    public static String scope(String operation, String entityNo, String storeNo) {
        return "FOOD:v1:" + hash(operation, entityNo, storeNo);
    }

    /** Includes every accepted publication parameter; blank approval is semantically absent. */
    public static String policy(CreatePolicyReq req) {
        var capabilities = req.capabilities().stream().distinct().sorted().toList();
        var fields = new ArrayList<>(List.of("policy:v1", req.timezone(), req.cutoverMinute().toString(),
                req.effectiveFrom().toString(), req.payPolicy(), Integer.toString(capabilities.size())));
        fields.addAll(capabilities);
        fields.add(req.approvalRef() == null || req.approvalRef().isBlank() ? "" : req.approvalRef());
        fields.add(req.version().toString());
        return hash(fields.toArray(String[]::new));
    }

    /** Date and all normalized fields participate so a key cannot silently target another day. */
    public static String calendar(LocalDate date, SaveCalendarReq req, List<String> intervals) {
        var fields = new ArrayList<>(List.of("calendar:v1", date.toString(), req.mode(), req.version().toString(),
                Integer.toString(intervals.size())));
        fields.addAll(intervals);
        return hash(fields.toArray(String[]::new));
    }

    /** Hashes audit correlation identifiers without persisting raw client keys as request numbers. */
    public static String hash(String... values) {
        return IdempotencyScope.requestHash(values);
    }
}
