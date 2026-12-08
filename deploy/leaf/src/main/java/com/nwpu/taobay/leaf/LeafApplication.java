package com.nwpu.taobay.leaf;

import com.sankuai.inf.leaf.common.Status;
import com.sankuai.inf.leaf.segment.SegmentIDGenImpl;
import com.sankuai.inf.leaf.segment.dao.impl.IDAllocDaoImpl;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@SpringBootApplication
public class LeafApplication {
    public static void main(String[] args) {
        SpringApplication.run(LeafApplication.class, args);
    }

    @Bean
    SegmentIDGenImpl segmentGenerator(DataSource dataSource,
            @Value("${leaf.member-key}") String memberKey) {
        var generator = new SegmentIDGenImpl();
        generator.setDao(new IDAllocDaoImpl(dataSource));
        if (!generator.init() || !generator.getCache().containsKey(memberKey)) {
            throw new IllegalStateException("Leaf member segment is missing; initialize the Leaf database first");
        }
        return generator;
    }

    @RestController
    static class SegmentEndpoint {
        private final SegmentIDGenImpl generator;

        SegmentEndpoint(SegmentIDGenImpl generator) { this.generator = generator; }

        @GetMapping(value = "/api/segment/get/{key}", produces = "text/plain")
        String next(@PathVariable String key) {
            var result = generator.get(key);
            if (result.getStatus() != Status.SUCCESS || result.getId() <= 0) {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Leaf segment unavailable");
            }
            return Long.toString(result.getId());
        }
    }
}
