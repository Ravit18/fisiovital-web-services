package com.healthdev.fisiovital.agent.model;

import com.google.genai.Client;
import com.google.genai.types.Candidate;
import com.google.genai.types.Content;
import com.google.genai.types.Part;
import io.micrometer.observation.ObservationRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.google.genai.GoogleGenAiChatModel;
import org.springframework.ai.google.genai.GoogleGenAiChatOptions;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.retry.support.RetryTemplate;

import java.util.List;
import java.util.stream.Collectors;

/**
 * ChatModel de Gemini que separa la respuesta del razonamiento. Gemini puede devolver varias partes en un mensaje y
 * Spring AI 1.1.8 crea una respuesta por parte, toma la primera y solo ejecuta las herramientas si TODAS las partes
 * son llamadas. Con "texto + llamada" mostraba el razonamiento del modelo y la herramienta no se ejecutaba (una
 * reserva confirmada que nunca se hacia). Aqui las partes se ordenan antes de que Spring AI las convierta.
 */
@Slf4j
public class GeminiChatModel extends GoogleGenAiChatModel {

    public GeminiChatModel(Client client, GoogleGenAiChatOptions options, ToolCallingManager toolCallingManager,
                           RetryTemplate retryTemplate, ObservationRegistry observationRegistry) {
        super(client, options, toolCallingManager, retryTemplate, observationRegistry);
    }

    @Override
    protected List<Generation> responseCandidateToGeneration(Candidate candidate) {
        return super.responseCandidateToGeneration(onlyAnswer(candidate));
    }

    /**
     * Si hay llamadas a herramientas quedan solo ellas (con su firma de pensamiento, que Gemini pide de vuelta); si
     * no, queda un unico texto sin las partes de pensamiento.
     */
    static Candidate onlyAnswer(Candidate candidate) {
        Content content = candidate.content().orElse(null);
        List<Part> parts = content == null ? List.of() : content.parts().orElse(List.of());
        List<Part> calls = parts.stream().filter(p -> p.functionCall().isPresent()).toList();
        boolean simple = parts.size() == calls.size()
                || (parts.size() == 1 && !parts.get(0).thought().orElse(false));
        if (simple) {
            return candidate;
        }
        List<Part> kept = calls;
        if (calls.isEmpty()) {
            kept = List.of(Part.fromText(parts.stream()
                    .filter(p -> !p.thought().orElse(false))
                    .map(p -> p.text().orElse(""))
                    .collect(Collectors.joining())));
        }
        // Solo cantidades: el contenido puede tener datos del paciente.
        log.info("Gemini devolvio {} partes ({} llamadas a herramientas): se descarto lo que no es la respuesta",
                parts.size(), calls.size());
        return candidate.toBuilder().content(content.toBuilder().parts(kept).build()).build();
    }
}
