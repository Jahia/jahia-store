package org.jahia.modules.forge.validation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.apache.commons.codec.digest.DigestUtils;
import org.junit.jupiter.api.Test;

class IntegrityValidatorTest {

    private static final String ARCHIVE = "the archive";
    private static final String SHA256_OF_ANOTHER = "f9f3b6ae6a7f0a4d0b0cbc0f0d6d9f5b4a8e2a2c2a7c6c0c0e7a5e2d0f6f7a11";

    private static ModuleArtifact external(String sha256) {
        return new ModuleArtifact("store", "my-module", "1.0.0", "org.example", "https://downloads.example.com/my-module-1.0.0.jar",
                "https://git.example.com/my-module", sha256);
    }

    private static ValidationResult compare(ModuleArtifact artifact) throws IOException {
        return IntegrityValidator.compare(artifact, new ByteArrayInputStream(ARCHIVE.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void anArchiveTheStoreHoldsPasses() {
        ModuleArtifact local = new ModuleArtifact("store", "my-module", "1.0.0", "org.example",
                "/modules/mavenproxy/store/org/example/my-module/1.0.0/my-module-1.0.0.jar", null);

        assertThat(local.isExternal()).isFalse();
        assertThat(new IntegrityValidator().validate(local).getStatus()).isEqualTo(ValidationStatus.APPROVED);
    }

    @Test
    void anArchiveOfAnotherHostWithoutSha256IsRejectedBeforeAnyDownload() {
        ValidationResult result = new IntegrityValidator().validate(external(null));

        assertThat(result.getStatus()).isEqualTo(ValidationStatus.REJECTED);
        assertThat(result.getComments().get(0)).contains("states no sha256");
    }

    @Test
    void anArchiveWithTheStatedSha256Passes() throws IOException {
        String actual = DigestUtils.sha256Hex(ARCHIVE);

        ValidationResult result = compare(external(actual.toUpperCase()));

        assertThat(result.getStatus()).isEqualTo(ValidationStatus.APPROVED);
        assertThat(result.getComments().get(0)).contains(actual);
    }

    @Test
    void anArchiveWithAnotherSha256IsRejectedWithBothValues() throws IOException {
        ValidationResult result = compare(external(SHA256_OF_ANOTHER));

        assertThat(result.getStatus()).isEqualTo(ValidationStatus.REJECTED);
        assertThat(result.getComments().get(0)).contains(SHA256_OF_ANOTHER)
                .contains(DigestUtils.sha256Hex(ARCHIVE));
    }

    @Test
    void aDownloadStopsPastItsSizeOrItsDeadline() throws IOException {
        byte[] content = new byte[20_000];
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        assertThat(IntegrityValidator.copyWithinLimits(new ByteArrayInputStream(content), out, 20_000, System.nanoTime() + 60_000_000_000L)).isTrue();
        assertThat(out.size()).isEqualTo(20_000);
        assertThat(IntegrityValidator.copyWithinLimits(new ByteArrayInputStream(content), new java.io.ByteArrayOutputStream(), 19_999,
                System.nanoTime() + 60_000_000_000L)).isFalse();
        assertThat(IntegrityValidator.copyWithinLimits(new ByteArrayInputStream(content), new java.io.ByteArrayOutputStream(), 20_000,
                System.nanoTime() - 1)).isFalse();
    }

    @Test
    void anArchiveItsHostDoesNotServeIsRejectedWithTheAnswer() throws Exception {
        com.sun.net.httpserver.HttpServer server = com.sun.net.httpserver.HttpServer.create(
                new java.net.InetSocketAddress(java.net.InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            exchange.sendResponseHeaders(404, -1);
            exchange.close();
        });
        server.start();
        try {
            ValidationResult result = validatorOn().validate(hostedAt(server.getAddress().getPort()));

            assertThat(result.getStatus()).isEqualTo(ValidationStatus.REJECTED);
            assertThat(result.getComments().get(0)).contains("answers 404");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void aHostThatDoesNotAnswerIsAFailureOfTheCheckAndNoVerdict() throws Exception {
        int closedPort;
        try (java.net.ServerSocket socket = new java.net.ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress())) {
            closedPort = socket.getLocalPort();
        }
        IntegrityValidator validator = validatorOn();
        ModuleArtifact artifact = hostedAt(closedPort);

        assertThatThrownBy(() -> validator.validate(artifact))
                .isInstanceOf(java.io.UncheckedIOException.class)
                .hasMessageContaining("cannot be downloaded");
    }

    private static ModuleArtifact hostedAt(int port) {
        return new ModuleArtifact("store", "my-module", "1.0.0", "org.example", "http://127.0.0.1:" + port + "/my-module-1.0.0.jar",
                "https://git.example.com/my-module", DigestUtils.sha256Hex(ARCHIVE));
    }

    /** A validator whose HTTP client is a real one, as the service of Jahia gives. */
    private static IntegrityValidator validatorOn() throws Exception {
        org.jahia.services.notification.HttpClientService http = org.mockito.Mockito.mock(org.jahia.services.notification.HttpClientService.class);
        org.mockito.Mockito.when(http.getHttpClient(org.mockito.ArgumentMatchers.anyString()))
                .thenReturn(org.apache.hc.client5.http.impl.classic.HttpClients.createDefault());
        IntegrityValidator validator = new IntegrityValidator();
        java.lang.reflect.Field field = IntegrityValidator.class.getDeclaredField("httpClientService");
        field.setAccessible(true);
        field.set(validator, http);
        return validator;
    }
}
