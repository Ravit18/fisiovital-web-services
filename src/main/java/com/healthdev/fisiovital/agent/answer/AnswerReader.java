package com.healthdev.fisiovital.agent.answer;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.healthdev.fisiovital.agent.dto.AgentAction;
import com.healthdev.fisiovital.agent.dto.AgentAnswer;
import org.springframework.context.i18n.LocaleContextHolder;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lee lo que escribio el modelo y deja solo lo que puede ver el usuario. Nunca devuelve el texto crudo: si no hay
 * una respuesta legible, reply queda vacio y quien llama usa un mensaje fijo. Se usa con las respuestas nuevas, con
 * lo que se guarda en el historial y con los chats guardados antes.
 */
public final class AnswerReader {

    private static final ObjectMapper TOLERANT = new ObjectMapper()
            .configure(JsonParser.Feature.ALLOW_UNQUOTED_CONTROL_CHARS, true)
            .configure(JsonParser.Feature.ALLOW_TRAILING_COMMA, true)
            .configure(JsonParser.Feature.ALLOW_SINGLE_QUOTES, true)
            .configure(JsonParser.Feature.ALLOW_UNQUOTED_FIELD_NAMES, true)
            .configure(JsonParser.Feature.ALLOW_BACKSLASH_ESCAPING_ANY_CHARACTER, true);
    private static final int MAX_OBJECTS = 20;
    private static final int MAX_NESTING = 3;

    /** reply de un JSON cortado o con comillas sin escapar: termina en la siguiente clave, en la llave o al final. */
    private static final Pattern BROKEN_REPLY = Pattern.compile(
            "[\"']reply[\"']\\s*:\\s*\"(.*?)(?:\"\\s*(?:,\\s*[\"'](?:choices|action)[\"']\\s*:|}\\s*(?:```)?\\s*$)|\"?\\s*$)",
            Pattern.DOTALL);
    private static final Pattern OPTIONS = Pattern.compile("(?i)\\[opciones:\\s*([^\\]]*)]?");

    private static final Pattern THOUGHTS = Pattern.compile("(?is)<(think|thinking|thought)>.*?(?:</\\1>|$)");
    /** Marca de turno con su rol ("assistant", "model"): sin esto el rol quedaba como texto. */
    private static final Pattern TURN = Pattern.compile("(?i)<\\|?(?:im_start|start_of_turn|start_header_id)\\|?>"
            + "\\s*(?:(?:assistant|model|user|system)\\b)?");
    /** Letra escrita con su codigo hexadecimal por un doble escape del modelo. */
    private static final Pattern ESCAPED_CHAR = Pattern.compile("\\\\[u]([0-9A-Fa-f]{4})");
    /** Campos pegados a la respuesta en la misma linea (action: null, choices: []). */
    private static final Pattern INLINE_FIELD = Pattern.compile(
            "(?i)[,;]?\\s*[\"']?\\b(?:action|choices)[\"']?\\s*[:=]\\s*(?:null\\b|none\\b|\\[[^\\]\\n]*]?)");
    /** Dice un id interno dentro de una frase ("el ID de Jorge es el 2"). */
    private static final Pattern ID_SENTENCE = Pattern.compile("(?i)\\b(?:id|identificador)\\b[^.!?\\n]{0,60}\\d");
    /** Ocupa el lugar de un token oculto para quitar toda la frase, no solo el token. */
    private static final String HIDDEN = String.valueOf((char) 0xE000);
    private static final Pattern TAGS = Pattern.compile("</?[A-Za-z_|][^<>\\n]{0,60}>");
    private static final Pattern FENCES = Pattern.compile("```[A-Za-z_]*");
    private static final Pattern JSON_OBJECT = Pattern.compile("\\{[^{}]*}");
    private static final Pattern OPEN_JSON = Pattern.compile("(?s)\\{[^{]*[\"':].*$");
    private static final Pattern JSON_LIST = Pattern.compile(
            "\\[\\s*(?:(?:\"[^\"\\n]*\"|'[^'\\n]*')\\s*,?\\s*)*]");
    private static final Pattern KEY_LINE = Pattern.compile(
            "(?im)^[ \\t]*[\"']?(?:action|choices|page|specialty|diagnosis|preferences|tool_code|tool_call|function_call)[\"']?[ \\t]*[:=].*$");
    private static final Pattern REPLY_LABEL = Pattern.compile("(?i)^\\s*[\"']?reply[\"']?\\s*[:=]\\s*\"?");
    /** Cadenas largas sin espacios (tokens de sesion, firmas, base64): ninguna palabra llega a 32 letras. */
    private static final Pattern OPAQUE = Pattern.compile("\\beyJ[\\w-]+\\.[\\w-]+(?:\\.[\\w-]+)?|[A-Za-z0-9+/_=-]{32,}");
    private static final Pattern PARENTHESES = Pattern.compile("\\s*\\(([^()]*)\\)");
    private static final Pattern ID = Pattern.compile("(?i)\\s*id\\s*[:=#]?\\s*\\d+\\s*");
    /** Nombres de herramientas y campos (camelCase), codigos (MAYUSCULAS_CON_GUION), pantallas y rutas. */
    private static final Pattern INTERNAL = Pattern.compile("\\b[a-z]{2,}(?:[A-Z][a-z]+)+\\b|\\b[A-Z]{2,}(?:_[A-Z]+)+\\b"
            + "|\\b(?:PHYSIOTHERAPISTS|APPOINTMENTS|NOTIFICATIONS|AVAILABILITY|PATIENTS)\\b"
            + "|\\b(?:default_api|tool_code|tool_call|function_call)\\b|/(?:patient|physiotherapist)(?:/|\\b)");
    private static final Pattern SENTENCE = Pattern.compile("[^.!?\\n]*[.!?]+|[^.!?\\n]+|\\n");

