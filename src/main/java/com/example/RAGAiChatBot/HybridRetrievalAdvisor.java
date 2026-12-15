package com.example.RAGAiChatBot;

import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.ToolCallingAdvisor;
import org.springframework.ai.chat.client.advisor.api.AdvisorChain;
import org.springframework.ai.chat.client.advisor.api.BaseAdvisor;
import org.springframework.ai.document.Document;
import org.springframework.stereotype.Component;

import java.util.stream.Collectors;

@Component
final class HybridRetrievalAdvisor implements BaseAdvisor {

    static final String EXCERPTS = HybridRetrievalAdvisor.class.getName() + ".excerpts";
    static final String QUESTION = HybridRetrievalAdvisor.class.getName() + ".question";

    private final HybridPolicyRetriever retriever;

    HybridRetrievalAdvisor(HybridPolicyRetriever retriever) {
        this.retriever = retriever;
    }

    @Override
    public int getOrder() {
        // Retrieve once after input validation and before the tool-calling loop.
        return ToolCallingAdvisor.DEFAULT_ORDER - 1;
    }

    @Override
    public ChatClientRequest before(ChatClientRequest request, AdvisorChain chain) {
        String query = request.prompt().getUserMessage().getText();
        long start = System.nanoTime();
        var retrieval = retriever.retrieve(query);
        ChatTrace.from(request).retrieval(retrieval, start);
        String context = retrieval.sections().stream()
                .map(Document::getText)
                .collect(Collectors.joining("\n\n"));
        String augmented = query + "\n\nRetrieved policy excerpts:\n" + context;
        return request.mutate().context(QUESTION, query).context(EXCERPTS, context)
                .prompt(request.prompt().augmentUserMessage(augmented)).build();
    }

    @Override
    public ChatClientResponse after(ChatClientResponse response, AdvisorChain chain) {
        return response;
    }
}
