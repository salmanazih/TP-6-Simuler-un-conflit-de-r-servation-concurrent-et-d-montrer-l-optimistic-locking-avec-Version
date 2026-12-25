package com.example;

import java.util.function.Consumer;

import com.example.model.Reservation;
import com.example.service.ReservationService;

import jakarta.persistence.OptimisticLockException;

/**
 * Retry strategy for optimistic lock conflicts. On conflict the entity is
 * reloaded to get the fresh version, the intended change is re-applied, and the
 * update is attempted again.
 */
public class ReservationRetryHandler {

    private static final int MAX_RETRIES = 3;

    private final ReservationService service;

    public ReservationRetryHandler(ReservationService service) {
        this.service = service;
    }

    /**
     * Applies the given change to the reservation id, retrying on conflict.
     *
     * @param id      the reservation to modify
     * @param change  the mutation to re-apply after each reload
     * @return the updated reservation
     */
    public Reservation modifierAvecRetry(Long id, Consumer<Reservation> change) {
        int tentative = 0;
        while (tentative < MAX_RETRIES) {
            tentative++;
            Reservation current = service.trouverParId(id)
                    .orElseThrow(() -> new IllegalArgumentException("Reservation " + id + " introuvable"));
            change.accept(current);
            try {
                return service.modifierReservation(current);
            } catch (OptimisticLockException ex) {
                System.out.println("  conflit detecte, tentative " + tentative + "/" + MAX_RETRIES);
            }
        }
        throw new OptimisticLockException("Echec apres " + MAX_RETRIES + " tentatives");
    }
}
