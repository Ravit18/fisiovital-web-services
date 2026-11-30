package com.healthdev.fisiovital.agent.memory;

import com.healthdev.fisiovital.agent.answer.AnswerReader;
import com.healthdev.fisiovital.agent.dto.AgentAnswer;
import com.healthdev.fisiovital.model.ChatMessage;
import com.healthdev.fisiovital.model.Conversation;
import com.healthdev.fisiovital.model.MessageSender;
import com.healthdev.fisiovital.repository.ChatMessageRepository;
import com.healthdev.fisiovital.repository.ConversationRepository;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Chat Memory de Spring AI respaldada por las tablas conversations/chat_messages (US17-US20): el historial
 * sobrevive reinicios y se limita a los ultimos {@value #WINDOW} mensajes. El id de conversacion es el de la
 * entidad Conversation.
 */
@Component
public class DatabaseChatMemory implements ChatMemory {

    static final int WINDOW = 20;

    private final ConversationRepository conversationRepository;
    private final ChatMessageRepository chatMessageRepository;
    private final MessageSource messageSource;

    public DatabaseChatMemory(ConversationRepository conversationRepository,
                              ChatMessageRepository chatMessageRepository, MessageSource messageSource) {
        this.conversationRepository = conversationRepository;
        this.chatMessageRepository = chatMessageRepository;
        this.messageSource = messageSource;
    }

    @Override
    public void add(String conversationId, List<Message> messages) {
        Conversation conversation = conversationRepository.findById(Long.valueOf(conversationId)).orElseThrow();
        for (Message message : messages) {
            MessageSender sender = switch (message) {
                case UserMessage ignored -> MessageSender.USER;
                case AssistantMessage ignored -> MessageSender.ASSISTANT;
                default -> null;
            };
            if (sender != null && message.getText() != null) {
                String text = sender == MessageSender.ASSISTANT ? storedReply(message.getText()) : message.getText();
                chatMessageRepository.save(conversation.addMessage(sender, text, LocalDateTime.now()));
            }
        }
        conversationRepository.save(conversation);
    }

    /**
     * El modelo responde con salida estructurada ({"reply": "...", "choices": [...]}); en el historial se guarda
     * el texto y, si ofrecio opciones, una linea final "[opciones: a | b]" para que el modelo recuerde que
     * ofrecio y el historial pueda volver a mostrarlas. Nunca se guarda el texto crudo: el modelo lo volveria a
     * leer en el siguiente mensaje y lo copiaria.
     */
    private String storedReply(String text) {
        AgentAnswer answer = AnswerReader.read(text);
        String reply = answer.reply().isEmpty()
                ? messageSource.getMessage("assistant.reply.unreadable", null, LocaleContextHolder.getLocale())
                : answer.reply();
        return withChoices(reply, answer.choices());
    }

    private static String withChoices(String reply, List<String> choices) {
        List<String> options = choices == null ? List.of() : choices.stream()
                .filter(c -> !c.isBlank()).map(c -> c.strip().replace("|", "/")).toList();
        return options.isEmpty() ? reply : reply + ChoicesLine.format(options);
    }

    @Override
    public List<Message> get(String conversationId) {
        List<ChatMessage> latest = chatMessageRepository.findByConversationIdOrderByCreatedAtDescIdDesc(
                Long.valueOf(conversationId), PageRequest.of(0, WINDOW));
        List<Message> messages = new ArrayList<>();
        for (int i = latest.size() - 1; i >= 0; i--) {
            ChatMessage m = latest.get(i);
            if (m.getSender() == MessageSender.USER) {
                messages.add(new UserMessage(m.getContent()));
                continue;
            }
            ChoicesLine.Parsed stored = ChoicesLine.parseClean(m.getContent());
            if (!stored.text().isEmpty()) {
                messages.add(new AssistantMessage(withChoices(stored.text(), stored.choices())));
            }
        }
        return messages;
    }

    @Override
    public void clear(String conversationId) {
        // El historial se conserva como registro de la conversacion; solo vence por inactividad.
    }
}
