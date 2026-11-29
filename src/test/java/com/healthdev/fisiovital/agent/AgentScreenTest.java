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
}
