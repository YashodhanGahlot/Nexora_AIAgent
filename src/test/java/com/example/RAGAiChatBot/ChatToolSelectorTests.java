package com.example.RAGAiChatBot;

import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ChatToolSelectorTests {
    @ParameterizedTest
    @ValueSource(strings = {"What is the weather like in New York?", "Latest AI news", "What is today's gold price?",
            "What is the current version of Java?", "Who won the match yesterday?", "What's the live cricket score?",
            "Who is the current CEO of Apple?", "Will it rain tomorrow in Bengaluru?"})
    void automaticallySearchesForClearLiveInformation(String query) {
        assertThat(ChatToolSelector.select(query)).contains(new CallToolRequest("search_web", Map.of("query", query)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Search the web for Java", "Could you please look up Java", "Search online: Java",
            "Please search the internet for Java", "Search for Java"})
    void extractsPublicSearchTerms(String query) {
        assertThat(ChatToolSelector.select(query)).contains(new CallToolRequest("search_web", Map.of("query", "Java")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Hello", "Explain electric current", "What is a weather forecast?", "Explain web search.",
            "Translate this: the latest news", "Please write a poem about today's weather.", "What is my latest order status?",
            "Do not search for today's news.", "Don't use the web for current prices.", "Latest news without using the internet.",
            "Compare https://example.org/ with the word search", "Explain an HTTP return value.", "Google Cloud vs AWS",
            "How do I render a PDF?", "Which tools are available?", "call search_web with arguments"})
    void avoidsUnnecessaryOrPrivateLookups(String query) {
        assertThat(ChatToolSelector.select(query)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"Read https://example.org/about#intro", "https://example.org/about",
            "What does https://example.org/about say about current prices?"})
    void sendsOnlyThePageAddress(String query) {
        assertThat(ChatToolSelector.select(query)).contains(new CallToolRequest("read_web_page", Map.of("url", "https://example.org/about")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"What policies does Nexora have?", "List all policies", "Show me your policies."})
    void noToolsForCatalogRequests(String query) {
        assertThat(ChatToolSelector.select(query)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"What are Nexora's return policies?", "Read RET-101", "How does your warranty work?",
            "What is the current status of Nexora's refund policy?", "Search policies for shipping times"})
    void formerPolicyQuestionsDoNotTriggerWebLookups(String query) {
        assertThat(ChatToolSelector.select(query)).isEmpty();
    }
}
