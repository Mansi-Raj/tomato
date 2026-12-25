package com.mansi.tomato_backend.rider;

import jakarta.persistence.*;
import lombok.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "riders")
@Getter @Setter
@NoArgsConstructor @AllArgsConstructor @Builder
public class Rider {

    @Id
    @Column(name = "user_id")
    private UUID userId;

    @Column(nullable = false)
    private int capacity;

    @Column(name = "active_orders", nullable = false)
    private int activeOrders;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @PrePersist
    @PreUpdate
    void touch() {
        updatedAt = Instant.now();
    }
}