package com.example.RAGAiChatBot;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;

/** One SSE subscription. Only fixed progress signals can cross the review boundary. */
final class ChatStream {
    enum Stage { LOOKING_UP, GENERATING, WRITING, REVIEWING, REVISING }

    interface Progress {
        void update(Stage stage);
    }

    record Event(String type, String text, UUID conversationId) {}

    static Flux<Event> events(Function<Progress, Mono<ChatService.Reply>> ask) {
        return Flux.create(sink -> {
            Progress progress = stage -> sink.next(new Event("status", stage.name(), null));
            var subscription = ask.apply(progress).subscribe(reply -> {
                sendReply(reply, sink::next);
                sink.complete();
            }, error -> {
                // Unknown conversations fail before the first event. Later failures can no longer
                // change the HTTP status, so close the stream with a safe error message.
                if (error instanceof ResponseStatusException ex && ex.getStatusCode().equals(HttpStatus.NOT_FOUND)) {
                    sink.error(error);
                    return;
                }
                String message = error instanceof ResponseStatusException ex && ex.getStatusCode().equals(HttpStatus.CONFLICT)
                        ? "This chat changed in another tab. Refresh and try again."
                        : "Could not complete your request. Please try again.";
                sink.next(new Event("error", message, null));
                sink.complete();
            });
            sink.onCancel(subscription);
        });
    }

    private static void sendReply(ChatService.Reply reply, Consumer<Event> send) {
        String text = reply.text();
        // Bound frame count for long replies and keep supplementary Unicode characters intact.
        int size = Math.max(12, (text.length() + 63) / 64);
        for (int start = 0; start < text.length();) {
            int end = Math.min(start + size, text.length());
            if (end < text.length() && Character.isHighSurrogate(text.charAt(end - 1))) end++;
            send.accept(new Event("delta", text.substring(start, end), null));
            start = end;
        }
        send.accept(new Event("done", null, reply.conversationId()));
    }
}
