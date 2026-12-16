package ai.neargo.shop.commercebridge;

import ai.neargo.commerce.api.port.*;
import ai.neargo.shop.merchant.entity.MchEntity;
import ai.neargo.shop.merchant.mapper.MerchantMappers.MchEntityMapper;
import ai.neargo.shop.merchant.plan.*;
import ai.neargo.shop.merchant.service.StoreOperationalReviewService;
import ai.neargo.shop.merchant.plan.impl.EntityPlanPurchaseServiceImpl;
import ai.neargo.shop.spi.user.StoreOwnershipWritePort;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.Clock;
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
  EntityPlanRefundService entityPlanRefundService(EntityPlanPurchaseService plans,OfflineCashRefundPort refunds,OfflineCollectionPort cash,
      EntityPlanMallRoute route){
    return new ai.neargo.shop.merchant.plan.impl.EntityPlanRefundServiceImpl(plans,refunds,cash,(target,operation,command,local)->{
      var scope=route.find(target.store().tenantNo(),target.orderNo());
      if(scope.isEmpty()) return local.get();
      if(!target.store().storeNo().equals(scope.get().store())) throw new ai.neargo.commerce.api.mall.MallException("FORBIDDEN");
      var body=new java.util.HashMap<String,Object>(command);
      body.put("orderNo",target.orderNo());
      body.put("allowUnfulfilledMatchedCash",target.allowUnfulfilledMatchedCash());
      return route.run(scope.get(),null,operation,body,OfflineCashRefundPort.View.class,local);
    });
  }
  @Bean
  EntityPlanPurchaseService entityPlanPurchaseService(
      JdbcTemplate jdbc,
      org.springframework.beans.factory.ObjectProvider<ai.neargo.commerce.api.mall.MallFacade> orders,
      org.springframework.beans.factory.ObjectProvider<ai.neargo.commerce.api.offline.OfflinePurchaseFacade> offline,
      org.springframework.beans.factory.ObjectProvider<ai.neargo.commerce.api.fulfillment.PaymentFacade> fulfillment,
      org.springframework.beans.factory.ObjectProvider<ShopMallAuthority> authority,
      org.springframework.beans.factory.BeanFactory beans,
      @Value("${shop.modules.mall.datasource:}") String mallName,
      @Qualifier("transactionManager") PlatformTransactionManager tx,
      ObjectMapper json,
      EntityPlanMallRoute mallRoute,
      PlatformPaymentPort payments,
      OfflineCollectionPort money,
      PrivateEvidencePort media,
      MoneyPolicyPort policies,
      StoreOwnershipWritePort ownership,
      MchEntityMapper entities,
      StoreOperationalReviewService reviews,
      @Value("${commerce.mall.offline.profile-no:}") String profile) {
    var mall = mallName.isBlank() ? null : new JdbcTemplate(beans.getBean(mallName + "DataSource", javax.sql.DataSource.class));
    var checkout = mall == null ? null : new ShopEntityPlanCheckout(mall,json,authority.getObject(),
        orders.getObject(),offline.getObject(),fulfillment.getObject(),mallRoute);
    return new EntityPlanPurchaseServiceImpl(
        jdbc,
        tx,
        json,
        payments,
        money,
        media,
        policies,
        ownership,
        entity -> entities.financialVisibleEntity(entity)!=null,
        Clock.systemUTC(),
        profile, reviews, mall, checkout);
  }
}
