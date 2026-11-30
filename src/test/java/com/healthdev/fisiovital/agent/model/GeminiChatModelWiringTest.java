package com.healthdev.fisiovital.agent.model;

import com.healthdev.fisiovital.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** La aplicacion usa GeminiChatModel y no el ChatModel de la autoconfiguracion. */
class GeminiChatModelWiringTest extends IntegrationTestBase {

    @Autowired
    private List<ChatModel> chatModels;

    @Test
    void theApplicationUsesTheModelThatHidesTheReasoning() {
        assertThat(chatModels).singleElement().isInstanceOf(GeminiChatModel.class);
    }
}
