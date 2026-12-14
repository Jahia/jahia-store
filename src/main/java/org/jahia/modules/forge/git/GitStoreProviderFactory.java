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
import java.util.Collections;
import java.util.Set;
import javax.jcr.RepositoryException;
import org.apache.commons.lang.StringUtils;
import org.jahia.bin.Jahia;
import org.jahia.exceptions.JahiaException;
import org.jahia.exceptions.JahiaInitializationException;
import org.jahia.modules.external.ExternalContentStoreProvider;
import org.jahia.modules.external.ExternalContentStoreProviderFactory;
import org.jahia.modules.forge.settings.ForgeSettingsService;
import org.jahia.modules.forge.validation.ValidationService;
import org.jahia.services.content.JCRNodeWrapper;
import org.jahia.services.content.JCRSessionFactory;
import org.jahia.services.content.JCRStoreProvider;
import org.jahia.services.content.JCRTemplate;
import org.jahia.services.content.ProviderFactory;
import org.jahia.services.sites.JahiaSite;
import org.jahia.services.sites.JahiaSitesService;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Mounts a {@code jnt:gitStoreMountPoint} node as a read-only external provider that serves the
 * module of the repository the node names. Jahia calls it for each such node at startup and
 * when one is created. Nothing extends the nodes it serves: the repository is the whole module.
 */
@Component(service = ProviderFactory.class, immediate = true)
public class GitStoreProviderFactory implements ProviderFactory {

    public static final String NODE_TYPE = "jnt:gitStoreMountPoint";
    public static final String P_GIT_URL = "j:gitUrl";
    public static final String P_REGISTERED_BY = "j:registeredBy";
    public static final String P_BRANCH = "j:branch";
    public static final String P_COMPANY = "j:company";
    public static final String P_COMPANY_GROUP = "j:companyGroup";

    private static final Logger LOGGER = LoggerFactory.getLogger(GitStoreProviderFactory.class);
    /** The servlet that serves a {@code jnt:file} of the live workspace by its path. */
    private static final String FILES_SERVLET = "/files/live";

    @Reference
    private ExternalContentStoreProviderFactory externalContentStoreProviderFactory;

    @Reference
    private GitStoreSettings settings;

    @Reference
    private ValidationService validationService;

    @Reference
    private ForgeSettingsService forgeSettingsService;

    @Override
    public String getNodeTypeName() {
        return NODE_TYPE;
    }

    @Override
    public JCRStoreProvider mountProvider(JCRNodeWrapper mountPoint) throws RepositoryException {
        String url = mountPoint.getProperty(P_GIT_URL).getString();
        String path = mountPoint.getPath();

        String siteKey = StringUtils.substringBetween(path, JahiaSitesService.SITES_JCR_PATH + "/", "/");
        String moduleName = StringUtils.substringAfterLast(path, "/");
        GitStoreDataSource dataSource = new GitStoreDataSource(url, settings.getCacheDir(), new JcrStoreCopyStorage(siteKey, moduleName),
                StringUtils.defaultIfBlank(optional(mountPoint, P_BRANCH), settings.getBranch()), siteLanguages(path), path,
                StringUtils.defaultString(Jahia.getContextPath()) + FILES_SERVLET + path);
        dataSource.setRegisteredBy(optional(mountPoint, P_REGISTERED_BY));
        dataSource.setPublicationGate((version, fingerprint) -> validationService.mayPublish(siteKey, moduleName, version, fingerprint));
        dataSource.setCategoryResolver(name -> categoryId(siteKey, name));

        ExternalContentStoreProvider provider = externalContentStoreProviderFactory.newProvider();
        provider.setKey(mountPoint.getIdentifier());
        provider.setMountPoint(path);
        provider.setDataSource(dataSource);
        provider.setDynamicallyMounted(true);
        provider.setSessionFactory(JCRSessionFactory.getInstance());
        try {
            provider.start();
        } catch (JahiaInitializationException e) {
            throw new RepositoryException("Cannot mount the git-backed module of " + url + " at " + path, e);
        }
        LOGGER.info("Mounted the git-backed module of {} at {}", url, path);
        return provider;
    }

    /**
     * The identifier of the category of the store that a repository names: a child of the root
     * category of the site whose node name or title, in any case, is the name. Null when the site
     * has no root category or no such child.
     */
    private String categoryId(String siteKey, String name) {
        try {
            String rootId = forgeSettingsService.get(siteKey).getRootCategoryUuid();
            if (StringUtils.isBlank(rootId)) {
                return null;
            }
            return JCRTemplate.getInstance().doExecuteWithSystemSession(session -> {
                for (JCRNodeWrapper category : session.getNodeByIdentifier(rootId).getNodes()) {
                    if (category.isNodeType("jnt:category") && (name.equalsIgnoreCase(category.getName())
                            || name.equalsIgnoreCase(category.getDisplayableName()))) {
                        return category.getIdentifier();
                    }
                }
                return null;
            });
        } catch (RepositoryException e) {
            LOGGER.warn("Cannot read the categories of the site {}: {}", siteKey, e.getMessage());
            return null;
        }
    }

    private static String optional(JCRNodeWrapper node, String property) throws RepositoryException {
        return node.hasProperty(property) ? StringUtils.trimToNull(node.getProperty(property).getString()) : null;
    }

    /** The languages of the site a mounted path belongs to, or English when the path is outside a site. */
    private static Set<String> siteLanguages(String path) {
        String siteKey = StringUtils.substringBetween(path, JahiaSitesService.SITES_JCR_PATH + "/", "/");
        if (StringUtils.isNotBlank(siteKey)) {
            try {
                JahiaSite site = JahiaSitesService.getInstance().getSiteByKey(siteKey);
                if (site != null && site.getLanguages() != null && !site.getLanguages().isEmpty()) {
                    return site.getLanguages();
                }
            } catch (JahiaException e) {
                LOGGER.warn("Cannot read the languages of the site {}: {}", siteKey, e.getMessage());
            }
        }
        return Collections.singleton("en");
    }
}
