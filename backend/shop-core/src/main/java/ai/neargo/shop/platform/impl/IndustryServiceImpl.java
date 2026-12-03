package ai.neargo.shop.platform.impl;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.platform.IndustryService;
import ai.neargo.shop.platform.dto.IndustryVO;
import ai.neargo.shop.platform.entity.SysIndustry;
import ai.neargo.shop.platform.mapper.PlatformMappers.IndustryMapper;
import ai.neargo.shop.platform.port.CommonOnboardingDictionary;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

/**
 * 行业主数据实现。开了 {@code shop.master-data.common-dictionary-enabled}（基础能力库字典）时读写
 * {@code sys_dict_item} 的进件行业，否则读写旧表 {@code sys_industry}；与进件页读的是同一份。
 */
@Service
public class IndustryServiceImpl implements IndustryService {

    private static final String WECHAT = "WECHAT";
    private static final String ALIPAY = "ALIPAY";

    private final IndustryMapper mapper;
    private final MerchantQueryPort merchantQuery;
    private final Optional<CommonOnboardingDictionary> dictionary;

    public IndustryServiceImpl(IndustryMapper mapper, MerchantQueryPort merchantQuery,
                               Optional<CommonOnboardingDictionary> dictionary) {
        this.mapper = mapper;
        this.merchantQuery = merchantQuery;
        this.dictionary = dictionary;
    }

    @Override
    public List<IndustryVO> list() {
        return rows().stream().map(this::toVO).toList();
    }

    @Override
    public List<IndustryVO> enabled() {
        return rows().stream().filter(r -> Boolean.TRUE.equals(r.getEnabled())).map(this::toVO).toList();
    }

    @Override
    public boolean registered(String industry) {
        return industry != null && !industry.isBlank() && find(industry) != null;
    }

    @Override
    public boolean microAllowed(String industry, String payChannel) {
        SysIndustry row = find(industry);
        // **查不到一律不允许**。返回 true 的话，商家会填完全部资料才被通道拒绝
        if (row == null || !Boolean.TRUE.equals(row.getEnabled())) {
            return false;
        }
        return switch (payChannel) {
            case WECHAT -> Boolean.TRUE.equals(row.getWechatMicroAllowed());
            case ALIPAY -> Boolean.TRUE.equals(row.getAlipayMicroAllowed());
            // 未知通道同样不允许 —— 新通道接进来时必须显式配，不能默认继承
            default -> false;
        };
    }

    @Override
    @Transactional
    public IndustryVO setMicroAllowed(String industry, String payChannel, boolean allowed, String remark) {
        SysIndustry row = require(industry);
        switch (payChannel) {
            case WECHAT -> row.setWechatMicroAllowed(allowed);
            case ALIPAY -> row.setAlipayMicroAllowed(allowed);
            default -> throw BizException.of(ErrorCode.PAY_CHANNEL_UNKNOWN, payChannel);
        }
        // 准入结论必须写清理由 —— 半年后没人记得当初为什么放开或收紧
        if (remark != null && !remark.isBlank()) {
            row.setRemark(remark);
        }
        save(row);
        return toVO(row);
    }

    @Override
    @Transactional
    public IndustryVO setEnabled(String industry, boolean enabled) {
        SysIndustry row = require(industry);
        // 停用只影响**新入驻**：存量商家的 industry 不动，他们的店照常经营。
        // 停用不是撤销资质 —— 那是另一件事，走商家封禁
        row.setEnabled(enabled);
        save(row);
        return toVO(row);
    }

    @Override
    @Transactional
    public IndustryVO setPointsForced(String industry, boolean forced) {
        SysIndustry row = require(industry);
        // 只改**默认值**，不回写存量商家的 mch_entity.points_forced ——
        // 强制开积分要提前 30 天通知 + 费率补偿 + 申诉通道（ADR-006），
        // 不能靠改一个开关就对所有存量商家生效
        row.setPointsForced(forced);
        save(row);
        return toVO(row);
    }

    // ---------------------------------------------------------------- 内部

    private List<SysIndustry> rows() {
        if (dictionary.isPresent()) {
            return dictionary.get().industries();
        }
        return mapper.selectList(Wrappers.<SysIndustry>lambdaQuery().orderByAsc(SysIndustry::getSort));
    }

    private SysIndustry find(String industry) {
        if (dictionary.isPresent()) {
            return dictionary.get().industries().stream().filter(r -> r.getIndustry().equals(industry))
                    .findFirst().orElse(null);
        }
        return mapper.selectOne(Wrappers.<SysIndustry>lambdaQuery()
                .eq(SysIndustry::getIndustry, industry).last("LIMIT 1"));
    }

    private void save(SysIndustry row) {
        if (dictionary.isPresent()) {
            dictionary.get().saveIndustry(row);
        } else {
            mapper.updateById(row);
        }
    }

    private SysIndustry require(String industry) {
        SysIndustry row = find(industry);
        if (row == null) {
            throw BizException.of(ErrorCode.INDUSTRY_NOT_FOUND, industry);
        }
        return row;
    }

    private IndustryVO toVO(SysIndustry e) {
        return new IndustryVO(
                e.getIndustry(), e.getName(),
                e.getSort() == null ? 0 : e.getSort(),
                Boolean.TRUE.equals(e.getEnabled()),
                Boolean.TRUE.equals(e.getWechatMicroAllowed()),
                Boolean.TRUE.equals(e.getAlipayMicroAllowed()),
                Boolean.TRUE.equals(e.getPointsForced()),
                e.getRemark(),
                merchantQuery.countByIndustry(e.getIndustry()));
    }
}
