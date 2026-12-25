package com.example;

import java.time.LocalDateTime;

import com.example.model.Reservation;
import com.example.service.ReservationService;
import com.example.service.ReservationServiceImpl;
import com.example.util.JpaUtil;

import jakarta.persistence.OptimisticLockException;

/**
 * Demonstrates the conflict: two detached copies of the same row, the first
 * update wins, the second one is rejected because its version is stale.
 */
public final class ConcurrentReservationSimulator {

    public static void main(String[] args) {
        try {
            ReservationService service = new ReservationServiceImpl();

            Reservation created = service.creerReservation(new Reservation(
                    "Salle A",
                    LocalDateTime.now().plusDays(1),
                    LocalDateTime.now().plusDays(1).plusHours(2)));
            System.out.println("=== Reservation created: " + created);

            // Two users load the same row independently
            Reservation tx1 = service.trouverParId(created.getId()).orElseThrow();
            Reservation tx2 = service.trouverParId(created.getId()).orElseThrow();
            System.out.println("  tx1 loaded with version = " + tx1.getVersion());
            System.out.println("  tx2 loaded with version = " + tx2.getVersion());

            System.out.println();
            System.out.println("=== Transaction 1 updates to 'Salle B' ===");
            tx1.setSalle("Salle B");
            Reservation afterTx1 = service.modifierReservation(tx1);
            System.out.println("  success, new version = " + afterTx1.getVersion());

            System.out.println();
            System.out.println("=== Transaction 2 updates to 'Salle C' with the stale version ===");
            tx2.setSalle("Salle C");
            try {
                service.modifierReservation(tx2);
                System.out.println("  UNEXPECTED: the stale update was accepted");
            } catch (OptimisticLockException ex) {
                System.out.println("  conflict detected: " + ex.getClass().getSimpleName());
                System.out.println("  message: " + ex.getMessage());
            }

            System.out.println();
            Reservation finalState = service.trouverParId(created.getId()).orElseThrow();
            System.out.println("=== Final state: " + finalState);
            System.out.println("  the change of transaction 2 was NOT applied (expected)");
        } finally {
            JpaUtil.shutdown();
        }
    }

    private ConcurrentReservationSimulator() {
    }
}
