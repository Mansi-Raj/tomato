package com.mansi.tomato_backend.support;

import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.googleai.GoogleAiGeminiChatModel;
import dev.langchain4j.service.AiServices;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class SupportConfig {

    @Bean
    @ConditionalOnExpression("!'${app.gemini.api-key:}'.isBlank() && !'${app.gemini.api-key:}'.startsWith('your_')")
    public ChatModel geminiChatModel(
            @Value("${app.gemini.api-key}") String apiKey,
            @Value("${app.gemini.model:gemini-2.5-flash}") String modelName) {
        return GoogleAiGeminiChatModel.builder()
                .apiKey(apiKey)
                .modelName(modelName)
                .temperature(0.1) // Low temperature keeps answers factual and grounded
                .build();
    }

    @Bean
    @ConditionalOnExpression("!'${app.gemini.api-key:}'.isBlank() && !'${app.gemini.api-key:}'.startsWith('your_')")
    public SupportAssistant supportAssistant(ChatModel geminiChatModel, OrderSupportTools orderSupportTools) {
        return AiServices.builder(SupportAssistant.class)
                .chatModel(geminiChatModel)
                .tools(orderSupportTools)
                .build();
    }
}