package org.example.billreader.service;

import org.example.billreader.ai.AiProvider;
import org.example.billreader.ai.AiProviderException;
import org.example.billreader.ai.ChatMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Answers an uploaded questions CSV (e.g. {@code level2.csv}) for the uploaded bills.
 * <p>
 * The CSV must have exactly the columns {@code bill_id,question_id,question,answer}. A row's
 * {@code bill_id} is matched to an uploaded bill whose file name without extension is the same
 * (case-insensitive), e.g. {@code IESCO_0002} matches {@code IESCO_0002.png}. All questions for one
 * bill are sent to the AI in a single request, and bills are answered in parallel. Rows for bills
 * that were not uploaded keep an empty answer. The output has the same columns and rows, in order.
 */
@Service
public class QuestionnaireService {

    private static final Logger log = LoggerFactory.getLogger(QuestionnaireService.class);

    /** Required header, in this order. */
    public static final List<String> COLUMNS = List.of("bill_id", "question_id", "question", "answer");
    private static final int BILL = 0, ID = 1, QUESTION = 2, ANSWER = 3;

    private static final String ANSWER_PROMPT = """
            Answer each of the following questions about this electricity bill, using only what is
            printed on the bill (including any 12-month consumption / payment history table).

            Rules for every answer:
            - Plain text, no Markdown, at most 3 sentences.
            - Give the concrete figures (units in kWh, amounts with currency, months) and, for
              calculations (averages, differences, estimates), the result plus a short "how".
            - If the bill does not show the information needed, say so briefly instead of guessing.
            - The privacy rule still applies: never include personal or identifying information.

            Reply with JSON only: one object whose keys are the question ids below and whose values
            are the answer strings. No code fences, no other text.

            Questions:
            %s
            """;

    private final AiProvider ai;
    private final BillService billService;
    private final JsonMapper json = JsonMapper.builder().build();
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    /** Answers per (uploaded bill, question set), so repeated downloads don't call the AI again. */
    private final Map<String, Map<String, String>> cache = new ConcurrentHashMap<>();

    public QuestionnaireService(AiProvider ai, BillService billService) {
        this.ai = ai;
        this.billService = billService;
    }

    /**
     * Returns the questions CSV with the answer column filled in.
     *
     * @throws IllegalArgumentException if the CSV is not in the expected format
     */
    public String answer(String csvText) {
        List<List<String>> rows = parseAndValidate(csvText);
        List<List<String>> data = rows.subList(1, rows.size());

        // bill_id -> (question_id -> question), in file order
        Map<String, Map<String, String>> questionsByBill = new LinkedHashMap<>();
        for (List<String> row : data) {
            questionsByBill.computeIfAbsent(row.get(BILL), k -> new LinkedHashMap<>())
                    .put(row.get(ID), row.get(QUESTION));
        }

        Map<String, BillRecord> uploaded = latestUploadsByName();
        Map<String, CompletableFuture<Map<String, String>>> pending = new LinkedHashMap<>();
        questionsByBill.forEach((billId, questions) -> {
            BillRecord record = uploaded.get(billId.toLowerCase(Locale.ROOT));
            if (record != null) {
                pending.put(billId, CompletableFuture.supplyAsync(
                        () -> answersFor(billId, record, questions), executor));
            }
        });

        Map<String, Map<String, String>> answers = new HashMap<>();
        try {
            pending.forEach((billId, future) -> answers.put(billId, future.join()));
        } catch (CompletionException e) {
            throw e.getCause() instanceof RuntimeException re ? re : e;
        }

        StringBuilder out = new StringBuilder();
        Csv.appendRow(out, COLUMNS);
        for (List<String> row : data) {
            Map<String, String> billAnswers = answers.get(row.get(BILL));
            List<String> filled = new ArrayList<>(row);
            filled.set(ANSWER, billAnswers == null ? "" : billAnswers.getOrDefault(row.get(ID), ""));
            Csv.appendRow(out, filled);
        }
        return out.toString();
    }

