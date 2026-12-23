package ai.neargo.shop.food.scenario;

import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.spi.product.industry.IndustryGoodsPort;
import ai.neargo.shop.food.policy.DishProfiles;
import ai.neargo.shop.spi.product.industry.OptionSpecPort;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.food.dto.PublicationSnapshot;
import ai.neargo.shop.food.dto.OptionGroupConfigVO;
import ai.neargo.shop.food.dto.ModifierConfigVO;
import ai.neargo.shop.food.entity.FnbConfigRevision;
import ai.neargo.shop.food.policy.PublicationDocuments;
import java.math.BigDecimal;
import java.util.Map;
import ai.neargo.shop.food.dto.MenuCategoryInput;
import ai.neargo.shop.food.dto.MenuCompositionVO;
import ai.neargo.shop.food.dto.MenuConfigResultVO;
import ai.neargo.shop.food.dto.MenuContextInput;
import ai.neargo.shop.food.dto.MenuItemInput;
import ai.neargo.shop.food.dto.MenuScheduleVO;
import ai.neargo.shop.food.dto.MenuVO;
import ai.neargo.shop.food.mapper.FoodMappers.MenuChannelBindingMapper;
import ai.neargo.shop.food.policy.MenuPublicationSource;
import ai.neargo.shop.food.policy.MenuWorkingDefinitionAccess;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class MenuPublicationSourceTest {
    static MenuConfigResultVO definition(String mode) { return definition(mode,List.of()); }
    static MenuConfigResultVO definition(String mode,List<String> groups) {
        var item=new MenuItemInput("I","G",0,true,"EXPLICIT",List.of("S"),mode,groups,List.of());
        return new MenuConfigResultVO(new MenuVO("M","A","Menu","TIME","UTC",0,null,"DRAFT",0L,0L),
                new MenuScheduleVO(null,null,List.of(),List.of()),
                new MenuCompositionVO(List.of(new MenuCategoryInput("C","Category",0,List.of(item)))),
                List.of(new MenuContextInput("POS","DINE_IN",null,null)));
    }
    @Test void replaceEmptyDoesNotInheritMutableGroupsAndFreezesExactDishMetadata() {
        var working=mock(MenuWorkingDefinitionAccess.class); var dishes=mock(IndustryGoodsPort.class);
        var links=mock(OptionSpecPort.class); var json=new ObjectMapper();
        when(working.capture("E","A","M",true)).thenReturn(definition("REPLACE"));
        stub(dishes,"SINGLE","ACTIVE","Frozen",0);
        when(links.linksOfGoods("E","G",true)).thenReturn(List.of(new OptionSpecPort.Link("G","MUTABLE",0)));
        var source=new MenuPublicationSource(working,new DishProfiles(dishes,json),links,
                mock(MenuChannelBindingMapper.class),json);
        var captured=source.capture("E","A","M",true,(kind,no) -> {
            throw new AssertionError("REPLACE empty must not select inherited group");
        });
        assertThat(captured.itemOptions().getFirst().optionGroupNos()).isEmpty();
        assertThat(captured.dishes().getFirst().presentation().displayName()).isEqualTo("Frozen");
        stub(dishes,"SINGLE","ACTIVE",null,0);
        assertThat(captured.dishes().getFirst().presentation().displayName()).isEqualTo("Frozen");
        assertThat(source.goodsNos(captured)).containsExactly("G");
        assertThat(source.skuNos(captured)).containsExactly("S");
    }
    @Test void disabledDishAndMissingInheritedPublicationFailClosed() {
        var working=mock(MenuWorkingDefinitionAccess.class); var dishes=mock(IndustryGoodsPort.class);
        var links=mock(OptionSpecPort.class); var json=new ObjectMapper();
        when(working.capture("E","A","M",false)).thenReturn(definition("INHERIT"));
        stub(dishes,"SINGLE","DISABLED",null,0);
        var source=new MenuPublicationSource(working,new DishProfiles(dishes,json),links,
                mock(MenuChannelBindingMapper.class),json);
        assertThatThrownBy(() -> source.capture("E","A","M",false,(kind,no) -> null))
                .isInstanceOf(BizException.class);
        stub(dishes,"SINGLE","DRAFT",null,0);
        when(links.linksOfGoods("E","G",false)).thenReturn(List.of(new OptionSpecPort.Link("G","GROUP",0)));
        assertThatThrownBy(() -> source.capture("E","A","M",false,(kind,no) -> null))
                .isInstanceOf(BizException.class);
    }
    @Test void disabledGroupIsSkippedWhenInheritedButRejectedWhenNamedByTheMenu() {
        var working=mock(MenuWorkingDefinitionAccess.class); var dishes=mock(IndustryGoodsPort.class);
        var options=mock(OptionSpecPort.class); var json=new ObjectMapper();
        stub(dishes,"SINGLE","ACTIVE",null,0);
        when(options.groups("E",List.of("GROUP"))).thenReturn(List.of(new OptionSpecPort.Group("E","GROUP","糖度",
                BigDecimal.ZERO,BigDecimal.ONE,"DISABLED","{}","OLD",3)));
        when(options.linksOfGoods("E","G",true)).thenReturn(List.of(new OptionSpecPort.Link("G","GROUP",0)));
        var source=new MenuPublicationSource(working,new DishProfiles(dishes,json),options,
                mock(MenuChannelBindingMapper.class),json);
        when(working.capture("E","A","M",true)).thenReturn(definition("INHERIT"));
        assertThat(source.capture("E","A","M",true,(kind,no) -> {
            throw new AssertionError("停用的口味组不该再取发布版本");
        }).itemOptions().getFirst().optionGroupNos()).isEmpty();
        when(working.capture("E","A","M",true)).thenReturn(definition("REPLACE",List.of("GROUP")));
        assertThatThrownBy(() -> source.capture("E","A","M",true,(kind,no) -> null))
                .isInstanceOf(BizException.class);
    }
    private static void stub(IndustryGoodsPort dishes,String kind,String status,String name,int scale) {
        String unit=scale==0?"\"EA\",\"mode\":\"COUNT\"":"\"KG\",\"mode\":\"WEIGHT\"";
        String content="{\"dishKind\":\""+kind+"\",\"prepSeconds\":15,\"status\":"
                +(status==null?"null":"\""+status+"\"")+",\"presentation\":{\"displayName\":"
                +(name==null?"null":"\""+name+"\"")+"},\"measurementPolicy\":{\"unit\":"+unit
                +",\"scale\":"+scale+"},\"configVersion\":2}";
        when(dishes.profile(eq("E"),eq("FNB"),eq("G"),anyBoolean()))
                .thenReturn(new IndustryGoodsPort.Profile("E","G",content,3));
    }
    private static MenuPublicationSource dish(String kind,String status,int scale) {
        var working=mock(MenuWorkingDefinitionAccess.class); var dishes=mock(IndustryGoodsPort.class);
        when(working.capture("E","A","M",false)).thenReturn(definition("REPLACE"));
        stub(dishes,kind,status,null,scale);
        return new MenuPublicationSource(working,new DishProfiles(dishes,new ObjectMapper()),
                mock(OptionSpecPort.class),mock(MenuChannelBindingMapper.class),new ObjectMapper());
    }
    @Test void nullDishStatusCannotBecomeFrozenMenuMetadata() {
        var source=dish("SINGLE",null,0);
        assertThatThrownBy(() -> source.capture("E","A","M",false,(kind,no) -> null))
                .isInstanceOf(BizException.class);
    }
    @Test void unknownDishStatusCannotBecomeFrozenMenuMetadata() {
        var source=dish("SINGLE","UNKNOWN",0);
        assertThatThrownBy(() -> source.capture("E","A","M",false,(kind,no) -> null))
                .isInstanceOf(BizException.class);
    }
    @Test void unknownDishKindCannotBecomeFrozenMenuMetadata() {
        var source=dish("UNKNOWN","DRAFT",0);
        assertThatThrownBy(() -> source.capture("E","A","M",false,(kind,no) -> null))
                .isInstanceOf(BizException.class);
    }
    @Test void unsupportedMeasurementCannotBecomeFrozenMenuMetadata() {
        var source=dish("SINGLE","DRAFT",7);
        assertThatThrownBy(() -> source.capture("E","A","M",false,(kind,no) -> null))
                .isInstanceOf(BizException.class);
    }
    @Test void inheritedGroupRetainsExactFrozenModifierRevisionAndEmbeddedSnapshot() {
        var working=mock(MenuWorkingDefinitionAccess.class); var dishes=mock(IndustryGoodsPort.class);
        var links=mock(OptionSpecPort.class); var json=new ObjectMapper();
        when(working.capture("E","A","M",true)).thenReturn(definition("INHERIT"));
        stub(dishes,"SINGLE","DRAFT",null,0);
        when(links.linksOfGoods("E","G",true)).thenReturn(List.of(new OptionSpecPort.Link("G","GROUP",0)));
        var modifier=new PublicationSnapshot(1,"MODIFIER","MOD",0,new ModifierConfigVO("MOD","ADDON",0,"DRAFT",
                new ModifierConfigVO.Data("Original",null,null,List.of())),null,List.of(),List.of(),List.of(),null);
        var old=revision(json,"OLD","MODIFIER","MOD",PublicationDocuments.freeze(json,modifier));
        var group=new PublicationSnapshot(1,"OPTION_GROUP","GROUP",0,null,
                new OptionGroupConfigVO("GROUP","OPTION_GROUP",0,"DRAFT",new OptionGroupConfigVO.Data("Group",
                        BigDecimal.ZERO,BigDecimal.ONE,null,Map.of(),List.of())),
                List.of(new PublicationSnapshot.Dependency("OLD","MODIFIER","MOD",1,old.getContentHash())),
                List.of(),List.of(),null);
        var groupRow=revision(json,"GROUP-REV","OPTION_GROUP","GROUP",PublicationDocuments.freeze(json,group));
        var source=new MenuPublicationSource(working,new DishProfiles(dishes,json),links,
                mock(MenuChannelBindingMapper.class),json);
        var captured=source.capture("E","A","M",true,(kind,no) -> {
            assertThat(kind).isEqualTo("OPTION_GROUP"); return groupRow;
        },revision -> { assertThat(revision).isEqualTo("OLD"); return old; },List.of());
        assertThat(captured.dependencies()).extracting(d -> d.revisionNo()).containsExactly("OLD","GROUP-REV");
        String original=captured.dependencies().getFirst().definitionSnapshot();
        old.setDefinitionSnapshot("{}");
        assertThat(captured.dependencies().getFirst().definitionSnapshot()).isEqualTo(original);
    }
    static FnbConfigRevision revision(ObjectMapper json,String revision,String kind,String number,String document) {
        var row=new FnbConfigRevision(); row.setEntityNo("E"); row.setRevisionNo(revision); row.setConfigKind(kind);
        row.setConfigNo(number); row.setRevision(1L); row.setContentSchema(1); row.setStatus("EFFECTIVE");
        row.setScopeStoreNos("[\"A\"]"); row.setDefinitionSnapshot(document);
        row.setContentHash(PublicationDocuments.hash(json,document)); return row;
    }

}
