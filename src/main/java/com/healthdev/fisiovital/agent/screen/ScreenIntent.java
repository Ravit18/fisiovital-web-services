package com.healthdev.fisiovital.agent.screen;

import com.healthdev.fisiovital.agent.dto.AgentAction;
import com.healthdev.fisiovital.model.Role;

import java.text.Normalizer;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.Arrays;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Ultimo respaldo del asistente por voz: deduce la pantalla de lo que dijo el usuario cuando ni el modelo ni las
 * herramientas la indicaron. Solo actua si pide ver algo o, en un paciente, si cuenta una molestia.
 */
public final class ScreenIntent {

    private static final Pattern WANTS_TO_SEE = words("ver|mirar|revisar|muestra\\w*|mostrar\\w*|ensena\\w*|abre\\w*"
            + "|abrir\\w*|entra|entrar|llevame|ve a|ir a|vamos a|show|open|see|view|go to|take me");
    private static final Pattern NEGATED = words("no (me )?(quiero|quisiera|necesito|abras|muestres|ensenes|lleves)"
            + "|(don'?t|do not) (want|need|open|show|go)");
    /** Pide NO cambiar de pantalla ("no quiero ver a los doctores"); "no quiero cancelar" no cuenta. */
    private static final Pattern REJECTED = words("no (me )?(quiero|quisiera|necesito) (que me )?"
            + "(ver|mirar|revisar|abrir|ir|entrar|abras|muestres|ensenes|lleves)"
            + "|no (me )?(abras|muestres|ensenes|lleves|cambies)"
            + "|(don'?t|do not) (want to |need to )?(see|open|show|go|take)");
    /** Listado de colegas: el fisioterapeuta no tiene esa pantalla. En plural, para no confundirlo con "doctor". */
    private static final Pattern COLLEAGUES = words("(otros?|los|las) (fisios|fisioterapeutas|doctores|doctoras"
            + "|especialistas|terapeutas)|physios|physiotherapists|doctors|specialists");
    private static final Pattern INSTEAD = words("mejor|sino|pero|but|instead|rather");
    private static final int MIN_NAME_LENGTH = 4;
    private static final Pattern DISCOMFORT = words("duele\\w*|dolor\\w*|molestias?|me lesione|lesion|lesiones"
            + "|esguince|contractura|lumbalgia|hurts?|pain|painful|sore|injury|injured");
    private static final Pattern NO_DISCOMFORT = words("(ya )?no (me )?(duele\\w*)|(sin|no tengo|no siento) (dolor\\w*|molestias?)"
            + "|(doesn'?t|does not|don'?t|do not) hurt|no pain");
    private static final Pattern SPINE = words("espalda|cuello|columna|cervical\\w*|lumbar\\w*|lumbalgia|postura"
            + "|back|neck|spine|posture");

    /** El orden importa: "historial de citas" es el historial, no las citas. */
    private static final Map<String, Pattern> PATIENT = new LinkedHashMap<>();
    private static final Map<String, Pattern> PHYSIOTHERAPIST = new LinkedHashMap<>();

    static {
        Pattern notifications = words("notificacion|notificaciones|avisos?|notifications?");
        Pattern home = words("(al|el|mi) (inicio|panel(?! de admin))|pantalla principal|home|dashboard");
        Pattern chat = words("chat");

        PATIENT.put("NOTIFICATIONS", notifications);
        PATIENT.put("APPOINTMENT_HISTORY", words("historial|historia|citas pasadas|sesiones pasadas|history"));
        PATIENT.put("TREATMENT_PLANS", words("plan|planes|tratamientos?|plans|treatments?"));
        PATIENT.put("APPOINTMENTS", words("citas?|sesion|sesiones|reservas|appointments?|sessions?"));
        PATIENT.put("PHYSIOTHERAPISTS", words("fisios?|fisioterapeutas?|doctor|doctora|doctores|doctoras"
                + "|especialistas?|terapeutas?|physios?|physiotherapists?|doctors|specialists?"));
        PATIENT.put("ASSISTANT", chat);
        PATIENT.put("HOME", home);

        PHYSIOTHERAPIST.put("NOTIFICATIONS", notifications);
        PHYSIOTHERAPIST.put("PATIENTS", words("pacientes?|historial|historia|patients?|history"));
        PHYSIOTHERAPIST.put("AVAILABILITY", words("disponibilidad|horarios?|publicar|availability"));
        PHYSIOTHERAPIST.put("AGENDA", words("agenda|citas?|sesion|sesiones|schedule|appointments?|sessions?"));
        PHYSIOTHERAPIST.put("ASSISTANT", chat);
        PHYSIOTHERAPIST.put("HOME", home);
    }

