package ai.neargo.shop.commercebridge;

import ai.neargo.commerce.api.mall.MallException;
import ai.neargo.commerce.api.port.*;
import ai.neargo.commerce.starter.http.MallHttpContextPort;
import ai.neargo.shop.merchant.mapper.MerchantMappers.MchEntityMapper;
import ai.neargo.shop.merchant.plan.*;
import ai.neargo.shop.merchant.service.StoreOperationalReviewService;
import ai.neargo.shop.merchant.plan.impl.EntityPlanPurchaseServiceImpl;
import ai.neargo.shop.merchant.plan.impl.EntityPlanRefundServiceImpl;
import ai.neargo.shop.spi.user.StoreOwnershipWritePort;
import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

@Configuration(proxyBeanMethods = false)
@Profile({"api", "ops"})
@ConditionalOnProperty(
    name = {
      "commerce.enabled",
      "commerce.mall.http.enabled",
      "commerce.mall.enabled",
      "commerce.mall.payment.enabled",
      "commerce.mall.offline.enabled"
    },
    havingValue = "true")
public class EntityPlanPurchaseConfiguration {
  @Bean
  EntityPlanMall entityPlanMall(PlatstoreCalls calls, ShopMallAuthority authority) {
    return new EntityPlanMall(calls, authority);
  }

  @Bean
  EntityPlanRefundService entityPlanRefundService(
      EntityPlanPurchaseService plans, EntityPlanMall mall, OfflineCollectionPort cash) {
    return new EntityPlanRefundServiceImpl(
        plans,
        new EntityPlanRefundServiceImpl.Mall() {
          @Override
          public List<OfflineCashRefundPort.View> list(OfflineCashRefundPort.Target target) {
            return List.of(mall.query("cash-refunds", target, OfflineCashRefundPort.View[].class));
          }

          @Override
          public OfflineCashRefundPort.View run(
              OfflineCashRefundPort.Target target, String operation, Map<String, Object> body) {
            var order = mall.order(target.orderNo());
            if (!target.store().storeNo().equals(order.storeNo())) throw new MallException("FORBIDDEN");
            var command = new HashMap<>(body);
            command.put("allowUnfulfilledMatchedCash", target.allowUnfulfilledMatchedCash());
            return mall.run(order, operation, command, OfflineCashRefundPort.View.class);
          }
        },
        cash);
  }

  @Bean
  EntityPlanPurchaseService entityPlanPurchaseService(
      JdbcTemplate jdbc,
      @Qualifier("transactionManager") PlatformTransactionManager tx,
      ObjectMapper json,
      EntityPlanMall mall,
      MallHttpContextPort context,
      PlatformPaymentPort payments,
      OfflineCollectionPort money,
      PrivateEvidencePort media,
      MoneyPolicyPort policies,
      StoreOwnershipWritePort ownership,
      MchEntityMapper entities,
      StoreOperationalReviewService reviews,
      @Value("${commerce.mall.offline.profile-no:}") String profile) {
    return new EntityPlanPurchaseServiceImpl(
        jdbc,
        tx,
        json,
        payments,
        money,
        media,
        policies,
        ownership,
        entity -> entities.financialVisibleEntity(entity) != null,
        Clock.systemUTC(),
        profile,
        reviews,
        new ShopEntityPlanCheckout(context, mall));
  }
}
