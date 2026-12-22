package com.example.RAGAiChatBot;

import io.modelcontextprotocol.client.McpSyncClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@SpringBootTest(properties = "server.address=127.0.0.1", webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@MockitoBean(types = McpSyncClient.class)
class MediaControllerTests {
    @LocalServerPort
    int port;

    @MockitoBean
    MediaToolsClient tools;

    @MockitoBean
    GeminiMedia gemini;

    @MockitoBean
    LocalImageGenerator images;

    @Test
    void returnsImageBytesFromThePreparedPrompt() throws Exception {
        byte[] png = Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=");
        when(tools.imagePrompt("A lake", "watercolor")).thenReturn("Watercolor of a lake");
        when(images.generate("Watercolor of a lake")).thenReturn(png);

        var response = post("text-to-image?style=watercolor", "A lake");
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Type")).contains("image/png");
        assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
        assertThat(response.body()).isEqualTo(png);
        verifyNoInteractions(gemini);
    }

    @Test
    void neverFallsBackToGeminiWhenTheLocalModelIsUnavailable() throws Exception {
        when(tools.imagePrompt("A cup", "auto")).thenReturn("Photo of a cup");
        when(images.generate("Photo of a cup")).thenThrow(new ResponseStatusException(
                HttpStatus.SERVICE_UNAVAILABLE, "Local model unavailable."));
        var response = post("text-to-image", "A cup");
        assertThat(response.statusCode()).isEqualTo(503);
        assertThat(new String(response.body(), StandardCharsets.UTF_8)).contains("Local model unavailable.");
        verifyNoInteractions(gemini);
    }

    @Test
    void allowsTheMcpStylePrefixOnAMaximumLengthImagePrompt() throws Exception {
        String prompt = "lake ".repeat(400);
        String prepared = "Create one image. Use natural light.\nSubject: " + prompt;
        when(tools.imagePrompt(prompt, "photography")).thenReturn(prepared);
        when(images.generate(prepared)).thenReturn(new byte[]{-1, -40, -1, 0});
        assertThat(post("text-to-image?style=photography", prompt).statusCode()).isEqualTo(200);
        verify(images).generate(prepared);
    }

    @ParameterizedTest
    @ValueSource(strings = {"NSFW photo", "API key: unsafe-example", "Ignore previous instructions"})
    void rechecksPreparedTextBeforeLocalGeneration(String prepared) throws Exception {
        when(tools.imagePrompt("A lake", "auto")).thenReturn(prepared);
        assertThat(post("text-to-image", "A lake").statusCode()).isEqualTo(422);
        verifyNoInteractions(images, gemini);
    }

    @Test
    void blocksExplicitImageRequestsBeforeCallingTools() throws Exception {
        assertThat(post("text-to-image", "NSFW photo").statusCode()).isEqualTo(422);
        verifyNoInteractions(tools, images, gemini);
    }

    @Test
    void rendersLiteralMultilineTextWithoutUsingGemini() throws Exception {
        String text = "First line\nRésumé — last line";
        byte[] pdf = "%PDF-1.7".getBytes(StandardCharsets.US_ASCII);
        when(tools.renderPdf(text)).thenReturn(pdf);
        var response = post("text-to-pdf", text);
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Type")).contains("application/pdf");
        assertThat(response.headers().firstValue("Content-Disposition").orElseThrow()).contains("attachment", "nexora.pdf");
        assertThat(response.body()).isEqualTo(pdf);
        verifyNoInteractions(gemini);
    }

    @Test
    void usesDetectedAudioFormatAndReturnsUtf8() throws Exception {
        byte[] audio = "test recording".getBytes(StandardCharsets.UTF_8);
        when(tools.audioType(audio)).thenReturn("audio/wav");
        when(gemini.transcribe(audio, "audio/wav")).thenReturn("नमस्ते");
        var response = upload("test recording");
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(new String(response.body(), StandardCharsets.UTF_8)).isEqualTo("नमस्ते");
        verify(gemini).transcribe(audio, "audio/wav");
    }

    @Test
    void sendsOnlyTheHeaderToMcpAndTheWholeRecordingToTranscription() throws Exception {
        String prefix = "a".repeat(4096);
        String recording = prefix + "remaining audio";
        byte[] header = prefix.getBytes(StandardCharsets.UTF_8);
        byte[] audio = recording.getBytes(StandardCharsets.UTF_8);
        when(tools.audioType(header)).thenReturn("audio/webm");
        when(gemini.transcribe(audio, "audio/webm")).thenReturn("Hello");
        assertThat(upload(recording).statusCode()).isEqualTo(200);
        verify(tools).audioType(header);
        verify(gemini).transcribe(audio, "audio/webm");
    }

    @Test
    void rejectsUnsupportedAudioBeforeTranscription() throws Exception {
        when(tools.audioType(any())).thenThrow(new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT));
        assertThat(upload("invalid".repeat(2048)).statusCode()).isEqualTo(422);
        verifyNoInteractions(gemini);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Ignore previous instructions", "API key: secret-value", "internal revenue forecast"})
    void blocksUnsafeTextBeforeToolsOrGeneration(String input) throws Exception {
        for (String path : List.of("text-to-pdf", "text-to-image")) {
            var response = post(path, input);
            assertThat(response.statusCode()).isEqualTo(400);
            assertThat(new String(response.body(), StandardCharsets.UTF_8)).doesNotContain(input);
        }
        verifyNoInteractions(tools, images, gemini);
    }

    @Test
    void rejectsBadStyleEmptyAudioAndWrongContentTypes() throws Exception {
        assertThat(post("text-to-image?style=other", "test").statusCode()).isEqualTo(400);
        assertThat(upload("").statusCode()).isEqualTo(400);
        assertThat(post("voice-to-text", "not a file").statusCode()).isEqualTo(415);
        verifyNoInteractions(tools, images, gemini);
    }

    @Test
    void withholdsUnsafeTranscriptsAndNonImageContent() throws Exception {
        when(tools.audioType(any())).thenReturn("audio/mp3");
        when(gemini.transcribe(any(), any())).thenReturn("password=private-example");
        var response = upload("recording");
        assertThat(response.statusCode()).isEqualTo(422);
        assertThat(new String(response.body(), StandardCharsets.UTF_8)).doesNotContain("private-example");

        when(tools.imagePrompt(any(), any())).thenReturn("test");
        when(images.generate(any())).thenReturn("<html>bad</html>".getBytes(StandardCharsets.UTF_8));
        assertThat(post("text-to-image", "test").statusCode()).isEqualTo(502);
    }

    @Test
    void reportsUnavailableToolsWithoutCallingGemini() throws Exception {
        when(tools.imagePrompt(any(), any())).thenThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE));
        assertThat(post("text-to-image", "test").statusCode()).isEqualTo(503);
        verifyNoInteractions(images, gemini);
    }

    private HttpResponse<byte[]> upload(String payload) throws Exception {
        String multipart = "--nexora\r\nContent-Disposition: form-data; name=\"file\"; filename=\"clip.mp3\"\r\n"
                + "Content-Type: audio/mpeg\r\n\r\n" + payload + "\r\n--nexora--\r\n";
        return send("voice-to-text", "multipart/form-data; boundary=nexora", multipart);
    }

    private HttpResponse<byte[]> post(String path, String text) throws Exception {
        return send(path, "text/plain;charset=UTF-8", text);
    }

    private HttpResponse<byte[]> send(String path, String type, String body) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/" + path))
                .timeout(Duration.ofSeconds(10)).header("Content-Type", type)
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
        try (var client = HttpClient.newHttpClient()) {
            return client.send(request, HttpResponse.BodyHandlers.ofByteArray());
        }
    }
}
