package com.mansi.tomato_backend.order;

import com.mansi.tomato_backend.common.exception.DomainException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.HttpStatus;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OrderStateMachineTest {

    private final OrderStateMachine stateMachine = new OrderStateMachine();

    @ParameterizedTest
    @CsvSource({
            "PLACED, ACCEPTED",
            "PLACED, CANCELLED",
            "ACCEPTED, READY",
            "ACCEPTED, CANCELLED",
            "READY, PICKED_UP",
            "READY, CANCELLED",
            "PICKED_UP, DELIVERED"
    })
    void legalTransitions_succeed(OrderStatus current, OrderStatus next) {
        assertThatCode(() -> stateMachine.validateTransition(current, next))
                .doesNotThrowAnyException();
    }

    @ParameterizedTest
    @CsvSource({
            "PLACED, READY",
            "PLACED, DELIVERED",
            "ACCEPTED, PICKED_UP",
            "PICKED_UP, CANCELLED",
            "DELIVERED, CANCELLED",
            "CANCELLED, ACCEPTED",
            "READY, ACCEPTED"
    })
    void illegalTransitions_throwConflict(OrderStatus current, OrderStatus next) {
        assertThatThrownBy(() -> stateMachine.validateTransition(current, next))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> {
                    DomainException de = (DomainException) ex;
                    assert de.getStatus() == HttpStatus.CONFLICT;
                    assert "INVALID_TRANSITION".equals(de.getCode());
                });
    }
}