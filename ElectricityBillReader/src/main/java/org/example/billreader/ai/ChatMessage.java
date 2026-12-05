package org.example.billreader.ai;

/**
 * A provider-neutral chat message. A user message may carry one image (the bill).
 */
public record ChatMessage(Role role, String text, Image image) {

    public enum Role { USER, ASSISTANT }

    /** Raw image bytes plus their MIME type (image/png, image/jpeg, image/webp). */
    public record Image(String mediaType, byte[] data) {}

    public static ChatMessage user(String text) {
        return new ChatMessage(Role.USER, text, null);
    }

    public static ChatMessage user(String text, Image image) {
        return new ChatMessage(Role.USER, text, image);
    }

    public static ChatMessage assistant(String text) {
        return new ChatMessage(Role.ASSISTANT, text, null);
    }

    public boolean hasImage() {
        return image != null;
    }
}
