package com.healthdev.fisiovital.agent.screen;

import com.healthdev.fisiovital.agent.dto.AgentAction;
import com.healthdev.fisiovital.model.Role;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class ScreenIntentTest {

    @ParameterizedTest
    @CsvSource({
            "Me duele la rodilla,PHYSIOTHERAPISTS",
            "tengo una molestia en el hombro,PHYSIOTHERAPISTS",
            "my knee hurts,PHYSIOTHERAPISTS",
            "quiero ver a los doctores,PHYSIOTHERAPISTS",
            "muéstrame mis citas,APPOINTMENTS",
            "enséñame mi historial de citas,APPOINTMENT_HISTORY",
            "abre mis planes de tratamiento,TREATMENT_PLANS",
            "quiero ver mis avisos,NOTIFICATIONS",
            "llévame al inicio,HOME",
            "abre el chat,ASSISTANT",
            "show me my appointments,APPOINTMENTS"})
    void patient(String message, String page) {
        assertThat(ScreenIntent.of(message, Role.PATIENT).page()).isEqualTo(page);
    }

    @ParameterizedTest
    @CsvSource({
            "muéstrame mi agenda de hoy,AGENDA",
            "quiero ver mis citas,AGENDA",
            "abre mis horarios,AVAILABILITY",
            "quiero ver a mis pacientes,PATIENTS",
            "enséñame la historia de Rosa,PATIENTS",
            "abre las notificaciones,NOTIFICATIONS",
            "ir a mi panel,HOME"})
    void physiotherapist(String message, String page) {
        assertThat(ScreenIntent.of(message, Role.PHYSIOTHERAPIST).page()).isEqualTo(page);
    }

    @Test
    void spinePainFiltersTheSearch() {
        AgentAction action = ScreenIntent.of("Me duele la espalda baja", Role.PATIENT);

        assertThat(action.specialty()).isEqualTo("COLUMNA_POSTURA");
        assertThat(ScreenIntent.of("Me duele la rodilla", Role.PATIENT).specialty()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"Hola", "Sí, confirmar", "8 sesiones", "¿Cuál es la política de cancelación?",
            "ya no me duele la rodilla", "no quiero ver mis citas", "universidad"})
    void staysOnTheSameScreen(String message) {
        assertThat(ScreenIntent.of(message, Role.PATIENT)).isNull();
    }

    @Test
    void painIsNotASearchForAPhysiotherapist() {
        assertThat(ScreenIntent.of("a mi paciente le duele la rodilla", Role.PHYSIOTHERAPIST)).isNull();
    }
}
