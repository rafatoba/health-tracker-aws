package dev.rafatoba.health_tracker_aws.weight;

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
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The uid always comes from {@link CurrentUser}, never from the URL or the body.
 *
 * <p>Optimistic locking with standard HTTP headers: {@code GET}, {@code POST} and {@code PUT} return the
 * version of the measurement as {@code ETag}, and {@code PUT} must send it back as {@code If-Match}. Without
 * it the answer is 428; if someone changed the measurement in between, 412.
 */
@RestController
@RequestMapping("/api/v1/weights")
class WeightController {

    private final WeightService service;
    private final CurrentUser currentUser;

    WeightController(WeightService service, CurrentUser currentUser) {
        this.service = service;
        this.currentUser = currentUser;
    }

    @GetMapping
    PageResponse<WeightResponse> list(
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to,
            @RequestParam(defaultValue = "" + ListQuery.DEFAULT_LIMIT) int limit,
            @RequestParam(required = false) String cursor) {
        ListQuery query = new ListQuery(from, to, limit, cursor);
        PageResponse<Weight> page = service.list(currentUser.uid(), query);
        return new PageResponse<>(page.items().stream().map(WeightResponse::from).toList(), page.nextCursor());
    }

    @GetMapping("/{id}")
    ResponseEntity<WeightResponse> get(@PathVariable String id) {
        Weight weight = service.get(currentUser.uid(), id);
        return ResponseEntity.ok().eTag(ETags.of(weight.version())).body(WeightResponse.from(weight));
    }

    @PostMapping
    ResponseEntity<WeightResponse> create(@Valid @RequestBody WeightRequest body) {
        Weight weight = service.create(currentUser.uid(), body);
        WeightResponse created = WeightResponse.from(weight);
        // Relative to the request URL (".../dev/api/v1/weights"), so the client keeps the API Gateway host and
        // stage. Spring behind Lambda sees neither, and an absolute URL built here would point to a fake host.
        URI location = URI.create("weights/" + created.id());
        return ResponseEntity.created(location).eTag(ETags.of(weight.version())).body(created);
    }

    @PutMapping("/{id}")
    ResponseEntity<WeightResponse> update(
            @PathVariable String id,
            @RequestHeader(name = "If-Match", required = false) String ifMatch,
            @Valid @RequestBody WeightRequest body) {
        long expectedVersion = ETags.expectedVersion(ifMatch);
        Weight weight = service.update(currentUser.uid(), id, expectedVersion, body);
        return ResponseEntity.ok().eTag(ETags.of(weight.version())).body(WeightResponse.from(weight));
    }

    @DeleteMapping("/{id}")
    ResponseEntity<Void> delete(@PathVariable String id) {
        service.delete(currentUser.uid(), id);
        return ResponseEntity.noContent().build();
    }
}
