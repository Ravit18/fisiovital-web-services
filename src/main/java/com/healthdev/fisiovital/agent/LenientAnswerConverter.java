package com.healthdev.fisiovital.agent;

import com.healthdev.fisiovital.agent.answer.AnswerReader;
import com.healthdev.fisiovital.agent.dto.AgentAnswer;

import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.ai.converter.StructuredOutputConverter;

/**
 * Pide al modelo el formato de {@link AgentAnswer} y lee su salida con {@link AnswerReader}: acepta JSON mal formado
 * o texto plano, y nunca deja pasar el texto crudo.
 */
class LenientAnswerConverter implements StructuredOutputConverter<AgentAnswer> {

    private final BeanOutputConverter<AgentAnswer> format = new BeanOutputConverter<>(AgentAnswer.class);

    @Override
    public AgentAnswer convert(String source) {
        return AnswerReader.read(source);
    }

    @Override
    public String getFormat() {
        return format.getFormat();
    }
}
