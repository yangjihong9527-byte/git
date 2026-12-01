package com.yunchi.rc;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yunchi.rc.common.api.Result;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.json.JsonTest;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;

@JsonTest
class JacksonSettingsTest {

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void serializesDateAsShanghaiIsoString() throws Exception {
        DatePayload value = new DatePayload(
                Date.from(Instant.parse("2026-11-30T00:00:00Z")));

        assertThat(objectMapper.writeValueAsString(value))
                .isEqualTo("{\"value\":\"2026-11-30T08:00:00.000+08:00\"}");
    }

    @Test
    void keepsUnifiedResultFiveFieldsAndShanghaiTimestamp() throws Exception {
        Result<String> result = Result.success("ok", "trace-1",
                Clock.fixed(Instant.parse("2026-11-30T00:00:00Z"), ZoneOffset.UTC));
        JsonNode json = objectMapper.readTree(objectMapper.writeValueAsString(result));

        assertThat(json.size()).isEqualTo(5);
        assertThat(json.has("code")).isTrue();
        assertThat(json.has("msg")).isTrue();
        assertThat(json.has("data")).isTrue();
        assertThat(json.has("traceId")).isTrue();
        assertThat(json.has("timestamp")).isTrue();
        assertThat(json.get("timestamp").asText()).isEqualTo("2026-11-30 08:00:00");
    }

    private record DatePayload(Date value) {}
}
