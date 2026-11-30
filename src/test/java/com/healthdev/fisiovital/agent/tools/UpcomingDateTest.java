package com.healthdev.fisiovital.agent.tools;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

/** El anio equivocado del modelo se corrige sin mover las fechas pasadas recientes. */
class UpcomingDateTest {

    @ParameterizedTest
    @CsvSource({
            "2025-12-05, 2026-11-29, 2026-12-05", // el caso visto con Gemini
            "2025-11-30, 2026-11-29, 2026-11-30",
            "2024-12-05, 2026-11-29, 2026-12-05",
            "2026-01-02, 2026-12-29, 2027-01-02", // "el 2 de enero" dicho en diciembre
            "2026-12-05, 2026-11-29, 2026-12-05",
            "2026-11-28, 2026-11-29, 2026-11-28", // "ayer" sigue siendo ayer
            "2025-12-28, 2026-01-03, 2025-12-28",
            "2026-05-29, 2026-11-29, 2026-05-29",
            "2027-12-05, 2026-11-29, 2027-12-05"})
    void usesTheNextOccurrenceOnlyForOldDates(LocalDate date, LocalDate today, LocalDate expected) {
        assertThat(UpcomingDate.of(date, today)).isEqualTo(expected);
    }
}
