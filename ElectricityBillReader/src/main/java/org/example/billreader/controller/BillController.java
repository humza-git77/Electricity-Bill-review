package org.example.billreader.controller;

import org.example.billreader.ai.AiProvider;
import org.example.billreader.ai.AiProviderException;
import org.example.billreader.model.Dtos.AskRequest;
import org.example.billreader.model.Dtos.AskResponse;
import org.example.billreader.model.Dtos.ErrorResponse;
import org.example.billreader.model.Dtos.UploadResponse;
import org.example.billreader.service.BillRecord;
import org.example.billreader.service.BillService;
import org.example.billreader.service.BillSession;
import org.example.billreader.service.QuestionnaireService;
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
import java.nio.file.Path;
import java.util.Locale;
import java.time.LocalDate;

@RestController
@RequestMapping("/api/bills")
public class BillController {

    private static final Logger log = LoggerFactory.getLogger(BillController.class);
    private static final long MAX_IMAGE_BYTES = 5L * 1024 * 1024; // common provider image limit
    private static final long MAX_QUESTIONS_BYTES = 1024L * 1024;

    private final BillService billService;
    private final QuestionnaireService questionnaireService;
    private final AiProvider ai;

    public BillController(BillService billService, QuestionnaireService questionnaireService, AiProvider ai) {
        this.billService = billService;
        this.questionnaireService = questionnaireService;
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

    /** CSV of every uploaded bill: file name and its extracted JSON. */
    @GetMapping(value = "/export.csv", produces = "text/csv")
    public ResponseEntity<byte[]> exportCsv() {
        StringBuilder csv = new StringBuilder("\uFEFF"); // BOM so Excel reads UTF-8 (currency symbols)
        csv.append("file_name,bill_json\r\n");
        for (BillRecord r : billService.records()) {
            csv.append(csvField(r.fileName())).append(',').append(csvField(r.json())).append("\r\n");
        }
        String name = "electricity-bills-" + LocalDate.now() + ".csv";
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(name).build().toString())
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .body(csv.toString().getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Upload a questions CSV ({@code bill_id,question_id,question,answer}, e.g. level2.csv) and get it
     * back with the answer column filled in by the AI for every uploaded bill; rows for bills that
     * were not uploaded keep an empty answer. Returns 400 if the CSV is not in that format.
     */
    @PostMapping(value = "/answers.csv", consumes = "multipart/form-data")
    public ResponseEntity<?> answersCsv(@RequestParam("file") MultipartFile file) throws IOException {
        if (file.isEmpty()) {
            return bad("Please choose a questions CSV file.");
        }
        String name = file.getOriginalFilename() == null ? "" : Path.of(file.getOriginalFilename()).getFileName().toString();
        if (!name.toLowerCase(Locale.ROOT).endsWith(".csv")) {
            return bad("Please upload a .csv file.");
        }
        if (file.getSize() > MAX_QUESTIONS_BYTES) {
            return bad("Questions CSV is larger than 1 MB.");
        }

        String csv;
        try {
            csv = questionnaireService.answer(new String(file.getBytes(), StandardCharsets.UTF_8));
        } catch (IllegalArgumentException e) {
            return bad(e.getMessage());
        }
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(name).build().toString())
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .body(csv.getBytes(StandardCharsets.UTF_8));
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

    @ExceptionHandler({IllegalArgumentException.class, IllegalStateException.class})
    public ResponseEntity<ErrorResponse> onIllegal(RuntimeException e) {
        return ResponseEntity.unprocessableEntity().body(new ErrorResponse(e.getMessage()));
    }

    /** RFC 4180 quoting; also neutralises spreadsheet formula injection in file names. */
    private static String csvField(String value) {
        String v = value == null ? "" : value;
        if (!v.isEmpty() && "=+-@\t\r".indexOf(v.charAt(0)) >= 0) v = "'" + v;
        return '"' + v.replace("\"", "\"\"") + '"';
    }

    private static ResponseEntity<ErrorResponse> bad(String msg) {
        return ResponseEntity.badRequest().body(new ErrorResponse(msg));
    }
}
