package com.nxch.agent.runtime.dialogue;

import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.harness.agent.sandbox.ExecResult;
import io.agentscope.harness.agent.sandbox.Sandbox;
import io.agentscope.harness.agent.sandbox.WorkspaceSpec;
import io.agentscope.harness.agent.sandbox.impl.docker.DockerSandboxClient;
import io.agentscope.harness.agent.sandbox.impl.docker.DockerSandboxClientOptions;
import io.agentscope.harness.agent.sandbox.snapshot.NoopSnapshotSpec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 任务 5.1 真实容器断言：沙箱内写入的文件不落宿主工作区，容器停止后无泄漏。
 *
 * <p>默认不运行；设置 {@code AGENT_TEST_DOCKER=1} 才执行；镜像可用
 * {@code AGENT_HARNESS_SANDBOX_IMAGE} 覆盖（默认生产基线 {@code ubuntu:24.04}）。</p>
 */
@EnabledIfEnvironmentVariable(named = "AGENT_TEST_DOCKER", matches = "1")
class HarnessSandboxArtifactIsolationTest {

    @Test
    void sandboxArtifactsStayInsideContainerAndContainerIsCleanedUp(@TempDir Path hostWorkspace) throws Exception {
        String image = System.getenv().getOrDefault("AGENT_HARNESS_SANDBOX_IMAGE", "ubuntu:24.04");
        String marker = "sandbox-marker-" + UUID.randomUUID().toString().replace("-", "");
        DockerSandboxClientOptions options = new DockerSandboxClientOptions()
                .image(image)
                .workspaceRoot("/workspace");
        Sandbox sandbox = new DockerSandboxClient().create(
                new WorkspaceSpec(), new NoopSnapshotSpec(), options);
        try {
            sandbox.start();
            assertThat(sandbox.isRunning()).isTrue();

            ExecResult result = sandbox.exec(RuntimeContext.builder().build(),
                    "mkdir -p /workspace/out && echo " + marker + " > /workspace/out/marker.txt "
                            + "&& stat -c %s /workspace/out/marker.txt "
                            + "&& grep -rHnF " + marker + " /workspace/out",
                    30);
            assertThat(result.exitCode()).as(result.combinedOutput()).isZero();
            assertThat(result.stdout()).contains(String.valueOf(marker.length() + 1));
            assertThat(result.stdout()).contains("/workspace/out/marker.txt:1:" + marker);

            assertThat(Files.walk(hostWorkspace))
                    .as("沙箱产物不得投影或回传到宿主工作区")
                    .noneMatch(p -> p.getFileName().toString().contains(marker));
        } finally {
            sandbox.shutdown();
        }
        assertThat(dockerSandboxContainers()).as("轮末不得残留沙箱容器").isEmpty();
    }

    private static String dockerSandboxContainers() throws Exception {
        Process process = new ProcessBuilder("docker", "ps", "-a",
                "--filter", "name=agentscope-sandbox", "--format", "{{.ID}}")
                .redirectErrorStream(true).start();
        String output;
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            output = reader.lines().reduce("", (a, b) -> a + b + "\n").trim();
        }
        assertThat(process.waitFor()).isZero();
        return output;
    }
}
