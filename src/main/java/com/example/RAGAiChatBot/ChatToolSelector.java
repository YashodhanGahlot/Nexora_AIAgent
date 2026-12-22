package com.example.RAGAiChatBot;

import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;

import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/** Select at most one tool for a screened message, consulting the planner only for ambiguous requests. */
final class ChatToolSelector {
    static final Pattern URL = Pattern.compile("(?i)https?://[^\\s<>\"‘’“”]+");

    private static final String PLEASE = "^(?:(?:can|could|would) you )?(?:please )?";
    private static final Pattern OPT_OUT = Pattern.compile(
            "\\b(?:do not|don't|avoid|never|without|no(?: need (?:to|for))?) "
            + "(?:(?:use|using|access|accessing|any|external|the|a|an|live|doing|public) ){0,5}"
            + "(?:look(?:ing)? up|search|brows|web|internet|tools?|online|mcp|open|visit|read|fetch|google)");
    private static final Pattern WRITING = Pattern.compile(PLEASE
            + "(?:write|compose|imagine|translate|rewrite|draft|generate|create|pretend|proofread)\\b");
    private static final Pattern READ = Pattern.compile(
            "\\b(?:read|open|visit|fetch|summari[sz]e|explain|review|analy[sz]e|extract|check|tell me|what does|what is on)\\b"
            + "|" + PLEASE + "(?:search|browse|/search)\\b");
    private static final String ONLINE = "(?:(?:on )?(?:the )?(?:web|internet|net|google)|online)";
    private static final Pattern SEARCH = Pattern.compile("(?i)" + PLEASE
            + "(?:(?:search|browse|check|find|look up|use) " + ONLINE
            + "|(?:do a )?web search|search for|look up|/search|search(?! (?:policies|files|messages|history|engines?)\\b))"
            + "(?: for| about| and (?:tell me|find|check))?[ :,]+(.+)$");
    private static final Pattern SEARCH_SUFFIX = Pattern.compile("(?i)^(.+?)[ ,?.!]+(?:please )?"
            + "(?:search|check|verify|find|look it up|use) " + ONLINE + "[.!?]*$");
    private static final Pattern NO_TOPIC = Pattern.compile("(?i)^(?:" + ONLINE
            + "|(?:can|could|would) you|please|it|that|this|that again|the above|(?:it|this|that) " + ONLINE + ")[.!?]*$");
    private static final Pattern MATH = Pattern.compile("(?i)" + PLEASE
            + "(?:(?:what(?: is|'s)|calculate|compute|evaluate|solve|work out)[ :]+)?"
            + "([+\\-−(0-9.](?:[0-9. +\\-−*/×÷^%()x]|of){1,199})[?=]?$");
    private static final Pattern OPERATION = Pattern.compile("[0-9)] *[+\\-−*/×÷^%x] *([+\\-−(.0-9]|of )");
    private static final Pattern DATE = Pattern.compile("\\d{1,4}[-/]\\d{1,2}[-/]\\d{2,4}");
    private static final String WHEN = "(?:right now|now|today|tonight|tomorrow|this (?:morning|afternoon|evening|week|weekend)|"
            + "(?:on )?(?:monday|tuesday|wednesday|thursday|friday|saturday|sunday))";
    private static final String WEATHER = "(?:weather(?: forecast)?|temperature|humidity|wind speed|forecast)";
    private static final Pattern CITY_AFTER = Pattern.compile("(?i)" + PLEASE
            + "(?:(?:what(?: is|'s| will)|how(?: is|'s)|tell me|show me|give me|check|get) )?"
            + "(?:the )?(?:(?:current|today'?s|tomorrow'?s|latest|live|7-day) )?"
            + "(?:(?:" + WEATHER + "(?: report)?(?: be)?(?: like)?|will it (?:rain|snow)|is it (?:raining|snowing|hot|cold)"
            + "|(?:do i need|should i (?:take|bring|carry)) an umbrella)"
            + "(?: " + WHEN + ")? (?:in|for|at)|weather(?: of)?) (.+)$");
    private static final Pattern CITY_BEFORE = Pattern.compile("(?i)^(.+?)(?:'s)? weather(?: forecast)?$");
    private static final Pattern END_TIME = Pattern.compile("(?i) (?:for )?" + WHEN + "$");
    private static final Pattern PLACE = Pattern.compile("\\p{L}[\\p{L}\\p{M}.’'\\-]*+(?:[, ]+\\p{L}[\\p{L}\\p{M}.’'\\-]*+){0,5}");
    private static final Pattern NON_PLACE = Pattern.compile("(?i)\\b(?:here|near|me|there|in|of|for|at|and|or|with|please|"
            + "a|i|what|how|is|the|tell|explain|about|like|weather|forecast|current|latest|live|yesterday|last|next|"
            + "report|data|conditions|pattern|patterns|changes|prediction|app|api|rain|snow|" + WHEN + ")\\b");
    private static final Pattern WEATHER_TOPIC = Pattern.compile(
            "(?i)\\b(?:weather|forecast|temperature|humid(?:ity)?|rain(?:ing)?|snow(?:ing)?|umbrella|wind speed)\\b");
    private static final Pattern CITY_REPLY = Pattern.compile(
            "(?i)^(?:my (?:city|location) is|i am in|i'm in|i live in|for|in) (.+?)[.!?]*$");
    private static final Pattern DIRECT = Pattern.compile(
            "^(?:hi|hey|hello|thanks|thank you|ok|okay|bye|good (?:morning|night|evening))[.!? ]*$"
            + "|\\b(?:search_web|read_web_page|get_weather|convert_currency|render_pdf|prepare_image_prompt|detect_audio_type)\\b");
    private static final Pattern FRESH = Pattern.compile(
            "\\b(?:latest|newest|most recent|recently (?:announced|released|launched)|breaking news|"
            + "current affairs|what(?:'s| is) happening|what happened (?:today|yesterday)|"
            + "who (?:is|currently serves as) (?:the )?(?:current )?(?:president|prime minister|ceo|governor|mayor) of)\\b");
    private static final Pattern WHEN_LIVE = Pattern.compile(
            "\\b(?:live|current(?:ly)?|recent(?:ly)?|real[- ]time|yesterday|today|tonight|tomorrow|now|"
            + "this (?:week|month|morning|year)|last (?:night|week|month))\\b");
    private static final Pattern LIVE_TOPIC = Pattern.compile(
            "\\b(?:news|updates?|headlines?|versions?|releases?|prices?|rates?|scores?|results?|stock|"
            + "standings|rankings?|events?|president|prime minister|ceo|champion|status|time|who won|"
            + "matches|match|elections?|wins?|won|happening|happened|launched|trending|announced)\\b");
    private static final Pattern PUBLIC_LOOKUP = Pattern.compile(
            "\\b(?:news (?:about|in|on|from)|stock price|share price|exchange rate|price of|"
            + "release date (?:of|for)|score of|who won (?:the )?(?:last|yesterday's))\\b");
    private static final Pattern PRIVATE = Pattern.compile(
            "(?i)\\b(?:my|our|private|confidential|internal|password|secret|token|localhost|intranet|"
            + "(?:previous|last|latest|earlier|this) (?:messages?|conversation|chat|files?|prompts?|questions?|reply|answer))\\b|@");

