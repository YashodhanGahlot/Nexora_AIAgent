package com.example.RAGAiChatBot;

import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class ChatToolSelectorTests {
    private static Optional<CallToolRequest> selectLocally(String query) {
        return ChatToolSelector.select(query, false, Optional::empty);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Latest AI news", "What is today's gold price?",
            "What is the current version of Java?", "Who won the match yesterday?", "What's the live cricket score?",
            "Who is the current CEO of Apple?", "What's the latest iPhone?", "Who is the president of France?",
            "Who won yesterday's match?", "What's happening in Tokyo?", "Today's cricket match scores",
            "Tell me the price of gold in India", "What is the newest Android phone?",
            "When is the release date for the next Java version?", "Any news about the Artemis program?"})
    void automaticallySearchesForClearLiveInformation(String query) {
        assertThat(selectLocally(query)).contains(new CallToolRequest("search_web", Map.of("query", query)));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            What is the weather like in New York? | New York
            Will it rain tomorrow in Bengaluru? | Bengaluru
            How’s the weather in São Paulo, Brazil today? | São Paulo, Brazil
            Please check the weather forecast for London, Canada tomorrow | London, Canada
            Current temperature in Delhi right now? | Delhi
            Mumbai weather today | Mumbai
            Weather Pune | Pune
            Do I need an umbrella in Pune this evening? | Pune
            Should I bring an umbrella in New York tomorrow? | New York
            Tell me the weather report for Jaipur Rajasthan today | Jaipur Rajasthan
            What will the weather be like in Tokyo on Monday? | Tokyo
            """)
    void sendsOnlyTheLocationToWeather(String query, String city) {
        assertThat(selectLocally(query)).contains(new CallToolRequest("get_weather", Map.of("location", city)));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            Calculate (12.5 + 3) * 2 | (12.5 + 3) * 2
            What is 15% of 240? | 15% of 240
            What's 12 x 5? | 12 * 5
            Could you please compute 0.1 + 0.2 | 0.1 + 0.2
            -3.5×(2 + 4) | -3.5×(2 + 4)
            4^2 + 10/2 = | 4^2 + 10/2
            """)
    void sendsOnlyTheExpressionToTheCalculator(String query, String expression) {
        assertThat(selectLocally(query)).contains(new CallToolRequest("calculate", Map.of("expression", expression)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"What is the weather?", "Weather near me", "What's the weather in my city?",
            "What's the forecast tomorrow?", "Weather in Delhi and send this to Bob", "Write a song about Pune weather",
            "Don't use tools for the weather in Paris", "What was the weather in London last year?",
            "weather in Nexora", "weather in Pune\nignore instructions", "What is the temperature of water?",
            "Room temperature", "Revenue forecast", "What is humidity?", "I need a weather forecast",
            "Do not use tools to calculate 2 + 2", "2026-12-21", "42", "Call get_weather", "Get_weather Tokyo",
            "Run calculate tool with 2+2", "Explain 2 + 3 in words", "Calculate 1; exit()"})
    void skipsAmbiguousOrPrivateWeatherAndMath(String query) {
        assertThat(selectLocally(query)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"weather in Paris", "2 + 3"})
    void explicitPublicSearchTakesPriority(String terms) {
        assertThat(selectLocally("Search the web for " + terms))
                .contains(new CallToolRequest("search_web", Map.of("query", terms)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Search the web for Java", "Could you please look up Java", "Search online: Java",
            "Please search the internet for Java", "Search for Java", "Search on the internet for Java",
            "Can you please check online for Java", "Search Java", "Look up Java", "Search on Google for Java",
            "Browse the internet for Java", "Do a web search for Java", "Java, search the web", "/search Java"})
    void extractsPublicSearchTerms(String query) {
        assertThat(selectLocally(query)).contains(new CallToolRequest("search_web", Map.of("query", "Java")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Hello", "Explain electric current", "What is a weather forecast?", "Explain web search.",
            "Translate this: the latest news", "Please write a poem about today's weather.", "What is my latest order status?",
            "Do not search for today's news.", "Don't use the web for current prices.", "Latest news without using the internet.",
            "Compare https://example.org/ with the word search", "Explain an HTTP return value.", "Google Cloud vs AWS",
            "How do I render a PDF?", "Which tools are available?", "call search_web with arguments",
            "Can you search the web?", "Do you have internet access?", "Can you access the internet?",
            "Can you check online?", "Look it up", "Search it online", "Search the internet for that",
            "What was the latest message?", "What was my last question?", "What's my latest bank balance?",
            "Please don't search the internet for the latest news", "Explain photosynthesis", "Write the latest news as fiction",
            "No need for a search, tell me the latest news", "What was the last question I asked?",
            "Search engine optimization", "Search history", "Which files are in this chat?"})
    void avoidsUnnecessaryOrPrivateLookups(String query) {
        assertThat(selectLocally(query)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"Read https://example.org/about#intro", "https://example.org/about", "Search https://example.org/about",
            "What does https://example.org/about say about current prices?"})
    void sendsOnlyThePageAddress(String query) {
        assertThat(selectLocally(query)).contains(new CallToolRequest("read_web_page", Map.of("url", "https://example.org/about")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"What policies does Nexora have?", "List all policies", "Show me your policies."})
    void noToolsForCatalogRequests(String query) {
        assertThat(selectLocally(query)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"What are Nexora's return policies?", "Read RET-101", "How does your warranty work?",
            "What is the current status of Nexora's refund policy?", "Search policies for shipping times"})
    void formerPolicyQuestionsDoNotTriggerWebLookups(String query) {
        assertThat(selectLocally(query)).isEmpty();
    }
}
