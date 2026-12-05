package org.example.billreader.service;

import java.time.Instant;

/**
 * One uploaded bill, kept for the CSV exports: its extracted JSON and the original image
 * (so questions from the questions CSV can be answered later, even after the chat is closed).
 */
public record BillRecord(String billId, String fileName, Instant uploadedAt, String json,
                         String contentType, byte[] image) {}
