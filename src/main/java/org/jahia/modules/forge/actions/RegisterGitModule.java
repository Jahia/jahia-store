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

import org.jahia.modules.forge.company.Companies;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import org.jahia.bin.Action;
import org.jahia.bin.ActionResult;
import org.jahia.modules.forge.git.GitModule;
import org.jahia.modules.forge.git.GitModuleLoader;
import org.jahia.modules.forge.git.GitModuleRegistrations;
import org.jahia.modules.forge.git.GitStoreSettings;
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
 * Registers a git repository as a module of the store, for a store developer, from the
 * storefront: {@code <modules-repository>.registerGitModule.do}, posted over XMLHttpRequest with
 * {@code gitUrl}. The repository is read first, and one that fails the contract of
 * docs/git-backed-modules.md is refused with the reason. The mount point node lives under
 * {@code /mounts}, which a developer cannot write, so it is created in a system session once the
 * caller passed the permission of this action. Failures answer HTTP 200 with {@code {error}}, as
 * the upload action does; success answers {@code {module, path}}.
 */
@Component(service = Action.class, immediate = true)
public class RegisterGitModule extends Action {

    static final String PARAM_GIT_URL = "gitUrl";
    static final String PARAM_BRANCH = "branch";
    static final String PARAM_COMPANY_GROUP = "companyGroup";
    static final String MODULES_REPOSITORY = "modules-repository";

    private static final Logger LOGGER = LoggerFactory.getLogger(RegisterGitModule.class);
    private static final String ERR_WRONG_TARGET = "forge.gitModule.error.wrong.target";
    private static final String ERR_INVALID_URL = "forge.gitModule.error.invalid.url";
    private static final String ERR_REPOSITORY = "forge.gitModule.error.repository";
    private static final String ERR_ALREADY_EXISTS = "forge.gitModule.error.already.exists";

    @Reference
    private GitStoreSettings settings;

    @Reference
    private ValidationService validationService;

    @Activate
    public void activate() {
        setName("registerGitModule");
        setRequireAuthenticatedUser(true);
        setRequiredPermission("jahiaForgeUploadModule");
        setRequiredMethods("POST");
    }

    @Override
    public ActionResult doExecute(HttpServletRequest request, RenderContext renderContext, Resource resource,
                                  JCRSessionWrapper session, Map<String, List<String>> parameters, URLResolver urlResolver)
            throws Exception {
        final JCRNodeWrapper target = resource.getNode();
        if (!MODULES_REPOSITORY.equals(target.getName()) || !target.isNodeType("jnt:contentFolder")) {
            return GitModuleActions.error(session, ERR_WRONG_TARGET);
        }
        final String url;
        try {
            url = GitModuleRegistrations.validateGitUrl(getParameter(parameters, PARAM_GIT_URL));
        } catch (StoreManifestException e) {
            return GitModuleActions.error(session, ERR_INVALID_URL);
        }

        final String branch;
        try {
            branch = GitModuleRegistrations.validateBranch(getParameter(parameters, PARAM_BRANCH));
        } catch (StoreManifestException e) {
            return GitModuleActions.errorWithReason(session, ERR_REPOSITORY, e.getMessage());
        }

        // The company of the group the user registers the module for takes its data (docs/companies.md).
        final Companies.Membership placement;
        try {
            placement = Companies.placement(renderContext.getSite().getSiteKey(), session.getUser().getUsername(),
                    getParameter(parameters, PARAM_COMPANY_GROUP), url);
        } catch (IllegalArgumentException e) {
            return GitModuleActions.errorWithReason(session, ERR_REPOSITORY, e.getMessage());
        }

        final GitModuleLoader.Fetched fetched;
        try {
            fetched = GitModuleRegistrations.read(settings, url, branch);
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("RegisterGitModule: refused {} for user {}: {}", ActionSecurityUtils.sanitizeForLog(url),
                    session.getUser().getUsername(), e.getMessage());
            return GitModuleActions.errorWithReason(session, ERR_REPOSITORY, e.getMessage());
        }
        final GitModule module = fetched.getModule();
        final String name = module.getManifest().getName();
        final String username = session.getUser().getUsername();
        final String repositoryPath = target.getPath();

        final boolean created = JCRTemplate.getInstance().doExecuteWithSystemSession(systemSession -> {
            JCRNodeWrapper repository = systemSession.getNode(repositoryPath);
            if (GitModuleRegistrations.exists(systemSession, repository, name)) {
                return Boolean.FALSE;
            }
            GitModuleRegistrations.register(systemSession, repository, url, branch, username, fetched,
                    placement == null ? null : placement.getCompany().getId(), placement == null ? null : placement.getGroup());
            return Boolean.TRUE;
        });
        if (!created) {
            return GitModuleActions.errorWithReason(session, ERR_ALREADY_EXISTS, name);
        }
        // Every version the repository lists goes through the validation before it reaches the public.
        validationService.requestMissing(GitModuleRegistrations.artifactsOf(renderContext.getSite().getSiteKey(), module), username);
        // The storefront lists and renders modules from cached fragments; the new module must
        // show on the page the browser reloads right after this answer.
        CacheHelper.flushOutputCachesForPath(renderContext.getSite().getPath(), true);
        LOGGER.info("RegisterGitModule: {} registered the git-backed module {} from {}", username, name, ActionSecurityUtils.sanitizeForLog(url));
        return new ActionResult(HttpServletResponse.SC_OK, null,
                new JSONObject().put("module", name).put("path", repositoryPath + "/" + name));
    }
}
