package com.example.service;

import java.util.Optional;

import com.example.model.Reservation;
import com.example.util.JpaUtil;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityTransaction;
import jakarta.persistence.OptimisticLockException;

public class ReservationServiceImpl implements ReservationService {

    @Override
    public Reservation creerReservation(Reservation reservation) {
        EntityManager em = JpaUtil.getFactory().createEntityManager();
        EntityTransaction tx = em.getTransaction();
        try {
            tx.begin();
            em.persist(reservation);
            tx.commit();
            return reservation;
        } catch (RuntimeException ex) {
            if (tx.isActive()) {
                tx.rollback();
            }
            throw ex;
        } finally {
            em.close();
        }
    }

    /**
     * Merges a detached entity. If its version is older than the stored one,
     * Hibernate raises an OptimisticLockException at flush time.
     */
    @Override
    public Reservation modifierReservation(Reservation reservation) {
        EntityManager em = JpaUtil.getFactory().createEntityManager();
        EntityTransaction tx = em.getTransaction();
        try {
            tx.begin();
            Reservation merged = em.merge(reservation);
            tx.commit();
            return merged;
        } catch (OptimisticLockException ex) {
            if (tx.isActive()) {
                tx.rollback();
            }
            throw ex;
        } catch (RuntimeException ex) {
            if (tx.isActive()) {
                tx.rollback();
            }
            throw ex;
        } finally {
            em.close();
        }
    }

    @Override
    public Optional<Reservation> trouverParId(Long id) {
        EntityManager em = JpaUtil.getFactory().createEntityManager();
        try {
            return Optional.ofNullable(em.find(Reservation.class, id));
        } finally {
            em.close();
        }
    }
}
