package org.jahia.modules.forge.git;

import org.apache.commons.lang.StringUtils;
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
    public static final String P_MODULE = "moduleName";
    static final String P_STATUS = "status";

    /** The folder of a company that holds the data of its modules, under the node of the company. */
    public static final String COMPANY_FOLDER = "modules";
    private static final String COMPANIES = "companies";

    private final String siteKey;
    private final String folderPath;
    private final String moduleName;
    private final String companyId;
    private final String groupId;

    public JcrStoreCopyStorage(String siteKey, String moduleName) {
        this(siteKey, moduleName, null, null);
    }

    /**
     * @param companyId the company whose folder takes the data of a module the store keeps none of
     *                  yet, or null for the folder of the store
     */
    public JcrStoreCopyStorage(String siteKey, String moduleName, String companyId) {
        this(siteKey, moduleName, companyId, null);
    }

    /**
     * @param groupId the group id of the module, which scopes the node of a module the store keeps
     *                no data of yet: the node is named {@code <groupId>.<module>}
     */
    public JcrStoreCopyStorage(String siteKey, String moduleName, String companyId, String groupId) {
        this.groupId = StringUtils.trimToNull(groupId);
        this.siteKey = siteKey;
        this.folderPath = sitePath(siteKey) + "/contents";
        this.moduleName = moduleName;
        this.companyId = companyId;
    }

    private static String sitePath(String siteKey) {
        return JahiaSitesService.SITES_JCR_PATH + FileSystem.SEPARATOR + siteKey;
    }

    /** The folder of a company that holds the data of its modules. */
    public static String companyFolderPath(String siteKey, String companyId) {
        return sitePath(siteKey) + FileSystem.SEPARATOR + COMPANIES + FileSystem.SEPARATOR + companyId + FileSystem.SEPARATOR + COMPANY_FOLDER;
    }

    /**
     * The node that holds the data of a module: in the folder of the store, or in the folder of
     * a company. Null when the store keeps no data of the module.
     */
    public static String locate(JCRSessionWrapper session, String siteKey, String moduleName) throws RepositoryException {
        String inStore = find(session, sitePath(siteKey) + "/contents/" + FOLDER, moduleName);
        if (inStore != null) {
            return inStore;
        }
        String companies = sitePath(siteKey) + FileSystem.SEPARATOR + COMPANIES;
        if (session.nodeExists(companies)) {
            for (JCRNodeWrapper company : session.getNode(companies).getNodes()) {
                String inCompany = find(session, company.getPath() + FileSystem.SEPARATOR + COMPANY_FOLDER, moduleName);
                if (inCompany != null) {
                    return inCompany;
                }
            }
        }
        return null;
    }

    /**
     * The node of a module in a folder: the one that states the name of the module, whatever its
     * group id, or the one named after the module, as the store named it before the group id.
     */
    public static String find(JCRSessionWrapper session, String folder, String moduleName) throws RepositoryException {
        if (!session.nodeExists(folder)) {
            return null;
        }
        for (JCRNodeWrapper node : session.getNode(folder).getNodes()) {
            if (node.hasProperty(P_MODULE) ? moduleName.equals(node.getProperty(P_MODULE).getString()) : moduleName.equals(node.getName())) {
                return node.getPath();
            }
        }
        return null;
    }

    /** The name of the node of a module: {@code <groupId>.<module>}, or the name of the module with no group id. */
    public static String nodeName(String groupId, String moduleName) {
        return StringUtils.isBlank(groupId) ? moduleName : groupId.trim() + "." + moduleName;
    }

    /** The company whose folder holds the data of a module, or null. */
    public static String companyOf(JCRSessionWrapper session, String siteKey, String moduleName) throws RepositoryException {
        String path = locate(session, siteKey, moduleName);
        String companies = sitePath(siteKey) + FileSystem.SEPARATOR + COMPANIES + FileSystem.SEPARATOR;
        return path != null && path.startsWith(companies) ? StringUtils.substringBefore(path.substring(companies.length()), "/") : null;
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
            String path = locate(session, siteKey, moduleName);
            if (path == null) {
                return null;
            }
            Binary binary = session.getNode(path).getProperty(P_DATA).getBinary();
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
        return inSystemSession(session -> {
            String path = locate(session, siteKey, moduleName);
            return path != null && session.getNode(path).hasProperty(P_REVISION) ? session.getNode(path).getProperty(P_REVISION).getString() : null;
        });
    }

    @Override
    public void write(StoreCopy copy) throws IOException {
        byte[] bytes = copy.toBytes();
        String revision = copy.revision();
        inSystemSession(session -> {
            String path = locate(session, siteKey, moduleName);
            JCRNodeWrapper node;
            if (path != null) {
                node = session.getNode(path);
            } else if (companyId != null && session.nodeExists(companyFolderPath(siteKey, companyId))) {
                node = session.getNode(companyFolderPath(siteKey, companyId)).addNode(nodeName(groupId, moduleName), TYPE);
            } else {
                JCRNodeWrapper contents = session.getNode(folderPath);
                JCRNodeWrapper folder = contents.hasNode(FOLDER) ? contents.getNode(FOLDER) : contents.addNode(FOLDER, FOLDER_TYPE);
                node = folder.addNode(nodeName(groupId, moduleName), TYPE);
            }
            node.setProperty(P_MODULE, moduleName);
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
    public String status() throws IOException {
        return inSystemSession(session -> {
            String path = locate(session, siteKey, moduleName);
            return path != null && session.getNode(path).hasProperty(P_STATUS) ? session.getNode(path).getProperty(P_STATUS).getString() : null;
        });
    }

    @Override
    public void setStatus(String status) throws IOException {
        inSystemSession(session -> {
            String path = locate(session, siteKey, moduleName);
            if (path == null) {
                throw new RepositoryException("The store keeps no copy of " + moduleName);
            }
            session.getNode(path).setProperty(P_STATUS, status);
            session.save();
            return null;
        });
    }

    @Override
    public void delete() throws IOException {
        inSystemSession((JCRSessionWrapper session) -> {
            String path = locate(session, siteKey, moduleName);
            if (path != null) {
                session.getNode(path).remove();
                session.save();
            }
            return null;
        });
    }
}
