package com.healthdev.fisiovital.agent;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.healthdev.fisiovital.agent.dto.AgentAction;
import com.healthdev.fisiovital.agent.dto.AgentAnswer;

import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.ai.converter.StructuredOutputConverter;

import java.util.ArrayList;
import java.util.List;

/**
 * Convierte la salida del modelo en {@link AgentAnswer}. Si el JSON viene mal formado (por ejemplo con una clave
 * repetida o entre bloques de codigo), se lee de forma tolerante y se rescatan reply, choices y action; si el
 * modelo respondio texto plano, se usa ese texto como respuesta en lugar de fallar.
 */
class LenientAnswerConverter implements StructuredOutputConverter<AgentAnswer> {

    private static final ObjectMapper TOLERANT = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    private final BeanOutputConverter<AgentAnswer> delegate = new BeanOutputConverter<>(AgentAnswer.class);

    @Override
    public AgentAnswer convert(String source) {
        try {
            AgentAnswer answer = delegate.convert(source);
            if (answer != null && answer.reply() != null) {
                return answer;
            }
        } catch (RuntimeException ignored) {
            // se intenta la lectura tolerante
        }
        AgentAnswer rescued = tolerant(source);
        return rescued != null ? rescued : new AgentAnswer(source);
    }

    /** Lee el JSON como arbol (una clave repetida no falla: gana la ultima) y arma la respuesta. */
    static AgentAnswer tolerant(String source) {
        if (source == null) {
            return null;
        }
        String text = source.strip();
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return null;
        }
        try {
            JsonNode root = TOLERANT.readTree(text.substring(start, end + 1));
            JsonNode reply = root.get("reply");
            if (reply == null || !reply.isTextual()) {
                return null;
            }
            List<String> choices = new ArrayList<>();
            JsonNode options = root.get("choices");
            if (options != null && options.isArray()) {
                options.forEach(o -> {
                    if (o.isTextual()) {
                        choices.add(o.asText());
                    }
                });
            }
            AgentAction action = actionOf(root.get("action"));
            return new AgentAnswer(reply.asText(), choices, action);
        } catch (Exception e) {
            return null;
        }
    }

    /** Una accion mal escrita (solo el nombre de la pantalla, un id que no es numero) no hace perder la respuesta. */
    private static AgentAction actionOf(JsonNode node) {
        if (node != null && node.isTextual()) {
            return new AgentAction(node.asText(), null, null, null);
        }
        if (node == null || !node.isObject()) {
            return null;
        }
        String id = textOf(node, "physiotherapistId");
        return new AgentAction(textOf(node, "page"), id != null && id.matches("\\d{1,18}") ? Long.valueOf(id) : null,
                textOf(node, "date"), textOf(node, "specialty"));
    }

    private static String textOf(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || value.isNull() || !value.isValueNode() ? null : value.asText().strip();
    }

    @Override
    public String getFormat() {
        return delegate.getFormat();
    }
}
