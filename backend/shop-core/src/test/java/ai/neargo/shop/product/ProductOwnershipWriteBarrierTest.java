package ai.neargo.shop.product;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.product.service.MerchantGoodsService;
import ai.neargo.shop.product.service.impl.GoodsTaxPreset;
import ai.neargo.shop.spi.user.StoreOwnershipWritePort;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

/** The real service entries must fence before any catalog lookup, draft insert or stock creation. */
class ProductOwnershipWriteBarrierTest {
    @AfterEach void clear() { BizContext.clear(); }

    /** 店主在 S 店的会话；门店归属已被冻结（锁归属即抛 CONFLICT） */
    private static void frozen(StoreOwnershipWritePort gate) {
        BizContext.set(new BizContext("M",Set.of(),Set.of(),Set.of("S"),"S",true));
        doThrow(BizException.of(ErrorCode.CONFLICT)).when(gate).lockAndCheck("MAIN","M","S");
    }

    @Test void newProductDraftCannotWriteAfterClaimFreeze() {
        var gate=mock(StoreOwnershipWritePort.class);frozen(gate);
        var goods=mock(ai.neargo.shop.store.mapper.GoodsMappers.GoodsMapper.class);
        var command=mock(MerchantGoodsService.SaveCommand.class);
        assertThrows(BizException.class,()->editService(goods,gate).save("M",command));
        verify(gate).lockAndCheck("MAIN","M","S");
        verifyNoInteractions(command,goods);
    }

    @Test void firstStoreStockAndEntityStockCannotWriteUnderOldOwnership() {
        var gate=mock(StoreOwnershipWritePort.class);frozen(gate);
        var goods=mock(ai.neargo.shop.store.mapper.GoodsMappers.GoodsMapper.class);
        var store=storeService(goods,gate);
        assertThrows(BizException.class,()->store.saveStoreStock("M","S","G","SKU",0));
        assertThrows(BizException.class,()->store.saveStock("M","G","SKU",0));
        verify(gate,times(2)).lockAndCheck("MAIN","M","S");
        verifyNoInteractions(goods);
    }

    @Test void existingDraftAndMetadataUpdatesCannotReviveOldSource() {
        var gate=mock(StoreOwnershipWritePort.class);frozen(gate);
        var goods=mock(ai.neargo.shop.store.mapper.GoodsMappers.GoodsMapper.class);
        assertThrows(BizException.class,()->editService(goods,gate).publishDraft("M","G",0L));
        assertThrows(BizException.class,()->storeService(goods,gate).saveStorePrice("M","S","G","SKU",1L,1L));
        verify(gate,times(2)).lockAndCheck("MAIN","M","S");
        verifyNoInteractions(goods);
    }

    private static ai.neargo.shop.product.service.impl.MerchantGoodsEditServiceImpl editService(
            ai.neargo.shop.store.mapper.GoodsMappers.GoodsMapper goods, StoreOwnershipWritePort gate) {
        var writes=new ai.neargo.shop.product.service.impl.GoodsWriteSupport(goods,gate);
        var engine=new ai.neargo.shop.product.service.impl.GoodsSaveEngine(writes,goods,null,null,null,null,null,null,null,null,null,null);
        return new ai.neargo.shop.product.service.impl.MerchantGoodsEditServiceImpl(engine,writes,null,null,null,null,null,null,null,null,null,null,null,
                mock(GoodsTaxPreset.class),mock(PlatformTransactionManager.class));
    }

    private static ai.neargo.shop.product.service.impl.MerchantGoodsStoreServiceImpl storeService(
            ai.neargo.shop.store.mapper.GoodsMappers.GoodsMapper goods, StoreOwnershipWritePort gate) {
        return new ai.neargo.shop.product.service.impl.MerchantGoodsStoreServiceImpl(
                new ai.neargo.shop.product.service.impl.GoodsWriteSupport(goods,gate),null,null,null,null,null,null,null);
    }

    @Test void payModeAndPresaleSettingsLockBeforeAnyLookup() {
        var gate=mock(StoreOwnershipWritePort.class);frozen(gate);
        var goods=mock(ai.neargo.shop.store.mapper.GoodsMappers.GoodsMapper.class);
        var settings=new ai.neargo.shop.product.service.impl.MerchantGoodsSettingsServiceImpl(
                new ai.neargo.shop.product.service.impl.GoodsWriteSupport(goods,gate),goods,null,null,null);
        assertThrows(BizException.class,()->settings.setPayModes("M","G",java.util.List.of("ONLINE")));
        assertThrows(BizException.class,()->settings.savePresaleCutoff("M","G",1L,null));
        verify(gate,times(2)).lockAndCheck("MAIN","M","S");
        verifyNoInteractions(goods);
    }
}
