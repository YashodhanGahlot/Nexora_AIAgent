package com.example.RAGAiChatBot;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

@Component
final class BundledMcpServer implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(BundledMcpServer.class);
    private static final String HOST = "127.0.0.1";
    private final Resource serverJar;
    private Path jar;
    private Process process;

    BundledMcpServer(@Value("classpath:mcp/nexora-mcp-server.jar") Resource serverJar) {
        this.serverJar = serverJar;
    }

    String start() {
        try {
            // java -jar needs a real file even when the server is nested inside the client JAR.
            jar = Files.createTempFile("nexora-mcp-", ".jar");
            try (var input = serverJar.getInputStream(); var output = Files.newOutputStream(jar)) {
                input.transferTo(output);
            }
            int port;
            try (var socket = new ServerSocket()) {
                socket.bind(new InetSocketAddress(HOST, 0));
                port = socket.getLocalPort();
            }
            var java = Path.of(System.getProperty("java.home"), "bin", "java");
            var builder = new ProcessBuilder(java.toString(), "-jar", jar.toString(),
                    "--server.address=" + HOST, "--server.port=" + port,
                    "--spring.config.location=classpath:/application.properties",
                    "--spring.main.banner-mode=off").redirectErrorStream(true);
            // Keep the client's credentials, public port and Spring profiles out of the child.
            builder.environment().clear();
            process = builder.start();
            Thread.startVirtualThread(() -> {
                try (var output = process.getInputStream()) {
                    output.transferTo(System.out);
                } catch (IOException e) {
                    if (process.isAlive()) log.warn("Cannot read MCP server output", e);
                }
            });
            log.info("Starting bundled MCP server on {}:{} (PID {})", HOST, port, process.pid());
            awaitListener(process, port, Duration.ofSeconds(45));
            return "http://" + HOST + ":" + port;
        } catch (IOException e) {
            throw new IllegalStateException("Cannot launch the bundled MCP server. Check " + serverJar
                    + ", the Java installation and the temporary directory.", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while starting the bundled MCP server.", e);
        }
    }

    static void awaitListener(Process child, int port, Duration timeout) throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            if (child.waitFor(100, TimeUnit.MILLISECONDS)) {
                throw new IllegalStateException("Bundled MCP server exited during startup with code "
                        + child.exitValue() + ". Check the server output above.");
            }
            try (var socket = new Socket()) {
                socket.connect(new InetSocketAddress(HOST, port), 250);
                return;
            } catch (IOException waiting) {
                // The server is still starting. The client verifies the MCP handshake next.
            }
        }
        throw new IllegalStateException("Bundled MCP server did not listen on " + HOST + ":" + port
                + " within " + timeout.toSeconds() + " seconds.");
    }

    @Override
    public void close() throws IOException {
        if (process != null && process.isAlive()) {
            // Keep the log stream open until the child finishes its own Spring shutdown.
            process.toHandle().destroy();
            try {
                if (!process.waitFor(5, TimeUnit.SECONDS)) {
                    process.destroyForcibly().waitFor(2, TimeUnit.SECONDS);
                }
            } catch (InterruptedException e) {
                process.destroyForcibly();
                Thread.currentThread().interrupt();
            }
        }
        if (jar != null) Files.deleteIfExists(jar);
    }
}
