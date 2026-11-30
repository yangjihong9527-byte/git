package com.yunchi.rc;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yunchi.rc.common.api.Result;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ResultTest {

    private final Clock clock = Clock.fixed(
            Instant.parse("2026-11-30T04:34:56Z"),
            ZoneId.of("Asia/Shanghai"));

    @Test
    void successContainsContractFieldsAndShanghaiTimestamp() throws Exception {
        Result<Map<String, String>> result = Result.success(
                Map.of("id", "car-1"), "trace-123", clock);

        assertEquals(200, result.code());
        assertEquals("success", result.msg());
        assertEquals(Map.of("id", "car-1"), result.data());
        assertEquals("trace-123", result.traceId());
        assertEquals("2026-11-30 12:34:56", result.timestamp());

        JsonNode json = new ObjectMapper().readTree(new ObjectMapper().writeValueAsString(result));
        Set<String> fields = StreamSupport.stream(
                        ((Iterable<String>) () -> json.fieldNames()).spliterator(), false)
                .collect(Collectors.toCollection(HashSet::new));
        assertEquals(Set.of("code", "msg", "data", "traceId", "timestamp"), fields);
    }

    @Test
    void failureKeepsGivenCodeMessageAndTraceId() {
        Result<Void> result = Result.failure(40900, "状态冲突", "trace-456", clock);

        assertEquals(40900, result.code());
        assertEquals("状态冲突", result.msg());
        assertEquals("trace-456", result.traceId());
        assertEquals("2026-11-30 12:34:56", result.timestamp());
    }
}
