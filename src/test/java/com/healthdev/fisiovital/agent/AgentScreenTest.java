package com.healthdev.fisiovital.agent;

import com.healthdev.fisiovital.agent.dto.AgentAction;
import com.healthdev.fisiovital.agent.dto.ChatRequest;
import com.healthdev.fisiovital.model.Role;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/** Que pantalla se abre: la del modelo, la de las herramientas o la que se deduce del mensaje. */
class AgentScreenTest {

    private static ChatRequest voice(String message) {
        return new ChatRequest(null, message, "/patient/home", true);
    }

    private static AgentAction page(String page) {
        return new AgentAction(page, null, null, null);
    }

    @ParameterizedTest
    @ValueSource(strings = {"HOME", "PHYSIOTHERAPISTS", "APPOINTMENTS", "APPOINTMENT_HISTORY", "TREATMENT_PLANS",
            "NOTIFICATIONS", "ASSISTANT"})
    void everyPatientPageIsAccepted(String name) {
        assertThat(AgentService.screenOf(voice("hola"), Role.PATIENT, page(name.toLowerCase()), null).page())
                .isEqualTo(name);
    }

    @ParameterizedTest
    @ValueSource(strings = {"HOME", "AGENDA", "AVAILABILITY", "PATIENTS", "NOTIFICATIONS", "ASSISTANT"})
    void everyPhysiotherapistPageIsAccepted(String name) {
        assertThat(AgentService.screenOf(voice("hola"), Role.PHYSIOTHERAPIST, page(name), null).page()).isEqualTo(name);
    }

    @Test
    void modelPageWinsOverTheTools() {
        assertThat(AgentService.screenOf(voice("hola"), Role.PATIENT, page("TREATMENT_PLANS"), page("APPOINTMENTS"))
                .page()).isEqualTo("TREATMENT_PLANS");
    }

    @Test
    void aPageOfTheOtherRoleOrAProfileWithoutIdFallsBackToTheTools() {
        AgentAction hint = new AgentAction("PHYSIOTHERAPIST_PROFILE", 7L, "2026-12-03", null);

        assertThat(AgentService.screenOf(voice("hola"), Role.PATIENT, page("AGENDA"), hint)).isEqualTo(hint);
        assertThat(AgentService.screenOf(voice("hola"), Role.PATIENT, page("PHYSIOTHERAPIST_PROFILE"), hint))
                .isEqualTo(hint);
    }

    @Test
    void toolsCompleteTheSamePage() {
        AgentAction search = new AgentAction("PHYSIOTHERAPISTS", null, null, "DEPORTIVA");
        AgentAction day = new AgentAction("PHYSIOTHERAPIST_PROFILE", 7L, "2026-12-03", null);
        AgentAction other = new AgentAction("PHYSIOTHERAPIST_PROFILE", 8L, null, null);

        assertThat(AgentService.screenOf(voice("hola"), Role.PATIENT, page("PHYSIOTHERAPISTS"), search)).isEqualTo(search);
        assertThat(AgentService.screenOf(voice("hola"), Role.PATIENT,
                new AgentAction("PHYSIOTHERAPIST_PROFILE", 7L, null, null), day)).isEqualTo(day);
        assertThat(AgentService.screenOf(voice("hola"), Role.PATIENT, other, day)).isEqualTo(other);
    }

    @Test
    void withoutModelNorToolsTheMessageDecidesOnlyByVoice() {
        assertThat(AgentService.screenOf(voice("me duele la rodilla"), Role.PATIENT, null, null).page())
                .isEqualTo("PHYSIOTHERAPISTS");
        assertThat(AgentService.screenOf(new ChatRequest(null, "me duele la rodilla"), Role.PATIENT, null,
                page("PHYSIOTHERAPISTS"))).isNull();
    }

    @Test
    void specialtyIsReadInAnyCaseAndAnUnknownOneIsDropped() {
        assertThat(AgentService.validAction(new AgentAction("PHYSIOTHERAPISTS", null, null, " deportiva "), Role.PATIENT)
                .specialty()).isEqualTo("DEPORTIVA");
        assertThat(AgentService.validAction(new AgentAction("PHYSIOTHERAPISTS", null, null, "RODILLA"), Role.PATIENT)
                .specialty()).isNull();
    }

