package org.example.billreader.ocr;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * OCR settings from application.properties ({@code ocr.*}).
 *
 * @param enabled        true = read bills with Tesseract and send the text to the AI;
 *                       false = send the bill image to the AI (the model must support images)
 * @param command        Tesseract executable, e.g. {@code tesseract} or a full path on Windows
 * @param language       Tesseract language(s), e.g. {@code eng} or {@code eng+urd}
 * @param psm            Tesseract page segmentation mode (6 = a single uniform block of text)
 * @param timeoutSeconds how long one OCR run may take
 */
@ConfigurationProperties(prefix = "ocr")
public record OcrProperties(Boolean enabled, String command, String language, Integer psm, Integer timeoutSeconds) {

    public OcrProperties {
        if (enabled == null) enabled = true;
        if (command == null || command.isBlank()) command = "tesseract";
        if (language == null || language.isBlank()) language = "eng";
        if (psm == null) psm = 6;
        if (timeoutSeconds == null) timeoutSeconds = 60;
    }
}
