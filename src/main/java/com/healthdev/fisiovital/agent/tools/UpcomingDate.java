package com.healthdev.fisiovital.agent.tools;

import java.time.LocalDate;

/**
 * El modelo a veces pone el anio anterior cuando el usuario no lo dice ("el 5 de diciembre" -> 2025-12-05). Una fecha
 * de hace mas de medio anio pasa a la siguiente vez que cae ese dia; una pasada reciente ("ayer") no cambia. Solo se
 * usa donde la fecha tiene que ser futura.
 */
public final class UpcomingDate {

    private static final int MAX_MONTHS_AGO = 6;

    private UpcomingDate() {
    }

    public static LocalDate parse(String date) {
        return of(LocalDate.parse(date.strip()), LocalDate.now());
    }

    static LocalDate of(LocalDate date, LocalDate today) {
        LocalDate oldest = today.minusMonths(MAX_MONTHS_AGO);
        if (!date.isBefore(oldest)) {
            return date;
        }
        LocalDate sameYear = date.withYear(oldest.getYear());
        return sameYear.isBefore(oldest) ? date.withYear(oldest.getYear() + 1) : sameYear;
    }
}
