package org.example.billreader.service;

import java.util.ArrayList;
import java.util.List;

/** Minimal RFC 4180 CSV reader/writer, shared by the CSV exports. */
public final class Csv {
    private Csv() {}

    public static List<List<String>> parse(String text) {
        if (!text.isEmpty() && text.charAt(0) == 0xFEFF) text = text.substring(1); // skip UTF-8 BOM
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') { field.append('"'); i++; }
                    else quoted = false;
                } else {
                    field.append(c);
                }
            } else if (c == '"') {
                quoted = true;
            } else if (c == ',') {
                row.add(field.toString());
                field.setLength(0);
            } else if (c == '\n' || c == '\r') {
                if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') i++;
                row.add(field.toString());
                field.setLength(0);
                if (!(row.size() == 1 && row.getFirst().isEmpty())) rows.add(row);
                row = new ArrayList<>();
            } else {
                field.append(c);
            }
        }
        if (quoted) throw new IllegalArgumentException("Invalid CSV: a quoted field is not closed.");
        row.add(field.toString());
        if (!(row.size() == 1 && row.getFirst().isEmpty())) rows.add(row);
        return rows;
    }

    /** Quotes a field only when needed, like the input file; neutralises spreadsheet formulas. */
    public static void appendRow(StringBuilder out, List<String> row) {
        for (int i = 0; i < row.size(); i++) {
            if (i > 0) out.append(',');
            String v = row.get(i) == null ? "" : row.get(i);
            if (!v.isEmpty() && "=+@\t\r".indexOf(v.charAt(0)) >= 0) v = "'" + v;
            if (v.contains(",") || v.contains("\"") || v.contains("\n") || v.contains("\r")) {
                v = '"' + v.replace("\"", "\"\"") + '"';
            }
            out.append(v);
        }
        out.append('\n');
    }
}
