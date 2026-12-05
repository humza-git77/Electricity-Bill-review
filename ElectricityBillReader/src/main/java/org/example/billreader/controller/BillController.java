package org.example.billreader.controller;

import org.example.billreader.ai.AiProvider;
import org.example.billreader.ai.AiProviderException;
import org.example.billreader.ocr.OcrException;
import org.example.billreader.model.Dtos.AskRequest;
import org.example.billreader.model.Dtos.AskResponse;
import org.example.billreader.model.Dtos.ErrorResponse;
import org.example.billreader.model.Dtos.UploadResponse;
import org.example.billreader.service.BillRecord;
import org.example.billreader.service.BillService;
import org.example.billreader.service.BillSession;
import org.example.billreader.service.Csv;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

@RestController
@RequestMapping("/api/bills")
public class BillController {

    private static final Logger log = LoggerFactory.getLogger(BillController.class);
    private static final long MAX_IMAGE_BYTES = 5L * 1024 * 1024; // common provider image limit

    private final BillService billService;
    private final AiProvider ai;

    public BillController(BillService billService, AiProvider ai) {
        this.billService = billService;
        this.ai = ai;
    }

    /** Upload a bill image (PNG; JPEG/WEBP also accepted). Returns a bill id and an extracted summary. */
    @PostMapping(consumes = "multipart/form-data")
    public ResponseEntity<?> upload(@RequestParam("file") MultipartFile file) throws IOException {
        if (file.isEmpty()) {
            return bad("Please choose a file to upload.");
        }
        if (!BillService.isSupported(file.getContentType())) {
            return bad("Unsupported file type '" + file.getContentType() + "'. Please upload a PNG image.");
        }
        if (file.getSize() > MAX_IMAGE_BYTES) {
            return bad("Image is larger than 5 MB. Please upload a smaller image.");
        }

        BillService.UploadResult result = billService.upload(
                file.getOriginalFilename(), file.getContentType(), file.getBytes());
        BillSession session = result.session();
        return ResponseEntity.ok(new UploadResponse(
                session.id(), session.fileName(), result.summary(), result.extracted()));
    }

    /**
     * CSV in the level1.csv format, {@code bill_id,json}: one row per uploaded bill, where bill_id is
     * the file name without extension and json is the extracted bill body. If a file was uploaded
     * more than once, only its latest upload is included.
     */
    @GetMapping(value = "/export.csv", produces = "text/csv")
    public ResponseEntity<byte[]> exportCsv() {
        StringBuilder csv = new StringBuilder();
        Csv.appendRow(csv, List.of("bill_id", "json"));
        for (BillRecord r : billService.latestByBillId().values()) {
            Csv.appendRow(csv, List.of(r.fileBillId(), r.json()));
        }
        return csvDownload("level1.csv", csv);
    }

    /**
     * CSV in the level2.csv format, {@code bill_id,question_id,question,answer}: every question asked
     * in the chat about an uploaded bill, with the AI's answer. Question ids are Q1, Q2, ... per bill,
     * in the order asked.
     */
    @GetMapping(value = "/questions.csv", produces = "text/csv")
    public ResponseEntity<byte[]> questionsCsv() {
        StringBuilder csv = new StringBuilder();
        Csv.appendRow(csv, List.of("bill_id", "question_id", "question", "answer"));
        billService.askedQuestions().forEach((billId, questions) -> {
            for (int i = 0; i < questions.size(); i++) {
                BillService.AskedQuestion q = questions.get(i);
                Csv.appendRow(csv, List.of(billId, "Q" + (i + 1), q.question(), q.answer()));
            }
        });
        return csvDownload("level2.csv", csv);
    }

    /** Ask a question about an uploaded bill. Earlier questions and answers are kept as context. */
    @PostMapping("/{billId}/questions")
    public ResponseEntity<?> ask(@PathVariable String billId, @RequestBody AskRequest request) {
        if (request == null || request.question() == null || request.question().isBlank()) {
            return bad("Question must not be empty.");
        }
        if (billService.find(billId).isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(new ErrorResponse("Bill not found. Please upload it again."));
        }
        String answer = billService.ask(billId, request.question().trim());
        return ResponseEntity.ok(new AskResponse(request.question(), answer));
    }

    @DeleteMapping("/{billId}")
    public ResponseEntity<Void> delete(@PathVariable String billId) {
        billService.delete(billId);
        return ResponseEntity.noContent().build();
    }

    // ---- error handling -------------------------------------------------

    @ExceptionHandler(AiProviderException.class)
    public ResponseEntity<ErrorResponse> onAi(AiProviderException e) {
        String provider = ai.name();
        return switch (e.kind()) {
            case AUTHENTICATION -> {
                log.error("{} authentication failed", provider, e);
                yield ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(new ErrorResponse(
                        "Backend is not authenticated with the " + provider + " API. Check the ai.* API key settings."));
            }
            case RATE_LIMIT -> ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .body(new ErrorResponse(provider + " API rate limit reached. Please try again shortly."));
            case REFUSAL -> ResponseEntity.unprocessableEntity()
                    .body(new ErrorResponse("The AI declined to answer: " + e.getMessage()));
            case OTHER -> {
                log.error("{} API error", provider, e);
                yield ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                        .body(new ErrorResponse(provider + " API error: " + e.getMessage()));
            }
        };
    }

    @ExceptionHandler(OcrException.class)
    public ResponseEntity<ErrorResponse> onOcr(OcrException e) {
        log.error("OCR failed", e);
        return ResponseEntity.unprocessableEntity()
                .body(new ErrorResponse("Could not read text from the bill image: " + e.getMessage()));
    }

    @ExceptionHandler({IllegalArgumentException.class, IllegalStateException.class})
    public ResponseEntity<ErrorResponse> onIllegal(RuntimeException e) {
        return ResponseEntity.unprocessableEntity().body(new ErrorResponse(e.getMessage()));
    }

    private static ResponseEntity<byte[]> csvDownload(String fileName, CharSequence csv) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(fileName).build().toString())
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .body(csv.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static ResponseEntity<ErrorResponse> bad(String msg) {
        return ResponseEntity.badRequest().body(new ErrorResponse(msg));
    }
}
