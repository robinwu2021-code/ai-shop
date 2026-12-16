package ai.neargo.shop.commercebridge;

import static org.junit.jupiter.api.Assertions.*;

import ai.neargo.commerce.api.common.*;
import ai.neargo.commerce.api.subscription.*;
import ai.neargo.commerce.persistence.*;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.common.*;
import ai.neargo.shop.merchant.dictionary.mapper.DictionaryMappers.SysAuthCodeMapper;
import ai.neargo.shop.merchant.dictionary.impl.DictionaryCatalogImpl;
import ai.neargo.shop.merchant.mapper.MerchantMappers.*;
import ai.neargo.shop.merchant.paymerchant.mapper.PayMerchantMappers.MchPaymentMapper;
import ai.neargo.shop.merchant.plan.mapper.PlanMappers.EntityPlanMapper;
import ai.neargo.shop.merchant.plan.mapper.PlanMappers.PlanDefMapper;
import ai.neargo.shop.merchant.port.MerchantPortImpl;
import ai.neargo.shop.platform.port.BusinessTypeDictionarySource;
import ai.neargo.shop.platform.port.DictionaryPortImpl;
import ai.neargo.shop.spi.dict.DictionaryPort;
import ai.neargo.shop.merchant.service.*;
import ai.neargo.shop.merchant.plan.impl.MerchantPlanServiceImpl;
import ai.neargo.shop.merchant.service.impl.StoreAdminServiceImpl;
import ai.neargo.shop.spi.user.MerchantAdminPort;
import ai.neargo.shop.spi.user.MerchantAdminPort.QuickStartCommand;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.context.annotation.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Pattern;
import javax.sql.DataSource;

class CommerceStoreCreationFlowTest {
    @Test
    void nullCategoryReturnsBadRequestForLegacyAndTypedCommands() {
        assertAll(
                Arrays.asList(null, "RETAIL").stream()
                        .<org.junit.jupiter.api.function.Executable>map(
                                type -> () -> {
                                    var error = assertThrows(
                                            BizException.class,
                                            () -> new StoreAdminService.CreateCommand(
                                                    "branch", "address", type,
                                                    type == null ? null : "branch-op",
                                                    Arrays.asList("CAT210", null)));
                                    assertEquals(ErrorCode.BAD_REQUEST, error.errorCode());
                                }));
    }

    @Test
    void categoryCommandKeepsAnImmutableOrderedSnapshotAndOptionalListSemantics() {
        var categories = new ArrayList<>(List.of("CAT220", "CAT210"));
        var command = new StoreAdminService.CreateCommand(
                "branch", "address", "RETAIL", "branch-op", categories);
        categories.clear();
        assertEquals(List.of("CAT220", "CAT210"), command.categoryNos());
        assertThrows(UnsupportedOperationException.class,
                () -> command.categoryNos().add("CAT230"));
        assertNull(new StoreAdminService.CreateCommand(
                "branch", "address", null, null, null).categoryNos());
        assertEquals(List.of(), new StoreAdminService.CreateCommand(
                "branch", "address", null, null, List.of()).categoryNos());
    }

    @Test
    void creationCarriesAnExplicitTypeAndRetainsTheLegacyConstructor() {
        assertNull(new QuickStartCommand("user", "store", null).businessTypeCode());
        assertEquals(
                "RETAIL",
                new QuickStartCommand("user", "store", null, "RETAIL").businessTypeCode());
    }
}
