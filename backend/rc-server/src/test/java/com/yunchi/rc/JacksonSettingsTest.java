package com.yunchi.rc;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yunchi.rc.common.api.Result;
import com.yunchi.rc.config.JacksonConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.json.JsonTest;
import org.springframework.context.annotation.Import;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;

@JsonTest
@Import(JacksonConfig.class)
class JacksonSettingsTest {

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void serializesDateAsShanghaiContractString() throws Exception {
        DatePayload value = new DatePayload(
                Date.from(Instant.parse("2026-11-30T00:00:00Z")));

        assertThat(objectMapper.writeValueAsString(value))
                .isEqualTo("{\"value\":\"2026-11-30 08:00:00\"}");
    }

    @Test
    void serializesAndDeserializesLocalDateTimeAsContractString() throws Exception {
        LocalDateTime value = LocalDateTime.of(2026, 10, 23, 18, 0);
        String json = objectMapper.writeValueAsString(new LocalDateTimePayload(value));

        assertThat(json).isEqualTo("{\"value\":\"2026-10-23 18:00:00\"}");
        assertThat(objectMapper.readValue(json, LocalDateTimePayload.class).value())
                .isEqualTo(value);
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

    private record LocalDateTimePayload(LocalDateTime value) {}
}
