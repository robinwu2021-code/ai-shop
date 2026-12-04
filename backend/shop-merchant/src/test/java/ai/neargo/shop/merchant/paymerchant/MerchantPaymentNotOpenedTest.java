package ai.neargo.shop.merchant.paymerchant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.merchant.dto.PaymentApplymentVO;
import ai.neargo.shop.merchant.entity.MchEntity;
import ai.neargo.shop.merchant.mapper.MerchantMappers.MchEntityMapper;
import ai.neargo.shop.merchant.mapper.MerchantMappers.MchStoreMapper;
import ai.neargo.shop.merchant.paymerchant.impl.MerchantPaymentServiceImpl;
import ai.neargo.shop.merchant.paymerchant.mapper.PayMerchantMappers.MchPaymentMapper;
import ai.neargo.shop.merchant.service.PayMerchantMirror;
import ai.neargo.shop.spi.dict.DictionaryPort;
import ai.neargo.shop.spi.pay.PayChannelMasterPort;
import ai.neargo.shop.spi.platform.MasterDataPort;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import java.util.List;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.Test;

/**
 * TDD-B端接口新分库10500修复 D2：主体在 near-pay 没有支付商户时，{@code GET /biz/merchant/payment}
 * 给按市场可开通道的「未开通」占位，<b>不碰本地进件表</b>（新分库里没有 {@code mch_payment_merchant}）。
 */
class MerchantPaymentNotOpenedTest {
    final MchPaymentMapper paymentMapper = mock(MchPaymentMapper.class);
    final MchEntityMapper entities = mock(MchEntityMapper.class);
    final PayChannelMasterPort channels = mock(PayChannelMasterPort.class);
    final MasterDataPort masterData = mock(MasterDataPort.class);
    final DictionaryPort dictionary = mock(DictionaryPort.class);

    MerchantPaymentServiceImpl service() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), MchEntity.class);
        MchEntity entity = new MchEntity();
        entity.setEntityNo("M1");
        entity.setMarket("TW");
        entity.setLegalForm("COMPANY");
        when(entities.selectOne(any())).thenReturn(entity);
        when(masterData.canonicalSubject("COMPANY")).thenReturn("COMPANY");
        return new MerchantPaymentServiceImpl(paymentMapper, entities, masterData, channels, dictionary,
                null, mock(MchStoreMapper.class), List.of(), List.of(), mock(PayMerchantMirror.class));
    }

    @Test
    void notOpenedListsTheMarketsChannelsWithoutReadingTheLocalApplymentTable() {
        when(channels.enabledChannels("TW")).thenReturn(List.of("LINEPAY", "NEWEBPAY"));
        List<PaymentApplymentVO> rows = service().notOpened("M1");
        assertThat(rows).extracting(PaymentApplymentVO::payChannel).containsExactly("LINEPAY", "NEWEBPAY");
        assertThat(rows).extracting(PaymentApplymentVO::applyStatus).containsOnly("NONE");
        verifyNoInteractions(paymentMapper);
    }

    @Test
    void aMarketWithNoChannelStillOpensThePageWithAnEmptyList() {
        when(channels.enabledChannels("TW")).thenReturn(List.of());
        assertThat(service().notOpened("M1")).isEmpty();
        verifyNoInteractions(paymentMapper);
    }
}