    private ChatToolSelector() {}

    static Optional<CallToolRequest> select(String question, boolean continuingWeather,
                                            Supplier<Optional<CallToolRequest>> decide) {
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

        for (var pattern : List.of(SEARCH, SEARCH_SUFFIX)) {
            var search = pattern.matcher(input);
            if (!search.matches()) continue;
            String terms = search.group(1).strip();
            // Never fill in a missing topic from private conversation history.
            if (NO_TOPIC.matcher(terms).matches()) return Optional.empty();
            return web(terms);
        }
        var math = MATH.matcher(text);
        if (math.matches()) {
            String expression = math.group(1).strip();
            if (OPERATION.matcher(expression).find() && !DATE.matcher(expression).matches()) {
                return Optional.of(new CallToolRequest("calculate", Map.of("expression", expression.replace('x', '*'))));
            }
        }
        if (text.contains("nexora") || DIRECT.matcher(text).find()
                || input.length() > 500 || input.chars().anyMatch(Character::isISOControl)) return Optional.empty();
        var conversion = CurrencyConversion.select(text);
        if (conversion.isPresent()) return conversion;
        var reply = CITY_REPLY.matcher(input);
        if (continuingWeather && reply.matches()) {
            var city = weatherLocation(input, reply.group(1));
            if (city.isPresent()) return city;
        }
        if (PRIVATE.matcher(text).find()) return Optional.empty();
        var weather = weather(input);
        if (weather.isPresent()) return weather;
        if (WEATHER_TOPIC.matcher(text).find()) return decide.get();
        if (FRESH.matcher(text).find() || PUBLIC_LOOKUP.matcher(text).find()
                || (WHEN_LIVE.matcher(text).find() && LIVE_TOPIC.matcher(text).find())) return web(input);
        return decide.get();
    }

