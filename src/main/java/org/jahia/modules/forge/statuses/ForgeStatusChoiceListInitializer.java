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

import javax.jcr.RepositoryException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Offers the module statuses of a store in the {@code status} field of {@code jmix:forgeElement}: one choice per
 * {@code jnt:forgeModuleStatus} of {@code contents/module-statuses} in the site of the edited module, in order. A
 * choice stores the name of the status node and shows its title. The statuses are read in a system session, so the
 * choices do not depend on the rights of the editor.
 */
@Component(service = ModuleChoiceListInitializer.class, immediate = true)
public class ForgeStatusChoiceListInitializer implements ModuleChoiceListInitializer {

    static final String LIST_PATH = "contents" + FileSystem.SEPARATOR + "module-statuses";
    private static final Logger LOGGER = LoggerFactory.getLogger(ForgeStatusChoiceListInitializer.class);

    private final JCRTemplate jcrTemplate;
    /** The status lists that the log named as empty, so each store gets one warning until it has statuses again. */
    final Set<String> warned = ConcurrentHashMap.newKeySet();
    private String key = "forgeStatuses";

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
        try {
            JCRTemplate template = jcrTemplate != null ? jcrTemplate : JCRTemplate.getInstance();
            List<ChoiceListValue> choices = template.doExecuteWithSystemSessionAsUser(null,
                    Constants.EDIT_WORKSPACE, locale, session -> statuses(session, listPath));
            if (!choices.isEmpty()) {
                warned.remove(listPath);
            } else if (warned.add(listPath)) {
                LOGGER.warn("No module status under {}: the status field offers no choice. Import the statuses of "
                        + "the template set there, as the changelog of jahia-store states", listPath);
            }
            return withStoredValue(choices, context);
        } catch (RepositoryException | RuntimeException e) {
            LOGGER.warn("Cannot read the module statuses under {}", listPath, e);
            return withStoredValue(values, context);
        }
    }

    /** jContent clears a value that no choice offers, and its save then deletes it, so the stored value stays a choice. */
    private static List<ChoiceListValue> withStoredValue(List<ChoiceListValue> choices, Map<String, Object> context) {
        Object node = context.get("contextNode");
        try {
            if (!(node instanceof JCRNodeWrapper) || !((JCRNodeWrapper) node).hasProperty("status")) {
                return choices;
            }
            String stored = ((JCRNodeWrapper) node).getProperty("status").getString();
            for (ChoiceListValue choice : choices) {
                if (stored.equals(choice.getValue().getString())) {
                    return choices;
                }
            }
            List<ChoiceListValue> all = new ArrayList<>(choices);
            all.add(new ChoiceListValue(stored, stored));
            return all;
        } catch (RepositoryException e) {
            LOGGER.warn("Cannot read the status of {}", node, e);
            return choices;
        }
    }

    /** The status list of the site of the edited node, or of its parent on creation; null outside a site. */
    static String listPath(Map<String, Object> context) {
        if (context == null) {
            return null;
        }
        Object node = context.get("contextNode");
        if (!(node instanceof JCRNodeWrapper)) {
            node = context.get("contextParent");
        }
        if (!(node instanceof JCRNodeWrapper)) {
            return null;
        }
        try {
            JCRSiteNode site = ((JCRNodeWrapper) node).getResolveSite();
            return site == null ? null : site.getPath() + FileSystem.SEPARATOR + LIST_PATH;
        } catch (RepositoryException e) {
            LOGGER.warn("Cannot read the site of {}", node, e);
            return null;
        }
    }

    private static List<ChoiceListValue> statuses(JCRSessionWrapper session, String listPath)
            throws RepositoryException {
        List<ChoiceListValue> choices = new ArrayList<>();
        if (session.nodeExists(listPath)) {
            for (JCRNodeWrapper status : session.getNode(listPath).getNodes()) {
                if (status.isNodeType("jnt:forgeModuleStatus")) {
                    choices.add(new ChoiceListValue(status.getDisplayableName(), status.getName()));
                }
            }
        }
        return choices;
    }
}
