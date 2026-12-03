package ai.neargo.shop.commercebridge;

import ai.neargo.commerce.api.common.*;
import ai.neargo.commerce.api.mall.MallException;
import ai.neargo.commerce.api.port.MallStoreWriter;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Supplier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.util.UriUtils;
import tools.jackson.databind.ObjectMapper;

/** Executes only the mall half of the host-owned entity purchase on the store's active writer. */
final class EntityPlanMallRoute {
  record Scope(String entity, String store) {}

  private final JdbcTemplate mall;
  private final ObjectMapper json;
  private final MallStoreWriter owners;
  private final MallRoutingProperties settings;
  private final PlatstoreMallClient remote;
  private final ShopMallAuthority authority;

  EntityPlanMallRoute(
      JdbcTemplate mall,
      ObjectMapper json,
      MallStoreWriter owners,
      MallRoutingProperties settings,
      PlatstoreMallClient remote,
      ShopMallAuthority authority) {
    this.mall = mall;
    this.json = json;
    this.owners = owners;
    this.settings = settings;
    this.remote = remote;
    this.authority = authority;
  }

  Scope order(String no) {
    return find("MAIN", no).orElseThrow(() -> new MallException("NOT_FOUND"));
  }

  Optional<Scope> find(String tenant, String no) {
    return mall
        .query(
            """
            SELECT entity_no,store_no FROM mall_order WHERE tenant_no=? AND order_no=?
            AND pricing_policy_version='entity-plan-cash-v1'
            """,
            (r, i) -> new Scope(r.getString(1), r.getString(2)),
            tenant,
            no)
        .stream()
        .findFirst();
  }

  <T> T run(
      Scope scope,
      ActorContext actor,
      String operation,
      Map<String, Object> command,
      Class<T> type,
      Supplier<T> local) {
    var store = new StoreRef("MAIN", scope.store());
    var owner = owners.resolve(store, settings.initial(scope.store()));
    if (owner.provider() == MallStoreWriter.Provider.EMBEDDED)
      return owners.execute(store, owner.provider(), owner.epoch(), local);
    var actions = new ArrayList<>(List.of("MALL_WRITER_EPOCH_" + owner.epoch()));
    var points = new ArrayList<>(List.of("platstore:entity-plan:" + operation));
    String realm = "SERVICE", principal = "ai-shop";
    if (actor != null) {
      boolean ops = actor.subjectKind() == SubjectKind.OPERATOR;
      principal = actor.principalNo();
      realm = ops ? "OPERATOR" : "MERCHANT";
      var capability = ops ? "commerce:mall:assisted:purchase" : "commerce:mall:purchase";
      if (!authority.authorize(actor, store, capability).allowed())
        throw new MallException("FORBIDDEN");
      points.add(capability);
      actions.add(MallProviderRouter.action("MALL_SESSION:", actor.accountSessionFingerprint()));
      actions.add(MallProviderRouter.action("MALL_SUBJECT_KIND:", actor.rawIdentity().kind()));
      actions.add(MallProviderRouter.action("MALL_SUBJECT_NO:", actor.rawIdentity().rawNo()));
    }
    var caller =
        new PlatstoreMallClient.Caller(
            principal, realm, scope.entity(), scope.store(), points, actions);
    var path =
        "/internal/platform-mall/v1/stores/"
            + UriUtils.encodePathSegment(scope.store(), StandardCharsets.UTF_8)
            + "/entity-plan/"
            + operation;
    var reply =
        remote.send(caller, "POST", path, "application/json", json.writeValueAsBytes(command));
    if (reply.status() != 200) {
      var reason = reply.json().path("msg").asString("");
      throw new MallException(reason.matches("[A-Z0-9_]{1,80}") ? reason : "CHECK_UNAVAILABLE");
    }
    if (!reply.json().hasNonNull("result")) throw new MallException("CHECK_UNAVAILABLE");
    return json.treeToValue(reply.json().required("result"), type);
  }
}
