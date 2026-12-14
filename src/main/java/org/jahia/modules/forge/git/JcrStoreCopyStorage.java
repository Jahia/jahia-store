package org.jahia.modules.forge.git;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import javax.jcr.Binary;
import javax.jcr.RepositoryException;
import org.apache.commons.io.IOUtils;
import org.apache.jackrabbit.core.fs.FileSystem;
import org.jahia.services.content.JCRCallback;
import org.jahia.services.content.JCRNodeWrapper;
import org.jahia.services.content.JCRSessionWrapper;
import org.jahia.services.content.JCRTemplate;
import org.jahia.services.sites.JahiaSitesService;

/**
 * Keeps the copy of a module in the JCR, as one node of the site in the default workspace:
 * {@code <site>/contents/git-store-data/<module>}. The JCR is the same on every node of a cluster,
 * so a refresh on one node serves every node. Read and written in a system session.
 */
public class JcrStoreCopyStorage implements StoreCopyStorage {

    static final String FOLDER = "git-store-data";
    static final String FOLDER_TYPE = "jnt:forgeGitCopyFolder";
    static final String TYPE = "jnt:forgeGitCopy";
    static final String P_DATA = "data";
    static final String P_REVISION = "revision";
    static final String P_GIT_URL = "gitUrl";
    static final String P_BRANCH = "branch";

    private final String folderPath;
    private final String moduleName;

    public JcrStoreCopyStorage(String siteKey, String moduleName) {
        this.folderPath = JahiaSitesService.SITES_JCR_PATH + FileSystem.SEPARATOR + siteKey + "/contents";
        this.moduleName = moduleName;
    }

    private String path() {
        return folderPath + FileSystem.SEPARATOR + FOLDER + FileSystem.SEPARATOR + moduleName;
    }

    private static <T> T inSystemSession(JCRCallback<T> work) throws IOException {
        try {
            return JCRTemplate.getInstance().doExecuteWithSystemSession(work);
        } catch (RepositoryException e) {
            throw new IOException("Cannot reach the copy of the module in the JCR: " + e.getMessage(), e);
        }
    }

    @Override
    public StoreCopy read() throws IOException {
        byte[] bytes = inSystemSession(session -> {
            if (!session.nodeExists(path())) {
                return null;
            }
            Binary binary = session.getNode(path()).getProperty(P_DATA).getBinary();
            try (InputStream in = binary.getStream()) {
                return IOUtils.toByteArray(in);
            } catch (IOException e) {
                throw new RepositoryException(e);
            } finally {
                binary.dispose();
            }
        });
        return bytes == null ? null : StoreCopy.fromBytes(bytes);
    }

    @Override
    public String revision() throws IOException {
        return inSystemSession(session -> session.nodeExists(path()) && session.getNode(path()).hasProperty(P_REVISION)
                ? session.getNode(path()).getProperty(P_REVISION).getString() : null);
    }

    @Override
    public void write(StoreCopy copy) throws IOException {
        byte[] bytes = copy.toBytes();
        String revision = copy.revision();
        inSystemSession(session -> {
            JCRNodeWrapper contents = session.getNode(folderPath);
            JCRNodeWrapper folder = contents.hasNode(FOLDER) ? contents.getNode(FOLDER) : contents.addNode(FOLDER, FOLDER_TYPE);
            JCRNodeWrapper node = folder.hasNode(moduleName) ? folder.getNode(moduleName) : folder.addNode(moduleName, TYPE);
            Binary binary = session.getValueFactory().createBinary(new ByteArrayInputStream(bytes));
            try {
                node.setProperty(P_DATA, binary);
            } finally {
                binary.dispose();
            }
            node.setProperty(P_REVISION, revision);
            node.setProperty(P_GIT_URL, copy.getUrl());
            node.setProperty(P_BRANCH, copy.getBranch());
            session.save();
            return null;
        });
    }

    @Override
    public void delete() throws IOException {
        inSystemSession((JCRSessionWrapper session) -> {
            if (session.nodeExists(path())) {
                session.getNode(path()).remove();
                session.save();
            }
            return null;
        });
    }
}
