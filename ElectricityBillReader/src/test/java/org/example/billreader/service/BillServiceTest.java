package org.example.billreader.service;

import org.example.billreader.ai.AiProvider;
import org.example.billreader.ai.ChatMessage;
import org.example.billreader.ocr.OcrProperties;
import org.example.billreader.ocr.TesseractOcr;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BillServiceTest {

    /** Fake AI: answers questions with "A1", "A2", ... and returns "{}" for the upload calls. */
    private final AtomicInteger answers = new AtomicInteger();
    private final AiProvider ai = new AiProvider() {
        @Override public String name() { return "test"; }
        @Override public String chat(String systemPrompt, List<ChatMessage> history) {
            return history.getLast().hasImage() ? "{}" : "A" + answers.incrementAndGet();
        }
    };
    private final BillService service = new BillService(ai, new BillExtractor(ai),
            new TesseractOcr(new OcrProperties(false, null, null, null, null)));

    @Test
    void recordsAskedQuestionsPerBillInOrderAsked() {
        String iesco = upload("IESCO_0002.png");
        String lesco = upload("LESCO_0001.png");

        service.ask(iesco, "What is the total?");      // A1
        service.ask(lesco, "When is it due?");         // A2
        service.ask(iesco, "How many units?");         // A3
        service.ask(iesco, "what is  the TOTAL? ");    // A4: same question again, keeps latest answer
        service.delete(iesco);                         // closing the chat keeps its questions
        String again = upload("iesco_0002.png");       // same bill uploaded again
        service.ask(again, "Any arrears?");            // A5

        Map<String, List<BillService.AskedQuestion>> asked = service.askedQuestions();

        assertEquals(List.of("IESCO_0002", "LESCO_0001"), List.copyOf(asked.keySet()));
        assertEquals(List.of(
                new BillService.AskedQuestion("IESCO_0002", "What is the total?", "A4"),
                new BillService.AskedQuestion("IESCO_0002", "How many units?", "A3"),
                new BillService.AskedQuestion("iesco_0002", "Any arrears?", "A5")), asked.get("IESCO_0002"));
        assertEquals(List.of(new BillService.AskedQuestion("LESCO_0001", "When is it due?", "A2")),
                asked.get("LESCO_0001"));
    }

    private String upload(String fileName) {
        return service.upload(fileName, "image/png", new byte[]{1}).session().id();
    }
}