    // One bit of context lets a city-only reply complete a weather request. No history is sent.
    static boolean continuingWeather(ConversationMemory.Context history) {
        if (history == null || history.exchanges().isEmpty()) return false;
        var last = history.exchanges().getLast();
        String previous = last.user().toLowerCase(Locale.ROOT).replace('’', '\'');
        if (OPT_OUT.matcher(previous).find() || WRITING.matcher(previous).find()) return false;
        return last.assistant().contains("https://open-meteo.com/")
                || WEATHER_TOPIC.matcher(previous).find() || WEATHER_TOPIC.matcher(last.assistant()).find();
    }

    private static Optional<CallToolRequest> weather(String input) {
        String query = input.replace('’', '\'').replaceFirst("[?!.]+$", "").replaceAll(" +", " ");
        query = END_TIME.matcher(query).replaceFirst("");
        var after = CITY_AFTER.matcher(query);
        var before = CITY_BEFORE.matcher(query);
        if (after.matches()) return weatherLocation(query, after.group(1));
        if (before.matches()) return weatherLocation(query, before.group(1));
        return Optional.empty();
    }

    static Optional<CallToolRequest> weatherLocation(String message, String city) {
        if (city.length() > 80 || !PLACE.matcher(city).matches() || NON_PLACE.matcher(city).find()
                || PRIVATE.matcher(city).find()) return Optional.empty();
        // Use the original words, never an invented place or part of another word.
        var match = Pattern.compile("(?iu)(?<![\\p{L}\\p{M}])" + Pattern.quote(city) + "(?![\\p{L}\\p{M}])").matcher(message);
        if (!match.find()) return Optional.empty();
        return Optional.of(new CallToolRequest("get_weather", Map.of("location", match.group())));
    }

    static boolean publicUrl(String url) {
        var uri = URI.create(url);
        String host = uri.getHost();
        boolean https = "https".equalsIgnoreCase(uri.getScheme());
        return (https || "http".equalsIgnoreCase(uri.getScheme()))
                && host != null && host.matches("(?i).+\\.[a-z][a-z0-9-]+")
                && uri.getRawUserInfo() == null && !PRIVATE.matcher(host).find()
                && (uri.getPort() == -1 || uri.getPort() == (https ? 443 : 80))
                && (uri.getQuery() == null || !PRIVATE.matcher(uri.getQuery()).find());
    }

    private static Optional<CallToolRequest> page(String url) {
        // The standalone reader also checks the actual DNS addresses and each redirect.
        if (!publicUrl(url)) throw new IllegalArgumentException("Please use a public URL.");
        return Optional.of(new CallToolRequest("read_web_page", Map.of("url", url)));
    }

    static Optional<CallToolRequest> web(String terms) {
        if (terms.isBlank() || terms.length() > 500 || PRIVATE.matcher(terms).find()
                || terms.contains("://") || terms.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Use public search terms.");
        }
        return Optional.of(new CallToolRequest("search_web", Map.of("query", terms)));
    }
}
