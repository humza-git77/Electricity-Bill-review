package org.example.billreader.service;

import org.example.billreader.ai.AiProvider;
import org.example.billreader.ai.ChatMessage;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BillExtractorTest {

    private final BillExtractor extractor = new BillExtractor(new AiProvider() {
        @Override public String name() { return "test"; }
        @Override public String chat(String systemPrompt, List<ChatMessage> history) { return ""; }
    });
    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void normalizesReplyToTheFixedBody() {
        String reply = """
                {"provider":"K-Electric","tariff":"A-1a(01)","sanctioned_load_kw":"2.00",
                 "bill_month":"2024-06","reading_date":"2024-06-20","issue_date":"June 22",
                 "due_date":"2024-07-05","previous_reading":"12,340","current_reading":12690.0,
                 "units_consumed":350,"customer_name":"should be dropped",
                 "charges":[{"type":"energy","amount":"Rs. 12,450.50"},{"type":"Meter Rent","amount":25},
                            {"type":"misc","amount":10},{"type":"subsidy","amount":-300},
                            {"type":null,"amount":null}],
                 "total_charges":"12,185.50",
                 "taxes":[{"type":"GST","amount":2000},{"type":"Electricity Duty","amount":180},
                          {"type":"TV fee","amount":35}],
                 "total_taxes":2215,"current_bill":14400.5,"arrears":"0",
                 "payable_within_due_date":"14,401","payable_after_due_date":15620}
                """;

        String out = extractor.toJson(extractor.normalize(json.readTree(reply)));

        assertEquals("{\"provider\":\"KE\",\"tariff\":\"A-1a(01)\",\"sanctioned_load_kw\":2,"
                + "\"bill_month\":\"2024-06\",\"reading_date\":\"2024-06-20\",\"issue_date\":null,"
                + "\"due_date\":\"2024-07-05\",\"previous_reading\":12340,\"current_reading\":12690,"
                + "\"units_consumed\":350,\"charges\":[{\"type\":\"energy\",\"amount\":12450.5},"
                + "{\"type\":\"meter_rent\",\"amount\":25},{\"type\":\"other\",\"amount\":10},"
                + "{\"type\":\"subsidy\",\"amount\":-300}],\"total_charges\":12185.5,"
                + "\"taxes\":[{\"type\":\"gst\",\"amount\":2000},{\"type\":\"electricity_duty\",\"amount\":180},"
                + "{\"type\":\"other_tax\",\"amount\":35}],\"total_taxes\":2215,\"current_bill\":14400.5,"
                + "\"arrears\":0,\"payable_within_due_date\":14401,\"payable_after_due_date\":15620}", out);
    }

    @Test
    void unknownProviderAndEmptyReplyGiveNulls() {
        String out = extractor.toJson(extractor.normalize(json.readTree("{\"provider\":\"MEPCO\"}")));

        assertEquals("{\"provider\":null,\"tariff\":null,\"sanctioned_load_kw\":null,\"bill_month\":null,"
                + "\"reading_date\":null,\"issue_date\":null,\"due_date\":null,\"previous_reading\":null,"
                + "\"current_reading\":null,\"units_consumed\":null,\"charges\":[],\"total_charges\":null,"
                + "\"taxes\":[],\"total_taxes\":null,\"current_bill\":null,\"arrears\":null,"
                + "\"payable_within_due_date\":null,\"payable_after_due_date\":null}", out);
    }

    @Test
    void missingProviderAndChargeTypeDoNotFail() {
        String out = extractor.toJson(extractor.normalize(json.readTree(
                "{\"provider\":null,\"charges\":[{\"type\":null,\"amount\":50}],\"taxes\":[{\"amount\":7}]}")));

        assertEquals("{\"provider\":null,\"tariff\":null,\"sanctioned_load_kw\":null,\"bill_month\":null,"
                + "\"reading_date\":null,\"issue_date\":null,\"due_date\":null,\"previous_reading\":null,"
                + "\"current_reading\":null,\"units_consumed\":null,\"charges\":[{\"type\":\"other\",\"amount\":50}],"
                + "\"total_charges\":null,\"taxes\":[{\"type\":\"other_tax\",\"amount\":7}],\"total_taxes\":null,"
                + "\"current_bill\":null,\"arrears\":null,\"payable_within_due_date\":null,"
                + "\"payable_after_due_date\":null}", out);
    }

    @Test
    void csvRowMatchesTemplateQuoting() {
        StringBuilder csv = new StringBuilder();
        Csv.appendRow(csv, List.of("bill_id", "json"));
        Csv.appendRow(csv, List.of("IESCO_0002", "{\"a\":\"x\",\"b\":1}"));

        assertEquals("bill_id,json\nIESCO_0002,\"{\"\"a\"\":\"\"x\"\",\"\"b\"\":1}\"\n", csv.toString());
        assertEquals(List.of(List.of("bill_id", "json"), List.of("IESCO_0002", "{\"a\":\"x\",\"b\":1}")),
                Csv.parse(csv.toString()));
    }
}
