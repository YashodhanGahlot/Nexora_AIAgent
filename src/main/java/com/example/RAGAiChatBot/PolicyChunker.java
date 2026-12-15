package com.example.RAGAiChatBot;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.ai.document.Document;
import org.springframework.core.io.Resource;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

final class PolicyChunker {

    static final String SCHEMA = "nexora-sections-v1";
    private static final Pattern HEADER = Pattern.compile(
            "(?m)^(.+)\\RPolicy ID: ([A-Z]+-\\d+)\\b(.*)$");
    private static final Pattern SECTION = Pattern.compile(
            "(?ms)^(\\d+)\\.\\h+([^\\r\\n]+)\\R(.*?)(?=^\\d+\\.\\h+|\\z)");

    static List<Document> readAll(Resource... pdfs) throws IOException {
        if (pdfs.length == 0) {
            throw new IllegalStateException("No Nexora policy PDFs found");
        }
        var sections = new LinkedHashMap<String, Document>();
        for (Resource pdf : pdfs) {
            for (Document section : read(pdf)) {
                if (sections.putIfAbsent(section.getId(), section) != null) {
                    throw new IllegalArgumentException("Duplicate policy section " + section.getId());
                }
            }
        }
        return List.copyOf(sections.values());
    }

    private static List<Document> read(Resource pdf) throws IOException {
        try (var document = Loader.loadPDF(pdf.getContentAsByteArray())) {
            String text = new PDFTextStripper().getText(document);
            return split(pdf.getFilename(), text);
        }
    }

    static List<Document> split(String filename, String text) {
        var header = HEADER.matcher(text);
        if (!header.find()) {
            throw new IllegalArgumentException("Missing policy header in " + filename);
        }
        String title = header.group(1).strip();
        String policyId = header.group(2);
        String version = header.group(3).strip();
        var sections = new ArrayList<Document>();
        var match = SECTION.matcher(text.substring(header.end()));
        while (match.find()) {
            String number = match.group(1);
            String heading = match.group(2).strip();
            String body = match.group(3).replaceAll("\\s+", " ").strip();
            if (body.isEmpty()) {
                throw new IllegalArgumentException("Empty section " + number + " in " + filename);
            }
            String id = SCHEMA + ":" + policyId + ":" + number;
            String content = policyId + " | " + title + "\n" + number + ". " + heading + "\n" + body;
            sections.add(new Document(id, content, Map.of(
                    "chunk_schema", SCHEMA, "source", filename, "policy_id", policyId,
                    "title", title, "section_number", number, "heading", heading, "version_info", version)));
        }
        if (sections.isEmpty()) {
            throw new IllegalArgumentException("No numbered sections in " + filename);
        }
        return sections;
    }
}
