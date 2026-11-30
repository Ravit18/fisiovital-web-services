package com.healthdev.fisiovital.agent.model;

import com.google.genai.Client;
import com.google.genai.types.Candidate;
import com.google.genai.types.Content;
import com.google.genai.types.Part;
import io.micrometer.observation.ObservationRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.google.genai.GoogleGenAiChatModel;
import org.springframework.ai.google.genai.GoogleGenAiChatOptions;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.retry.RetryUtils;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Respuestas de Gemini con varias partes: el razonamiento no se muestra y la herramienta si se ejecuta. */
class GeminiChatModelTest {

    private static final Part CALL = Part.fromFunctionCall("createTreatmentPlan", Map.of("totalSessions", 8));
    private static final GoogleGenAiChatOptions OPTIONS = GoogleGenAiChatOptions.builder().model("gemini").build();

    private final GeminiChatModel model = new GeminiChatModel(client(), OPTIONS,
            ToolCallingManager.builder().build(), RetryUtils.DEFAULT_RETRY_TEMPLATE, ObservationRegistry.NOOP);

    private static Client client() {
        return Client.builder().apiKey("test-key").build();
    }

    private static Candidate candidate(Part... parts) {
        return Candidate.builder().content(Content.builder().role("model").parts(List.of(parts)).build()).build();
    }

    private static Part thought(String text) {
        return Part.builder().text(text).thought(true).build();
    }

    @Test
    void textBeforeAToolCallIsDroppedAndTheToolRuns() {
        List<Generation> result = model.responseCandidateToGeneration(
                candidate(Part.fromText("El usuario confirmo: primero creo el plan."), CALL));

        assertThat(result).singleElement().satisfies(g -> {
            assertThat(g.getOutput().getText()).isEmpty();
            assertThat(g.getOutput().getToolCalls()).singleElement()
                    .satisfies(call -> assertThat(call.name()).isEqualTo("createTreatmentPlan"));
        });
    }

    /** El problema de Spring AI que motiva esta clase; si algun dia falla, la libreria ya lo corrigio. */
    @Test
    void theOriginalModelShowsTheReasoningAndLosesTheToolCall() {
        class Original extends GoogleGenAiChatModel {
            Original() {
                super(client(), OPTIONS, ToolCallingManager.builder().build(), RetryUtils.DEFAULT_RETRY_TEMPLATE,
                        ObservationRegistry.NOOP);
            }

            List<Generation> convert(Candidate candidate) {
                return responseCandidateToGeneration(candidate);
            }
        }

        List<Generation> result = new Original().convert(candidate(Part.fromText("Primero creo el plan."), CALL));

        assertThat(result).hasSize(2);
        assertThat(result.get(0).getOutput().getText()).isEqualTo("Primero creo el plan.");
        assertThat(result).noneMatch(g -> g.getOutput().hasToolCalls());
    }

    @Test
    void thoughtsAreHiddenAndASplitAnswerIsJoined() {
        assertThat(model.responseCandidateToGeneration(candidate(thought("Debo saludar."), Part.fromText("{\"reply\":"),
                Part.fromText("\"Hola\"}")))).singleElement()
                .satisfies(g -> assertThat(g.getOutput().getText()).isEqualTo("{\"reply\":\"Hola\"}"));
        assertThat(model.responseCandidateToGeneration(candidate(thought("Solo pienso."))))
                .singleElement().satisfies(g -> assertThat(g.getOutput().getText()).isEmpty());
    }

    @Test
    void theThoughtSignatureOfTheCallIsKept() {
        Part signed = CALL.toBuilder().thoughtSignature(new byte[]{1, 2}).build();

        assertThat(GeminiChatModel.onlyAnswer(candidate(Part.fromText("Razonamiento"), signed))
                .content().orElseThrow().parts().orElseThrow()).containsExactly(signed);
    }

    @Test
    void simpleAnswersAreNotTouched() {
        Candidate text = candidate(Part.fromText("Hola"));
        Candidate calls = candidate(CALL, CALL);
        Candidate empty = Candidate.builder().build();

        assertThat(GeminiChatModel.onlyAnswer(text)).isSameAs(text);
        assertThat(GeminiChatModel.onlyAnswer(calls)).isSameAs(calls);
        assertThat(GeminiChatModel.onlyAnswer(empty)).isSameAs(empty);
    }
}
