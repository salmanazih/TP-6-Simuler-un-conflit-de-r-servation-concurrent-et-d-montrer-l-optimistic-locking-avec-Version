package com.example.service;

import java.util.Optional;

import com.example.model.Reservation;

public interface ReservationService {

    Reservation creerReservation(Reservation reservation);

    Reservation modifierReservation(Reservation reservation);

    Optional<Reservation> trouverParId(Long id);
}
