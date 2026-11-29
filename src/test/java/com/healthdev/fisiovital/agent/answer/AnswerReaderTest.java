package com.healthdev.fisiovital.agent.answer;

import com.healthdev.fisiovital.agent.dto.AgentAnswer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.i18n.LocaleContextHolder;

import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

class AnswerReaderTest {

    @BeforeEach
    void spanish() {
        LocaleContextHolder.setLocale(Locale.forLanguageTag("es-419"));
    }

    @AfterEach
    void resetLocale() {
        LocaleContextHolder.resetLocaleContext();
    }

    /** El mismo texto, escrito por el modelo de todas estas formas, se muestra igual. */
    @ParameterizedTest
    @ValueSource(strings = {
            "{\"reply\": \"Elige un horario.\", \"choices\": [], \"action\": null}",
            "```json\n{\"reply\": \"Elige un horario.\"}\n```",
            "{\"reply\": \"Elige un horario.\", \"choices\": [],}",
            "{'reply': 'Elige un horario.'}",
            "{reply: \"Elige un horario.\"}",
            "{\"reply\": \"Elige un horario.\"} {\"reply\": \"Otra\"}",
            "{\"answer\": {\"reply\": \"Elige un horario.\"}}",
            "{\"reply\": \"{\\\"reply\\\": \\\"Elige un horario.\\\"}\"}",
            "\"{\\\"reply\\\": \\\"Elige un horario.\\\"}\"",
            "{\"reply\": \"Elige un horario.\", \"choices\": [\"jue",
            "{\"reply\": \"Elige un horario.",
            "Elige un horario.\n{\"action\": {\"page\": \"APPOINTMENTS\"}}",
            "Elige un horario.\naction: {\"page\": \"APPOINTMENTS\"}",
            "reply: Elige un horario.",
            "Elige un horario.<ctrl46>",
            "<|start|>Elige un horario.<end_of_turn>",
            "<think>Debo usar myAgenda</think>Elige un horario.",
            "Elige un horario.\n\n[opciones: jue 03/12 · 10:00 | Otro]",
            "print(default_api.searchPhysiotherapists(specialty=\"DEPORTIVA\"))\nElige un horario.",
            "Voy a usar physiotherapistFreeSlots. Elige un horario.",
            "Elige un horario (slotId: 45).",
            "Elige un horario (id 45).",
            "Elige un horario. Estás en /patient/physiotherapists/7",
            "Elige un horario. eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxIn0.abc-123",
            "Elige un horario. CiQB0e2Kb1234567890abcdefghijklmnopqrstuvwxyz+/=="})
    void showsOnlyTheAnswer(String source) {
        assertThat(AnswerReader.read(source).reply()).isEqualTo("Elige un horario.");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "{}", "{\"reply\": null}", "{\"reply\": \"\"}", "{\"choices\": []}", "```json\n```",
            "{\"action\": {\"page\": \"PHYSIOTHERAPISTS\"}}", "{\"action\": {\"page\": \"PHYSIO", "<ctrl42>",
            "searchPhysiotherapists(specialty='DEPORTIVA')", "{\"name\": \"myAgenda\", \"args\": {\"date\": \"\"}}",
            "[\"jue 03/12\", \"vie 04/12\"]"})
    void neverFallsBackToTheRawText(String source) {
        assertThat(AnswerReader.read(source).reply()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Te encontré dos horarios el jueves 03/12: 10:00 y 11:00 a. m.",
            "1. Jorge Paredes (9 años de experiencia)\n2. Mariana Rojas (8 años)",
            "¡Listo, Carlos! Tu sesión quedó para el sáb 05/12 · 11:00. ¿Quieres algo más?",
            "En FisioVital cada sesión dura 60 minutos; puedes cancelar sin penalidad hasta 24 horas antes.",
            "Tu nota dice \"mejor movilidad\" y sigue 3/8 sesiones.",
            "\"Mejor movilidad\" es lo último que anotó tu fisioterapeuta.",
            "You can cancel up to 24 hours before your session."})
    void normalAnswersAreNotChanged(String reply) {
        assertThat(AnswerReader.read(reply).reply()).isEqualTo(reply);
    }

    @Test
    void unescapedQuotesAndLineBreaksKeepTheWholeAnswer() {
        assertThat(AnswerReader.read("{\"reply\": \"Tu nota dice \"mejor\" hoy.\", \"choices\": []}").reply())
                .isEqualTo("Tu nota dice \"mejor\" hoy.");
        assertThat(AnswerReader.read("{\"reply\": \"Hola.\nElige uno.\"}").reply()).isEqualTo("Hola.\nElige uno.");
    }

    @Test
    void keepsTheScreenAndTheOptions() {
        AgentAnswer onlyScreen = AnswerReader.read("{\"action\": {\"page\": \"PHYSIOTHERAPIST_PROFILE\", "
                + "\"physiotherapistId\": \"7\"}, \"choices\": [\"Sí\", \"myAgenda\"]}");
        AgentAnswer copiedLine = AnswerReader.read("{\"reply\": \"Elige.\\n\\n[opciones: Uno | Dos]\"}");

        assertThat(onlyScreen.action().physiotherapistId()).isEqualTo(7L);
        assertThat(onlyScreen.choices()).containsExactly("Sí");
        assertThat(copiedLine.reply()).isEqualTo("Elige.");
        assertThat(copiedLine.choices()).containsExactly("Uno", "Dos");
    }

    @Test
    void specialtyCodesAreSaidWithTheirName() {
        assertThat(AnswerReader.read("Jorge es de COLUMNA_POSTURA y Ana, DEPORTIVA.").reply())
                .isEqualTo("Jorge es de columna y postura y Ana, deportiva.");
        LocaleContextHolder.setLocale(Locale.US);
        assertThat(AnswerReader.read("Jorge: COLUMNA_POSTURA.").reply()).isEqualTo("Jorge: spine and posture.");
    }
}
