package dev.rafatoba.health_tracker_aws.weight;

import dev.rafatoba.health_tracker_aws.common.ListQuery;
import dev.rafatoba.health_tracker_aws.common.NotFoundException;
import dev.rafatoba.health_tracker_aws.common.PageResponse;

import org.springframework.stereotype.Service;

@Service
class WeightService {

    private final WeightRepository repository;

    WeightService(WeightRepository repository) {
        this.repository = repository;
    }

    PageResponse<Weight> list(String uid, ListQuery query) {
        return repository.list(uid, query);
    }

    Weight get(String uid, String id) {
        return repository.find(uid, id)
                .orElseThrow(() -> new NotFoundException("Weight measurement not found: " + id));
    }

    /** Returns the measurement as stored, not as received. */
    Weight create(String uid, WeightRequest request) {
        return repository.create(uid, toWeight(null, request, 0));
    }

    /** Optimistic locking: only if the measurement is still at {@code expectedVersion}. Returns it as stored. */
    Weight update(String uid, String id, long expectedVersion, WeightRequest request) {
        return repository.update(uid, id, toWeight(id, request, expectedVersion), expectedVersion);
    }

    void delete(String uid, String id) {
        repository.delete(uid, id);
    }

    private static Weight toWeight(String id, WeightRequest request, long version) {
        return new Weight(id, request.measuredAt(), request.weightKg(), request.note(), version);
    }
}