    /** Parses the CSV and checks the header, column count and required values of every row. */
    private static List<List<String>> parseAndValidate(String csvText) {
        if (csvText == null || csvText.isBlank()) {
            throw new IllegalArgumentException("The questions CSV is empty.");
        }
        List<List<String>> rows = Csv.parse(csvText);

        List<String> header = rows.getFirst().stream().map(String::trim).toList();
        if (!header.equals(COLUMNS)) {
            throw new IllegalArgumentException("Invalid questions CSV: the header must be exactly '"
                    + String.join(",", COLUMNS) + "' but was '" + String.join(",", header) + "'.");
        }
        if (rows.size() < 2) {
            throw new IllegalArgumentException("Invalid questions CSV: it has no question rows.");
        }

        java.util.Set<String> seen = new java.util.HashSet<>();
        for (int i = 1; i < rows.size(); i++) {
            int line = i + 1;
            List<String> row = rows.get(i);
            if (row.size() != COLUMNS.size()) {
                throw new IllegalArgumentException("Invalid questions CSV: row " + line + " has "
                        + row.size() + " columns, expected " + COLUMNS.size() + ".");
            }
            row.set(BILL, row.get(BILL).trim());
            row.set(ID, row.get(ID).trim());
            for (int c : new int[]{BILL, ID, QUESTION}) {
                if (row.get(c).isBlank()) {
                    throw new IllegalArgumentException("Invalid questions CSV: row " + line
                            + " has an empty " + COLUMNS.get(c) + ".");
                }
            }
            if (!seen.add(row.get(BILL) + '\n' + row.get(ID))) {
                throw new IllegalArgumentException("Invalid questions CSV: row " + line + " repeats "
                        + row.get(ID) + " for " + row.get(BILL) + ".");
            }
        }
        return rows;
    }

    private Map<String, String> answersFor(String billId, BillRecord record, Map<String, String> questions) {
        String cacheKey = record.billId() + '\n' + questions;
        Map<String, String> cached = cache.get(cacheKey);
        if (cached != null) return cached;

        StringBuilder list = new StringBuilder();
        questions.forEach((id, q) -> list.append(id).append(": ").append(q).append('\n'));
        String reply = ai.chat(BillService.SYSTEM_PROMPT, List.of(ChatMessage.user(
                ANSWER_PROMPT.formatted(list),
                new ChatMessage.Image(record.contentType(), record.image()))));

        Map<String, String> result = new HashMap<>();
        try {
            JsonNode node = json.readTree(stripToObject(reply));
            for (String id : questions.keySet()) {
                JsonNode value = node.get(id);
                if (value != null && !value.isNull()) result.put(id, value.asString().trim());
            }
        } catch (JacksonException e) {
            log.warn("AI returned invalid JSON answers for {}: {}", billId, e.getOriginalMessage());
            throw new AiProviderException(AiProviderException.Kind.OTHER,
                    "The AI did not return valid answers for " + billId + ". Please try again.");
        }
        cache.put(cacheKey, result);
        return result;
    }

    /** Most recent upload for each file name without extension, keyed in lower case. */
    private Map<String, BillRecord> latestUploadsByName() {
        Map<String, BillRecord> byName = new HashMap<>();
        for (BillRecord r : billService.records()) { // oldest first, so later uploads win
            if (r.fileName() == null || r.image() == null) continue;
            String name = Path.of(r.fileName()).getFileName().toString();
            int dot = name.lastIndexOf('.');
            if (dot > 0) name = name.substring(0, dot);
            byName.put(name.trim().toLowerCase(Locale.ROOT), r);
        }
        return byName;
    }

    private static String stripToObject(String text) {
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        return start >= 0 && end > start ? text.substring(start, end + 1) : text;
    }

    /** Minimal RFC 4180 reader/writer. */
    static final class Csv {
        private Csv() {}

        static List<List<String>> parse(String text) {
            if (text.startsWith("﻿")) text = text.substring(1);
            List<List<String>> rows = new ArrayList<>();
            List<String> row = new ArrayList<>();
            StringBuilder field = new StringBuilder();
            boolean quoted = false;
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                if (quoted) {
                    if (c == '"') {
                        if (i + 1 < text.length() && text.charAt(i + 1) == '"') { field.append('"'); i++; }
                        else quoted = false;
                    } else {
                        field.append(c);
                    }
                } else if (c == '"') {
                    quoted = true;
                } else if (c == ',') {
                    row.add(field.toString());
                    field.setLength(0);
                } else if (c == '\n' || c == '\r') {
                    if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') i++;
                    row.add(field.toString());
                    field.setLength(0);
                    if (!(row.size() == 1 && row.getFirst().isEmpty())) rows.add(row);
                    row = new ArrayList<>();
                } else {
                    field.append(c);
                }
            }
            if (quoted) throw new IllegalArgumentException("Invalid questions CSV: a quoted field is not closed.");
            row.add(field.toString());
            if (!(row.size() == 1 && row.getFirst().isEmpty())) rows.add(row);
            return rows;
        }

        /** Quotes a field only when needed, like the input file; neutralises spreadsheet formulas. */
        static void appendRow(StringBuilder out, List<String> row) {
            for (int i = 0; i < row.size(); i++) {
                if (i > 0) out.append(',');
                String v = row.get(i) == null ? "" : row.get(i);
                if (!v.isEmpty() && "=+@\t\r".indexOf(v.charAt(0)) >= 0) v = "'" + v;
                if (v.contains(",") || v.contains("\"") || v.contains("\n") || v.contains("\r")) {
                    v = '"' + v.replace("\"", "\"\"") + '"';
                }
                out.append(v);
            }
            out.append('\n');
        }
    }
}
