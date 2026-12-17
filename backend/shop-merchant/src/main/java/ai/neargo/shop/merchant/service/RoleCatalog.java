package ai.neargo.shop.merchant.service;

import java.util.List;
import java.util.Set;

/** Published system roles are shared. Local copies are independent. */
public interface RoleCatalog {
    interface StorePolicy {
        Policy forStore(String store);
    }

    Set<String> assignableRoles(Policy policy, String entity);
    void requireAssignable(Policy policy, String entity, String role);

    record Meta(String category, int sortNo, String description, String industry, String tier) {}
    record Policy(String industry, String tier, java.util.Set<String> points) {
        public boolean accepts(Meta m, List<String> required) {
            return (m.industry() == null || m.industry().isBlank() || m.industry().equals(industry))
                    && (m.tier() == null || m.tier().isBlank() || m.tier().equals(tier))
                    && !required.isEmpty() && points.containsAll(required);
        }
    }
    record Event(String actor, String action, String reason, String time) {}
    List<Event> audit(String code);
    record Template(String templateCode, String name, int rev, List<String> points, String availability,
                    String audience, List<String> entities, long lockVersion, boolean draft, String adoptedRoleCode,
                    int adoptedCount, List<String> publishedPoints, Meta meta) {}

    List<Template> available(Policy policy, String entity);
    List<Template> inventory();
    List<Template> history(String code);
    void draft(Meta meta, String reason, String actor, String code, String name, List<String> points, long version);
    void publish(String reason, String actor, String code, long version);
    void availability(String reason, String actor, String code, String state, String audience, List<String> entities, long version);
    String adopt(Policy policy, String entity, String actor, String code, int rev, String name, String request);

    record Diff(String roleCode, String name, long version, String templateName, int rev,
                List<String> local, List<String> add, List<String> remove, int reviewedRev, int affectedCount) {}
    Diff diff(Policy policy, String entity, String role);
    void apply(Policy policy, String entity, String actor, String role, int rev, long version, boolean acceptName,
               List<String> add, List<String> remove, String request);
}
