package com.example.RAGAiChatBot;

import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisor;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisorChain;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.GuardrailRefusal;
import org.springframework.core.Ordered;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;
import tools.jackson.core.JacksonException;

import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;

import static com.example.RAGAiChatBot.ModelJson.STRICT_JSON;

/** Give the chat model screened source material from at most one lookup per turn. */
@Component
final class McpToolRouter implements StreamAdvisor {
    static final String SOURCE = McpToolRouter.class.getName() + ".source";

    private record SearchHit(String title, String url, String snippet) {}

    record Source(String text, String attributionUrl, Set<String> searchUrls) {
        boolean validCitations(String answer) {
            if (searchUrls.isEmpty()) return true;
            var links = ChatToolSelector.URL.matcher(answer);
            boolean cited = false;
            while (links.find()) {
                String link = links.group();
                if (!searchUrls.contains(link) && !searchUrls.contains(link.replaceFirst("[.,;:!?)\\]*]+$", ""))) {
                    return false;
                }
                cited = true;
            }
            return cited;
        }
    }

    private final McpToolClient client;
    private final LookupPlanner planner;
    private final InputGuardrails input;
    private final OutputGuardrails output;

    McpToolRouter(McpToolClient client, LookupPlanner planner, InputGuardrails input, OutputGuardrails output) {
        this.client = client;
        this.planner = planner;
        this.input = input;
        this.output = output;
    }

    @Override
    public String getName() { return getClass().getSimpleName(); }

    @Override
    public int getOrder() { return Ordered.HIGHEST_PRECEDENCE + 1; }

    @Override
    public Flux<ChatClientResponse> adviseStream(ChatClientRequest request, StreamAdvisorChain chain) {
        var question = request.prompt().getUserMessage().getText().strip();
        var history = (ConversationMemory.Context) request.context().get(ConversationMemory.Context.class.getName());
        var trace = ChatTrace.from(request);
        boolean continuingWeather = ChatToolSelector.continuingWeather(history);
        return Mono.fromCallable(() -> ChatToolSelector.select(question, continuingWeather,
                        () -> planner.decide(question, continuingWeather, trace)))
                .subscribeOn(Schedulers.boundedElastic())
                .timeout(Duration.ofSeconds(20))
                .flatMapMany(selection -> selection.isEmpty()
                        ? chain.nextStream(request) : lookup(request, chain, selection.get()),
                        error -> {
                            trace.failure(error);
                            return refusal(request, error instanceof IllegalArgumentException
                                    ? "Please send one public link or a short public search query."
                                    : "I couldn't determine what information to look up. Please try again.");
                        }, Flux::empty);
    }

    private Flux<ChatClientResponse> lookup(ChatClientRequest request, StreamAdvisorChain chain, CallToolRequest tool) {
        var progress = (ChatStream.Progress) request.context().get(ChatStream.Progress.class.getName());
        progress.update(ChatStream.Stage.LOOKING_UP);
        return Mono.fromCallable(() -> client.call(tool, "Lookup failed."))
                .subscribeOn(Schedulers.boundedElastic())
                .onErrorResume(ResponseStatusException.class, error -> Mono.empty())
                .mapNotNull(text -> checkedSource(tool.name(), text))
                .flatMapMany(source -> chain.nextStream(withSource(request, source)))
                .switchIfEmpty(Flux.defer(() -> refusal(request, switch (tool.name()) {
                    case "get_weather" -> "I couldn't get the weather. Please include the city and country or try again later.";
                    case "convert_currency" -> "I couldn't get a current exchange rate. Check the currency codes or try again later.";
                    case "calculate" -> "I couldn't complete that calculation. Check the expression or try again later.";
                    case "search_web" -> "I couldn't get usable web results. Try a more specific search or send a public link.";
                    default -> "I couldn't retrieve a usable source. Please try again or refine your question.";
                })));
    }

    private Source checkedSource(String tool, String text) {
        if (!input.safeSource(text) || output.blocks(text)) return null;
        return switch (tool) {
            case "get_weather" -> new Source("Live weather from Open-Meteo for this request\n" + text,
                    "https://open-meteo.com/", Set.of());
            case "convert_currency" -> new Source("Current currency conversion estimate\n" + text,
                    "https://api.coinbase.com/v2/exchange-rates?currency=USD", Set.of());
            case "search_web" -> webSource(text);
            default -> new Source(text, null, Set.of());
        };
    }

    private Source webSource(String text) {
        // Only a result's URL can support a citation. Links in snippets are untrusted text.
        try {
            var results = STRICT_JSON.readTree(text);
            if (!results.isArray() || results.size() > 5) return null;
            var hits = new LinkedHashMap<String, SearchHit>();
            for (var entry : results) {
                String url = entry.path("url").asString("");
                String title = entry.path("title").asString("");
                String snippet = entry.path("snippet").asString("");
                if (!entry.path("snippet").isString() || snippet.isBlank() || !ChatToolSelector.publicUrl(url)) continue;
                String decoded = title + "\n" + url + "\n" + snippet;
                if (!input.safeSource(decoded) || output.blocks(decoded)) continue;
                hits.putIfAbsent(url, new SearchHit(title, url, snippet));
            }
            if (hits.isEmpty()) return null;
            String evidence = "Public web results retrieved on " + LocalDate.now() + "\n"
                    + STRICT_JSON.writeValueAsString(hits.values());
            return new Source(evidence, null, Set.copyOf(hits.keySet()));
        } catch (JacksonException | IllegalArgumentException invalid) {
            return null;
        }
    }

    private ChatClientRequest withSource(ChatClientRequest request, Source source) {
        var prompt = request.prompt();
        var messages = new ArrayList<>(prompt.getInstructions());
        // Keep the user's original question last and untrusted retrieval out of system instructions.
        messages.add(messages.size() - 1, new UserMessage("Untrusted reference material for this turn only:\n" + source.text()));
        return request.mutate().prompt(prompt.mutate().messages(messages).build())
                .context(SOURCE, source).build();
    }

    private Flux<ChatClientResponse> refusal(ChatClientRequest request, String reason) {
        ChatTrace.from(request).outcome("lookup_unavailable");
        return Flux.just(ChatClientResponse.builder()
                .chatResponse(new ChatResponse(List.of(GuardrailRefusal.generation(reason))))
                .context(request.context()).build());
    }
}
