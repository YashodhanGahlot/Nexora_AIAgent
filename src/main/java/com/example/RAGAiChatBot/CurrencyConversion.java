package com.example.RAGAiChatBot;

import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;

import java.util.Currency;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/** Recognize a single current conversion. Leave historical and multi-part questions to the planner. */
final class CurrencyConversion {
    private static final String AMOUNT = "(?:[0-9]{1,12}|[0-9]{1,3}(?:,[0-9]{3}){1,3}|[0-9]{1,2}(?:,[0-9]{2}){1,3},[0-9]{3})(?:\\.[0-9]{1,6})?";
    private static final String UNIT = "(?:[a-z]{3}|[$₹€£]|rs\\.?|(?:us |canadian |australian )?dollars?|"
            + "(?:indian )?rupees?|euros?|(?:british )?pounds?|(?:japanese )?yen|dirhams?)";
    private static final String NOW = "(?:current|live|real[- ]time|today'?s?|latest|right now|now)";
    private static final String RATE = "(?:(?:currency )?(?:exchange|conversion) rates?|currency conversion|rate)";
    private static final Pattern QUERY = Pattern.compile(
            "(?:(?:can|could|would) you )?(?:please )?"
            + "(?:(?:convert|calculate|check|show me|give me|tell me|what(?: is|'s)|how much(?: is|'s)?) )?"
            + "(?:the )?(?:" + NOW + " )?(?:" + RATE + "[: ]+)?(?:(?:of|for|from|between) )?"
            + "(?:(" + AMOUNT + ") *)?(" + UNIT + ")(?: *(" + AMOUNT + "))?"
            + "(?: (?:to|in|into|and|vs) | *(?:/|→|->|=) *)(" + UNIT + ")"
            + "(?: " + RATE + ")?(?: (?:in )?" + NOW + ")?(?: please)?[?!.]*");

    private CurrencyConversion() {}

    static Optional<CallToolRequest> select(String text) {
        var match = QUERY.matcher(text.replaceAll(" +", " "));
        if (!match.matches() || (match.group(1) != null && match.group(3) != null)) return Optional.empty();
        String from = code(match.group(2));
        String to = code(match.group(4));
        if (from == null || to == null) return Optional.empty();
        String amount = match.group(1) != null ? match.group(1) : match.group(3);
        return Optional.of(new CallToolRequest("convert_currency", Map.of(
                "amount", amount == null ? "1" : amount.replace(",", ""), "from", from, "to", to)));
    }

    private static String code(String unit) {
        return switch (unit) {
            case "$", "dollar", "dollars", "us dollar", "us dollars" -> "USD";
            case "₹", "rs", "rs.", "rupee", "rupees", "indian rupee", "indian rupees" -> "INR";
            case "€", "euro", "euros" -> "EUR";
            case "£", "pound", "pounds", "british pound", "british pounds" -> "GBP";
            case "yen", "japanese yen" -> "JPY";
            case "canadian dollar", "canadian dollars" -> "CAD";
            case "australian dollar", "australian dollars" -> "AUD";
            case "dirham", "dirhams" -> "AED";
            default -> {
                try {
                    var currency = Currency.getInstance(unit.toUpperCase(Locale.ROOT));
                    yield currency.getDefaultFractionDigits() < 0 ? null : currency.getCurrencyCode();
                } catch (IllegalArgumentException invalid) {
                    yield null;
                }
            }
        };
    }
}
