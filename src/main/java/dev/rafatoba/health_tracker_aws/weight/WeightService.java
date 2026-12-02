package dev.rafatoba.health_tracker_aws.weight;

import java.time.Instant;

import dev.rafatoba.health_tracker_aws.common.NotFoundException;
import dev.rafatoba.health_tracker_aws.common.PageResponse;

import org.springframework.stereotype.Service;

@Service
class WeightService {

    private final WeightRepository repository;

    WeightService(WeightRepository repository) {
        this.repository = repository;
    }

    PageResponse<Weight> list(String uid, Instant from, Instant to, int limit, String cursor) {
        return repository.list(uid, from, to, limit, cursor);
    }

    Weight get(String uid, String id) {
        return repository.find(uid, id)
                .orElseThrow(() -> new NotFoundException("Weight measurement not found: " + id));
    }

    Weight create(String uid, WeightRequest request) {
        String id = repository.create(uid, toWeight(null, request));
        return toWeight(id, request);
    }

    Weight update(String uid, String id, WeightRequest request) {
        repository.update(uid, id, toWeight(id, request));
        return toWeight(id, request);
    }

    void delete(String uid, String id) {
        repository.delete(uid, id);
    }

    private static Weight toWeight(String id, WeightRequest request) {
        return new Weight(id, request.measuredAt(), request.weightKg(), request.note());
    }
}
