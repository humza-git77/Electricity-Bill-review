package org.example.billreader.ai;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.errors.PermissionDeniedException;
import com.anthropic.errors.RateLimitException;
import com.anthropic.errors.UnauthorizedException;
import com.anthropic.models.beta.AnthropicBeta;
import com.anthropic.models.beta.messages.BetaBase64ImageSource;
import com.anthropic.models.beta.messages.BetaCacheControlEphemeral;
import com.anthropic.models.beta.messages.BetaContentBlockParam;
import com.anthropic.models.beta.messages.BetaImageBlockParam;
import com.anthropic.models.beta.messages.BetaMessage;
import com.anthropic.models.beta.messages.BetaMessageParam;
import com.anthropic.models.beta.messages.BetaOutputConfig;
import com.anthropic.models.beta.messages.BetaStopReason;
import com.anthropic.models.beta.messages.BetaTextBlockParam;
import com.anthropic.models.beta.messages.MessageCreateParams;
import jakarta.annotation.PreDestroy;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.stream.Collectors;

/** Claude, via the official Anthropic Java SDK. Active when {@code ai.provider=anthropic}. */
@Component
@ConditionalOnProperty(name = "ai.provider", havingValue = "anthropic", matchIfMissing = true)
public class AnthropicProvider implements AiProvider {

    private final AnthropicClient client;
    private final AiProperties.Anthropic config;
    private final long maxTokens;

    public AnthropicProvider(AiProperties properties) {
        this.config = properties.anthropic();
        this.maxTokens = properties.maxTokens();

        AnthropicOkHttpClient.Builder builder = AnthropicOkHttpClient.builder().fromEnv();
        if (notBlank(config.apiKey())) builder.apiKey(config.apiKey());
        if (notBlank(config.baseUrl())) builder.baseUrl(config.baseUrl());
        this.client = builder.build();
    }

    @PreDestroy
    void close() {
        client.close();
    }

    @Override
    public String name() {
        return "Anthropic";
    }

    @Override
    public String chat(String systemPrompt, List<ChatMessage> history) {
        MessageCreateParams.Builder params = MessageCreateParams.builder()
                .model(config.model())
                .maxTokens(maxTokens)
                .system(systemPrompt)
                .messages(toParams(history))
                // Cache the image + history prefix so follow-up questions are cheaper and faster.
                .cacheControl(BetaCacheControlEphemeral.builder().build());

        if (notBlank(config.effort())) {
            params.outputConfig(BetaOutputConfig.builder()
                    .effort(BetaOutputConfig.Effort.of(config.effort().trim().toLowerCase()))
                    .build());
        }
        if (config.fallbacks()) {
            // If a safety classifier declines, let the server retry on a fallback model.
            params.addBeta(AnthropicBeta.SERVER_SIDE_FALLBACK_2026_07_01).fallbacksDefault();
        }

        BetaMessage response;
        try {
            response = client.beta().messages().create(params.build());
        } catch (UnauthorizedException | PermissionDeniedException e) {
            throw new AiProviderException(AiProviderException.Kind.AUTHENTICATION, e.getMessage(), e);
        } catch (RateLimitException e) {
            throw new AiProviderException(AiProviderException.Kind.RATE_LIMIT, e.getMessage(), e);
        } catch (AnthropicServiceException e) {
            throw new AiProviderException(AiProviderException.Kind.OTHER, e.getMessage(), e);
        }

        if (response.stopReason().map(r -> r.equals(BetaStopReason.REFUSAL)).orElse(false)) {
            String why = response.stopDetails()
                    .flatMap(d -> d.explanation())
                    .orElse("The request was declined.");
            throw new AiProviderException(AiProviderException.Kind.REFUSAL, why);
        }

        return response.content().stream()
                .flatMap(block -> block.text().stream())
                .map(t -> t.text())
                .collect(Collectors.joining("\n"))
                .trim();
    }

    private static List<BetaMessageParam> toParams(List<ChatMessage> history) {
        List<BetaMessageParam> params = new ArrayList<>(history.size());
        for (ChatMessage m : history) {
            if (m.role() == ChatMessage.Role.ASSISTANT) {
                params.add(BetaMessageParam.ofAssistant(m.text()));
            } else if (m.hasImage()) {
                BetaImageBlockParam image = BetaImageBlockParam.builder()
                        .source(BetaBase64ImageSource.builder()
                                .mediaType(BetaBase64ImageSource.MediaType.of(m.image().mediaType()))
                                .data(Base64.getEncoder().encodeToString(m.image().data()))
                                .build())
                        .build();
                params.add(BetaMessageParam.ofUserOfContentBlockParams(List.of(
                        BetaContentBlockParam.ofImage(image),
                        BetaContentBlockParam.ofText(BetaTextBlockParam.builder().text(m.text()).build()))));
            } else {
                params.add(BetaMessageParam.ofUser(m.text()));
            }
        }
        return params;
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }
}