    private static final Map<String, String[]> SPECIALTIES = Map.of(
            "DEPORTIVA", new String[]{"deportiva", "sports"},
            "COLUMNA_POSTURA", new String[]{"columna y postura", "spine and posture"},
            "GERIATRICA", new String[]{"geriátrica", "geriatric"},
            "PEDIATRICA", new String[]{"pediátrica", "pediatric"},
            "POSTQUIRURGICA", new String[]{"postquirúrgica", "post-surgical"},
            "NEUROLOGICA", new String[]{"neurológica", "neurological"});

    private AnswerReader() {
    }

    /** Respuesta con reply limpio (vacio si no hay nada legible), opciones y pantalla. */
    public static AgentAnswer read(String source) {
        return read(source, 0);
    }

    private static AgentAnswer read(String source, int depth) {
        String text = source == null ? "" : source.strip();
        if (depth < MAX_NESTING && text.startsWith("\"")) {
            String inner = quotedText(text);
            if (inner != null) {
                return read(inner, depth + 1);
            }
        }
        int start = text.indexOf('{');
        for (int i = 0; start >= 0 && i < MAX_OBJECTS; i++, start = text.indexOf('{', start + 1)) {
            JsonNode root = objectAt(text, start);
            if (root != null && (root.has("reply") || root.has("choices") || root.has("action"))) {
                return fromJson(root, text.substring(0, start), depth);
            }
        }
        Matcher broken = BROKEN_REPLY.matcher(text);
        return fromText(broken.find() ? unescape(broken.group(1)) : text);
    }

    private static AgentAnswer fromJson(JsonNode root, String before, int depth) {
        List<String> choices = new ArrayList<>();
        JsonNode options = root.get("choices");
        if (options != null && options.isArray()) {
            options.forEach(o -> {
                if (o.isTextual()) {
                    choices.add(clean(o.asText()));
                }
            });
        }
        AgentAction action = actionOf(root.get("action"));
        JsonNode reply = root.get("reply");
        boolean hasReply = reply != null && reply.isTextual();
        // A veces el modelo mete otra respuesta completa dentro de reply.
        AgentAnswer inner = hasReply && depth < MAX_NESTING ? read(reply.asText(), depth + 1)
                : fromText(hasReply ? reply.asText() : "");
        String text = inner.reply().isEmpty() ? clean(before) : inner.reply();
        choices.removeIf(String::isEmpty);
        return new AgentAnswer(text, choices.isEmpty() ? inner.choices() : choices,
                action != null ? action : inner.action());
    }

