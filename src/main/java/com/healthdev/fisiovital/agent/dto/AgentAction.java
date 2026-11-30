package com.healthdev.fisiovital.agent.dto;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;

/**
 * Pantalla que el asistente abre en la Web App (asistente por voz): el front traduce page a una ruta y la abre.
 * Los campos opcionales afinan la pantalla: el fisioterapeuta del perfil, el dia de sus horarios o de la agenda, la
 * especialidad del buscador o el paciente de la ficha (este ultimo lo ponen las herramientas, con su nombre exacto).
 */
public record AgentAction(
        @JsonPropertyDescription("Pantalla a abrir, una de las de la seccion # PANTALLA; null si no hay que cambiar")
        String page,
        @JsonPropertyDescription("Id del fisioterapeuta (solo para PHYSIOTHERAPIST_PROFILE)")
        Long physiotherapistId,
        @JsonPropertyDescription("Dia a mostrar en formato AAAA-MM-DD (solo para PHYSIOTHERAPIST_PROFILE y AGENDA)")
        String date,
        @JsonPropertyDescription("Especialidad en mayusculas para filtrar (solo para PHYSIOTHERAPISTS)")
        String specialty,
        @JsonPropertyDescription("Dejalo en null: lo completa el sistema")
        String patientName) {

    public AgentAction(String page, Long physiotherapistId, String date, String specialty) {
        this(page, physiotherapistId, date, specialty, null);
    }
}
