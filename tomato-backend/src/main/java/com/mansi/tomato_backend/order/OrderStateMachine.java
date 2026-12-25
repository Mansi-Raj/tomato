package com.mansi.tomato_backend.order;

import com.mansi.tomato_backend.common.exception.DomainException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Set;

@Component
public class OrderStateMachine {

    private static final Map<OrderStatus, Set<OrderStatus>> ALLOWED_TRANSITIONS = Map.of(
            OrderStatus.PLACED,    Set.of(OrderStatus.ACCEPTED, OrderStatus.CANCELLED),
            OrderStatus.ACCEPTED,  Set.of(OrderStatus.READY, OrderStatus.CANCELLED),
            OrderStatus.READY,     Set.of(OrderStatus.PICKED_UP, OrderStatus.CANCELLED),
            OrderStatus.PICKED_UP, Set.of(OrderStatus.DELIVERED),
            OrderStatus.DELIVERED, Set.of(),
            OrderStatus.CANCELLED, Set.of()
    );

    public void validateTransition(OrderStatus current, OrderStatus next) {
        if (!ALLOWED_TRANSITIONS.getOrDefault(current, Set.of()).contains(next)) {
            throw new DomainException(
                    HttpStatus.CONFLICT,
                    "INVALID_TRANSITION",
                    "Cannot transition order from " + current + " to " + next
            );
        }
    }
}