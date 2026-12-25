package com.nwpu.taobay.user.area;

import com.nwpu.taobay.user.area.AreaDirectory.Area;
import java.util.List;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/mall4cloud_user/area")
public class AreaController {
    private final AreaDirectory directory;

    public AreaController(AreaDirectory directory) {
        this.directory = directory;
    }

    @GetMapping("/list")
    public List<Area> list(@RequestParam MultiValueMap<String, String> params) {
        if (!params.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "No parameters expected");
        }
        return directory.current().areas();
    }

    @GetMapping("/list_by_pid")
    public List<Area> listByPid(@RequestParam MultiValueMap<String, String> params) {
        List<String> values = params.get("pid");
        if (params.size() != 1 || values == null || values.size() != 1
                || !values.get(0).matches("0|[1-9][0-9]{5}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Expected one pid (0 or a six-digit area ID)");
        }
        String pid = values.get(0);
        var snapshot = directory.current();
        if (snapshot.unsupported().contains(pid)) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "暂不支持");
        }
        return snapshot.children().getOrDefault(pid, List.of());
    }

    @ExceptionHandler(ResponseStatusException.class)
    ProblemDetail invalidRequest(ResponseStatusException failure) {
        var problem = ProblemDetail.forStatusAndDetail(failure.getStatusCode(), failure.getReason());
        if (failure.getStatusCode().equals(HttpStatus.UNPROCESSABLE_ENTITY)) {
            problem.setProperty("code", "AREA_UNSUPPORTED");
        }
        return problem;
    }

    @ExceptionHandler(DataAccessException.class)
    ProblemDetail unavailable() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, "地区数据暂时不可用");
    }
}
