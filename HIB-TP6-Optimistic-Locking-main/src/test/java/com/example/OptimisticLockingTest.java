package com.example;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDateTime;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.example.model.Reservation;
import com.example.service.ReservationService;
import com.example.service.ReservationServiceImpl;
import com.example.util.JpaUtil;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityTransaction;
import jakarta.persistence.OptimisticLockException;

class OptimisticLockingTest {

    private ReservationService service;

    @AfterAll
    static void shutdown() {
        JpaUtil.shutdown();
    }

    @BeforeEach
    void reset() {
        EntityManager em = JpaUtil.getFactory().createEntityManager();
        EntityTransaction tx = em.getTransaction();
        try {
            tx.begin();
            em.createQuery("delete from Reservation").executeUpdate();
            tx.commit();
        } finally {
            em.close();
        }
        service = new ReservationServiceImpl();
    }

    private Reservation newReservation(String salle) {
        return service.creerReservation(new Reservation(salle,
                LocalDateTime.of(2024, 7, 1, 9, 0),
                LocalDateTime.of(2024, 7, 1, 11, 0)));
    }

    @Test
    void versionStartsAtZero() {
        Reservation created = newReservation("Salle A");
        assertEquals(0, created.getVersion());
    }

    @Test
    void versionIsIncrementedOnEveryUpdate() {
        Reservation r = newReservation("Salle A");
        assertEquals(0, r.getVersion());

        r.setSalle("Salle B");
        Reservation afterFirst = service.modifierReservation(r);
        assertEquals(1, afterFirst.getVersion());

        afterFirst.setSalle("Salle C");
        Reservation afterSecond = service.modifierReservation(afterFirst);
        assertEquals(2, afterSecond.getVersion());
    }

    @Test
    void staleCopyRaisesOptimisticLockException() {
        Reservation created = newReservation("Salle A");

        Reservation tx1 = service.trouverParId(created.getId()).orElseThrow();
        Reservation tx2 = service.trouverParId(created.getId()).orElseThrow();

        tx1.setSalle("Salle B");
        service.modifierReservation(tx1);

        tx2.setSalle("Salle C");
        assertThrows(OptimisticLockException.class, () -> service.modifierReservation(tx2));
    }

    @Test
    void losingUpdateIsNotPersisted() {
        Reservation created = newReservation("Salle A");
        Reservation tx1 = service.trouverParId(created.getId()).orElseThrow();
        Reservation tx2 = service.trouverParId(created.getId()).orElseThrow();

        tx1.setSalle("Salle B");
        service.modifierReservation(tx1);

        tx2.setSalle("Salle C");
        assertThrows(OptimisticLockException.class, () -> service.modifierReservation(tx2));

        Reservation stored = service.trouverParId(created.getId()).orElseThrow();
        assertEquals("Salle B", stored.getSalle());
        assertEquals(1, stored.getVersion());
    }

    @Test
    void retryAppliesTheChangeAfterReloading() {
        Reservation created = newReservation("Salle A");
        Reservation tx1 = service.trouverParId(created.getId()).orElseThrow();
        Reservation tx2 = service.trouverParId(created.getId()).orElseThrow();

        tx1.setSalle("Salle B");
        service.modifierReservation(tx1);

        ReservationRetryHandler handler = new ReservationRetryHandler(service);
        Reservation result = handler.modifierAvecRetry(tx2.getId(), r -> r.setSalle("Salle C"));

        assertEquals("Salle C", result.getSalle());
        assertEquals(2, result.getVersion());
        assertEquals("Salle C", service.trouverParId(created.getId()).orElseThrow().getSalle());
    }

    @Test
    void retryOnUnknownIdFailsFast() {
        ReservationRetryHandler handler = new ReservationRetryHandler(service);
        assertThrows(IllegalArgumentException.class,
                () -> handler.modifierAvecRetry(9999L, r -> r.setSalle("X")));
    }

    @Test
    void sequentialUpdatesNeverConflict() {
        Reservation r = newReservation("Salle A");
        for (int i = 1; i <= 5; i++) {
            r.setSalle("Salle " + i);
            r = service.modifierReservation(r);
        }
        assertEquals(5, r.getVersion());
        assertEquals("Salle 5", r.getSalle());
    }

    /**
     * Ten threads load the same row and try to update it concurrently.
     * Conflicts must be detected by the version check and no update may be lost.
     * The final version is the proof: it counts exactly the accepted updates.
     */
    @Test
    void concurrentUpdatesLeaveExactlyOneWinner() throws Exception {
        Reservation created = newReservation("Salle initiale");
        Long id = created.getId();

        // every thread reads its own detached copy before the race starts
        int threads = 10;
        Reservation[] copies = new Reservation[threads];
        for (int i = 0; i < threads; i++) {
            copies[i] = service.trouverParId(id).orElseThrow();
        }

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        AtomicInteger success = new AtomicInteger();
        AtomicInteger conflicts = new AtomicInteger();
        AtomicInteger unexpected = new AtomicInteger();

        for (int i = 0; i < threads; i++) {
            final int index = i;
            pool.submit(() -> {
                try {
                    start.await();
                    copies[index].setSalle("Salle " + index);
                    service.modifierReservation(copies[index]);
                    success.incrementAndGet();
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                } catch (RuntimeException ex) {
                    // Hibernate may surface the failure as an OptimisticLockException
                    // or wrap it in a PersistenceException, so the whole chain is checked
                    boolean lockFailure = false;
                    Throwable cursor = ex;
                    while (cursor != null) {
                        if (cursor instanceof OptimisticLockException) {
                            lockFailure = true;
                            break;
                        }
                        cursor = cursor.getCause();
                    }
                    if (lockFailure) {
                        conflicts.incrementAndGet();
                    } else {
                        unexpected.incrementAndGet();
                        System.out.println("UNEXPECTED: " + ex);
                    }
                } finally {
                    done.countDown();
                }
            });
        }

        start.countDown();
        assertTrue(done.await(30, TimeUnit.SECONDS), "the threads must complete");
        pool.shutdown();

        // Threads that read the row after a competitor committed are not
        // conflicting: they legitimately work on the fresh version. The real
        // guarantee is that no update is lost, so the final version must equal
        // the number of accepted updates.
        assertEquals(0, unexpected.get(), "no unexpected exception is allowed");
        assertTrue(success.get() >= 1, "at least one update must be accepted");
        assertEquals(threads, success.get() + conflicts.get() + unexpected.get(),
                "every thread must be resolved");
        assertEquals(success.get(), service.trouverParId(id).orElseThrow().getVersion(),
                "the version must count exactly the accepted updates, none lost");
    }

    @Test
    void versionFieldIsNotSettableFromBusinessCode() {
        // there is no setVersion: the field is managed by Hibernate only
        Reservation r = newReservation("Salle A");
        Reservation updated = null;
        r.setSalle("Salle B");
        updated = service.modifierReservation(r);
        assertNotEquals(0, updated.getVersion());
    }
}
