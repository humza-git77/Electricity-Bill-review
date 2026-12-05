package org.example.billreader.ai;

/** A provider-neutral failure from an AI provider call. */
public class AiProviderException extends RuntimeException {

    public enum Kind { AUTHENTICATION, RATE_LIMIT, REFUSAL, OTHER }

    private final Kind kind;

    public AiProviderException(Kind kind, String message, Throwable cause) {
        super(message, cause);
        this.kind = kind;
    }

    public AiProviderException(Kind kind, String message) {
        this(kind, message, null);
    }

    public Kind kind() {
        return kind;
    }
}
