package org.example.billreader.service;

import org.example.billreader.ai.AiProvider;
import org.example.billreader.ai.ChatMessage;
import org.example.billreader.ocr.TesseractOcr;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class BillService {

    private static final String SYSTEM_PROMPT = """
            You are an assistant that reads electricity bills.
            The bill is given either as an image or as text read from the image by OCR. OCR text can
            contain misread characters, stray symbols and a scrambled layout: a label and its value may
            be on different lines or out of order. Use the surrounding labels and the bill's arithmetic
            to match values to labels, and treat a value you cannot match with confidence as unreadable.
            Read only the billing information: billing period, meter readings, units consumed,
            charges, taxes and payable amounts (and related dates such as the due date).
            Answer only from what is visible on the bill. If a value is not on the bill or is
            unreadable, say so plainly instead of guessing. Quote amounts with their currency and
            units (kWh, etc.) exactly as printed. Keep answers concise and use Markdown where it helps.

            Privacy rule (always applies, including in follow-up questions):
            never extract, repeat, transcribe or confirm personal information printed on the bill.
            This includes names (customer, father/husband name), addresses, CNIC or other national
            ID numbers, phone numbers, email addresses, and account, consumer, reference or
            customer ID numbers. If asked for any of these, reply that personal information is
            not extracted from the bill, and offer to help with the billing figures instead.
            """;

    private static final String SUMMARY_PROMPT = """
            The bill above is an electricity bill. Extract the billing details as a short Markdown summary
            with these headings where the information exists:
            - Billing Period (bill month, reading/issue dates)
            - Meter Readings (previous, present, multiplying factor if shown)
            - Units Consumed (kWh, including peak/off-peak if itemised)
            - Charges (itemised, e.g. energy cost, fixed charges, fuel/price adjustments)
            - Taxes & Duties (itemised, e.g. GST, electricity duty, income tax, TV fee)
            - Payable Amounts (amount within due date, due date, amount after due date, arrears)
            Omit headings for information that is not on the bill.
            Do not include any personal information: no names, addresses, CNICs, phone numbers,
            or account/consumer/reference numbers.
            If it is not an electricity bill, say so in one sentence.
            """;

    private static final Set<String> SUPPORTED_TYPES = Set.of("image/png", "image/jpeg", "image/webp");

    private final AiProvider ai;
    private final BillExtractor extractor;
    private final TesseractOcr ocr;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final Map<String, BillSession> sessions = new ConcurrentHashMap<>();
    /** Extracted data for every uploaded bill; kept even after a bill's chat is closed. */
    private final List<BillRecord> records = new CopyOnWriteArrayList<>();
    /** Questions asked in the chat, oldest first; kept even after a bill's chat is closed. */
    private final List<AskedQuestion> asked = new CopyOnWriteArrayList<>();

    public BillService(AiProvider ai, BillExtractor extractor, TesseractOcr ocr) {
        this.ai = ai;
        this.extractor = extractor;
        this.ocr = ocr;
    }

    /** Result of uploading a bill: its chat session, Markdown summary and extracted JSON. */
    public record UploadResult(BillSession session, String summary, JsonNode extracted) {}

    public static boolean isSupported(String contentType) {
        return contentType != null && SUPPORTED_TYPES.contains(contentType);
    }

    /**
     * Creates a session for the uploaded bill, asks the AI provider for a summary and, in parallel,
     * extracts the non-identifying billing data as JSON. With OCR enabled the bill is read once with
     * Tesseract and only its text is sent to the AI; otherwise the image itself is sent.
     */
    public UploadResult upload(String fileName, String contentType, byte[] bytes) {
        BillContent bill = ocr.enabled()
                ? BillContent.ofOcrText(ocr.read(bytes))
                : BillContent.ofImage(contentType, bytes);
        BillSession session = new BillSession(UUID.randomUUID().toString(), fileName);
        CompletableFuture<JsonNode> extraction =
                CompletableFuture.supplyAsync(() -> extractor.extract(bill), executor);

        String summary = send(session, bill.withPrompt(SUMMARY_PROMPT));
        JsonNode extracted;
        try {
            extracted = extraction.join();
        } catch (CompletionException e) {
            throw e.getCause() instanceof RuntimeException re ? re : e;
        }

        sessions.put(session.id(), session);
        records.add(new BillRecord(session.id(), fileName, Instant.now(), extractor.toJson(extracted)));
        return new UploadResult(session, summary, extracted);
    }

    /** Extracted data for all bills uploaded since the backend started, oldest first. */
    public List<BillRecord> records() {
        return List.copyOf(records);
    }

    /**
     * The latest upload for each CSV bill id (file name without extension), keyed in lower case,
     * in order of upload. A file uploaded more than once keeps only its latest upload.
     */
    public Map<String, BillRecord> latestByBillId() {
        Map<String, BillRecord> byId = new LinkedHashMap<>();
        for (BillRecord r : records) { // oldest first, so later uploads win
            String id = r.fileBillId().toLowerCase(Locale.ROOT);
            if (id.isEmpty()) continue;
            byId.remove(id); // re-insert so the order follows the latest upload
            byId.put(id, r);
        }
        return byId;
    }

    /** A question asked in the chat about an uploaded bill, with the AI's answer. */
    public record AskedQuestion(String fileBillId, String question, String answer) {}

    /**
     * Asks a follow-up question about a previously uploaded bill. Answered questions are recorded
     * for the level2 CSV export, even after the bill's chat is closed.
     */
    public String ask(String billId, String question) {
        BillSession session = find(billId)
                .orElseThrow(() -> new IllegalArgumentException("Unknown bill id: " + billId));
        String answer;
        synchronized (session) {
            answer = send(session, ChatMessage.user(question));
        }
        String fileBillId = BillRecord.fileBillId(session.fileName());
        if (!fileBillId.isEmpty()) asked.add(new AskedQuestion(fileBillId, question, answer));
        return answer;
    }

    /**
     * Every question asked so far, grouped by CSV bill id (file name without extension, matched
     * case-insensitively) in the order bills were first asked about, and within a bill in the order
     * asked. Asking the same question again about the same bill keeps one row with the latest answer.
     */
    public Map<String, List<AskedQuestion>> askedQuestions() {
        Map<String, Map<String, AskedQuestion>> byBill = new LinkedHashMap<>();
        for (AskedQuestion q : asked) {
            Map<String, AskedQuestion> questions =
                    byBill.computeIfAbsent(q.fileBillId().toLowerCase(Locale.ROOT), k -> new LinkedHashMap<>());
            String key = q.question().trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
            AskedQuestion first = questions.get(key);
            // keep the bill id spelling and position of the first ask, with the latest answer
            questions.put(key, first == null ? q : new AskedQuestion(first.fileBillId(), first.question(), q.answer()));
        }
        Map<String, List<AskedQuestion>> result = new LinkedHashMap<>();
        byBill.forEach((id, questions) -> {
            List<AskedQuestion> list = List.copyOf(questions.values());
            result.put(list.getFirst().fileBillId(), list);
        });
        return result;
    }

    public Optional<BillSession> find(String billId) {
        return Optional.ofNullable(sessions.get(billId));
    }

    /** Ends the bill's chat. Its extracted data and asked questions stay in the CSV exports. */
    public void delete(String billId) {
        sessions.remove(billId);
    }

    /** Sends the new user turn; history is only updated if the provider call succeeds. */
    private String send(BillSession session, ChatMessage userTurn) {
        List<ChatMessage> request = new ArrayList<>(session.history());
        request.add(userTurn);

        String answer = ai.chat(SYSTEM_PROMPT, request);

        session.history().add(userTurn);
        session.history().add(ChatMessage.assistant(answer));
        return answer;
    }
}
