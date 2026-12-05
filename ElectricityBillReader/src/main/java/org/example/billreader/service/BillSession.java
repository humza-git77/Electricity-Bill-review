package org.example.billreader.service;

import org.example.billreader.ai.ChatMessage;

import java.util.ArrayList;
import java.util.List;

/**
 * One uploaded bill plus its conversation with the AI provider. The first user message holds
 * the bill (its image, or its OCR text), so every follow-up question is answered with the bill in context.
 */
public class BillSession {
    private final String id;
    private final String fileName;
    private final List<ChatMessage> history = new ArrayList<>();

    public BillSession(String id, String fileName) {
        this.id = id;
        this.fileName = fileName;
    }

    public String id() { return id; }
    public String fileName() { return fileName; }
    public List<ChatMessage> history() { return history; }
}
