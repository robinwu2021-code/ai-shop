package ai.neargo.shop.platform.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.ServiceScopes;
import ai.neargo.shop.platform.MasterDataService;
import ai.neargo.shop.platform.ServiceScopeService;
import ai.neargo.shop.platform.dto.MasterDataVO;
import ai.neargo.shop.platform.entity.SysLegalForm;
import ai.neargo.shop.platform.mapper.PlatformMappers.MerchantSubjectMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Optional;
import ai.neargo.shop.platform.port.CommonOnboardingDictionary;
import ai.neargo.shop.spi.dict.DictItem;
import ai.neargo.shop.spi.dict.DictType;
import ai.neargo.shop.spi.dict.DictionaryPort;
import ai.neargo.shop.spi.pay.PayChannelMasterPort;

/** {@link MasterDataService} 实现。跨域调用见 {@code platform.port.MasterDataPortImpl}。 */
@Service
public class MasterDataServiceImpl implements MasterDataService {

    /** 没有市场上下文时的默认市场。与全站其它地方的 HOME_MARKET 同值。 */
    private static final String DEFAULT_MARKET = "CN";

    /** 进件行业经统一字典读（TDD-基础能力库对齐 1b 续）；本类只管主体类型 sys_legal_form */
    private final DictionaryPort dictionary;
    private final Optional<CommonOnboardingDictionary> commonDictionary;
    private final MerchantSubjectMapper subjectMapper;
    private final ObjectMapper json;
    /** 通道属性归 pay 之后，这边只能通过 spi 拿 */
    private final PayChannelMasterPort payChannelMasterPort;
    /** 经营范围的启用白名单归它管 —— 一期开哪几档是运营的决定，不该发版 */
    private final ServiceScopeService serviceScopeService;

    public MasterDataServiceImpl(DictionaryPort dictionary, MerchantSubjectMapper subjectMapper,
                                 ObjectMapper json, PayChannelMasterPort payChannelMasterPort,
                                 ServiceScopeService serviceScopeService,
                                 Optional<CommonOnboardingDictionary> commonDictionary) {
        this.commonDictionary = commonDictionary;
        this.dictionary = dictionary;
        this.subjectMapper = subjectMapper;
        this.json = json;
        this.payChannelMasterPort = payChannelMasterPort;
        this.serviceScopeService = serviceScopeService;
    }

    @Override
    public MasterDataVO snapshot() {
        /*
         * **一次查全量，两个列表从同一份切**（TDD-C端入驻意向-行业口径）。
         *
         * 查两次的话，两个列表会来自两个时刻 —— 运营正好在中间点了停用，
         * 端上就会拿到「进件能选、意向里没有」这种自相矛盾的一对。
         */
        List<DictItem> allIndustries = dictionary.items(DictType.ONBOARD_INDUSTRY);
        List<DictItem> industries = allIndustries.stream().filter(DictItem::enabled).toList();
        List<SysLegalForm> subjects = enabledSubjectRows();
        /*
         * 通道走 spi 拿：2026-09-01 通道属性搬进 pay 之后，平台主数据不再直接读那张表
         * （见 TDD-支付域-核心边界与迁移任务 §A2）。方向是 **业务域 → pay**，
         * 与「业务域 0 处 import pay」的原则一致 —— 这里 import 的是 spi 接口。
         */
        var channels = payChannelMasterPort.enabledBriefs(null);

        return new MasterDataVO(
                industries.stream().map(i -> new MasterDataVO.Industry(
                        i.code(), i.name(),
                        // 任一通道允许即算允许 —— 商家走哪个通道由进件时决定。
                        // 端上据此禁用「小微」选项，而不是让人填完再被拒
                        Boolean.parseBoolean(i.attr(DictItem.ATTR_MICRO_ALLOWED)))).toList(),
                /*
                 * 意向口径：**不按 enabled 过滤**。入驻意向表要收的正是平台还接不了的那些，
                 * 用准入的尺子量它，想开餐饮的人就只能选「线下零售」。
                 */
                allIndustries.stream().map(i -> new MasterDataVO.IntentIndustry(
                        i.code(), i.name(), i.enabled())).toList(),
                subjects.stream().map(s -> new MasterDataVO.Subject(
                        s.getLegalForm(), s.getName(),
                        Boolean.TRUE.equals(s.getNeedLicense()),
                        Boolean.TRUE.equals(s.getIndustryGated()),
                        s.getSettleAccountType())).toList(),
                channels.stream().map(c -> new MasterDataVO.Channel(
                        c.payChannel(), c.name(), c.enabled(), c.payMethods())).toList(),
                /*
                 * 按 ServiceScopeServiceImpl.ORDER 的顺序输出启用的那几档 ——
                 * 顺序是产品定义（按履约半径从小到大，与 ADR-009 的叙述一致），
                 * 不该取决于运营点开关的先后。用 enabledScopes() 的集合序输出的话，
                 * 端上的档位会随后台操作历史变来变去。
                 */
                enabledScopesInOrder());
    }

