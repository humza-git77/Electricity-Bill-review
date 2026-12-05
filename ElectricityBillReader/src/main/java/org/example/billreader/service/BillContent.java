package org.example.billreader.service;

import org.example.billreader.ai.ChatMessage;

/**
 * What the AI is given to read a bill: either the bill image, or the text that OCR read from it.
 */
public record BillContent(ChatMessage.Image image, String ocrText) {

    public static BillContent ofImage(String contentType, byte[] bytes) {
        return new BillContent(new ChatMessage.Image(contentType, bytes), null);
    }

    public static BillContent ofOcrText(String text) {
        return new BillContent(null, text);
    }

    public boolean isOcr() {
        return ocrText != null;
    }

    /** The first user turn: the bill (image or OCR text) followed by the instructions. */
    public ChatMessage withPrompt(String prompt) {
        if (!isOcr()) return ChatMessage.user(prompt, image);
        return ChatMessage.user("""
                Text read from the electricity bill image by OCR:
                <bill_ocr_text>
                %s
                </bill_ocr_text>

                %s""".formatted(ocrText, prompt));
    }
}
