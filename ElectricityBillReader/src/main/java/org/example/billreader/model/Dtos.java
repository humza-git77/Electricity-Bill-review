package org.example.billreader.model;

import tools.jackson.databind.JsonNode;

public final class Dtos {
    private Dtos() {}

    public record UploadResponse(String billId, String fileName, String summary, JsonNode extracted) {}

    public record AskRequest(String question) {}

    public record AskResponse(String question, String answer) {}

    public record ErrorResponse(String error) {}
}
