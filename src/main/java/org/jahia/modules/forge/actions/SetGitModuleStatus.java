package org.jahia.modules.forge.actions;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import javax.jcr.RepositoryException;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import org.apache.commons.lang.StringUtils;
import org.apache.jackrabbit.util.Text;
import org.jahia.bin.Action;
import org.jahia.bin.ActionResult;
import org.jahia.modules.forge.git.GitStoreDataSource;
import org.jahia.services.content.JCRNodeWrapper;
import org.jahia.services.content.JCRSessionWrapper;
import org.jahia.services.content.JCRTemplate;
import org.jahia.services.render.RenderContext;
import org.jahia.services.render.Resource;
import org.jahia.services.render.URLResolver;
import org.jahia.services.cache.CacheHelper;
import org.json.JSONObject;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Jahia Action: set the status of a git-backed module, on the node of the module. The node is
 * read-only, so the store keeps the status with its copy of the module and serves it as the status
 * of the module (docs/git-backed-modules.md). The status is one of the module statuses of the
 * store, as for an uploaded module.
 *
 * <p>The caller is one of those who refresh the module. Failures answer HTTP 200 with
 * {@code {error}}; success answers {@code {module, status}}.
 */
@Component(service = Action.class, immediate = true)
public class SetGitModuleStatus extends Action {

    private static final Logger LOGGER = LoggerFactory.getLogger(SetGitModuleStatus.class);
    static final String PARAM_STATUS = "status";
    /** The module statuses of a store, as jahia-store defines them for the status of a module. */
    static final String STATUSES_PATH = "contents/module-statuses";
    private static final String ERR_NOT_GIT = "forge.gitModule.error.not.git";
    private static final String ERR_NOT_OWNER = "forge.gitModule.error.not.owner";
    private static final String ERR_STATUS = "forge.gitModule.error.status";

    @Activate
    public void activate() {
        setName("setGitModuleStatus");
        setRequireAuthenticatedUser(true);
        // The target is an external node; the caller is checked against the module below.
        setRequiredMethods("POST");
    }

    @Override
    public ActionResult doExecute(HttpServletRequest request, RenderContext renderContext, Resource resource,
                                  JCRSessionWrapper session, Map<String, List<String>> parameters, URLResolver urlResolver)
            throws Exception {
        final JCRNodeWrapper module = resource.getNode();
        if (!module.isNodeType("jnt:forgeModule") || module.getProvider().isDefault()) {
            return GitModuleActions.error(session, ERR_NOT_GIT);
        }
        final GitStoreDataSource dataSource;
        try {
            dataSource = RefreshGitModule.managedDataSource(renderContext, session, module);
        } catch (RefreshGitModule.NotOwnerException e) {
            return GitModuleActions.error(session, ERR_NOT_OWNER);
        }
        if (dataSource == null) {
            return GitModuleActions.error(session, ERR_NOT_GIT);
        }
        final String status = StringUtils.trimToEmpty(getParameter(parameters, PARAM_STATUS));
        final String sitePath = renderContext.getSite().getPath();
        if (!isStatusOfStore(sitePath, status)) {
            return GitModuleActions.error(session, ERR_STATUS);
        }
        try {
            dataSource.setStatus(status);
        } catch (IOException e) {
            LOGGER.warn("SetGitModuleStatus: cannot keep the status of {}: {}", module.getName(), e.getMessage());
            return GitModuleActions.errorWithReason(session, ERR_STATUS, e.getMessage());
        }
        CacheHelper.flushOutputCachesForPath(sitePath, true);
        LOGGER.info("SetGitModuleStatus: {} set the status of the git-backed module {} to {}",
                session.getUser().getUsername(), module.getName(), status);
        return new ActionResult(HttpServletResponse.SC_OK, null, new JSONObject().put("module", module.getName()).put("status", status));
    }

    /** True when the store has a module status of that name. Read as system: the list is content of the store. */
    static boolean isStatusOfStore(String sitePath, String status) throws RepositoryException {
        if (status.isEmpty() || !status.equals(Text.escapeIllegalJcrChars(status)) || status.contains("/")) {
            return false;
        }
        return JCRTemplate.getInstance().doExecuteWithSystemSession(systemSession -> {
            String path = sitePath + "/" + STATUSES_PATH + "/" + status;
            return systemSession.nodeExists(path) && systemSession.getNode(path).isNodeType("jnt:forgeModuleStatus");
        });
    }
}
