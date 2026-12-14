/*
 * ==========================================================================================
 * =                            JAHIA'S ENTERPRISE DISTRIBUTION                             =
 * ==========================================================================================
 *
 *                                  http://www.jahia.com
 *
 * JAHIA'S ENTERPRISE DISTRIBUTIONS LICENSING - IMPORTANT INFORMATION
 * ==========================================================================================
 *
 *     Copyright (C) 2002-2026 Jahia Solutions Group. All rights reserved.
 *
 *     This file is part of a Jahia's Enterprise Distribution.
 *
 *     Jahia's Enterprise Distributions must be used in accordance with the terms
 *     contained in the Jahia Solutions Group Terms & Conditions as well as
 *     the Jahia Sustainable Enterprise License (JSEL).
 *
 *     For questions regarding licensing, production usage...
 *     please contact our team at sales@jahia.com or go to http://www.jahia.com/license.
 *
 * ==========================================================================================
 */
package org.jahia.modules.forge.git;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.List;
import javax.jcr.RepositoryException;
import org.apache.commons.lang.StringUtils;
import org.jahia.modules.external.ExternalContentStoreProvider;
import org.jahia.modules.forge.validation.ModuleArtifact;
import org.jahia.services.content.JCRNodeWrapper;
import org.jahia.services.content.JCRSessionWrapper;
import org.jahia.services.content.JCRStoreProvider;
import org.jahia.services.content.decorator.JCRMountPointNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The registration of a git-backed module, as docs/git-backed-modules.md states it: one mount
 * point node per repository under {@code /mounts}, served under the modules repository of the
 * site. The GraphQL API of the administration and the actions of the storefront all go through
 * here, so a repository is read, refused and refreshed the same way whoever asks.
 */
public final class GitModuleRegistrations {

    public static final String MOUNTS_PATH = "/mounts";
    private static final Logger LOGGER = LoggerFactory.getLogger(GitModuleRegistrations.class);

    private GitModuleRegistrations() {
    }

