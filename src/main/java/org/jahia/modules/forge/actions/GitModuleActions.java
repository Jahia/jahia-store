package org.jahia.modules.forge.actions;

import javax.jcr.RepositoryException;
import javax.servlet.http.HttpServletResponse;
import org.apache.commons.lang.StringUtils;
import org.jahia.bin.ActionResult;
import org.jahia.services.content.JCRNodeWrapper;
import org.jahia.services.content.JCRSessionWrapper;
import org.jahia.utils.i18n.Messages;
import org.json.JSONObject;

/** The failure answers of the git-backed module actions: HTTP 200 with {@code {error}}, as the upload action answers. */
final class GitModuleActions {

    static final String ERR_NOT_GIT = "forge.gitModule.error.not.git";
    static final String ERR_NOT_OWNER = "forge.gitModule.error.not.owner";
    private static final String RESOURCES_JAHIA_STORE = "resources.jahia-store";
    private static final String ERROR = "error";
    /** The longest reason echoed to the browser; the whole message is in the log. */
    private static final int MAX_REASON_LENGTH = 250;

    private GitModuleActions() {
    }

    /** True for the node of a module that a git repository backs: one that the default provider does not serve. */
    static boolean isGitModule(JCRNodeWrapper module) throws RepositoryException {
        return module.isNodeType("jnt:forgeModule") && !module.getProvider().isDefault();
    }

    static ActionResult error(JCRSessionWrapper session, String key) throws Exception {
        return new ActionResult(HttpServletResponse.SC_OK, null,
                new JSONObject().put(ERROR, Messages.get(RESOURCES_JAHIA_STORE, key, session.getLocale())));
    }

    static ActionResult errorWithReason(JCRSessionWrapper session, String key, String reason) throws Exception {
        String text = StringUtils.abbreviate(StringUtils.defaultString(reason), MAX_REASON_LENGTH);
        return new ActionResult(HttpServletResponse.SC_OK, null,
                new JSONObject().put(ERROR, Messages.getWithArgs(RESOURCES_JAHIA_STORE, key, session.getLocale(), text)));
    }
}
