package com.mansi.tomato_backend.tracking;

import com.mansi.tomato_backend.common.exception.DomainException;
import com.mansi.tomato_backend.order.Order;
import com.mansi.tomato_backend.order.OrderRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.UUID;

@RestController
@RequestMapping("/api/orders")
@RequiredArgsConstructor
public class TrackingController {

    private final OrderRepository orderRepository;
    private final TrackingService trackingService;

    @GetMapping(value = "/{id}/track", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter trackOrder(@PathVariable UUID id) {
        Order order = orderRepository.findById(id)
                .orElseThrow(() -> new DomainException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "Order not found"));
        return trackingService.subscribe(order);
    }
}