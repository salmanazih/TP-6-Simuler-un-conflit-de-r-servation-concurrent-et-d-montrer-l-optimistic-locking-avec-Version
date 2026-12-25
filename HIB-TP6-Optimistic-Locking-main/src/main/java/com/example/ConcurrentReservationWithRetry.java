package com.example;

import java.time.LocalDateTime;

import com.example.model.Reservation;
import com.example.service.ReservationService;
import com.example.service.ReservationServiceImpl;
import com.example.util.JpaUtil;

/**
 * Same scenario as the conflict demo, but the losing transaction goes through
 * the retry handler: the change is reloaded and eventually applied.
 */
public final class ConcurrentReservationWithRetry {

    public static void main(String[] args) {
        try {
            ReservationService service = new ReservationServiceImpl();
            ReservationRetryHandler retryHandler = new ReservationRetryHandler(service);

            Reservation created = service.creerReservation(new Reservation(
                    "Salle A",
                    LocalDateTime.now().plusDays(2),
                    LocalDateTime.now().plusDays(2).plusHours(2)));
            System.out.println("=== Reservation created: " + created);

            Reservation tx1 = service.trouverParId(created.getId()).orElseThrow();
            Reservation tx2 = service.trouverParId(created.getId()).orElseThrow();

            System.out.println();
            System.out.println("=== Transaction 1 updates to 'Salle B' ===");
            tx1.setSalle("Salle B");
            service.modifierReservation(tx1);
            System.out.println("  success");

            System.out.println();
            System.out.println("=== Transaction 2 wants 'Salle C', with retry ===");
            // tx2 is now stale, but the retry reloads before writing
            try {
                Reservation result = retryHandler.modifierAvecRetry(tx2.getId(),
                        r -> r.setSalle("Salle C"));
                System.out.println("  applied after retry, new version = " + result.getVersion());
            } catch (Exception ex) {
                System.out.println("  failed after retries: " + ex.getMessage());
            }

            System.out.println();
            Reservation finalState = service.trouverParId(created.getId()).orElseThrow();
            System.out.println("=== Final state: " + finalState);
        } finally {
            JpaUtil.shutdown();
        }
    }

    private ConcurrentReservationWithRetry() {
    }
}
