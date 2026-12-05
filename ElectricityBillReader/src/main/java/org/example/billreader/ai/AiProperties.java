package org.example.billreader.ai;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * AI settings from application.properties ({@code ai.*}).
 *
 * @param provider  which provider to use: {@code anthropic} or {@code openai}
 * @param maxTokens maximum tokens in a reply
 */
@ConfigurationProperties(prefix = "ai")
public record AiProperties(String provider, Integer maxTokens, Anthropic anthropic, OpenAi openai) {

    public AiProperties {
        if (provider == null || provider.isBlank()) provider = "anthropic";
        if (maxTokens == null) maxTokens = 16000;
        if (anthropic == null) anthropic = new Anthropic(null, null, null, null, null);
        if (openai == null) openai = new OpenAi(null, null, null);
    }

    /**
     * @param model     model id
     * @param apiKey    API key; blank means read ANTHROPIC_API_KEY / `ant auth login` from the environment
     * @param baseUrl   optional API base URL override
     * @param effort    low | medium | high | xhigh | max (blank = model default)
     * @param fallbacks retry refused requests on a fallback model (server-side fallback beta)
     */
    public record Anthropic(String model, String apiKey, String baseUrl, String effort, Boolean fallbacks) {
        public Anthropic {
            if (model == null || model.isBlank()) model = "claude-opus-5-5";
            if (fallbacks == null) fallbacks = true;
        }
    }

    /**
     * Any OpenAI-compatible Chat Completions API (OpenAI, Azure OpenAI, Ollama, Groq, OpenRouter, ...).
     *
     * @param model   model id (must support image input)
     * @param apiKey  API key; may be blank for local servers such as Ollama
     * @param baseUrl API base URL, up to and including the version segment (e.g. https://api.openai.com/v1)
     */
    public record OpenAi(String model, String apiKey, String baseUrl) {
        public OpenAi {
            if (baseUrl == null || baseUrl.isBlank()) baseUrl = "https://api.openai.com/v1";
        }
    }
}