    private ScreenIntent() {
    }

    public static AgentAction of(String message, Role role) {
        String text = normalize(message);
        if (WANTS_TO_SEE.matcher(text).find() && !NEGATED.matcher(text).find()) {
            for (Map.Entry<String, Pattern> page : (role == Role.PATIENT ? PATIENT : PHYSIOTHERAPIST).entrySet()) {
                if (page.getValue().matcher(text).find()) {
                    return new AgentAction(page.getKey(), null, null, null);
                }
            }
        }
        if (role == Role.PATIENT && DISCOMFORT.matcher(text).find() && !NO_DISCOMFORT.matcher(text).find()) {
            return new AgentAction("PHYSIOTHERAPISTS", null, null,
                    SPINE.matcher(text).find() ? "COLUMNA_POSTURA" : null);
        }
        return null;
    }

    /** El usuario pide no cambiar de pantalla y no pide otra en el mismo mensaje. */
    public static boolean rejects(String message) {
        String text = normalize(message);
        Matcher rejected = REJECTED.matcher(text);
        if (!rejected.find()) {
            return false;
        }
        String rest = rejected.replaceAll(" ");
        return !WANTS_TO_SEE.matcher(rest).find() && !INSTEAD.matcher(rest).find();
    }

    /** Un fisioterapeuta pide ver a sus colegas y ninguna pantalla suya: no hay nada que abrir. */
    public static boolean unavailable(String message, Role role) {
        String text = normalize(message);
        return role == Role.PHYSIOTHERAPIST && WANTS_TO_SEE.matcher(text).find() && COLLEAGUES.matcher(text).find()
                && PHYSIOTHERAPIST.values().stream().noneMatch(page -> page.matcher(text).find());
    }

    /**
     * Fisioterapeuta que el paciente pide ver por su nombre ("muestrame a Mariana"), por si el modelo no lo busco.
     * Null si no pide ver nada, no nombra a nadie o el nombre coincide con varios.
     */
    public static Long named(String message, Map<Long, String> namesById) {
        String text = normalize(message);
        if (!WANTS_TO_SEE.matcher(text).find() || rejects(message)) {
            return null;
        }
        Set<String> said = Set.copyOf(Arrays.asList(text.split("[^a-z0-9]+")));
        Long best = null;
        long bestScore = 0;
        boolean tie = false;
        for (Map.Entry<Long, String> candidate : namesById.entrySet()) {
            long score = Arrays.stream(normalize(candidate.getValue()).split("[^a-z0-9]+"))
                    .filter(word -> word.length() >= MIN_NAME_LENGTH && said.contains(word)).count();
            if (score > bestScore) {
                best = candidate.getKey();
                bestScore = score;
                tie = false;
            } else if (score == bestScore && score > 0) {
                tie = true;
            }
        }
        return tie ? null : best;
    }

    private static Pattern words(String alternatives) {
        return Pattern.compile("\\b(" + alternatives + ")\\b");
    }

    private static String normalize(String message) {
        return message == null ? "" : Normalizer.normalize(message, Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT).replace('’', '\'').replaceAll("\\s+", " ");
    }
}
