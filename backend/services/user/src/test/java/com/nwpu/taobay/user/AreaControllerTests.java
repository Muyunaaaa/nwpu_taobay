package com.nwpu.taobay.user;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nwpu.taobay.user.area.AreaDirectory.Area;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class AreaControllerTests {
    private static final String BASE = "/mall4cloud_user/area/";
    private static final ObjectMapper mapper = new ObjectMapper();
    @Autowired MockMvc http;

    @Test
    void seedHasUniqueSortedCodesAndCompletePaths() throws Exception {
        var areas = query("list");
        assertThat(areas).hasSize(3447).extracting(Area::id).isSorted().doesNotHaveDuplicates();
        var parents = areas.stream().map(Area::pid).collect(java.util.stream.Collectors.toSet());
        for (Area area : areas) {
            assertThat(area.name()).isNotBlank();
            assertThat(area.id()).matches("[1-9][0-9]{5}");
            String expected = area.id().endsWith("0000") ? "0" : area.id().endsWith("00")
                    ? area.id().substring(0, 2) + "0000" : area.id().substring(0, 4) + "00";
            assertThat(area.pid()).isEqualTo(expected);
            if (area.supported() && area.id().endsWith("00")) assertThat(parents).contains(area.id());
        }
    }

    @Test
    void bothListsReflectMergedDistrictsAndRenamedZhongshanStreets() throws Exception {
        var all = query("list");
        assertThat(all).extracting(Area::id).doesNotContain("320611", "350402", "370634", "442015");
        for (Area area : List.of(
                new Area("320613", "320600", "崇川区", true, null),
                new Area("350404", "350400", "三元区", true, null),
                new Area("370614", "370600", "蓬莱区", true, null),
                new Area("442006", "442000", "小榄镇", true, null),
                new Area("442017", "442000", "民众街道", true, null),
                new Area("442025", "442000", "南朗街道", true, null))) {
            assertThat(all).contains(area);
            assertThat(query("list_by_pid?pid=" + area.pid()))
                    .containsExactlyElementsOf(all.stream().filter(a -> area.pid().equals(a.pid())).toList());
        }
    }

    @Test
    void bothListsKeepCanonicalZonesWithoutTheirAliases() throws Exception {
        var all = query("list");
        assertThat(all).extracting(Area::id).doesNotContain(
                "130390", "131090", "220192", "320590", "320591", "320890", "321090", "340190", "340191",
                "341390", "370190", "370690", "370890", "371091", "410190", "410191", "411690");
        var canonical = List.of(
                new Area("130371", "130300", "秦皇岛市经济技术开发区", true, null),
                new Area("131071", "131000", "廊坊经济技术开发区", true, null),
                new Area("220171", "220100", "长春经济技术开发区", true, null),
                new Area("220174", "220100", "长春汽车经济技术开发区", true, null),
                new Area("320505", "320500", "虎丘区", true, null),
                new Area("320571", "320500", "苏州工业园区", true, null),
                new Area("320871", "320800", "淮安经济技术开发区", true, null),
                new Area("321071", "321000", "扬州经济技术开发区", true, null),
                new Area("340171", "340100", "合肥高新技术产业开发区", true, null),
                new Area("340172", "340100", "合肥经济技术开发区", true, null),
                new Area("340173", "340100", "合肥新站高新技术产业开发区", true, null),
                new Area("341372", "341300", "宿州经济技术开发区", true, null),
                new Area("370171", "370100", "济南高新技术产业开发区", true, null),
                new Area("370671", "370600", "烟台高新技术产业开发区", true, null),
                new Area("370672", "370600", "烟台经济技术开发区", true, null),
                new Area("370871", "370800", "济宁高新技术产业开发区", true, null),
                new Area("371072", "371000", "威海经济技术开发区", true, null),
                new Area("410171", "410100", "郑州经济技术开发区", true, null),
                new Area("410172", "410100", "郑州高新技术产业开发区", true, null),
                new Area("411671", "411600", "周口临港开发区", true, null));
        assertThat(all).containsAll(canonical);
        for (String pid : canonical.stream().map(Area::pid).distinct().toList()) {
            assertThat(query("list_by_pid?pid=" + pid))
                    .containsExactlyElementsOf(all.stream().filter(a -> pid.equals(a.pid())).toList());
        }
    }

    @Test
    void jiayuguanHasExactlyThreeTownsAndTwoSubdistricts() throws Exception {
        var expected = List.of(
                new Area("620293", "620200", "新城镇", true, null),
                new Area("620294", "620200", "峪泉镇", true, null),
                new Area("620295", "620200", "文殊镇", true, null),
                new Area("620296", "620200", "雄关街道", true, null),
                new Area("620297", "620200", "钢城街道", true, null));
        assertThat(query("list_by_pid?pid=620200")).containsExactlyElementsOf(expected);
        assertThat(query("list")).filteredOn(a -> a.pid().equals("620200")).containsExactlyElementsOf(expected);
    }

    @Test
    void cenlingAndCaohuAppearUnderTheirRespectiveXinjiangParents() throws Exception {
        var all = query("list");
        for (Area area : List.of(
                new Area("653132", "653100", "岑岭县", true, null),
                new Area("659013", "659000", "草湖市", true, null))) {
            assertThat(all).containsOnlyOnce(area);
            assertThat(query("list_by_pid?pid=" + area.pid())).containsOnlyOnce(area);
            assertThat(query("list_by_pid?pid=" + area.id())).isEmpty();
        }
    }

    @Test
    void taiwanIsVisibleWithAMessageButNeverOffersAnAddressPath() throws Exception {
        var taiwan = new Area("710000", "0", "台湾省", false, "暂不支持");
        assertThat(query("list_by_pid?pid=0")).filteredOn(a -> !a.supported()).containsExactly(taiwan);
        assertThat(query("list")).filteredOn(a -> a.id().startsWith("71")).containsExactly(taiwan);
        http.perform(get(BASE + "list_by_pid?pid=710000")).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("AREA_UNSUPPORTED"))
                .andExpect(jsonPath("$.detail").value("暂不支持"));
        for (String oldCity : List.of("710200", "711100", "711400")) {
            assertThat(query("list_by_pid?pid=" + oldCity)).isEmpty();
        }
    }

    @Test
    void returnsOnlyDirectChildrenIncludingMunicipalities() throws Exception {
        assertThat(query("list_by_pid?pid=0")).hasSize(34).contains(new Area("610000", "0", "陕西省", true, null));
        assertThat(query("list_by_pid?pid=610000")).contains(new Area("610100", "610000", "西安市", true, null))
                .allMatch(area -> area.pid().equals("610000"));
        assertThat(query("list_by_pid?pid=610100")).contains(new Area("610116", "610100", "长安区", true, null));
        assertThat(query("list_by_pid?pid=110000")).containsExactly(new Area("110100", "110000", "北京市", true, null));
        assertThat(query("list_by_pid?pid=610116")).isEmpty();
        assertThat(query("list_by_pid?pid=999999")).isEmpty();
    }

    @Test
    void rejectsMissingMalformedDuplicateAndUnexpectedParameters() throws Exception {
        for (String suffix : List.of("", "?pid=", "?pid=-1", "?pid=00", "?pid=6101", "?pid=6100000",
                "?pid=abcdef", "?pid=0&pid=0", "?pid=0&extra=1", "?parentId=0")) {
            http.perform(get(BASE + "list_by_pid" + suffix)).andExpect(status().isBadRequest());
        }
        http.perform(get(BASE + "list?pid=0")).andExpect(status().isBadRequest());
    }

    private List<Area> query(String path) throws Exception {
        var response = http.perform(get(BASE + path)).andExpect(status().isOk()).andReturn().getResponse();
        return List.of(mapper.readValue(response.getContentAsByteArray(), Area[].class));
    }
}
