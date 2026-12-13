package dev.rafatoba.health_tracker_aws.reminder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;

import dev.rafatoba.health_tracker_aws.common.ApiExceptionHandler;
import dev.rafatoba.health_tracker_aws.common.CurrentUser;
import dev.rafatoba.health_tracker_aws.common.InvalidRequestException;
import dev.rafatoba.health_tracker_aws.common.ListQuery;
import dev.rafatoba.health_tracker_aws.common.NotFoundException;
import dev.rafatoba.health_tracker_aws.common.PageResponse;
import dev.rafatoba.health_tracker_aws.common.ServiceUnavailableException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** Web layer test that starts neither Spring nor DynamoDB nor EventBridge Scheduler. */
class ReminderControllerTest {

    private static final Instant DUE_AT = Instant.parse("2026-12-15T09:00:00Z");
    private static final Reminder SAVED = new Reminder("r1", "Take the pill", DUE_AT, ReminderStatus.SCHEDULED, null, 1);

    private final ReminderService service = mock(ReminderService.class);
    private final CurrentUser currentUser = mock(CurrentUser.class);
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        when(currentUser.uid()).thenReturn("user-a");
        mockMvc = MockMvcBuilders.standaloneSetup(new ReminderController(service, currentUser))
                .setControllerAdvice(new ApiExceptionHandler())
                .build();
    }

    @Test
    void createReturns201WithLocationAndETagAndUsesTheCurrentUser() throws Exception {
        when(service.create(eq("user-a"), any(ReminderRequest.class))).thenReturn(SAVED);

        mockMvc.perform(post("/api/v1/reminders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"text\":\"Take the pill\",\"dueAt\":\"2026-12-15T09:00:00Z\"}"))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "reminders/r1"))
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(jsonPath("$.id").value("r1"))
                .andExpect(jsonPath("$.dueAt").value("2026-12-15T09:00:00Z"))
                .andExpect(jsonPath("$.status").value("SCHEDULED"))
                .andExpect(jsonPath("$.sentAt").isEmpty()); // null while SCHEDULED
    }

    @Test
    void createAcceptsADueAtWithAnyOffsetAsTheSameInstant() throws Exception {
        when(service.create(eq("user-a"), any(ReminderRequest.class))).thenReturn(SAVED);

        mockMvc.perform(post("/api/v1/reminders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"text\":\"Take the pill\",\"dueAt\":\"2026-12-15T10:00:00+01:00\"}"))
                .andExpect(status().isCreated());

        ArgumentCaptor<ReminderRequest> request = ArgumentCaptor.forClass(ReminderRequest.class);
        verify(service).create(eq("user-a"), request.capture());
        assertEquals(DUE_AT, request.getValue().dueAt());
    }

    @Test
    void createRejectsABlankText() throws Exception {
        mockMvc.perform(post("/api/v1/reminders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"text\":\"  \",\"dueAt\":\"2026-12-15T09:00:00Z\"}"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(service);
    }

    @Test
    void createRejectsATextLongerThan200Characters() throws Exception {
        String text = "x".repeat(201);
        mockMvc.perform(post("/api/v1/reminders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"text\":\"" + text + "\",\"dueAt\":\"2026-12-15T09:00:00Z\"}"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(service);
    }

    @Test
    void createRejectsAMissingDueAt() throws Exception {
        mockMvc.perform(post("/api/v1/reminders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"text\":\"Take the pill\"}"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(service);
    }

    @Test
    void createReturns400AsProblemDetailsWhenDueAtIsTooSoon() throws Exception {
        when(service.create(eq("user-a"), any(ReminderRequest.class)))
                .thenThrow(new InvalidRequestException("dueAt must be at least 1 minute in the future"));

        mockMvc.perform(post("/api/v1/reminders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"text\":\"Take the pill\",\"dueAt\":\"2026-12-10T09:00:30Z\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Invalid request"));
    }

    @Test
    void createReturns503AsProblemDetailsWhenTheReminderCannotBeScheduled() throws Exception {
        when(service.create(eq("user-a"), any(ReminderRequest.class)))
                .thenThrow(new ServiceUnavailableException("Try again later", new RuntimeException("down")));

        mockMvc.perform(post("/api/v1/reminders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"text\":\"Take the pill\",\"dueAt\":\"2026-12-15T09:00:00Z\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.title").value("Service unavailable"));
    }

    @Test
    void getReturnsTheVersionAsETag() throws Exception {
        when(service.get("user-a", "r1")).thenReturn(SAVED);

        mockMvc.perform(get("/api/v1/reminders/r1"))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(jsonPath("$.text").value("Take the pill"));
    }

    @Test
    void getShowsWhenASentReminderWasSent() throws Exception {
        Reminder sent = new Reminder(
                "r1", "Take the pill", DUE_AT, ReminderStatus.SENT, Instant.parse("2026-12-15T09:00:05Z"), 2);
        when(service.get("user-a", "r1")).thenReturn(sent);

        mockMvc.perform(get("/api/v1/reminders/r1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SENT"))
                .andExpect(jsonPath("$.sentAt").value("2026-12-15T09:00:05Z"));
    }

    @Test
    void getReturns404AsProblemDetailsWhenMissing() throws Exception {
        when(service.get("user-a", "missing")).thenThrow(new NotFoundException("Not found"));

        mockMvc.perform(get("/api/v1/reminders/missing"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.title").value("Resource not found"));
    }

    @Test
    void listPassesFiltersAndReturnsTheNextCursor() throws Exception {
        Instant from = Instant.parse("2026-12-01T00:00:00Z");
        when(service.list("user-a", new ListQuery(from, null, 10, null)))
                .thenReturn(new PageResponse<>(List.of(SAVED), "next"));

        mockMvc.perform(get("/api/v1/reminders").param("from", "2026-12-01T00:00:00Z").param("limit", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value("r1"))
                .andExpect(jsonPath("$.nextCursor").value("next"));
    }

    @Test
    void deleteReturns204() throws Exception {
        mockMvc.perform(delete("/api/v1/reminders/r1"))
                .andExpect(status().isNoContent());

        verify(service).delete("user-a", "r1");
    }

    @Test
    void deleteReturns404WhenMissing() throws Exception {
        doThrow(new NotFoundException("Not found")).when(service).delete("user-a", "missing");

        mockMvc.perform(delete("/api/v1/reminders/missing"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.title").value("Resource not found"));
    }
}
