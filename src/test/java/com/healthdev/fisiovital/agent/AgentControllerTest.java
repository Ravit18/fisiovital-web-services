package com.healthdev.fisiovital.agent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.healthdev.fisiovital.IntegrationTestBase;
import com.healthdev.fisiovital.model.Role;
import com.healthdev.fisiovital.security.UserPrincipal;
import com.healthdev.fisiovital.agent.dto.AgentAnswer;
import com.healthdev.fisiovital.agent.tools.FisioVitalAgentTools;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * US17-US20 - Asistente con IA. Gemini se simula con un ChatModel de Mockito para que los escenarios sean
 * deterministas; las herramientas (tool calling) se prueban contra la base de datos real con un paciente
 * autenticado.
 */
class AgentControllerTest extends IntegrationTestBase {

    private static final String UNAVAILABLE = "El asistente no está disponible";

    @MockitoBean
    private ChatModel chatModel;

    @Autowired
    private FisioVitalAgentTools tools;

    @Autowired
    private org.springframework.jdbc.core.JdbcTemplate jdbc;

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
        LocaleContextHolder.resetLocaleContext();
    }

    // ---------- US17 - Consultar dudas al asistente ----------

    @Test
    void audioTranscription_returnsTranscriptForTheMessageDraft() throws Exception {
        rawModelReplies("Quiero reservar una sesión esta semana");
        MockMultipartFile audio = new MockMultipartFile("audio", "voice.webm", "audio/webm",
                new byte[]{1, 2, 3});

        mockMvc.perform(multipart("/api/v1/assistant/transcriptions")
                        .file(audio)
                        .header("Authorization", "Bearer " + newPatientToken())
                        .header("Accept-Language", "es-419"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.transcript").value("Quiero reservar una sesión esta semana"));

        assertThat(lastPrompt().getInstructions()).anyMatch(message ->
                message.getMessageType() == MessageType.USER && message.getText().contains("Transcribe"));
    }

    @Test
    void audioTranscription_emptyFile_returnsBadRequest() throws Exception {
        MockMultipartFile audio = new MockMultipartFile("audio", "voice.webm", "audio/webm", new byte[0]);

        mockMvc.perform(multipart("/api/v1/assistant/transcriptions")
                        .file(audio)
                        .header("Authorization", "Bearer " + newPatientToken())
                        .header("Accept-Language", "es-419"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("No se recibió audio para transcribir"));

        verify(chatModel, never()).call(any(Prompt.class));
    }

    @Test
    void us17_success_answersCancellationPolicyUsingFisioVitalRules() throws Exception {
        modelReplies("Puedes cancelar sin penalidad hasta 24 horas antes de tu sesión.");

        ask(newPatientToken(), null, "¿Cuál es la política de cancelación?")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value("AI"))
                .andExpect(jsonPath("$.reply").value("Puedes cancelar sin penalidad hasta 24 horas antes de tu sesión."))
                .andExpect(jsonPath("$.conversationId").isNumber());

        String system = lastPrompt().getInstructions().stream()
                .filter(m -> m.getMessageType() == MessageType.SYSTEM)
                .map(Message::getText).findFirst().orElseThrow();
        assertThat(system).contains("sin penalidad hasta 24 horas antes");
    }

    @Test
    void us17_error_aiServiceDown_returns503() throws Exception {
        when(chatModel.call(any(Prompt.class))).thenThrow(new RuntimeException("Gemini caido"));

        ask(newPatientToken(), null, "¿Cuál es la política de cancelación?")
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.message").value(UNAVAILABLE));
    }

    @Test
    void us17_alternative_medicationQuestion_noMedicalAdvice() throws Exception {
        ask(newPatientToken(), null, "¿Qué medicamento tomo?")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value("SAFETY"))
                .andExpect(jsonPath("$.reply").value(
                        "No doy indicaciones médicas ni recomiendo medicamentos. Consulta con tu médico o con tu "
                                + "fisioterapeuta en tu próxima sesión."));
        verify(chatModel, never()).call(any(Prompt.class));
    }

    // ---------- US18 - Recibir recomendacion de especialista ----------

    @Test
    void us18_success_suggestsThreeSpinePhysiosByExperience() throws Exception {
        for (int years = 1; years <= 4; years++) {
            signUpPhysio("Columna " + uniq(), "col." + uniq() + "@correo.com", uniq(), "COLUMNA_POSTURA", years);
        }
        actAsPatient();

        List<FisioVitalAgentTools.PhysioOption> suggested = tools.searchPhysiotherapists("COLUMNA_POSTURA");

        assertThat(suggested).hasSize(3);
        assertThat(suggested).allMatch(p -> p.specialty().equals("COLUMNA_POSTURA"));
        assertThat(suggested).extracting(FisioVitalAgentTools.PhysioOption::yearsOfExperience)
                .isSortedAccordingTo((a, b) -> Integer.compare(b, a));
    }

    @Test
    void us18_error_vagueComplaint_asksWhereAndSinceWhen() throws Exception {
        ask(newPatientToken(), null, "Me duele")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value("SAFETY"))
                .andExpect(jsonPath("$.reply").value("¿En qué parte del cuerpo te duele y desde cuándo?"));
        verify(chatModel, never()).call(any(Prompt.class));
    }

    @Test
    void us18_alternative_chestPain_recommendsEmergency() throws Exception {
        ask(newPatientToken(), null, "Tengo dolor en el pecho y falta de aire")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value("SAFETY"))
                .andExpect(jsonPath("$.reply").value(org.hamcrest.Matchers.containsString("emergencia")));
        verify(chatModel, never()).call(any(Prompt.class));
    }

    // ---------- US19 - Reservar sesion mediante el asistente ----------

    @Test
    void us19_success_booksConfirmedSlotOfActivePlan() throws Exception {
        Fixture f = patientWithPlanAndSlots(4);
        actAs(f.patient());

        FisioVitalAgentTools.PlanOption plan = tools.myActivePlans().get(0);
        FisioVitalAgentTools.SlotsResult slots = tools.freeSlotsOnDate(plan.planId(), todayPlusDays(4));
        FisioVitalAgentTools.ActionResult booked = tools.bookSession(plan.planId(), slots.slots().get(0).slotId());

        assertThat(slots.requestedDateHasSlots()).isTrue();
        assertThat(booked.success()).isTrue();
        assertThat(booked.session().start()).isEqualTo(slots.slots().get(0).start());
    }

    @Test
    void us19_error_dayWithoutSlots_proposesNextAvailable() throws Exception {
        Fixture f = patientWithPlanAndSlots(5);
        actAs(f.patient());

        FisioVitalAgentTools.SlotsResult result = tools.freeSlotsOnDate(f.planId(), todayPlusDays(4));

        assertThat(result.requestedDateHasSlots()).isFalse();
        assertThat(result.slots()).isNotEmpty();
        assertThat(result.slots().get(0).start()).startsWith(todayPlusDays(5));
    }

    @Test
    void us19_error_weekAlreadyFull_doesNotOfferSlotsOfThatWeek() throws Exception {
        Fixture f = patientWithPlanAndSlots(4); // plan de 2 sesiones por semana
        bookSession(f.patientToken(), f.planId(), f.slotIds().get(0));
        bookSession(f.patientToken(), f.planId(), f.slotIds().get(1));
        actAs(f.patient());

        FisioVitalAgentTools.SlotsResult result = tools.freeSlotsOnDate(f.planId(), todayPlusDays(4));

        assertThat(result.requestedDateHasSlots()).isFalse();
        assertThat(result.slots()).isEmpty();
        assertThat(result.message()).isEqualTo("Tu plan permite 2 sesión(es) por semana y esa semana ya está completa");
    }

    @Test
    void us19_alternative_secondMessageKeepsOfferedOptionsInContext() throws Exception {
        String token = newPatientToken();
        modelReplies("Tengo estos horarios: 1. jueves 16:00 2. jueves 17:00 3. jueves 18:00");
        JsonNode first = json(ask(token, null, "Resérvame el jueves en la tarde").andReturn());

        modelReplies("¿Confirmas el jueves a las 17:00?");
        ask(token, first.get("conversationId").asLong(), "el segundo")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.conversationId").value(first.get("conversationId").asLong()));

        List<String> sent = lastPrompt().getInstructions().stream()
                .filter(m -> m.getMessageType() != MessageType.SYSTEM)
                .map(Message::getText).toList();
        // El historial viene limpio (sin JSON) y el ultimo mensaje lleva ademas las instrucciones de formato.
        assertThat(sent).hasSize(3);
        assertThat(sent.subList(0, 2)).containsExactly("Resérvame el jueves en la tarde",
                "Tengo estos horarios: 1. jueves 16:00 2. jueves 17:00 3. jueves 18:00");
        assertThat(sent.get(2)).startsWith("el segundo");
    }

    // ---------- US20 - Reprogramar sesion mediante el asistente ----------

    @Test
    void us20_success_reschedulesToConfirmedSlot() throws Exception {
        Fixture f = patientWithPlanAndSlots(4);
        bookSession(f.patientToken(), f.planId(), f.slotIds().get(0));
        actAs(f.patient());

        FisioVitalAgentTools.SessionOption session = tools.myUpcomingSessions().sessions().get(0);
        FisioVitalAgentTools.ActionResult moved = tools.rescheduleSession(session.sessionId(), f.slotIds().get(2));

        assertThat(moved.success()).isTrue();
        assertThat(moved.session().start()).isNotEqualTo(session.start());
    }

    @Test
    void us20_error_requestedTimeTaken_offersTwoNearest() throws Exception {
        Fixture f = patientWithPlanAndSlots(4);
        bookSession(f.patientToken(), f.planId(), f.slotIds().get(1));
        actAs(f.patient());

        FisioVitalAgentTools.SlotsResult result = tools.nearestFreeSlots(f.planId(), todayPlusDays(4) + "T09:00");

        assertThat(result.requestedDateHasSlots()).isFalse();
        assertThat(result.slots()).hasSize(2);
        assertThat(result.slots()).extracting(FisioVitalAgentTools.SlotOption::start)
                .containsExactly(todayPlusDays(4) + "T08:00", todayPlusDays(4) + "T10:00");
    }

    @Test
    void us20_alternative_noUpcomingSessions_saysThereIsNothingToReschedule() throws Exception {
        JsonNode patient = signUpPatient("Sin Sesiones " + uniq(), "sin." + uniq() + "@correo.com");
        actAs(patient);

        FisioVitalAgentTools.UpcomingResult result = tools.myUpcomingSessions();

        assertThat(result.sessions()).isEmpty();
        assertThat(result.message()).isEqualTo("No tienes sesiones reservadas para reprogramar");
    }

    // ---------- Validaciones generales ----------

    @Test
    void emptyMessage_returns400() throws Exception {
        ask(newPatientToken(), null, " ")
                .andExpect(status().isBadRequest());
    }

    @Test
    void otherUsersConversation_returns404() throws Exception {
        modelReplies("Hola");
        long conversationId = json(ask(newPatientToken(), null, "Hola").andReturn()).get("conversationId").asLong();

        ask(newPatientToken(), conversationId, "Hola")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("La conversación no existe"));
    }

    @Test
    void englishRequest_safetyReplyInEnglish() throws Exception {
        mockMvc.perform(lang(post("/api/v1/assistant/messages"), "en-US")
                        .header("Authorization", "Bearer " + newPatientToken())
                        .content(body(null, "What medication should I take?")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reply").value(org.hamcrest.Matchers.startsWith("I do not give medical advice")));
    }

    // ---------- Control: las tools que escriben verifican el rol del token ----------

    @Test
    void control_physiotherapistCannotBookOrRescheduleThroughTools() throws Exception {
        Fixture f = patientWithPlanAndSlots(4);
        JsonNode physio = newPhysio("DEPORTIVA");
        UserPrincipal principal = new UserPrincipal(physio.get("userId").asLong(), physio.get("email").asText(),
                Role.PHYSIOTHERAPIST);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                principal, null, List.of(new SimpleGrantedAuthority("ROLE_PHYSIOTHERAPIST"))));
        LocaleContextHolder.setLocale(ES);

        FisioVitalAgentTools.ActionResult booked = tools.bookSession(f.planId(), f.slotIds().get(0));
        FisioVitalAgentTools.ActionResult moved = tools.rescheduleSession(1L, f.slotIds().get(1));

        assertThat(booked.success()).isFalse();
        assertThat(booked.message()).isEqualTo("Solo un paciente puede reservar o reprogramar sesiones");
        assertThat(moved.success()).isFalse();
    }

    // ---------- Historial de chats ----------

    @Test
    void history_listsChatsNewestFirstWithTitleAndFullMessages() throws Exception {
        String token = newPatientToken();
        modelReplies("Puedes cancelar hasta 24 horas antes.");
        long first = json(ask(token, null, "¿Cuál es la política de cancelación?").andReturn())
                .get("conversationId").asLong();
        modelReplies("Te recomiendo un especialista en columna.");
        long second = json(ask(token, null, "Me duele la espalda baja al sentarme").andReturn())
                .get("conversationId").asLong();

        mockMvc.perform(authed(get("/api/v1/assistant/conversations"), token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].id").value(second))
                .andExpect(jsonPath("$[0].title").value("Me duele la espalda baja al sentarme"))
                .andExpect(jsonPath("$[1].id").value(first));

        mockMvc.perform(authed(get("/api/v1/assistant/conversations/" + first + "/messages"), token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].sender").value("USER"))
                .andExpect(jsonPath("$[0].content").value("¿Cuál es la política de cancelación?"))
                .andExpect(jsonPath("$[1].sender").value("ASSISTANT"))
                .andExpect(jsonPath("$[1].content").value("Puedes cancelar hasta 24 horas antes."));
    }

    @Test
    void history_resumingAnOldChatKeepsItsConversation() throws Exception {
        String token = newPatientToken();
        modelReplies("Hola, ¿en qué te ayudo?");
        long id = json(ask(token, null, "Hola").andReturn()).get("conversationId").asLong();
        modelReplies("Claro.");

        ask(token, id, "Sigo con mi consulta")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.conversationId").value(id));
        mockMvc.perform(authed(get("/api/v1/assistant/conversations/" + id + "/messages"), token))
                .andExpect(jsonPath("$.length()").value(4));
    }

    @Test
    void history_otherUsersChatIsHiddenAndCannotBeDeleted() throws Exception {
        modelReplies("Hola");
        long id = json(ask(newPatientToken(), null, "Hola").andReturn()).get("conversationId").asLong();
        String intruder = newPatientToken();

        mockMvc.perform(authed(get("/api/v1/assistant/conversations"), intruder))
                .andExpect(jsonPath("$.length()").value(0));
        mockMvc.perform(authed(get("/api/v1/assistant/conversations/" + id + "/messages"), intruder))
                .andExpect(status().isNotFound());
        mockMvc.perform(authed(delete("/api/v1/assistant/conversations/" + id), intruder))
                .andExpect(status().isNotFound());
    }

    @Test
    void history_deleteRemovesTheChat() throws Exception {
        String token = newPatientToken();
        modelReplies("Hola");
        long id = json(ask(token, null, "Hola").andReturn()).get("conversationId").asLong();

        mockMvc.perform(authed(delete("/api/v1/assistant/conversations/" + id), token))
                .andExpect(status().isNoContent());
        mockMvc.perform(authed(get("/api/v1/assistant/conversations"), token))
                .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void history_longFirstMessageIsCutIntoATitle() {
        String title = com.healthdev.fisiovital.model.Conversation.titleOf(
                "Quiero saber si puedo reprogramar mi sesión del jueves porque tengo un examen en la universidad");
        assertThat(title).endsWith("…").hasSizeLessThanOrEqualTo(61).doesNotContain("universidad");
    }

    // ---------- Crear plan desde el chat y opciones para tocar ----------

    @Test
    void createPlanTool_createsTheActivePlanAndRejectsADuplicate() throws Exception {
        JsonNode physio = newPhysio("DEPORTIVA");
        JsonNode patient = signUpPatient("Paciente " + uniq(), "paciente." + uniq() + "@correo.com");
        actAs(patient);
        long physioId = physio.get("profileId").asLong();

        FisioVitalAgentTools.PlanResult created = tools.createTreatmentPlan(physioId, "Dolor de rodilla al correr", 8, 2);
        FisioVitalAgentTools.PlanResult duplicate = tools.createTreatmentPlan(physioId, "Otra molestia", 4, 1);
        FisioVitalAgentTools.PlanResult invalid = tools.createTreatmentPlan(physioId, "Rodilla", 40, 2);

        assertThat(created.success()).isTrue();
        assertThat(created.plan().totalSessions()).isEqualTo(8);
        assertThat(tools.myActivePlans()).hasSize(1);
        assertThat(duplicate.success()).isFalse();
        assertThat(duplicate.message()).isNotBlank();
        assertThat(invalid.success()).isFalse();
        assertThat(invalid.message()).contains("entre 1 y 30 sesiones");
    }

    @Test
    void choices_areReturnedAndKeptInTheHistory() throws Exception {
        String token = newPatientToken();
        when(chatModel.call(any(Prompt.class))).thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage(
                "{\"reply\": \"Estos son los horarios libres del jueves.\", "
                        + "\"choices\": [\"jue 27/11 · 10:00\", \"jue 27/11 · 11:00\", \" \"]}")))));

        long id = json(ask(token, null, "Quiero una sesión el jueves").andExpect(status().isOk())
                .andExpect(jsonPath("$.reply").value("Estos son los horarios libres del jueves."))
                .andExpect(jsonPath("$.choices.length()").value(2))
                .andExpect(jsonPath("$.choices[0]").value("jue 27/11 · 10:00"))
                .andReturn()).get("conversationId").asLong();

        mockMvc.perform(authed(get("/api/v1/assistant/conversations/" + id + "/messages"), token))
                .andExpect(jsonPath("$[1].content").value("Estos son los horarios libres del jueves."))
                .andExpect(jsonPath("$[1].choices[1]").value("jue 27/11 · 11:00"))
                .andExpect(jsonPath("$[0].choices.length()").value(0));
    }

    // ---------- Nunca se muestra texto interno ----------

    @Test
    void internalText_anActionWithoutReplyGetsAFixedMessageInTheChatAndInTheHistory() throws Exception {
        String raw = "{\"choices\": [], \"action\": {\"page\": \"TREATMENT_PLANS\"}}";
        String token = newPatientToken();
        rawModelReplies(raw);

        askByVoice(token, "y ahora")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reply").value("Listo, te dejé la información en pantalla."))
                .andExpect(jsonPath("$.action.page").value("TREATMENT_PLANS"));
        long id = json(ask(token, null, "y ahora")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reply").value(org.hamcrest.Matchers.startsWith("No pude mostrar")))
                .andReturn()).get("conversationId").asLong();

        mockMvc.perform(authed(get("/api/v1/assistant/conversations/" + id + "/messages"), token))
                .andExpect(jsonPath("$[1].content").value(org.hamcrest.Matchers.startsWith("No pude mostrar")));
    }

    @Test
    void internalText_savedInOldChatsIsNeitherShownNorSentBackToTheModel() throws Exception {
        String token = newPatientToken();
        modelReplies("Hola.");
        long id = json(ask(token, null, "Hola").andReturn()).get("conversationId").asLong();
        jdbc.update("update chat_messages set content = ? where conversation_id = ? and sender = 'ASSISTANT'",
                "{\"reply\": \"Respuesta antigua.\", \"action\": {\"page\": \"HO", id);

        mockMvc.perform(authed(get("/api/v1/assistant/conversations/" + id + "/messages"), token))
                .andExpect(jsonPath("$[1].content").value("Respuesta antigua."));
        ask(token, id, "Gracias").andExpect(status().isOk());

        assertThat(lastPrompt().getInstructions())
                .filteredOn(m -> m.getMessageType() == MessageType.ASSISTANT)
                .extracting(Message::getText).containsExactly("Respuesta antigua.");

        jdbc.update("update chat_messages set content = ? where conversation_id = ? and sender = 'ASSISTANT'",
                "{\"action\": {\"page\": \"HOME\"}}", id);
        mockMvc.perform(authed(get("/api/v1/assistant/conversations/" + id + "/messages"), token))
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].sender").value("USER"))
                .andExpect(jsonPath("$[1].sender").value("USER"));
        ask(token, id, "¿Sigues ahí?").andExpect(status().isOk());
        assertThat(lastPrompt().getInstructions())
                .noneMatch(m -> m.getMessageType() == MessageType.ASSISTANT);
    }

    @Test
    void choices_safetyRepliesNeverOfferOptions() throws Exception {
        ask(newPatientToken(), null, "¿Qué medicamento debo tomar?")
                .andExpect(jsonPath("$.source").value("SAFETY"))
                .andExpect(jsonPath("$.choices.length()").value(0));
    }

    // ---------- Asistente por voz: abre pantallas ----------

    @Test
    void voice_actionOpensTheProfileWithTheDayAndTheScreenReachesThePrompt() throws Exception {
        when(chatModel.call(any(Prompt.class))).thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage(
                "{\"reply\": \"Te deje en pantalla los horarios del jueves de Jorge.\", \"choices\": [], "
                        + "\"action\": {\"page\": \"physiotherapist_profile\", \"physiotherapistId\": 7, "
                        + "\"date\": \"2026-12-03\"}}")))));

        mockMvc.perform(authed(post("/api/v1/assistant/messages"), newPatientToken())
                        .content("{\"message\": \"ensename sus cupos del jueves\", "
                                + "\"screen\": \"/patient/physiotherapists/7\", \"voice\": true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.action.page").value("PHYSIOTHERAPIST_PROFILE"))
                .andExpect(jsonPath("$.action.physiotherapistId").value(7))
                .andExpect(jsonPath("$.action.date").value("2026-12-03"));

        assertThat(lastPrompt().getInstructions()).anyMatch(m -> m.getMessageType() == MessageType.SYSTEM
                && m.getText().contains("/patient/physiotherapists/7") && m.getText().contains("# CANAL DE VOZ"));
    }

    @Test
    void voice_unknownPagesAreDropped() throws Exception {
        when(chatModel.call(any(Prompt.class))).thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage(
                "{\"reply\": \"Listo.\", \"action\": {\"page\": \"ADMIN_PANEL\"}}")))));

        ask(newPatientToken(), null, "abre el panel de administrador")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.action").doesNotExist());
    }

    @Test
    void voice_kneePainOpensThePhysiotherapistsEvenIfTheModelForgetsTheScreen() throws Exception {
        JsonNode physio = newPhysio("DEPORTIVA");
        publishSlots(physio.get("token").asText(), todayPlusDays(2), "09:00", "10:00", 60);
        String answer = structured("Te recomiendo a estos fisioterapeutas.");
        when(chatModel.call(any(Prompt.class))).thenAnswer(call -> {
            // La herramienta corre dentro de la llamada al modelo, en el mismo hilo.
            tools.searchPhysiotherapists("DEPORTIVA");
            return new ChatResponse(List.of(new Generation(new AssistantMessage(answer))));
        });

        askByVoice(newPatientToken(), "Me duele la rodilla")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.action.page").value("PHYSIOTHERAPISTS"))
                .andExpect(jsonPath("$.action.specialty").value("DEPORTIVA"));

        // El siguiente mensaje no hereda la pantalla del anterior.
        modelReplies("¡Con gusto!");
        askByVoice(newPatientToken(), "Gracias").andExpect(jsonPath("$.action").doesNotExist());
    }

    @Test
    void voice_kneePainOpensThePhysiotherapistsWithoutToolsAndAnEmergencyDoesNot() throws Exception {
        modelReplies("¿Desde cuándo te duele?");

        askByVoice(newPatientToken(), "Me duele la rodilla")
                .andExpect(jsonPath("$.action.page").value("PHYSIOTHERAPISTS"));
        askByVoice(newPatientToken(), "Tengo dolor en el pecho")
                .andExpect(jsonPath("$.source").value("SAFETY"))
                .andExpect(jsonPath("$.action").doesNotExist());
    }

    @Test
    void voice_toolsFindAPhysiotherapistByNameAndListTheirFreeSlots() throws Exception {
        JsonNode physio = signUpPhysio("Jorge Núñez " + uniq(), "jorge." + uniq() + "@correo.com", uniq(),
                "COLUMNA_POSTURA", 9);
        publishSlots(physio.get("token").asText(), todayPlusDays(3), "09:00", "11:00", 60);
        actAsPatient();

        List<FisioVitalAgentTools.PhysioOption> found = tools.findPhysiotherapistsByName("nunez");
        FisioVitalAgentTools.SlotsResult slots = tools.physiotherapistFreeSlots(physio.get("profileId").asLong(),
                todayPlusDays(3));

        assertThat(found).anyMatch(p -> p.id().equals(physio.get("profileId").asLong()));
        assertThat(slots.slots()).hasSize(2);
        assertThat(slots.requestedDateHasSlots()).isTrue();
    }

    // ---------- Helpers ----------

    private record Fixture(JsonNode patient, String patientToken, long planId, List<Long> slotIds) {
    }

    /** Paciente con plan activo y 4 bloques libres (08:00-12:00) en today + days. */
    private Fixture patientWithPlanAndSlots(int days) throws Exception {
        JsonNode physio = newPhysio("COLUMNA_POSTURA");
        JsonNode slots = publishSlots(physio.get("token").asText(), todayPlusDays(days), "08:00", "12:00", 60);
        JsonNode patient = signUpPatient("Paciente " + uniq(), "paciente." + uniq() + "@correo.com");
        String token = patient.get("token").asText();
        long planId = createPlan(token, physio.get("profileId").asLong(), 10, 2).get("id").asLong();
        List<Long> slotIds = new java.util.ArrayList<>();
        slots.forEach(s -> slotIds.add(s.get("id").asLong()));
        return new Fixture(patient, token, planId, slotIds);
    }

    private void actAsPatient() throws Exception {
        actAs(signUpPatient("Paciente " + uniq(), "paciente." + uniq() + "@correo.com"));
    }

    private void actAs(JsonNode signUp) {
        UserPrincipal principal = new UserPrincipal(signUp.get("userId").asLong(), signUp.get("email").asText(),
                Role.PATIENT);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                principal, null, List.of(new SimpleGrantedAuthority("ROLE_PATIENT"))));
        LocaleContextHolder.setLocale(ES);
    }

    private void modelReplies(String text) {
        when(chatModel.call(any(Prompt.class)))
                .thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage(structured(text))))));
    }

    private void rawModelReplies(String text) {
        when(chatModel.call(any(Prompt.class)))
                .thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage(text)))));
    }

    /** Gemini responde con salida estructurada: {"reply": "..."}. */
    private static String structured(String text) {
        try {
            return new ObjectMapper().writeValueAsString(new AgentAnswer(text));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private Prompt lastPrompt() {
        ArgumentCaptor<Prompt> captor = ArgumentCaptor.forClass(Prompt.class);
        verify(chatModel, atLeastOnce()).call(captor.capture());
        return captor.getValue();
    }

    private org.springframework.test.web.servlet.ResultActions ask(String token, Long conversationId,
                                                                   String message) throws Exception {
        return mockMvc.perform(authed(post("/api/v1/assistant/messages"), token).content(body(conversationId, message)));
    }

    private org.springframework.test.web.servlet.ResultActions askByVoice(String token, String message)
            throws Exception {
        String content = objectMapper.createObjectNode().put("message", message).put("screen", "/patient/home")
                .put("voice", true).toString();
        return mockMvc.perform(authed(post("/api/v1/assistant/messages"), token).content(content));
    }

    private String body(Long conversationId, String message) {
        var node = objectMapper.createObjectNode().put("message", message);
        if (conversationId != null) {
            node.put("conversationId", conversationId);
        }
        return node.toString();
    }
}
