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
package org.jahia.modules.forge.actions;

import javax.jcr.RepositoryException;
import org.jahia.modules.forge.git.GitStoreProviderFactory;
import org.jahia.modules.forge.company.Companies;
import org.jahia.modules.forge.validation.ModuleArtifact;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import org.jahia.bin.Action;
import org.jahia.bin.ActionResult;
import org.jahia.modules.forge.git.GitModule;
import org.jahia.modules.forge.git.GitModuleRegistrations;
import org.jahia.modules.forge.git.GitStoreDataSource;
import org.jahia.modules.forge.git.StoreManifestException;
import org.jahia.modules.forge.validation.ValidationService;
import org.jahia.services.cache.CacheHelper;
import org.jahia.services.content.JCRNodeWrapper;
import org.jahia.services.content.JCRSessionWrapper;
import org.jahia.services.content.JCRTemplate;
import org.jahia.services.render.RenderContext;
import org.jahia.services.render.Resource;
import org.jahia.services.render.URLResolver;
import org.json.JSONObject;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Reads the repository of a git-backed module again, now: {@code <module>.refreshGitModule.do},
 * as docs/git-backed-modules.md states. The storefront calls it over XMLHttpRequest from the
 * "Refresh" button of the module page, which is the one way through the CSRF guard; a process
 * outside the store calls the GraphQL mutation instead.
 *
 * <p>The caller holds the role of the company of the module, or is the developer who registered
 * it with {@code jahiaForgeUploadModule}, or manages the store. A repository that cannot be read
 * keeps the previous reading. Failures answer HTTP 200 with {@code {error}}, as the registration
 * does; success answers {@code {module, versions, notValidated}}, with a {@code warning} when the
 * store could not validate a version.
 */
@Component(service = Action.class, immediate = true)
public class RefreshGitModule extends Action {

    static final String PERMISSION_UPLOAD = "jahiaForgeUploadModule";
    static final String PERMISSION_ADMIN = "siteAdminForgeSettings";
    static final String PERMISSION_MODERATE = "jahiaForgeModerateModule";

    /** True for who manages every module of the store: its administrator, or a store administrator. */
    static boolean managesStore(RenderContext renderContext) {
        return renderContext.getSite().hasPermission(PERMISSION_ADMIN) || renderContext.getSite().hasPermission(PERMISSION_MODERATE);
    }

    private static final Logger LOGGER = LoggerFactory.getLogger(RefreshGitModule.class);

    @Reference
    private ValidationService validationService;
    private static final String ERR_NOT_GIT = "forge.gitModule.error.not.git";
    private static final String ERR_NOT_OWNER = "forge.gitModule.error.not.owner";
    private static final String ERR_REFRESH = "forge.gitModule.error.refresh";

    @Activate
    public void activate() {
        setName("refreshGitModule");
        setRequireAuthenticatedUser(true);
        // The target is an external node; the permission is checked on the modules repository below.
        setRequiredMethods("POST");
    }

    @Override
    public ActionResult doExecute(HttpServletRequest request, RenderContext renderContext, Resource resource,
                                  JCRSessionWrapper session, Map<String, List<String>> parameters, URLResolver urlResolver)
            throws Exception {
        // On the node of a module, the store reads its repository again. On the node of a version,
        // it also validates that version again in full, which downloads its archive again.
        final JCRNodeWrapper target = resource.getNode();
        final boolean onVersion = target.isNodeType("jnt:forgeModuleVersion");
        final JCRNodeWrapper module = onVersion ? target.getParent() : target;
        final String version = onVersion && target.hasProperty("versionNumber") ? target.getProperty("versionNumber").getString() : null;
        if (!module.isNodeType("jnt:forgeModule") || module.getProvider().isDefault()) {
            return GitModuleActions.error(session, ERR_NOT_GIT);
        }
        final String name = module.getName();
        final String username = session.getUser().getUsername();
        final GitStoreDataSource dataSource;
        try {
            dataSource = managedDataSource(renderContext, session, module);
        } catch (NotOwnerException e) {
            return GitModuleActions.error(session, ERR_NOT_OWNER);
        }
        if (dataSource == null) {
            return GitModuleActions.error(session, ERR_NOT_GIT);
        }

        final GitModule reading;
        try {
            reading = dataSource.refresh();
        } catch (IOException | StoreManifestException e) {
            LOGGER.warn("RefreshGitModule: {} could not refresh {}: {}", username, name, e.getMessage());
            return GitModuleActions.errorWithReason(session, ERR_REFRESH, e.getMessage());
        }
        // A version new to the store goes through the validation before it reaches the public.
        final List<ModuleArtifact> artifacts = GitModuleRegistrations.artifactsOf(renderContext.getSite().getSiteKey(), reading);
        for (ModuleArtifact artifact : artifacts) {
            if (artifact.getVersion().equals(version)) {
                validationService.request(artifact, username);
            }
        }
        final List<String> notValidated = validationService.requestMissing(artifacts, username);
        CacheHelper.flushOutputCachesForPath(renderContext.getSite().getPath(), true);
        LOGGER.info("RefreshGitModule: {} refreshed the git-backed module {}: {} versions", username, name, reading.getVersions().size());
        // The versions the store could not validate stay out of the public: the answer names them.
        return new ActionResult(HttpServletResponse.SC_OK, null,
                new JSONObject().put("module", name).put("versions", reading.getVersions().size()).put("notValidated", notValidated)
                        .putOpt("warning", ValidationService.notValidatedWarning(notValidated)));
    }

