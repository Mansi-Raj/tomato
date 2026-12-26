package com.mansi.tomato_backend.tracking;

import com.mansi.tomato_backend.order.Order;
import com.mansi.tomato_backend.order.OrderStatus;
import org.springframework.stereotype.Component;

@Component
public class EtaCalculator {

    private static final double EARTH_RADIUS_KM = 6371.0;
    private static final double URBAN_SPEED_KMH = 25.0;
    private static final long PICKUP_BUFFER_SECONDS = 120; // 2 min handover at restaurant

    public long estimateEtaSeconds(Order order, double riderLat, double riderLng) {
        if (order.getStatus() == OrderStatus.DELIVERED || order.getStatus() == OrderStatus.CANCELLED) {
            return 0;
        }

        double totalKm;
        long buffer = 0;

        if (order.getStatus() == OrderStatus.PICKED_UP) {
            // Rider already has the food -> straight to customer
            totalKm = haversineKm(riderLat, riderLng, order.getCustomerLat(), order.getCustomerLng());
        } else {
            // Rider -> Restaurant -> Customer
            double toRestaurant = haversineKm(riderLat, riderLng, order.getRestaurantLat(), order.getRestaurantLng());
            double restaurantToCustomer = haversineKm(
                    order.getRestaurantLat(), order.getRestaurantLng(),
                    order.getCustomerLat(), order.getCustomerLng()
            );
            totalKm = toRestaurant + restaurantToCustomer;
            buffer = PICKUP_BUFFER_SECONDS;
        }

        long travelSeconds = Math.round((totalKm / URBAN_SPEED_KMH) * 3600.0);
        return Math.max(30, travelSeconds + buffer);
    }

    private double haversineKm(double lat1, double lng1, double lat2, double lng2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLng = Math.toRadians(lng2 - lng1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        double c = 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
        return EARTH_RADIUS_KM * c;
    }
}