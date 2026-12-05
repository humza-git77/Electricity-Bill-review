package org.example.billreader.ocr;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TesseractOcrTest {

    @Test
    void redactsObviousPersonalDetailsAndDropsBlankLines() {
        String ocr = "CNIC 35202-1234567-1\r\n\r\n\nPhone 0300-1234567 or +923001234567\n"
                + "Email a.b@example.com\nUNITS 188\nPAYABLE 8,567";

        assertEquals("CNIC [redacted]\nPhone [redacted] or [redacted]\nEmail [redacted]\n"
                + "UNITS 188\nPAYABLE 8,567", TesseractOcr.clean(ocr));
    }

    @Test
    void keepsBillNumbers() {
        String ocr = "PREVIOUS 9919 PRESENT 10107 GST NO 0305271600291 AMOUNT 000008567";
        assertEquals(ocr, TesseractOcr.clean(ocr));
    }
}