    @Override
    public boolean needLicense(String subjectType) {
        SysLegalForm row = row(subjectType);
        // 查不到按「要执照」：少要一次的代价是放进一个不该通过的商家，多要一次只是麻烦
        return row == null || Boolean.TRUE.equals(row.getNeedLicense());
    }

    @Override
    public boolean industryGated(String subjectType) {
        SysLegalForm row = row(subjectType);
        // 查不到按 false：未知不该凭空加一条限制
        return row != null && Boolean.TRUE.equals(row.getIndustryGated());
    }

    @Override
    public String canonicalSubject(String anySubject) {
        if (anySubject == null || anySubject.isBlank()) {
            return null;
        }
        if (commonDictionary.isPresent()) {
            var subjects = commonDictionary.get().subjects();
            return subjects.stream().filter(s -> anySubject.equals(s.getLegalForm())).findFirst()
                    .or(() -> subjects.stream().filter(s -> anySubject.equals(s.getLegacySubject())).findFirst())
                    .map(SysLegalForm::getLegalForm).orElse(null);
        }
        SysLegalForm byCode = row(anySubject);
        if (byCode != null) {
            return byCode.getLegalForm();
        }
        SysLegalForm byLegacy = DataScopeContext.executeWithoutScope(() ->
                subjectMapper.selectOne(Wrappers.<SysLegalForm>lambdaQuery()
                        .eq(SysLegalForm::getLegacySubject, anySubject).last("limit 1")));
        return byLegacy == null ? null : byLegacy.getLegalForm();
    }

    @Override
    public List<String> enabledSubjects() {
        return enabledSubjectRows().stream().map(SysLegalForm::getLegalForm).toList();
    }


    private List<String> enabledScopesInOrder() {
        var enabled = serviceScopeService.enabledScopes();
        return ServiceScopeServiceImpl.ORDER.stream().filter(enabled::contains).toList();
    }

    @Override
    public void assertServiceScopeAllowed(String scope) {
        if (scope == null || scope.isBlank()) {
            // 空 = 调用方不改这个字段。默认值由各调用方自己定，不在这里替他决定
            return;
        }
        // 第一层：值域。代码的事实，运营改不了
        if (!ServiceScopes.ALL.contains(scope)) {
            throw BizException.of(ErrorCode.SERVICE_SCOPE_NOT_ALLOWED);
        }
        /*
         * 第二层：这一期开放哪几档。运营的决定，读的是 ServiceScopeService 那一份 ——
         * 在这里自己再解析一遍 sys_setting 的话，两处的键名与兜底迟早分岔，
         * 而分岔的症状是「运营在后台开了，商家还是选不了」，两边各自看起来都对。
         */
        if (!serviceScopeService.enabledScopes().contains(scope)) {
            throw BizException.of(ErrorCode.SERVICE_SCOPE_NOT_ALLOWED);
        }
    }

    private List<SysLegalForm> enabledSubjectRows() {
        if (commonDictionary.isPresent()) {
            return commonDictionary.get().subjects().stream().filter(s -> Boolean.TRUE.equals(s.getEnabled())).toList();
        }
        return DataScopeContext.executeWithoutScope(() ->
                subjectMapper.selectList(Wrappers.<SysLegalForm>lambdaQuery()
                        .eq(SysLegalForm::getEnabled, true)
                        .orderByAsc(SysLegalForm::getSort)));
    }

    @Override
    public String settleAccountType(String subjectType) {
        SysLegalForm row = row(subjectType);
        return row == null ? null : row.getSettleAccountType();
    }




    private SysLegalForm row(String subjectType) {
        if (subjectType == null || subjectType.isBlank()) {
            return null;
        }
        if (commonDictionary.isPresent()) {
            return commonDictionary.get().subjects().stream()
                    .filter(s -> subjectType.equals(s.getLegalForm())).findFirst().orElse(null);
        }
        return DataScopeContext.executeWithoutScope(() ->
                subjectMapper.selectOne(Wrappers.<SysLegalForm>lambdaQuery()
                        .eq(SysLegalForm::getLegalForm, subjectType).last("limit 1")));
    }

    private List<String> readList(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        try {
            return json.readValue(raw, new TypeReference<List<String>>() {
            });
        } catch (Exception e) {
            return List.of();
        }
    }
}
