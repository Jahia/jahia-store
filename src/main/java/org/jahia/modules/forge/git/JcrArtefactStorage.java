package org.jahia.modules.forge.git;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.jcr.Binary;
import javax.jcr.RepositoryException;
import org.apache.jackrabbit.core.fs.FileSystem;
import org.jahia.services.content.JCRNodeWrapper;
import org.jahia.services.content.JCRSessionWrapper;
import org.jahia.services.content.JCRTemplate;
import org.jahia.services.sites.JahiaSitesService;

/**
 * Keeps the archive of a version of a git-backed module in the JCR, under the copy of its module:
 * {@code <site>/contents/git-store-data/<module>/<version>}. The store downloads an archive once,
 * when it validates the version, and serves that archive from then on: a download never calls the
 * host of the archive, and every node of a cluster serves the same bytes.
 */
public final class JcrArtefactStorage {

    static final String TYPE = "jnt:forgeGitArtefact";
    static final String P_DATA = "data";
    static final String P_SHA256 = "sha256";
    static final String P_URL = "url";

    private JcrArtefactStorage() {
    }

    private static String modulePath(String siteKey, String moduleName) {
        return JahiaSitesService.SITES_JCR_PATH + FileSystem.SEPARATOR + siteKey + "/contents/" + JcrStoreCopyStorage.FOLDER
                + FileSystem.SEPARATOR + moduleName;
    }

    /**
     * Keep the archive of a version, replacing the one the store kept. Nothing is kept for a
     * module the store has no copy of.
     *
     * @param sha256 the SHA-256 of the file, in lowercase hexadecimal
     */
    public static void write(String siteKey, String moduleName, String version, String sha256, String url, Path file)
            throws IOException {
        try {
            JCRTemplate.getInstance().doExecuteWithSystemSession(session -> {
                String modulePath = modulePath(siteKey, moduleName);
                if (!session.nodeExists(modulePath)) {
                    return null;
                }
                JCRNodeWrapper module = session.getNode(modulePath);
                JCRNodeWrapper node = module.hasNode(version) ? module.getNode(version) : module.addNode(version, TYPE);
                try (InputStream in = Files.newInputStream(file)) {
                    Binary binary = session.getValueFactory().createBinary(in);
                    try {
                        node.setProperty(P_DATA, binary);
                    } finally {
                        binary.dispose();
                    }
                } catch (IOException e) {
                    throw new RepositoryException(e);
                }
                node.setProperty(P_SHA256, sha256);
                node.setProperty(P_URL, url);
                session.save();
                return null;
            });
        } catch (RepositoryException e) {
            throw new IOException("Cannot keep the archive of " + moduleName + " " + version + " in the JCR: " + e.getMessage(), e);
        }
    }

    /** Drop the archive of a version, when the store keeps one. */
    public static void delete(String siteKey, String moduleName, String version) throws IOException {
        try {
            JCRTemplate.getInstance().doExecuteWithSystemSession(session -> {
                String path = modulePath(siteKey, moduleName) + FileSystem.SEPARATOR + version;
                if (session.nodeExists(path)) {
                    session.getNode(path).remove();
                    session.save();
                }
                return null;
            });
        } catch (RepositoryException e) {
            throw new IOException("Cannot drop the archive of " + moduleName + " " + version + ": " + e.getMessage(), e);
        }
    }

    /**
     * The archive the store keeps for a version, when it has the SHA-256 the version states now;
     * null otherwise. The caller disposes of the binary.
     */
    public static Binary binary(JCRSessionWrapper systemSession, String siteKey, String moduleName, String version, String sha256)
            throws RepositoryException {
        String path = modulePath(siteKey, moduleName) + FileSystem.SEPARATOR + version;
        if (sha256 == null || !systemSession.nodeExists(path)) {
            return null;
        }
        JCRNodeWrapper node = systemSession.getNode(path);
        if (!node.hasProperty(P_DATA) || !sha256.equalsIgnoreCase(node.getPropertyAsString(P_SHA256))) {
            return null;
        }
        return node.getProperty(P_DATA).getBinary();
    }
}
