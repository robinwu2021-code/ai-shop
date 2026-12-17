package ai.neargo.shop.trade.service.impl;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.trade.mapper.CourierTaskMapper;
import ai.neargo.shop.trade.service.CourierTaskService;
import ai.neargo.shop.trade.service.MerchantOrderService;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CourierTaskServiceImpl implements CourierTaskService {
    private final CourierTaskMapper mapper;
    private final MerchantOrderService orders;

    public CourierTaskServiceImpl(CourierTaskMapper mapper, MerchantOrderService orders) {
        this.mapper = mapper;
        this.orders = orders;
    }

    @Override
    public List<Task> tasks(String entity, String store, String actor) {
        return mapper.assigned(entity, store, actor).stream().map(no -> new Task(no, "FULFILLING")).toList();
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER)
    public void complete(String entity, String store, String actor, String number) {
        Long id = mapper.lockAssigned(entity, store, actor, number);
        if (id == null) throw BizException.of(ErrorCode.FORBIDDEN);
        if (mapper.finish(id, entity, store, actor) != 1) throw BizException.of(ErrorCode.CONFLICT);
        orders.delivered(entity, store, number);
    }
}
