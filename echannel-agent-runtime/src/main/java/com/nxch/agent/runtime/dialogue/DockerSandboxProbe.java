package com.nxch.agent.runtime.dialogue;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.TimeUnit;

/** 轻量 Docker daemon 可用性探测；结果短时缓存，避免每轮重复 fork 进程。 */
final class DockerSandboxProbe {

    private static final Duration CACHE_TTL = Duration.ofSeconds(10);
    private static volatile Instant checkedAt = Instant.EPOCH;
    private static volatile boolean available;

    private DockerSandboxProbe() {
    }

    static boolean available() {
        Instant now = Instant.now();
        if (Duration.between(checkedAt, now).compareTo(CACHE_TTL) < 0) {
            return available;
        }
        synchronized (DockerSandboxProbe.class) {
            if (Duration.between(checkedAt, Instant.now()).compareTo(CACHE_TTL) < 0) {
                return available;
            }
            available = probe();
            checkedAt = Instant.now();
            return available;
        }
    }

    /** 供单测注入探测结果。 */
    static void override(Boolean value) {
        synchronized (DockerSandboxProbe.class) {
            if (value == null) {
                checkedAt = Instant.EPOCH;
                return;
            }
            available = value;
            checkedAt = Instant.now();
        }
    }

    private static boolean probe() {
        Process process = null;
        try {
            process = new ProcessBuilder("docker", "info", "--format", "{{.ServerVersion}}")
                    .redirectErrorStream(true)
                    .start();
            StringBuilder output = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    output.append(line).append('\n');
                }
            }
            if (!process.waitFor(2, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return false;
            }
            return process.exitValue() == 0 && !output.toString().isBlank();
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return false;
        } finally {
            if (process != null) {
                process.destroy();
            }
        }
    }
}
