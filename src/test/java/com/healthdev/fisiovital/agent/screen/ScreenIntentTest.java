package com.healthdev.fisiovital.agent.screen;

import com.healthdev.fisiovital.agent.dto.AgentAction;
import com.healthdev.fisiovital.model.Role;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Map;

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
            "ya no me duele la rodilla", "no quiero ver mis citas", "universidad", "abre el panel de administrador"})
    void staysOnTheSameScreen(String message) {
        assertThat(ScreenIntent.of(message, Role.PATIENT)).isNull();
    }

    @Test
    void painIsNotASearchForAPhysiotherapist() {
        assertThat(ScreenIntent.of("a mi paciente le duele la rodilla", Role.PHYSIOTHERAPIST)).isNull();
    }

    @ParameterizedTest
    @CsvSource({
            "no quiero ver a los doctores,true",
            "no me abras nada,true",
            "no quiero que me muestres mis citas,true",
            "don't open my appointments,true",
            "no quiero ver a Jorge muéstrame a Mariana,false",
            "no quiero ver a Jorge mejor a Mariana,false",
            "no quiero cancelar mi cita,false",
            "no puedo ver mis citas,false",
            "quiero ver a los doctores,false"})
    void rejectsOnlyWhenNothingElseIsAsked(String message, boolean rejected) {
        assertThat(ScreenIntent.rejects(message)).isEqualTo(rejected);
    }

    @Test
    void findsThePhysiotherapistSaidByName() {
        Map<Long, String> names = Map.of(1L, "Mariana Rojas", 2L, "Lucía Vargas", 3L, "Lucía Fernández");

        assertThat(ScreenIntent.named("mejor muéstrame a Mariana", names)).isEqualTo(1L);
        assertThat(ScreenIntent.named("quiero ver a lucia vargas", names)).isEqualTo(2L);
        assertThat(ScreenIntent.named("muéstrame a Lucía", names)).isNull();
        assertThat(ScreenIntent.named("no quiero ver a Mariana", names)).isNull();
        assertThat(ScreenIntent.named("me atendió Mariana", names)).isNull();
        assertThat(ScreenIntent.named("quiero ver a los doctores", names)).isNull();
    }
}
