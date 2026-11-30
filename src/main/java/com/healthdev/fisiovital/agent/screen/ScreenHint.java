package com.healthdev.fisiovital.agent.screen;

import com.healthdev.fisiovital.agent.dto.AgentAction;

/**
 * Pantalla que corresponde a las herramientas usadas en el mensaje actual, con sus ids reales. Las herramientas se
 * ejecutan en el mismo hilo que la peticion (igual que el usuario autenticado), por eso basta un ThreadLocal. Fuera
 * de un mensaje del asistente (pruebas, MCP) no guarda nada.
 */
public final class ScreenHint {

    private static final ThreadLocal<ScreenHint> CURRENT = new ThreadLocal<>();

    private AgentAction action;

    private ScreenHint() {
    }

    public static void start() {
        CURRENT.set(new ScreenHint());
    }

    public static void clear() {
        CURRENT.remove();
    }

    /** La ultima herramienta con pantalla gana: es el paso mas reciente del flujo. */
    public static void suggest(String page, Long physiotherapistId, String date, String specialty) {
        ScreenHint hint = CURRENT.get();
        if (hint != null) {
            hint.action = new AgentAction(page, physiotherapistId, date, specialty);
        }
    }

    /** Ficha de un paciente; sin nombre, la lista. */
    public static void suggestPatient(String patientName) {
        ScreenHint hint = CURRENT.get();
        if (hint != null) {
            hint.action = new AgentAction("PATIENTS", null, null, null, patientName);
        }
    }

    public static void suggest(String page) {
        suggest(page, null, null, null);
    }

    /** Para consultas de apoyo: no reemplaza la pantalla de otra herramienta. */
    public static void suggestIfEmpty(String page) {
        ScreenHint hint = CURRENT.get();
        if (hint != null && hint.action == null) {
            suggest(page);
        }
    }

    public static AgentAction current() {
        ScreenHint hint = CURRENT.get();
        return hint == null ? null : hint.action;
    }
}
