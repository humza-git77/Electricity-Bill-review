package org.example.billreader.ai;

import java.util.List;

/**
 * A chat-capable AI model that can read images. Implementations are selected with the
 * {@code ai.provider} property in application.properties.
 */
public interface AiProvider {

    /** Short name used in logs and error messages, e.g. "Anthropic" or "OpenAI". */
    String name();

    /**
     * Sends the conversation and returns the assistant's text reply.
     *
     * @param systemPrompt instructions for the model
     * @param history      the conversation so far; the last message is the new user turn
     * @throws AiProviderException if the provider call fails or the model declines to answer
     */
    String chat(String systemPrompt, List<ChatMessage> history);
}
