package com.example.RAGAiChatBot;

import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;

import java.net.URI;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/** A selection fixes the operation and arguments for one screened message. No shared current tool. */
final class ChatToolSelector {
    private static final String PLEASE = "^(?:(?:can|could|would) you )?(?:please )?";
    private static final Pattern OPT_OUT = Pattern.compile(
            "\\b(?:do not|don't|avoid|never|without|no(?: need to)?) "
            + "(?:(?:use|using|access|accessing|any|external|the|a|an|live) ){0,4}"
            + "(?:look(?:ing)? up|search|brows|web|internet|tools?|online|mcp|open|visit|read|fetch)");
    private static final Pattern WRITING = Pattern.compile(PLEASE
            + "(?:write|compose|imagine|translate|rewrite|draft|generate|create|pretend|proofread)\\b");
    private static final Pattern URL = Pattern.compile("(?i)https?://[^\\s<>\"‘’“”]+");
    private static final Pattern READ = Pattern.compile(
            "\\b(?:read|open|visit|fetch|summari[sz]e|explain|review|analy[sz]e|extract|check|tell me|what does|what is on)\\b");
    private static final Pattern SEARCH = Pattern.compile("(?i)" + PLEASE
            + "(?:search (?:the )?(?:web|internet|net|online)|search for|look up|find online|browse (?:the )?web)"
            + "(?: for)?[ :]+(.+)$");
    private static final Pattern LIVE = Pattern.compile(
            "\\b(?:latest|live|current|today'?s|recent|real[- ]time) (?:[\\p{L}0-9.-]+ ){0,4}"
            + "(?:news|updates?|headlines?|versions?|releases?|prices?|rates?|scores?|results?|weather|forecast|"
            + "standings|rankings?|events?|president|prime minister|ceo|champion|status|time)\\b"
            + "|\\b(?:prices?|rates?|scores?|news|weather|forecast|stock|time|results?|standings|who won|rain|happening)\\b"
            + ".*\\b(?:yesterday|today|tonight|tomorrow|now|live|this week)\\b"
            + "|\\b(?:weather|forecast) (?:like )?(?:in|for|at)\\b");
    private static final Pattern PRIVATE = Pattern.compile(
            "(?i)\\b(?:my|our|private|confidential|internal|password|secret|token|localhost|intranet|previous messages?)\\b|@");

    private ChatToolSelector() {}

    static Optional<CallToolRequest> select(String question) {
        String input = question.strip();
        String text = input.toLowerCase(Locale.ROOT).replace('’', '\'');
        if (OPT_OUT.matcher(text).find() || WRITING.matcher(text).find()) return Optional.empty();

        // Never send a pasted URL, even a rejected one, to an external search engine.
        var links = URL.matcher(input);
        if (links.find()) {
            String url = links.group().split("#", 2)[0].replaceFirst("[.,;!?)\\]]+$", "");
            String rest = (input.substring(0, links.start()) + " " + input.substring(links.end())).strip();
            if (!rest.isEmpty() && !READ.matcher(rest.toLowerCase(Locale.ROOT)).find()) return Optional.empty();
            if (links.find()) throw new IllegalArgumentException("Please send one public link at a time.");
            return page(url);
        }

        var search = SEARCH.matcher(input);
        if (search.matches()) return web(search.group(1));
        if (LIVE.matcher(text).find() && !text.contains("nexora") && !PRIVATE.matcher(text).find()) return web(input);
        return Optional.empty();
    }

    private static Optional<CallToolRequest> page(String url) {
        // The standalone reader also checks the actual DNS addresses and each redirect.
        var uri = URI.create(url);
        String host = uri.getHost();
        int port = "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
        if (host == null || !host.matches("(?i).+\\.[a-z][a-z0-9-]+")
                || uri.getRawUserInfo() != null || PRIVATE.matcher(host).find()
                || (uri.getPort() != -1 && uri.getPort() != port)
                || (uri.getQuery() != null && PRIVATE.matcher(uri.getQuery()).find())) {
            throw new IllegalArgumentException("Please use a public URL.");
        }
        return Optional.of(new CallToolRequest("read_web_page", Map.of("url", url)));
    }

    private static Optional<CallToolRequest> web(String terms) {
        if (terms.isBlank() || terms.length() > 500 || PRIVATE.matcher(terms).find()
                || terms.contains("://") || terms.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Use public search terms.");
        }
        return Optional.of(new CallToolRequest("search_web", Map.of("query", terms)));
    }
}