    /**
     * @return the URL, trimmed
     * @throws StoreManifestException when it is not an absolute http or https URL
     */
    public static String validateGitUrl(String gitUrl) {
        String url = StringUtils.trimToEmpty(gitUrl);
        URI uri;
        try {
            uri = new URI(url);
        } catch (URISyntaxException e) {
            throw new StoreManifestException("The git URL is not a valid URL: " + url, e);
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase();
        if (!uri.isAbsolute() || uri.getHost() == null || !("http".equals(scheme) || "https".equals(scheme))) {
            throw new StoreManifestException("The git URL must be an absolute http or https URL: " + url);
        }
        // The URL is compared with the prefixes a company allows, so it names its repository in one way only.
        String rawPath = StringUtils.defaultString(uri.getRawPath());
        String lowerPath = rawPath.toLowerCase();
        if (uri.getRawUserInfo() != null || !rawPath.equals(uri.normalize().getRawPath()) || rawPath.contains("//")
                || lowerPath.contains("%2f") || lowerPath.contains("%2e") || lowerPath.contains("%5c") || rawPath.contains("\\")) {
            throw new StoreManifestException("The git URL must name its repository with no user, no dot segment and no encoded separator: " + url);
        }
        return url;
    }

    /**
     * Read the repository, so one that fails the contract is refused before anything is written.
     * The answer carries the module and the copy of its store data, which a registration keeps.
     *
     * @param branch the branch the registration names, or null for the one of the settings
     * @throws IOException            when the remote cannot be read
     * @throws StoreManifestException when the repository fails the contract
     */
    public static GitModuleLoader.Fetched read(GitStoreSettings settings, String url, String branch) throws IOException {
        return GitModuleLoader.fetch(settings.getCacheDir(), url, StringUtils.defaultIfBlank(branch, settings.getBranch()), null);
    }

    /**
     * The branch a registration names for the store data of its repository, trimmed, or null when
     * it names none: the store then reads the branch of its settings, or the default branch.
     *
     * @throws StoreManifestException when the value cannot be the name of a branch
     */
    public static String validateBranch(String branch) {
        String name = StringUtils.trimToNull(branch);
        if (name != null && !GitRepositoryReader.isBranchName(name)) {
            throw new StoreManifestException("The branch is not a valid branch name: " + name);
        }
        return name;
    }

    /** The name of the mount point node of a module. */
    public static String mountName(String moduleName) {
        return moduleName + JCRMountPointNode.MOUNT_SUFFIX;
    }

    /** True when the store already holds a module of that name, local or git-backed. */
    public static boolean exists(JCRSessionWrapper session, JCRNodeWrapper repository, String moduleName) throws RepositoryException {
        return repository.hasNode(moduleName) || session.getNode(MOUNTS_PATH).hasNode(mountName(moduleName));
    }

    /**
     * Create the mount point node and save the session. The caller checks {@link #exists} first,
     * and reads the repository first. The provider is mounted by Jahia when the save lands.
     *
     * @param branch       the branch the store data is read from, or null for the one of the settings
     * @param registeredBy the user the module is registered for, who the module reads as its creator
     */
    public static JCRNodeWrapper register(JCRSessionWrapper session, JCRNodeWrapper repository, String url, String branch,
                                          String registeredBy, GitModuleLoader.Fetched fetched) throws RepositoryException {
        return register(session, repository, url, branch, registeredBy, fetched, null, null);
    }

    /**
     * @param companyId the company whose folder holds the data of the module, or null for the folder of the store
     * @param group     the group of that company the user registered the module for, or null
     */
    public static JCRNodeWrapper register(JCRSessionWrapper session, JCRNodeWrapper repository, String url, String branch,
                                          String registeredBy, GitModuleLoader.Fetched fetched, String companyId, String group)
            throws RepositoryException {
        String moduleName = fetched.getModule().getManifest().getName();
        // The copy first: the provider reads it as soon as the mount point lands.
        JcrStoreCopyStorage storage = new JcrStoreCopyStorage(repository.getResolveSite().getSiteKey(), moduleName, companyId,
                fetched.getModule().getManifest().getGroupId());
        try {
            storage.write(fetched.getCopy());
        } catch (IOException e) {
            throw new RepositoryException("Cannot keep the copy of " + url + ": " + e.getMessage(), e);
        }
        try {
            return mount(session, repository, url, branch, registeredBy, companyId, group, moduleName);
        } catch (RepositoryException | RuntimeException e) {
            // A registration that fails keeps nothing: an orphan copy would hold the folder of its company.
            try {
                storage.delete();
            } catch (IOException cleanup) {
                LOGGER.warn("The copy of {} stays after its registration failed", url, cleanup);
            }
            throw e;
        }
    }

    private static JCRNodeWrapper mount(JCRSessionWrapper session, JCRNodeWrapper repository, String url, String branch,
                                        String registeredBy, String companyId, String group, String moduleName)
            throws RepositoryException {
        JCRNodeWrapper mount = session.getNode(MOUNTS_PATH).addNode(mountName(moduleName), GitStoreProviderFactory.NODE_TYPE);
        mount.setProperty(GitStoreProviderFactory.P_GIT_URL, url);
        if (StringUtils.isNotBlank(branch)) {
            mount.setProperty(GitStoreProviderFactory.P_BRANCH, branch);
        }
        if (StringUtils.isNotBlank(registeredBy)) {
            mount.setProperty(GitStoreProviderFactory.P_REGISTERED_BY, registeredBy);
        }
        if (StringUtils.isNotBlank(companyId)) {
            mount.setProperty(GitStoreProviderFactory.P_COMPANY, companyId);
        }
        if (StringUtils.isNotBlank(group)) {
            mount.setProperty(GitStoreProviderFactory.P_COMPANY_GROUP, group);
        }
        mount.setProperty(JCRMountPointNode.MOUNT_POINT_PROPERTY_NAME, repository);
        session.save();
        return mount;
    }

    /**
     * Read the repository of a registration whose provider is not mounted, because the store keeps
     * no copy of it: fetch it, keep the copy, and mount the provider again. Saves the session.
     *
     * @throws IOException            when the remote cannot be read
     * @throws StoreManifestException when the repository fails the contract, or describes another module
     */
    public static GitModule recover(JCRSessionWrapper session, JCRNodeWrapper mount, GitStoreSettings settings, String siteKey,
                                    String moduleName) throws IOException, RepositoryException {
        String url = mount.getProperty(GitStoreProviderFactory.P_GIT_URL).getString();
        String branch = mount.hasProperty(GitStoreProviderFactory.P_BRANCH) ? mount.getProperty(GitStoreProviderFactory.P_BRANCH).getString() : null;
        GitModuleLoader.Fetched fetched = read(settings, url, branch);
        if (!moduleName.equals(fetched.getModule().getManifest().getName())) {
            throw new StoreManifestException("The repository now describes the module " + fetched.getModule().getManifest().getName()
                    + ", not " + moduleName);
        }
        String companyId = mount.hasProperty(GitStoreProviderFactory.P_COMPANY) ? mount.getProperty(GitStoreProviderFactory.P_COMPANY).getString() : null;
        new JcrStoreCopyStorage(siteKey, moduleName, companyId, fetched.getModule().getManifest().getGroupId()).write(fetched.getCopy());
        if (mount instanceof JCRMountPointNode) {
            ((JCRMountPointNode) mount).setMountStatus(JCRMountPointNode.MountStatus.mounted);
            session.save();
        }
        return fetched.getModule();
    }

    /**
     * Remove a registration with the copy that the store keeps of its repository, and save the
     * session. The repository itself is untouched.
     *
     * @return false when the registration went and the copy stays, which the caller reports
     */
    public static boolean remove(JCRSessionWrapper session, JCRNodeWrapper mount, String siteKey, String moduleName) throws RepositoryException {
        // JCRMountPointNode.remove() stops the provider before the node goes.
        mount.remove();
        session.save();
        try {
            new JcrStoreCopyStorage(siteKey, moduleName).delete();
            return true;
        } catch (IOException e) {
            LOGGER.warn("The copy of the module {} of the site {} could not be removed", moduleName, siteKey, e);
            return false;
        }
    }

    /** The mount point node of a module of the repository, or null when the module is not git-backed. */
    public static JCRNodeWrapper mountOf(JCRSessionWrapper session, JCRNodeWrapper repository, String moduleName) throws RepositoryException {
        if (StringUtils.isBlank(moduleName) || moduleName.contains("/") || moduleName.contains("..")) {
            throw new RepositoryException("Invalid module name: " + moduleName);
        }
        String path = MOUNTS_PATH + "/" + mountName(moduleName);
        if (!session.nodeExists(path)) {
            return null;
        }
        JCRNodeWrapper mount = session.getNode(path);
        if (!mount.isNodeType(GitStoreProviderFactory.NODE_TYPE) || !targets(mount, repository)) {
            return null;
        }
        return mount;
    }

    /** True when the mount point serves its module under this repository. */
    public static boolean targets(JCRNodeWrapper mount, JCRNodeWrapper repository) throws RepositoryException {
        if (!mount.hasProperty(JCRMountPointNode.MOUNT_POINT_PROPERTY_NAME)) {
            return false;
        }
        try {
            return repository.getIdentifier().equals(mount.getProperty(JCRMountPointNode.MOUNT_POINT_PROPERTY_NAME).getNode().getIdentifier());
        } catch (RepositoryException e) {
            return false;
        }
    }

    /** The versions of a reading of a module, the disabled ones left out, as the validation sees them. */
    public static List<ModuleArtifact> artifactsOf(String siteKey, GitModule module) {
        List<ModuleArtifact> artifacts = new ArrayList<>();
        for (GitModule.Version version : module.getVersions()) {
            if (!version.isDisabled()) {
                artifacts.add(new ModuleArtifact(siteKey, module.getManifest().getName(), version.getNumber(),
                        module.getManifest().getGroupId(), version.getArtifactUrl(), module.getRepositoryUrl(), version.getSha256(), version.getFingerprint()));
            }
        }
        return artifacts;
    }

    /** The user a mount point was registered for, or null. */
    public static String registeredBy(JCRNodeWrapper mount) throws RepositoryException {
        return mount.hasProperty(GitStoreProviderFactory.P_REGISTERED_BY)
                ? StringUtils.trimToNull(mount.getProperty(GitStoreProviderFactory.P_REGISTERED_BY).getString()) : null;
    }

    /** The data source of a mounted registration, or null when the provider is not mounted. */
    public static GitStoreDataSource dataSourceOf(JCRNodeWrapper mount) throws RepositoryException {
        if (!(mount instanceof JCRMountPointNode)) {
            return null;
        }
        JCRStoreProvider provider = ((JCRMountPointNode) mount).getMountProvider();
        if (provider instanceof ExternalContentStoreProvider
                && ((ExternalContentStoreProvider) provider).getDataSource() instanceof GitStoreDataSource) {
            return (GitStoreDataSource) ((ExternalContentStoreProvider) provider).getDataSource();
        }
        return null;
    }
}
