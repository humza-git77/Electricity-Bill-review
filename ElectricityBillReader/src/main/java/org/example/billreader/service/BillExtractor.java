package org.example.billreader.service;

import org.example.billreader.ai.AiProvider;
import org.example.billreader.ai.ChatMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.List;

/**
 * Extracts non-identifying billing data (period, readings, charges, taxes, amounts payable)
 * from a bill image as JSON. Personal details such as names, addresses, account, consumer and
 * meter numbers are deliberately excluded.
 */
@Component
public class BillExtractor {

    private static final Logger log = LoggerFactory.getLogger(BillExtractor.class);

    private static final String SYSTEM_PROMPT = """
            You extract structured data from electricity bill images and reply with JSON only:
            a single JSON object, no Markdown code fences, no commentary.
            """;

    private static final String EXTRACT_PROMPT = """
            Extract the billing details from this electricity bill into exactly this JSON structure:

            {
              "is_electricity_bill": true,
              "utility_provider": null,
              "tariff_or_plan": null,
              "currency": null,
              "bill_date": null,
              "billing_period": { "from": null, "to": null, "days": null },
              "due_date": null,
              "readings": [
                { "register": null, "reading_type": null, "previous_reading": null,
                  "current_reading": null, "multiplier": null, "units_consumed": null, "unit": "kWh" }
              ],
              "total_units_consumed": { "value": null, "unit": "kWh" },
              "charges": [ { "description": null, "quantity": null, "rate": null, "amount": null } ],
              "taxes": [ { "description": null, "rate_percent": null, "amount": null } ],
              "adjustments": [ { "description": null, "amount": null } ],
              "previous_balance": null,
              "payments_received": null,
              "current_bill_amount": null,
              "total_taxes": null,
              "total_amount_payable": null,
              "amount_payable_after_due_date": null
            }

            Rules:
            - Use only values printed on the bill. Use null for anything missing or unreadable; never guess.
            - Amounts, rates, readings and quantities are JSON numbers without currency symbols or
              thousands separators. Credits and rebates are negative numbers.
            - currency is the ISO 4217 code if it can be determined (e.g. "PKR", "USD"), otherwise the symbol.
            - Dates as YYYY-MM-DD when the full date is clear, otherwise exactly as printed.
            - readings: one entry per meter register / time-of-use band (e.g. peak, off-peak, import, export);
              reading_type is "actual" or "estimated" if stated. charges: every itemised charge
              (energy, fixed/service, fuel adjustment, meter rent, etc.). taxes: every tax, duty or levy.
              adjustments: arrears, rebates, subsidies, late fees. Use [] for empty lists.
            - Do NOT include any personal or identifying information: no customer names, addresses,
              phone numbers, emails, account / consumer / reference numbers, meter serial numbers,
              barcodes or QR contents.
            - If the image is not an electricity bill, return {"is_electricity_bill": false} only.
            """;

    private final AiProvider ai;
    private final JsonMapper json = JsonMapper.builder().build();

    public BillExtractor(AiProvider ai) {
        this.ai = ai;
    }

    /**
     * Returns the extracted data. If the model's reply is not valid JSON, returns an object with
     * an {@code extraction_error} field instead of failing the upload.
     */
    public JsonNode extract(String contentType, byte[] bytes) {
        String reply = ai.chat(SYSTEM_PROMPT, List.of(
                ChatMessage.user(EXTRACT_PROMPT, new ChatMessage.Image(contentType, bytes))));
        try {
            JsonNode node = json.readTree(stripToObject(reply));
            if (node != null && node.isObject()) return node;
        } catch (JacksonException e) {
            log.warn("AI returned invalid JSON for bill extraction: {}", e.getOriginalMessage());
        }
        ObjectNode error = json.createObjectNode();
        error.put("extraction_error", "The AI did not return valid JSON for this bill.");
        return error;
    }

    public String toJson(JsonNode node) {
        return json.writeValueAsString(node);
    }

    /** Drops Markdown fences or stray text around the JSON object. */
    private static String stripToObject(String text) {
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        return start >= 0 && end > start ? text.substring(start, end + 1) : text;
    }
}
