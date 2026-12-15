package com.example.RAGAiChatBot;

import org.springframework.ai.document.Document;

import java.io.IOException;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

final class PolicyReranker {

    private static final int MAX_CONTEXT_SECTIONS = 5;
    private static final double RELATIVE_CUTOFF = 0.5;
    private static final Pattern CITATION = Pattern.compile(
            "(?i)\\b([A-Z]{3}-\\d+)\\b(?:[\\s,]*(?:section|§)\\s*(\\d+)\\b)?");

    private record Passage(Document document, List<String> terms, Set<String> vocabulary, Set<String> heading) {}
    private record Match(Document document, double score) {}

    private final Map<String, Passage> passages = new HashMap<>();

    PolicyReranker(List<Document> documents, PolicyKeywordIndex keywords) throws IOException {
        for (var doc : documents) {
            var terms = keywords.terms(doc.getText());
            var heading = keywords.terms((String) doc.getMetadata().get("heading"));
            passages.put(doc.getId(), new Passage(doc, terms, Set.copyOf(terms), Set.copyOf(heading)));
        }
    }

    boolean contains(String id) {
        return passages.containsKey(id);
    }

    List<Document> rank(String query, List<String> terms, Map<String, Double> fusedScores) {
        var scores = citationBoosts(query);
        fusedScores.forEach((id, score) -> scores.merge(id, score, Double::sum));
        var unique = Set.copyOf(terms);
        var matches = scores.entrySet().stream().map(entry -> {
            var passage = passages.get(entry.getKey());
            double score = entry.getValue() + relevance(passage, terms, unique);
            return new Match(passage.document(), score);
        }).sorted(Comparator.comparingDouble(Match::score).reversed()
                .thenComparing(match -> match.document().getId())).toList();

        if (matches.isEmpty()) {
            return List.of();
        }
        double cutoff = matches.getFirst().score() * RELATIVE_CUTOFF;
        return matches.stream().takeWhile(match -> match.score() >= cutoff)
                .limit(MAX_CONTEXT_SECTIONS).map(Match::document).toList();
    }

    private Map<String, Double> citationBoosts(String query) {
        var boosts = new HashMap<String, Double>();
        var citation = CITATION.matcher(query);
        while (citation.find()) {
            // Include named sections even when both search engines missed them.
            String policy = citation.group(1).toUpperCase(Locale.ROOT);
            String section = citation.group(2);
            for (var passage : passages.values()) {
                var metadata = passage.document().getMetadata();
                if (policy.equals(metadata.get("policy_id"))) {
                    double boost = metadata.get("section_number").equals(section) ? 5 : 1.5;
                    boosts.merge(passage.document().getId(), boost, Math::max);
                }
            }
        }
        return boosts;
    }

    // Each retrieval channel contributes at most 1. Heading and phrase matches
    // can move a precise section ahead of a loosely related result from both.
    private double relevance(Passage passage, List<String> terms, Set<String> unique) {
        if (unique.isEmpty()) {
            return 0;
        }
        long headingHits = unique.stream().filter(passage.heading()::contains).count();
        long textHits = unique.stream().filter(passage.vocabulary()::contains).count();
        boolean phrase = terms.size() > 1 && Collections.indexOfSubList(passage.terms(), terms) >= 0;
        return 0.6 * (headingHits + textHits) / unique.size() + (phrase ? 0.8 : 0);
    }
}
