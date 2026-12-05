package org.example.billreader.service;

import java.time.Instant;

/** Extracted data for one uploaded bill, kept for the CSV export. */
public record BillRecord(String billId, String fileName, Instant uploadedAt, String json) {}