    /** Thrown when the caller is none of those who manage a git-backed module. */
    static final class NotOwnerException extends Exception {
        private static final long serialVersionUID = 1L;
    }

    /**
     * The data source of a git-backed module, for a caller who manages it: the developer who
     * registered it with {@code jahiaForgeUploadModule}, who holds the role of its company, or who
     * manages the store. Null when the module has no mounted registration.
     */
    static GitStoreDataSource managedDataSource(RenderContext renderContext, JCRSessionWrapper session, JCRNodeWrapper module)
            throws RepositoryException, NotOwnerException {
        final Registration registration = managedRegistration(renderContext, session, module);
        return registration == null ? null : registration.dataSource;
    }

    /** True when the module has a registration, mounted or not, that the caller manages; the same checks as {@link #managedDataSource}. */
    static boolean managesRegistration(RenderContext renderContext, JCRSessionWrapper session, JCRNodeWrapper module)
            throws RepositoryException, NotOwnerException {
        return managedRegistration(renderContext, session, module) != null;
    }

    private static Registration managedRegistration(RenderContext renderContext, JCRSessionWrapper session, JCRNodeWrapper module)
            throws RepositoryException, NotOwnerException {
        final JCRNodeWrapper repository = module.getParent();
        final String name = module.getName();
        final String username = session.getUser().getUsername();
        final String repositoryPath = repository.getPath();
        // The mount point lives under /mounts, which the developer cannot read: resolve it as system.
        final Registration registration = JCRTemplate.getInstance().doExecuteWithSystemSession(systemSession -> {
            JCRNodeWrapper mount = GitModuleRegistrations.mountOf(systemSession, systemSession.getNode(repositoryPath), name);
            return mount == null ? null
                    : new Registration(GitModuleRegistrations.registeredBy(mount), GitModuleRegistrations.dataSourceOf(mount),
                    mount.hasProperty(GitStoreProviderFactory.P_COMPANY) ? mount.getProperty(GitStoreProviderFactory.P_COMPANY).getString() : null);
        });
        if (registration == null) {
            return null;
        }
        // Who holds the role of the company on its node manages the modules of the company.
        final String companyPath = registration.company == null ? null
                : renderContext.getSite().getPath() + "/" + Companies.FOLDER + "/" + registration.company;
        final boolean managesCompany = companyPath != null && session.nodeExists(companyPath)
                && session.getNode(companyPath).hasPermission(Companies.PERMISSION_MANAGE);
        if (!managesCompany && !repository.hasPermission(PERMISSION_UPLOAD)) {
            throw new javax.jcr.AccessDeniedException(PERMISSION_UPLOAD);
        }
        if (!managesStore(renderContext) && !managesCompany && !username.equals(registration.registeredBy)) {
            LOGGER.warn("{} is not the developer who registered {} ({})", username, name, registration.registeredBy);
            throw new NotOwnerException();
        }
        return registration;
    }

    /** What the system session reads of the mount point: who registered it, and its data source once mounted. */
    private static final class Registration {
        private final String registeredBy;
        private final GitStoreDataSource dataSource;
        private final String company;

        private Registration(String registeredBy, GitStoreDataSource dataSource, String company) {
            this.registeredBy = registeredBy;
            this.dataSource = dataSource;
            this.company = company;
        }
    }
}
