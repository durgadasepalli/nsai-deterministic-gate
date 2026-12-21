package com.durgaprasad.nsai.demo;

import com.durgaprasad.nsai.llm.LlmClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;

import java.util.List;

/**
 * Spring AI {@link ChatModel} backed by the demo's {@link LlmClient} (mock or Ollama), so the
 * Spring AI demo runs without an API key or a Spring AI model starter.
 */
class LlmClientChatModel implements ChatModel {

    private final LlmClient llmClient;

    LlmClientChatModel(LlmClient llmClient) {
        this.llmClient = llmClient;
    }

    @Override
    public ChatResponse call(Prompt prompt) {
        String answer = llmClient.complete(prompt.getContents());
        return new ChatResponse(List.of(new Generation(new AssistantMessage(answer))));
    }
}
