package com.mansi.tomato_backend.tracking;

import com.mansi.tomato_backend.order.Order;
import com.mansi.tomato_backend.order.OrderStatus;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class EtaCalculatorTest {

    private final EtaCalculator calculator = new EtaCalculator();

    @Test
    void deliveredOrCancelled_returnsZero() {
        Order delivered = Order.builder().status(OrderStatus.DELIVERED).build();
        Order cancelled = Order.builder().status(OrderStatus.CANCELLED).build();

        assertThat(calculator.estimateEtaSeconds(delivered, 12.97, 77.59)).isZero();
        assertThat(calculator.estimateEtaSeconds(cancelled, 12.97, 77.59)).isZero();
    }

    @Test
    void readyOrder_includesPickupBuffer_andIsLongerThanPickedUp() {
        Order ready = Order.builder()
                .status(OrderStatus.READY)
                .restaurantLat(12.9716).restaurantLng(77.5946)
                .customerLat(12.9800).customerLng(77.6000)
                .build();

        Order pickedUp = Order.builder()
                .status(OrderStatus.PICKED_UP)
                .restaurantLat(12.9716).restaurantLng(77.5946)
                .customerLat(12.9800).customerLng(77.6000)
                .build();

        long readyEta = calculator.estimateEtaSeconds(ready, 12.9716, 77.5946);
        long pickedUpEta = calculator.estimateEtaSeconds(pickedUp, 12.9716, 77.5946);

        assertThat(readyEta).isGreaterThan(pickedUpEta);
        assertThat(pickedUpEta).isGreaterThanOrEqualTo(30);
    }
}