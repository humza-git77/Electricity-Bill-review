package org.example.billreader.service;

import org.example.billreader.ai.AiProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Extracts non-identifying billing data from a bill (its image, or the text OCR read from it) as JSON with a fixed body:
 * <pre>
 * { "provider": "KE | LESCO | IESCO", "tariff", "sanctioned_load_kw", "bill_month": "YYYY-MM",
 *   "reading_date", "issue_date", "due_date": "YYYY-MM-DD", "previous_reading", "current_reading",
 *   "units_consumed", "charges": [ { "type": "energy | fixed | fpa | quarterly_adjustment |
 *   surcharge | meter_rent | subsidy | other", "amount" } ], "total_charges",
 *   "taxes": [ { "type": "gst | electricity_duty | income_tax | municipal_tax | other_tax", "amount" } ],
 *   "total_taxes", "current_bill", "arrears", "payable_within_due_date", "payable_after_due_date" }
 * </pre>
 * The AI's reply is normalised so every bill has exactly these keys, in this order, with the right
 * value types (null when unknown). Personal details are deliberately excluded.
 */
@Component
public class BillExtractor {

    private static final Logger log = LoggerFactory.getLogger(BillExtractor.class);

    static final Set<String> PROVIDERS = Set.of("KE", "LESCO", "IESCO");
    static final Set<String> CHARGE_TYPES = Set.of(
            "energy", "fixed", "fpa", "quarterly_adjustment", "surcharge", "meter_rent", "subsidy", "other");
    static final Set<String> TAX_TYPES = Set.of(
            "gst", "electricity_duty", "income_tax", "municipal_tax", "other_tax");
    private static final Pattern MONTH = Pattern.compile("\\d{4}-\\d{2}");
    private static final Pattern DATE = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");
    private static final Pattern NUMBER = Pattern.compile("-?\\d+(\\.\\d+)?");

    private static final String SYSTEM_PROMPT = """
            You extract structured data from electricity bills and reply with JSON only:
            a single JSON object, no Markdown code fences, no commentary.
            The bill is given either as an image or as text read from the image by OCR. OCR text can
            contain misread characters, stray symbols and a scrambled layout: a label and its value may
            be on different lines or out of order. Use the surrounding labels and the arithmetic of the
            bill (e.g. present minus previous reading = units) to match values to fields. If a value
            cannot be determined with confidence, use null.
            """;

    private static final String EXTRACT_PROMPT = """
            Extract the billing details from the electricity bill above into exactly this JSON structure:

            {
              "provider": null,
              "tariff": null,
              "sanctioned_load_kw": null,
              "bill_month": null,
              "reading_date": null,
              "issue_date": null,
              "due_date": null,
              "previous_reading": null,
              "current_reading": null,
              "units_consumed": null,
              "charges": [ { "type": null, "amount": null } ],
              "total_charges": null,
              "taxes": [ { "type": null, "amount": null } ],
              "total_taxes": null,
              "current_bill": null,
              "arrears": null,
              "payable_within_due_date": null,
              "payable_after_due_date": null
            }

            Rules:
            - Use only values printed on the bill. Use null for anything missing or unreadable; never guess.
            - provider: one of "KE" (K-Electric / KESC), "LESCO" or "IESCO"; null for any other company.
            - tariff: the tariff / category code as printed (e.g. "A-1a(01)").
            - sanctioned_load_kw: sanctioned / connected load in kW, as a number.
            - bill_month: "YYYY-MM". reading_date, issue_date, due_date: "YYYY-MM-DD".
            - previous_reading, current_reading, units_consumed: numbers for the current billing period
              (sum peak and off-peak when they are itemised separately).
            - charges: one entry per itemised charge on the bill, with "type" one of:
              "energy" (cost of electricity / variable charges), "fixed" (fixed charges),
              "fpa" (fuel price / fuel charge adjustment, FPA or FCA), "quarterly_adjustment" (QTR adj.),
              "surcharge" (e.g. late payment or other surcharges), "meter_rent", "subsidy",
              "other" (any other non-tax charge). Taxes and duties go in "taxes", not here.
              Do not list totals or amounts payable as charges. Use [] if none are shown.
            - total_charges: the printed total of the charges before taxes; null if not printed.
            - taxes: one entry per tax, duty or levy, with "type" one of: "gst" (general sales tax),
              "electricity_duty", "income_tax", "municipal_tax", "other_tax" (any other tax, e.g.
              extra / further sales tax, TV fee). Use [] if none are shown.
            - total_taxes: the printed total of taxes; null if not printed.
            - current_bill: the amount of this month's bill (charges plus taxes), as printed.
            - arrears: arrears / previous unpaid balance, as printed (0 if printed as zero).
            - payable_within_due_date and payable_after_due_date: the amounts payable by and after
              the due date, as printed.
            - Amounts, readings and loads are JSON numbers without currency symbols or thousands
              separators. Credits, rebates and subsidies are negative numbers.
            - Do NOT include any personal or identifying information: no customer names, addresses,
              phone numbers, emails, account / consumer / reference numbers, meter serial numbers,
              barcodes or QR contents.
            - If this is not an electricity bill, return the structure with every value null
              and "charges": [] and "taxes": [].
            """;

    private final AiProvider ai;
    private final JsonMapper json = JsonMapper.builder().build();

    public BillExtractor(AiProvider ai) {
        this.ai = ai;
    }

    /**
     * Returns the extracted data in the fixed body. If the model's reply is not valid JSON, returns
     * an object with an {@code extraction_error} field instead of failing the upload.
     */
    public JsonNode extract(BillContent bill) {
        String reply = ai.chat(SYSTEM_PROMPT, List.of(bill.withPrompt(EXTRACT_PROMPT)));
        try {
            JsonNode node = json.readTree(stripToObject(reply));
            if (node != null && node.isObject()) return normalize(node);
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

    /** Rebuilds the reply with exactly the expected keys, order and value types. */
    ObjectNode normalize(JsonNode in) {
        ObjectNode out = json.createObjectNode();
        String provider = text(in.get("provider"));
        provider = provider == null ? null : provider.toUpperCase(Locale.ROOT);
        if ("K-ELECTRIC".equals(provider) || "KESC".equals(provider)) provider = "KE";
        putText(out, "provider", provider != null && PROVIDERS.contains(provider) ? provider : null);
        putText(out, "tariff", text(in.get("tariff")));
        putNumber(out, "sanctioned_load_kw", number(in.get("sanctioned_load_kw")));
        putText(out, "bill_month", matching(text(in.get("bill_month")), MONTH));
        putText(out, "reading_date", matching(text(in.get("reading_date")), DATE));
        putText(out, "issue_date", matching(text(in.get("issue_date")), DATE));
        putText(out, "due_date", matching(text(in.get("due_date")), DATE));
        putNumber(out, "previous_reading", number(in.get("previous_reading")));
        putNumber(out, "current_reading", number(in.get("current_reading")));
        putNumber(out, "units_consumed", number(in.get("units_consumed")));

        putItems(out, "charges", in.get("charges"), CHARGE_TYPES, "other");
        putNumber(out, "total_charges", number(in.get("total_charges")));
        putItems(out, "taxes", in.get("taxes"), TAX_TYPES, "other_tax");
        putNumber(out, "total_taxes", number(in.get("total_taxes")));
        putNumber(out, "current_bill", number(in.get("current_bill")));
        putNumber(out, "arrears", number(in.get("arrears")));
        putNumber(out, "payable_within_due_date", number(in.get("payable_within_due_date")));
        putNumber(out, "payable_after_due_date", number(in.get("payable_after_due_date")));
        return out;
    }

    /** A list of {type, amount}; unknown types become {@code fallback}, empty entries are dropped. */
    private static void putItems(ObjectNode out, String key, JsonNode list, Set<String> types, String fallback) {
        ArrayNode items = out.putArray(key);
        if (list == null || !list.isArray()) return;
        for (JsonNode item : list) {
            BigDecimal amount = number(item.get("amount"));
            String type = text(item.get("type"));
            type = type == null ? null : type.toLowerCase(Locale.ROOT).replaceAll("[\\s-]+", "_");
            if (amount == null && type == null) continue; // empty placeholder entry
            ObjectNode entry = items.addObject();
            entry.put("type", type != null && types.contains(type) ? type : fallback);
            putNumber(entry, "amount", amount);
        }
    }

    private static String text(JsonNode n) {
        if (n == null || n.isNull()) return null;
        String s = n.asString().trim();
        return s.isEmpty() ? null : s;
    }

    /** Numbers, or numeric strings such as "1,234.50" / "Rs. -20". */
    private static BigDecimal number(JsonNode n) {
        if (n == null || n.isNull()) return null;
        if (n.isNumber()) return n.decimalValue();
        Matcher m = NUMBER.matcher(n.asString().replace(",", ""));
        return m.find() ? new BigDecimal(m.group()) : null;
    }

    private static String matching(String value, Pattern pattern) {
        return value != null && pattern.matcher(value).matches() ? value : null;
    }

    private static void putText(ObjectNode node, String key, String value) {
        if (value == null) node.putNull(key); else node.put(key, value);
    }

    private static void putNumber(ObjectNode node, String key, BigDecimal value) {
        if (value == null) node.putNull(key); else node.put(key, value.stripTrailingZeros().scale() <= 0
                ? value.setScale(0) : value.stripTrailingZeros());
    }

    /** Drops Markdown fences or stray text around the JSON object. */
    private static String stripToObject(String text) {
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        return start >= 0 && end > start ? text.substring(start, end + 1) : text;
    }
}
