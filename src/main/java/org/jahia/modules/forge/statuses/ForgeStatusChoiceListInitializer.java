package org.jahia.modules.forge.statuses;

import org.apache.jackrabbit.core.fs.FileSystem;
import org.jahia.api.Constants;
import org.jahia.services.content.JCRNodeWrapper;
import org.jahia.services.content.JCRSessionWrapper;
import org.jahia.services.content.JCRTemplate;
import org.jahia.services.content.decorator.JCRSiteNode;
import org.jahia.services.content.nodetypes.ExtendedPropertyDefinition;
import org.jahia.services.content.nodetypes.initializers.ChoiceListValue;
import org.jahia.services.content.nodetypes.initializers.ModuleChoiceListInitializer;
import org.osgi.service.component.annotations.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.jcr.Node;
import javax.jcr.RepositoryException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Offers the module statuses of a store in the {@code status} field of {@code jmix:forgeElement}: one choice per
 * {@code jnt:forgeModuleStatus} of {@code contents/module-statuses} in the site of the edited module, in their order.
 * A choice stores the name of the status node, which is what a module holds, and shows its title in the editing
 * language, else its English title, else its name.
 *
 * <p>A new store gets its statuses from the import of the template set, and the patch
 * {@code META-INF/patches/groovy/01-moduleStatuses.started.groovy} adds them to the stores that exist. The statuses
 * are read in a system session, so an editor who cannot read them still gets the choices.
 */
@Component(service = ModuleChoiceListInitializer.class, immediate = true)
public class ForgeStatusChoiceListInitializer implements ModuleChoiceListInitializer {

    /** The initializer name that the CND gives: {@code choicelist[forgeStatuses]}. */
    static final String KEY = "forgeStatuses";
    /** The list of the module statuses of a store, relative to its site. */
    public static final String LIST_PATH = "contents" + FileSystem.SEPARATOR + "module-statuses";

    private static final String STATUS = "jnt:forgeModuleStatus";
    private static final Logger LOGGER = LoggerFactory.getLogger(ForgeStatusChoiceListInitializer.class);

    private final JCRTemplate jcrTemplate;
    /** The status lists that the log named as missing or empty, so each store gets one warning until it has statuses. */
    private final Set<String> warned = ConcurrentHashMap.newKeySet();
    private String key = KEY;

    public ForgeStatusChoiceListInitializer() {
        this(null);
    }

    ForgeStatusChoiceListInitializer(JCRTemplate jcrTemplate) {
        this.jcrTemplate = jcrTemplate;
    }

    @Override
    public void setKey(String key) {
        this.key = key;
    }

    @Override
    public String getKey() {
        return key;
    }

    @Override
    public List<ChoiceListValue> getChoiceListValues(ExtendedPropertyDefinition epd, String param,
                                                     List<ChoiceListValue> values, Locale locale,
                                                     Map<String, Object> context) {
        String listPath = listPath(context);
        if (listPath == null) {
            return values;
        }
        // A runtime failure must not break the whole jContent form, so it is caught with the repository one.
        try {
            List<ChoiceListValue> choices = template().doExecuteWithSystemSessionAsUser(null,
                    Constants.EDIT_WORKSPACE, locale, session -> statuses(session, listPath));
            if (choices == null) {
                if (warnOnce(listPath)) {
                    LOGGER.warn("No list of module statuses at {}: the status field offers no choice. In jContent, create "
                            + "a \"Module statuses\" list named module-statuses in the contents folder of the site, then "
                            + "one \"Module status\" per value that the modules store, such as community", listPath);
                }
                return new ArrayList<>();
            }
            if (!choices.isEmpty()) {
                warned.remove(listPath);
            } else if (warnOnce(listPath)) {
                LOGGER.warn("No module status under {}: the status field offers no choice. In jContent, create one "
                        + "\"Module status\" there per value that the modules store, such as community", listPath);
            }
            return choices;
        } catch (RepositoryException | RuntimeException e) {
            LOGGER.warn("Cannot read the module statuses under {}: the status field offers no new choice", listPath, e);
            return values;
        }
    }

    /**
     * @param listPath the status list of a store
     * @return true the first time since that store last had statuses, so the warning is logged once per store
     */
    boolean warnOnce(String listPath) {
        return warned.add(listPath);
    }

    /**
     * @param context the context of the jContent form: the edited node, or its parent on creation
     * @return the path of the list of the module statuses of the site of that node; null when there is no node or
     *         no site
     */
    static String listPath(Map<String, Object> context) {
        Object node = context == null ? null : context.get("contextNode");
        if (!(node instanceof JCRNodeWrapper) && context != null) {
            node = context.get("contextParent");
        }
        if (!(node instanceof JCRNodeWrapper)) {
            return null;
        }
        try {
            JCRSiteNode site = ((JCRNodeWrapper) node).getResolveSite();
            return site == null ? null : site.getPath() + FileSystem.SEPARATOR + LIST_PATH;
        } catch (RepositoryException e) {
            LOGGER.warn("Cannot read the site of {}: the status field offers no new choice", node, e);
            return null;
        }
    }

    /**
     * @param session  a session in the editing language
     * @param listPath the list of the module statuses of a store
     * @return one choice per status, in order; null when the list is missing
     * @throws RepositoryException when a status cannot be read
     */
    static List<ChoiceListValue> statuses(JCRSessionWrapper session, String listPath) throws RepositoryException {
        if (!session.nodeExists(listPath)) {
            return null;
        }
        List<ChoiceListValue> choices = new ArrayList<>();
        for (JCRNodeWrapper status : session.getNode(listPath).getNodes()) {
            if (status.isNodeType(STATUS)) {
                choices.add(new ChoiceListValue(label(status), status.getName()));
            }
        }
        return choices;
    }

    /** The title in the session language, else the English title, else the name, also when a title cannot be read. */
    private static String label(JCRNodeWrapper status) {
        String title = status.getDisplayableName();
        try {
            if (title.equals(status.getName()) && status.hasI18N(Locale.ENGLISH)) {
                Node english = status.getI18N(Locale.ENGLISH);
                if (english.hasProperty(Constants.JCR_TITLE)) {
                    return english.getProperty(Constants.JCR_TITLE).getString();
                }
            }
        } catch (RepositoryException e) {
            LOGGER.warn("Cannot read the English title of the module status {}: the status field shows {}",
                    status.getPath(), title, e);
        }
        return title;
    }

    private JCRTemplate template() {
        return jcrTemplate != null ? jcrTemplate : JCRTemplate.getInstance();
    }
}
