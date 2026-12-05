package org.example.billreader.ai;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Any OpenAI-compatible Chat Completions API (OpenAI, Azure OpenAI, Ollama, Groq, OpenRouter,
 * Gemini's OpenAI endpoint, ...). Active when {@code ai.provider=openai}.
 */
@Component
@ConditionalOnProperty(name = "ai.provider", havingValue = "openai")
public class OpenAiCompatibleProvider implements AiProvider {

    private final RestClient http;
    private final AiProperties.OpenAi config;
    private final int maxTokens;

    public OpenAiCompatibleProvider(AiProperties properties) {
        this.config = properties.openai();
        this.maxTokens = properties.maxTokens();
        if (config.model() == null || config.model().isBlank()) {
            throw new IllegalStateException("ai.openai.model must be set when ai.provider=openai");
        }

        String baseUrl = config.baseUrl().replaceAll("/+$", "");
        RestClient.Builder b = RestClient.builder().baseUrl(baseUrl);
        if (config.apiKey() != null && !config.apiKey().isBlank()) {
            b.defaultHeader("Authorization", "Bearer " + config.apiKey());
        }
        this.http = b.build();
    }

    @Override
    public String name() {
        return "OpenAI-compatible";
    }

    @Override
    public String chat(String systemPrompt, List<ChatMessage> history) {
        List<Map<String, Object>> messages = new ArrayList<>();
        messages.add(Map.of("role", "system", "content", systemPrompt));
        for (ChatMessage m : history) {
            messages.add(toMessage(m));
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", config.model());
        body.put("max_completion_tokens", maxTokens);
        body.put("messages", messages);

        ChatResponse response;
        try {
            response = http.post()
                    .uri("/chat/completions")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(ChatResponse.class);
        } catch (RestClientResponseException e) {
            throw translate(e);
        }

        if (response == null || response.choices() == null || response.choices().isEmpty()) {
            throw new AiProviderException(AiProviderException.Kind.OTHER, "Empty response from AI provider.");
        }
        ChatResponse.Message msg = response.choices().get(0).message();
        if (msg != null && msg.refusal() != null && !msg.refusal().isBlank()) {
            throw new AiProviderException(AiProviderException.Kind.REFUSAL, msg.refusal());
        }
        return msg == null || msg.content() == null ? "" : msg.content().trim();
    }

    private static Map<String, Object> toMessage(ChatMessage m) {
        if (m.role() == ChatMessage.Role.ASSISTANT) {
            return Map.of("role", "assistant", "content", m.text());
        }
        if (!m.hasImage()) {
            return Map.of("role", "user", "content", m.text());
        }
        String dataUrl = "data:" + m.image().mediaType() + ";base64,"
                + Base64.getEncoder().encodeToString(m.image().data());
        return Map.of("role", "user", "content", List.of(
                Map.of("type", "image_url", "image_url", Map.of("url", dataUrl)),
                Map.of("type", "text", "text", m.text())));
    }

    private static AiProviderException translate(RestClientResponseException e) {
        int status = e.getStatusCode().value();
        AiProviderException.Kind kind =
                status == HttpStatus.UNAUTHORIZED.value() || status == HttpStatus.FORBIDDEN.value()
                        ? AiProviderException.Kind.AUTHENTICATION
                        : status == HttpStatus.TOO_MANY_REQUESTS.value()
                                ? AiProviderException.Kind.RATE_LIMIT
                                : AiProviderException.Kind.OTHER;
        String detail = e.getResponseBodyAsString();
        return new AiProviderException(kind, status + " " + (detail.isBlank() ? e.getStatusText() : detail), e);
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ChatResponse(List<Choice> choices) {
        @JsonIgnoreProperties(ignoreUnknown = true)
        record Choice(Message message) {}

        @JsonIgnoreProperties(ignoreUnknown = true)
        record Message(String content, String refusal) {}
    }
}
