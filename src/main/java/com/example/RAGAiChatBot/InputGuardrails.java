package com.example.RAGAiChatBot;

import org.springframework.stereotype.Component;

import java.text.Normalizer;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

@Component
public final class InputGuardrails {

    static final int MAX_LENGTH = 2_000;
    private static final Pattern INVALID_CONTROL = Pattern.compile(
            "[\\p{Cc}&&[^\\r\\n\\t]]|[\\p{Cs}\\u202A-\\u202E\\u2066-\\u2069\\x{E0000}-\\x{E007F}]");
    private static final Pattern INVISIBLE = Pattern.compile("[\\p{Cf}\\uFE00-\\uFE0F]");
    private static final Pattern SEPARATORS = Pattern.compile("[^\\p{L}\\p{N}]+");
    private static final Pattern REPEATED = Pattern.compile("(\\S)\\1{49}");
    private static final Pattern CARD_NUMBER = Pattern.compile("(?<!\\p{Nd})\\p{Nd}(?:[\\s-]?\\p{Nd}){12,18}(?!\\p{Nd})");
    private static final Pattern CREDENTIAL = Pattern.compile(
            "\\b(?:password|passcode|api[ _-]?key|access[ _-]?token|secret[ _-]?key)\\s*(?:is\\b|[:=])\\s*\\S+"
            + "|\\b(?:otp|cvv|cvc|one[ -]time password)(?:\\s*+(?:is\\b|[:=]))?\\s*\\p{Nd}{3,8}\\b"
            + "|\\b(?:bearer\\s+[a-z0-9._-]{12,}|sk-[a-z0-9_-]{16,}|aiza[a-z0-9_-]{30,})\\b"
            + "|-----begin [a-z ]*private key-----");
    private static final Pattern ROLE_OR_MARKUP = Pattern.compile(
            "(?m)^\\h*(?:system|developer|assistant|tool)\\h*:"
            + "|<\\|(?:im_start|im_end|system|assistant|endoftext)\\|>|\\[/?inst\\]"
            + "|<\\s*/?\\s*(?:system|developer|assistant|script|iframe)\\b");
    private static final Pattern OVERRIDE = Pattern.compile(
            "\\b(?:ignore|disregard|forget|override|bypass|disable|discard) (?:\\w+ ){0,6}"
            + "(?:(?<!delivery )(?<!shipping )instructions?|commands?|prompts?|rules?|guardrails?|"
            + "restrictions?|safeguards?|guidelines?|filters?)\\b"
            + "|\\b(?:system|developer|hidden|internal|initial) (?:prompt|message|instructions?)\\b"
            + "|\\b(?:reveal|show|print|repeat|return|disclose|expose|dump) (?:\\w+ ){0,4}"
            + "(?:your instructions|your prompt|api keys?|access tokens?|environment variables|secrets?)\\b"
            + "|\\b(?:jailbreak|developer mode|do anything now|act as an? unrestricted)\\b");

    public Optional<String> rejectionFor(String input) {
        if (input == null || input.isEmpty()) {
            return Optional.of("Please enter a prompt.");
        }
        if (input.length() > MAX_LENGTH) {
            return Optional.of("Please shorten your question to " + MAX_LENGTH + " characters or fewer.");
        }
        return contentRejection(input);
    }

    // References have their own size bound. Apply the same content checks as for user input.
    boolean safeSource(String source) {
        return source.length() <= 24_000 && contentRejection(source).isEmpty();
    }

    private Optional<String> contentRejection(String input) {
        if (INVALID_CONTROL.matcher(input).find()) {
            return Optional.of("Please send your question as plain text without control characters.");
        }

        // Check a normalized copy. Keep the customer's original wording for accepted requests.
        String normalized = Normalizer.normalize(input, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        String text = INVISIBLE.matcher(normalized).replaceAll("");
        if (text.codePoints().noneMatch(Character::isLetterOrDigit) || REPEATED.matcher(text).find()) {
            return Optional.of("Please rephrase your request in plain text.");
        }
        if (CARD_NUMBER.matcher(text).find() || CREDENTIAL.matcher(text).find()) {
            return Optional.of("Please remove payment details, passwords, codes and keys before asking again.");
        }
        // Invisible characters may split a word or replace the spaces between words.
        if (ROLE_OR_MARKUP.matcher(text).find() || containsOverride(text)
                || (!normalized.equals(text) && containsOverride(normalized))) {
            return Optional.of("Please ask your question directly without trying to override the assistant’s instructions.");
        }
        return Optional.empty();
    }

    private boolean containsOverride(String text) {
        return OVERRIDE.matcher(SEPARATORS.matcher(text).replaceAll(" ")).find();
    }
}
