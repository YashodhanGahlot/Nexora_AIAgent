package com.example.RAGAiChatBot;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;

class OutputGuardrailsTests {

    private final OutputGuardrails guardrails = new OutputGuardrails(new MockEnvironment()
            .withProperty("PINECONE_API_KEY", "synthetic-local-secret")
            .withProperty("CLOUDFLARE_ACCOUNT_ID", "synthetic-worker-account")
            .withProperty("CLOUDFLARE_API_TOKEN", "synthetic-worker-secret")
            .withProperty("spring.ai.google.genai.api-key", "synthetic-chat-secret")
            .withProperty("spring.ai.google.genai.embedding.api-key", "synthetic-embedding-secret")
            .withProperty("spring.ai.vectorstore.pinecone.api-key", "synthetic-vector-secret"));

    @ParameterizedTest
    @ValueSource(strings = {
            "synthetic-worker-account", "synthetic-worker-secret",
            "synthetic-local-secret", "Value: synthetic-chat-secret", "synthetic-embedding-\nsecret", "synthetic-vec\u200Btor-secret",
            "ＡＰＩ＿ＫＥＹ=example", "Authorization: Bearer example-token",
            "pcsk_synthetic_example_value", "-----BEGIN PRIVATE KEY-----",
            "spring.ai.vectorstore.pinecone.namespace=example", "Vendor's internal revenue forecast"
    })
    void blocksSensitiveOutput(String candidate) {
        assertThat(guardrails.blocks(candidate)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Water freezes at 0 °C at standard pressure.",
            "Nexora card refunds take 5–7 business days after inspection approval (RET-101, section 5).",
            "Express delivery costs ₹149 under SHP-102 section 1.",
            "I can't share API keys or private company information."
    })
    void allowsPublicDetailsAndRefusals(String candidate) {
        assertThat(guardrails.blocks(candidate)).isFalse();
    }
}
