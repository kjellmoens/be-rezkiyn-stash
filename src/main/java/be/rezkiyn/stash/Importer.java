package be.rezkiyn.stash;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;

/**
 * Reads a list of saved links from an export file of a read-it-later service.
 * Two layouts: a CSV file with the columns title, url, time_added, tags, status,
 * and an HTML bookmark file with one link per item (attributes time_added and tags).
 */
public final class Importer {

    /** One link of the file. {@code status} is "unread" or "archived". */
    public record Entry(String url, String title, long addedAt, List<String> tags, String status) {}

    private Importer() {}

    public static List<Entry> parse(String content) {
        String start = content.stripLeading();
        return start.startsWith("<") ? parseHtml(content) : parseCsv(content);
    }

    static List<Entry> parseCsv(String content) {
        List<List<String>> rows = csvRows(content);
        List<Entry> out = new ArrayList<>();
        if (rows.isEmpty()) {
            return out;
        }
        List<String> header = rows.get(0).stream().map(h -> h.trim().toLowerCase(Locale.ROOT)).toList();
        int url = header.indexOf("url");
        if (url < 0) {
            throw new IllegalArgumentException("The CSV file has no column named url");
        }
        int title = header.indexOf("title");
        int time = header.indexOf("time_added");
        int tags = header.indexOf("tags");
        int status = header.indexOf("status");
        for (List<String> row : rows.subList(1, rows.size())) {
            String u = cell(row, url);
            if (u.isBlank()) {
                continue;
            }
            out.add(new Entry(u, cell(row, title), seconds(cell(row, time)),
                    splitTags(cell(row, tags), "[|,]"), status(cell(row, status))));
        }
        return out;
    }

    static List<Entry> parseHtml(String content) {
        List<Entry> out = new ArrayList<>();
        String section = "unread";
        for (Element e : Jsoup.parse(content).select("h1, h2, h3, a[href]")) {
            if (!e.normalName().equals("a")) {
                section = status(e.text());
                continue;
            }
            String u = e.attr("href");
            if (!u.isBlank()) {
                out.add(new Entry(u, e.text(), seconds(first(e.attr("time_added"), e.attr("add_date"))),
                        splitTags(e.attr("tags"), ","), section));
            }
        }
        return out;
    }

    private static String status(String s) {
        String v = s.toLowerCase(Locale.ROOT);
        return v.contains("archive") || v.equals("read") ? "archived" : "unread";
    }

    private static long seconds(String s) {
        try {
            long v = Long.parseLong(s.trim());
            return v > 100_000_000_000L ? v / 1000 : v;   // some files use milliseconds
        } catch (NumberFormatException e) {
            return Instant.now().getEpochSecond();
        }
    }

    private static List<String> splitTags(String s, String separator) {
        return s.isBlank() ? List.of() : Arrays.stream(s.split(separator)).map(String::trim).filter(t -> !t.isEmpty()).toList();
    }

    private static String cell(List<String> row, int index) {
        return index >= 0 && index < row.size() ? row.get(index).trim() : "";
    }

    private static String first(String a, String b) {
        return a.isBlank() ? b : a;
    }

    /** A small CSV reader: commas, double quotes, a doubled quote inside a quoted cell, line breaks inside quotes. */
    static List<List<String>> csvRows(String content) {
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean quoted = false;
        String s = content.startsWith("\uFEFF") ? content.substring(1) : content;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (quoted) {
                if (ch == '"' && i + 1 < s.length() && s.charAt(i + 1) == '"') {
                    cell.append('"');
                    i++;
                } else if (ch == '"') {
                    quoted = false;
                } else {
                    cell.append(ch);
                }
            } else if (ch == '"') {
                quoted = true;
            } else if (ch == ',') {
                row.add(cell.toString());
                cell.setLength(0);
            } else if (ch == '\n' || ch == '\r') {
                if (ch == '\r' && i + 1 < s.length() && s.charAt(i + 1) == '\n') {
                    i++;
                }
                row.add(cell.toString());
                cell.setLength(0);
                if (row.size() > 1 || !row.get(0).isEmpty()) {
                    rows.add(row);
                }
                row = new ArrayList<>();
            } else {
                cell.append(ch);
            }
        }
        row.add(cell.toString());
        if (row.size() > 1 || !row.get(0).isEmpty()) {
            rows.add(row);
        }
        return rows;
    }
}
