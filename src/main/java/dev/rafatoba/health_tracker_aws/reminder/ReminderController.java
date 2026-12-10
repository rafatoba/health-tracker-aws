package dev.rafatoba.health_tracker_aws.reminder;

import java.net.URI;
import java.time.Instant;

import dev.rafatoba.health_tracker_aws.common.CurrentUser;
import dev.rafatoba.health_tracker_aws.common.ETags;
import dev.rafatoba.health_tracker_aws.common.ListQuery;
import dev.rafatoba.health_tracker_aws.common.PageResponse;

import jakarta.validation.Valid;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The uid always comes from {@link CurrentUser}, never from the URL or the body. {@code GET} and {@code POST}
 * return the version of the reminder as {@code ETag}, as for weights. There is no {@code PUT} yet.
 */
@RestController
@RequestMapping("/api/v1/reminders")
class ReminderController {

    private final ReminderService service;
    private final CurrentUser currentUser;

    ReminderController(ReminderService service, CurrentUser currentUser) {
        this.service = service;
        this.currentUser = currentUser;
    }

    /** Soonest first; {@code from} and {@code to} filter on {@code dueAt}. */
    @GetMapping
    PageResponse<ReminderResponse> list(
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to,
            @RequestParam(defaultValue = "" + ListQuery.DEFAULT_LIMIT) int limit,
            @RequestParam(required = false) String cursor) {
        ListQuery query = new ListQuery(from, to, limit, cursor);
        PageResponse<Reminder> page = service.list(currentUser.uid(), query);
        return new PageResponse<>(page.items().stream().map(ReminderResponse::from).toList(), page.nextCursor());
    }

    @GetMapping("/{id}")
    ResponseEntity<ReminderResponse> get(@PathVariable String id) {
        Reminder reminder = service.get(currentUser.uid(), id);
        return ResponseEntity.ok().eTag(ETags.of(reminder.version())).body(ReminderResponse.from(reminder));
    }

    @PostMapping
    ResponseEntity<ReminderResponse> create(@Valid @RequestBody ReminderRequest body) {
        Reminder reminder = service.create(currentUser.uid(), body);
        ReminderResponse created = ReminderResponse.from(reminder);
        // Relative to the request URL, so the client keeps the API Gateway host and stage (see WeightController)
        URI location = URI.create("reminders/" + created.id());
        return ResponseEntity.created(location).eTag(ETags.of(reminder.version())).body(created);
    }

    @DeleteMapping("/{id}")
    ResponseEntity<Void> delete(@PathVariable String id) {
        service.delete(currentUser.uid(), id);
        return ResponseEntity.noContent().build();
    }
}
