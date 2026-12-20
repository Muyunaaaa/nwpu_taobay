package com.nwpu.taobay.user.area;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/mall4cloud_user/area")
public class AreaController {
    public record Area(String id, String pid, String name) {}

    private final List<Area> areas;
    private final Map<String, List<Area>> children;

    public AreaController(ObjectMapper mapper) throws IOException {
        try (var input = new ClassPathResource("areas/areas.json").getInputStream()) {
            areas = List.of(mapper.readValue(input, Area[].class));
        }
        children = areas.stream().collect(Collectors.groupingBy(Area::pid, Collectors.toUnmodifiableList()));
    }

    @GetMapping("/list")
    public List<Area> list(@RequestParam MultiValueMap<String, String> params) {
        if (!params.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "No parameters expected");
        }
        return areas;
    }

    @GetMapping("/list_by_pid")
    public List<Area> listByPid(@RequestParam MultiValueMap<String, String> params) {
        List<String> values = params.get("pid");
        if (params.size() != 1 || values == null || values.size() != 1
                || !values.get(0).matches("0|[1-9][0-9]{5}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Expected one pid (0 or a six-digit area ID)");
        }
        return children.getOrDefault(values.get(0), List.of());
    }
}
