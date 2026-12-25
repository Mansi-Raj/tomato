package com.mansi.tomato_backend.order;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;
import java.util.UUID;

public interface IdempotencyRecordRepository extends JpaRepository<IdempotencyRecord, UUID> {
    Optional<IdempotencyRecord> findByCustomerIdAndIdempotencyKey(UUID customerId, String idempotencyKey);
}