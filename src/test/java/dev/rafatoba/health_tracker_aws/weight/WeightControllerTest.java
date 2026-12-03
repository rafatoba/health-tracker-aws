package dev.rafatoba.health_tracker_aws.weight;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;

import dev.rafatoba.health_tracker_aws.common.ApiExceptionHandler;
import dev.rafatoba.health_tracker_aws.common.CurrentUser;
import dev.rafatoba.health_tracker_aws.common.ListQuery;
import dev.rafatoba.health_tracker_aws.common.NotFoundException;
import dev.rafatoba.health_tracker_aws.common.PageResponse;
import dev.rafatoba.health_tracker_aws.common.PreconditionFailedException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** Web layer test that starts neither Spring nor DynamoDB. */
class WeightControllerTest {

    private static final Instant MEASURED_AT = Instant.parse("2026-12-01T07:30:00Z");
    private static final String VALID_BODY = "{\"measuredAt\":\"2026-12-01T07:30:00Z\",\"weightKg\":82.0}";

    private final WeightService service = mock(WeightService.class);
    private final CurrentUser currentUser = mock(CurrentUser.class);
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        when(currentUser.uid()).thenReturn("user-a");
        mockMvc = MockMvcBuilders.standaloneSetup(new WeightController(service, currentUser))
                .setControllerAdvice(new ApiExceptionHandler())
                .build();
    }

    @Test
    void createReturns201WithLocationAndUsesTheCurrentUser() throws Exception {
        when(service.create(eq("user-a"), any(WeightRequest.class)))
                .thenReturn(new Weight("w1", MEASURED_AT, 82.4, null, 1));

        mockMvc.perform(post("/api/v1/weights")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"measuredAt\":\"2026-12-01T07:30:00Z\",\"weightKg\":82.4}"))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "weights/w1"))
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(jsonPath("$.id").value("w1"));

        verify(service).create(eq("user-a"), any(WeightRequest.class));
    }

    @Test
    void createRejectsAWeightOutOfRange() throws Exception {
        mockMvc.perform(post("/api/v1/weights")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"measuredAt\":\"2026-12-01T07:30:00Z\",\"weightKg\":5}"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(service);
    }

    @Test
    void listPassesFiltersAndReturnsTheNextCursor() throws Exception {
        Instant from = Instant.parse("2026-11-01T00:00:00Z");
        when(service.list("user-a", new ListQuery(from, null, 10, null)))
                .thenReturn(new PageResponse<>(List.of(new Weight("w1", MEASURED_AT, 82.4, null, 1)), "next"));

        mockMvc.perform(get("/api/v1/weights").param("from", "2026-11-01T00:00:00Z").param("limit", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value("w1"))
                .andExpect(jsonPath("$.nextCursor").value("next"));
    }

    @Test
    void listRejectsAnInvertedDateRange() throws Exception {
        mockMvc.perform(get("/api/v1/weights")
                        .param("from", "2026-12-02T00:00:00Z").param("to", "2026-12-01T00:00:00Z"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Invalid request"));

        verifyNoInteractions(service);
    }

    @Test
    void getReturnsTheVersionAsETag() throws Exception {
        when(service.get("user-a", "w1")).thenReturn(new Weight("w1", MEASURED_AT, 82.4, null, 3));

        mockMvc.perform(get("/api/v1/weights/w1"))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"3\""));
    }

    @Test
    void updateSendsTheIfMatchVersionAndReturnsTheNewETag() throws Exception {
        when(service.update(eq("user-a"), eq("w1"), eq(3L), any(WeightRequest.class)))
                .thenReturn(new Weight("w1", MEASURED_AT, 82.0, null, 4));

        mockMvc.perform(put("/api/v1/weights/w1")
                        .header("If-Match", "\"3\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_BODY))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"4\""));
    }

    @Test
    void updateWithoutIfMatchReturns428() throws Exception {
        mockMvc.perform(put("/api/v1/weights/w1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_BODY))
                .andExpect(status().isPreconditionRequired())
                .andExpect(jsonPath("$.title").value("If-Match required"));

        verifyNoInteractions(service);
    }

    @Test
    void updateOfAModifiedWeightReturns412() throws Exception {
        when(service.update(eq("user-a"), eq("w1"), eq(3L), any(WeightRequest.class)))
                .thenThrow(new PreconditionFailedException("Modified"));

        mockMvc.perform(put("/api/v1/weights/w1")
                        .header("If-Match", "\"3\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_BODY))
                .andExpect(status().isPreconditionFailed())
                .andExpect(jsonPath("$.title").value("The item was modified"));
    }

    @Test
    void getReturns404AsProblemDetailsWhenMissing() throws Exception {
        when(service.get("user-a", "missing")).thenThrow(new NotFoundException("Not found"));

        mockMvc.perform(get("/api/v1/weights/missing"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.title").value("Resource not found"));
    }

    @Test
    void deleteReturns204() throws Exception {
        mockMvc.perform(delete("/api/v1/weights/w1"))
                .andExpect(status().isNoContent());

        verify(service).delete("user-a", "w1");
    }
}
