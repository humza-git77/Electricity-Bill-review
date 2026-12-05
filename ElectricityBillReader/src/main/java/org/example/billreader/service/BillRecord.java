package org.example.billreader.service;

import java.nio.file.Path;
import java.time.Instant;

/**
 * One uploaded bill and its extracted JSON, kept for the level1 CSV export.
 *
 * @param billId session id of the upload (not the CSV bill_id; see {@link #fileBillId()})
 */
public record BillRecord(String billId, String fileName, Instant uploadedAt, String json) {

    /** The bill id used in the CSVs: the file name without folder or extension, e.g. IESCO_0002. */
    public String fileBillId() {
        return fileBillId(fileName);
    }

    /** {@code IESCO_0002.png} → {@code IESCO_0002}; blank for a missing name. */
    public static String fileBillId(String fileName) {
        if (fileName == null || fileName.isBlank()) return "";
        String name = Path.of(fileName).getFileName().toString();
        int dot = name.lastIndexOf('.');
        return (dot > 0 ? name.substring(0, dot) : name).trim();
    }
}
