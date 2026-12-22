package com.example.RAGAiChatBot;

interface ImageGenerator {
    /** Return only screened image bytes. A failed safety check must abort the turn. */
    byte[] generate(String preparedPrompt);
}