    private static AgentAnswer fromText(String text) {
        Matcher options = OPTIONS.matcher(text);
        List<String> choices = !options.find() ? List.of() : Arrays.stream(options.group(1).split("\\|"))
                .map(AnswerReader::clean).filter(c -> !c.isEmpty()).toList();
        return new AgentAnswer(clean(text), choices);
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

    /** Quita todo lo interno de un texto; vacio si no queda nada que decir. */
    static String clean(String source) {
        String text = source == null ? "" : source;
        text = ESCAPED_CHAR.matcher(text).replaceAll(m ->
                Matcher.quoteReplacement(String.valueOf((char) Integer.parseInt(m.group(1), 16))));
        text = text.replace("\\n", "\n");
        if (!isLatin(text)) {
            return "";
        }
        text = THOUGHTS.matcher(text).replaceAll(" ");
        text = TURN.matcher(text).replaceAll(" ");
        text = TAGS.matcher(text).replaceAll(" ");
        text = FENCES.matcher(text).replaceAll(" ");
        text = text.replace("**", "").replace("`", "");
        text = OPTIONS.matcher(text).replaceAll(" ");
        text = INLINE_FIELD.matcher(text).replaceAll("");
        for (String previous = null; !text.equals(previous); ) {
            previous = text;
            text = JSON_OBJECT.matcher(text).replaceAll(" ");
        }
        text = OPEN_JSON.matcher(text).replaceAll(" ");
        text = JSON_LIST.matcher(text).replaceAll(" ");
        text = REPLY_LABEL.matcher(text).replaceFirst("");
        text = KEY_LINE.matcher(text).replaceAll("");
        text = OPAQUE.matcher(text).replaceAll(HIDDEN);
        text = withSpecialtyNames(text);
        text = PARENTHESES.matcher(text).replaceAll(m -> isInternal(m.group(1)) ? "" : Matcher.quoteReplacement(m.group()));
        StringBuilder visible = new StringBuilder();
        Matcher sentences = SENTENCE.matcher(text);
        while (sentences.find()) {
            String sentence = sentences.group();
            if (!sentence.contains(HIDDEN) && !INTERNAL.matcher(sentence).find()
                    && !ID_SENTENCE.matcher(sentence).find()) {
                visible.append(sentences.group());
            }
        }
        text = visible.toString().replaceAll("[ \\t]{2,}", " ").replaceAll("[ \\t]+([.,;:!?])", "$1")
                .replaceAll("[ \\t]+\\n", "\n").replaceAll("\\n{3,}", "\n\n").strip();
        return text.chars().anyMatch(Character::isLetterOrDigit) ? text : "";
    }

    /** Solo se responde en espanol o ingles: otro alfabeto es razonamiento del modelo, no una respuesta. */
    private static boolean isLatin(String text) {
        return text.codePoints().filter(Character::isLetter).mapToObj(Character.UnicodeScript::of)
                .allMatch(s -> s == Character.UnicodeScript.LATIN || s == Character.UnicodeScript.COMMON);
    }

    private static boolean isInternal(String text) {
        return INTERNAL.matcher(text).find() || ID.matcher(text).matches();
    }

    /** Las herramientas devuelven la especialidad como codigo: se dice con su nombre. */
    private static String withSpecialtyNames(String source) {
        int language = "en".equals(LocaleContextHolder.getLocale().getLanguage()) ? 1 : 0;
        String text = source;
        for (Map.Entry<String, String[]> specialty : SPECIALTIES.entrySet()) {
            text = text.replaceAll("\\b" + specialty.getKey() + "\\b", specialty.getValue()[language]);
        }
        return text;
    }

    private static JsonNode objectAt(String text, int start) {
        try {
            JsonNode node = TOLERANT.readTree(text.substring(start));
            return node != null && node.isObject() ? node : null;
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    /** Contenido de un texto JSON entre comillas que trae otra respuesta dentro; null si es un texto normal. */
    private static String quotedText(String text) {
        try {
            JsonNode node = TOLERANT.readTree(text);
            return node != null && node.isTextual() && node.asText().contains("{") ? node.asText() : null;
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    private static String unescape(String text) {
        return text.replaceAll("\\\\(?:u[0-9A-Fa-f]{0,3})?$", "").replace("\\n", "\n").replace("\\t", " ")
                .replace("\\\"", "\"").replace("\\/", "/").replace("\\\\", "\\");
    }
}
