package org.jahia.modules.forge.validation;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import org.jahia.modules.forge.git.JcrArtefactStorage;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import org.apache.commons.codec.binary.Hex;
import org.apache.commons.io.IOUtils;
import org.apache.commons.io.output.NullOutputStream;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.impl.classic.CloseableHttpResponse;
import org.jahia.services.notification.HttpClientService;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;

/**
 * The integrity check: an archive that another host serves must be the one its version states.
 * The version states the SHA-256 of its archive, and the check downloads the archive and compares.
 * An archive the store holds itself passes.
 */
@Component(service = ModuleValidator.class, immediate = true, property = "forge.validator=integrity")
public class IntegrityValidator implements ModuleValidator {

    public static final String KEY = "integrity";

    @Reference
    private HttpClientService httpClientService;

    @Override
    public String getKey() {
        return KEY;
    }

    @Override
    public String getLabel() {
        return "Integrity";
    }

    @Override
    public String getDescription() {
        return "The archive is the one its version states: its SHA-256 is compared.";
    }

    @Override
    public int getOrder() {
        return 5;
    }

    @Override
    public ValidationResult validate(ModuleArtifact artifact) {
        if (!artifact.isExternal()) {
            return ValidationResult.approved("The store holds the archive itself.");
        }
        if (artifact.getSha256() == null) {
            return missing();
        }
        try (CloseableHttpResponse response = httpClientService.getHttpClient(artifact.getArtifactUrl())
                .execute(new HttpGet(URI.create(artifact.getArtifactUrl())))) {
            if (response.getCode() != 200) {
                return ValidationResult.rejected("The archive cannot be downloaded: " + artifact.getArtifactUrl() + " answers "
                        + response.getCode() + ".");
            }
            return compareAndKeep(artifact, response.getEntity().getContent());
        } catch (IOException e) {
            throw new UncheckedIOException("The archive cannot be downloaded from " + artifact.getArtifactUrl(), e);
        }
    }

    /**
     * Download the archive once: compare it, and keep it in the store when it is the one the
     * version states, so the store serves that archive from then on. An archive that fails the
     * comparison takes the place of none, and the one the store kept for the version goes.
     */
    private static ValidationResult compareAndKeep(ModuleArtifact artifact, InputStream content) throws IOException {
        Path file = Files.createTempFile("forge-artefact-", ".jar");
        try {
            try (InputStream in = content) {
                Files.copy(in, file, StandardCopyOption.REPLACE_EXISTING);
            }
            ValidationResult result;
            try (InputStream in = Files.newInputStream(file)) {
                result = compare(artifact, in);
            }
            if (result.getStatus() == ValidationStatus.APPROVED) {
                JcrArtefactStorage.write(artifact.getSiteKey(), artifact.getModuleName(), artifact.getVersion(), artifact.getSha256(),
                        artifact.getArtifactUrl(), file);
            } else {
                JcrArtefactStorage.delete(artifact.getSiteKey(), artifact.getModuleName(), artifact.getVersion());
            }
            return result;
        } finally {
            Files.deleteIfExists(file);
        }
    }

    /** The verdict on the content of an archive of another host, against the SHA-256 its version states. */
    static ValidationResult compare(ModuleArtifact artifact, InputStream content) throws IOException {
        if (artifact.getSha256() == null) {
            return missing();
        }
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IOException("SHA-256 is not available", e);
        }
        try (InputStream in = new DigestInputStream(content, digest)) {
            IOUtils.copy(in, NullOutputStream.NULL_OUTPUT_STREAM);
        }
        String actual = Hex.encodeHexString(digest.digest());
        if (!actual.equals(artifact.getSha256())) {
            return ValidationResult.rejected("The archive is not the one the version states: its SHA-256 is " + actual
                    + " and the version states " + artifact.getSha256() + ".");
        }
        return ValidationResult.approved("The archive has the SHA-256 the version states: " + actual + ".");
    }

    private static ValidationResult missing() {
        return ValidationResult.rejected("The version states no sha256. A version whose archive is on another host states the"
                + " SHA-256 of that archive, so the store serves this archive and no other.");
    }
}