    @Test
    void sayingNoKeepsTheScreenEvenIfTheModelOrTheToolsOpenOne() {
        assertThat(AgentService.screenOf(voice("no quiero ver a los doctores"), Role.PATIENT, page("PHYSIOTHERAPISTS"),
                page("PHYSIOTHERAPISTS"))).isNull();
        assertThat(AgentService.contextOf(voice("no quiero ver a los doctores"), Role.PATIENT)).contains("# SIN CAMBIO DE PANTALLA");
        assertThat(AgentService.contextOf(voice("muéstrame mis citas"), Role.PATIENT)).doesNotContain("# SIN CAMBIO DE PANTALLA");
    }

    @Test
    void aSpecificPhysiotherapistWinsOverTheList() {
        AgentAction profile = new AgentAction("PHYSIOTHERAPIST_PROFILE", 1L, null, null);

        assertThat(AgentService.screenOf(voice("muéstrame a Mariana"), Role.PATIENT, page("PHYSIOTHERAPISTS"), profile))
                .isEqualTo(profile);
        assertThat(AgentService.screenOf(voice("mis citas"), Role.PATIENT, page("APPOINTMENTS"), profile).page())
                .isEqualTo("APPOINTMENTS");
    }

    @Test
    void theAgendaOpensOnItsDayAndPatientsOnTheRecord() {
        AgentAction day = new AgentAction("AGENDA", null, "2026-12-03", null);
        AgentAction record = new AgentAction("PATIENTS", null, null, null, "Carlos Mendoza");

        assertThat(AgentService.screenOf(voice("hola"), Role.PHYSIOTHERAPIST, page("AGENDA"), day)).isEqualTo(day);
        assertThat(AgentService.screenOf(voice("hola"), Role.PHYSIOTHERAPIST, page("PATIENTS"), record)).isEqualTo(record);
        assertThat(AgentService.screenOf(voice("hola"), Role.PHYSIOTHERAPIST, page("PATIENTS"), page("PATIENTS"))
                .patientName()).isNull();
    }

    @Test
    void theOpenRecordReachesTheModelDecoded() {
        assertThat(AgentService.contextOf(new ChatRequest(null, "sigue",
                "/physiotherapist/patients?patient=Sof%C3%ADa%20Huam%C3%A1n", true), Role.PATIENT)).contains("patient=Sofía Huamán");
        assertThat(AgentService.contextOf(new ChatRequest(null, "sigue", "/patient/home?x=%", true), Role.PATIENT))
                .contains("/patient/home");
    }

    @Test
    void aPhysiotherapistAskingForColleaguesStaysAndTheModelKnowsIt() {
        ChatRequest colleagues = voice("quiero ver a los doctores");

        assertThat(AgentService.screenOf(colleagues, Role.PHYSIOTHERAPIST, page("PATIENTS"), null)).isNull();
        assertThat(AgentService.contextOf(colleagues, Role.PHYSIOTHERAPIST)).contains("# PANTALLA NO DISPONIBLE");
        assertThat(AgentService.contextOf(colleagues, Role.PATIENT)).doesNotContain("# PANTALLA NO DISPONIBLE");
        assertThat(AgentService.screenOf(colleagues, Role.PATIENT, page("PHYSIOTHERAPISTS"), null).page())
                .isEqualTo("PHYSIOTHERAPISTS");
        assertThat(AgentService.screenOf(voice("muéstrame los pacientes de los doctores"), Role.PHYSIOTHERAPIST,
                page("PATIENTS"), null).page()).isEqualTo("PATIENTS");
    }

    @Test
    void aProfileNeverOpensOnLastYearsDate() {
        java.time.LocalDate next = java.time.LocalDate.now().plusDays(6);

        assertThat(AgentService.validAction(new AgentAction("PHYSIOTHERAPIST_PROFILE", 1L,
                next.minusYears(1).toString(), null), Role.PATIENT).date()).isEqualTo(next.toString());
        assertThat(AgentService.validAction(new AgentAction("PHYSIOTHERAPIST_PROFILE", 1L, "2026-02-31", null),
                Role.PATIENT).date()).isNull();
        assertThat(AgentService.validAction(new AgentAction("AGENDA", null, "2020-01-10", null),
                Role.PHYSIOTHERAPIST).date()).isEqualTo("2020-01-10");
    }
}
