package org.jahia.modules.forge.statuses;

import org.apache.jackrabbit.core.fs.FileSystem;
import org.jahia.api.Constants;
import org.jahia.services.content.JCRNodeWrapper;
import org.jahia.services.content.JCRSessionWrapper;
import org.jahia.services.content.JCRTemplate;
import org.jahia.services.content.nodetypes.ExtendedPropertyDefinition;
import org.jahia.services.content.nodetypes.initializers.ChoiceListValue;
import org.jahia.services.content.nodetypes.initializers.ModuleChoiceListInitializer;
import org.jahia.services.sites.JahiaSitesService;
import org.osgi.service.component.annotations.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.jcr.Node;
import javax.jcr.RepositoryException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Offers the module statuses in the {@code status} field of {@code jmix:forgeElement}: one choice per subcategory
 * of the {@code module-statuses} category, in their order. A choice stores the name of the subcategory, which is
 * what a module holds, and shows its title in the editing language, else its English title, else its name.
 *
 * <p>The patch {@code META-INF/patches/groovy/01-moduleStatusCategories.started.groovy} creates the categories.
 * They are read in a system session, so an editor who cannot read the system site still gets the choices.
 */
@Component(service = ModuleChoiceListInitializer.class, immediate = true)
public class ForgeStatusChoiceListInitializer implements ModuleChoiceListInitializer {

    /** The initializer name that the CND gives: {@code choicelist[forgeStatuses]}. */
    static final String KEY = "forgeStatuses";
    /** The category whose subcategories are the module statuses. */
    public static final String ROOT_PATH = JahiaSitesService.SITES_JCR_PATH + FileSystem.SEPARATOR
            + JahiaSitesService.SYSTEM_SITE_KEY + FileSystem.SEPARATOR + "categories" + FileSystem.SEPARATOR
            + "module-statuses";

    private static final String CATEGORY = "jnt:category";
    private static final Logger LOGGER = LoggerFactory.getLogger(ForgeStatusChoiceListInitializer.class);

    private final JCRTemplate jcrTemplate;
    private final AtomicBoolean missingLogged = new AtomicBoolean();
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
        // A runtime failure must not break the whole jContent form, so it is caught with the repository one.
        try {
            List<ChoiceListValue> choices = template().doExecuteWithSystemSessionAsUser(null,
                    Constants.EDIT_WORKSPACE, locale, ForgeStatusChoiceListInitializer::statuses);
            if (choices.isEmpty() && missingLogged.compareAndSet(false, true)) {
                LOGGER.warn("No module status under {}: the status field offers no choice. In jContent, create one "
                        + "subcategory per value that the modules store, such as community, each with the mixin "
                        + "\"Module status\"", ROOT_PATH);
            } else if (!choices.isEmpty()) {
                missingLogged.set(false);
            }
            return choices;
        } catch (RepositoryException | RuntimeException e) {
            LOGGER.warn("Cannot read the module statuses under {}: the status field offers no new choice", ROOT_PATH, e);
            return values;
        }
    }

    /**
     * @param session a session in the editing language
     * @return one choice per status subcategory, in order; none when the status category is missing
     * @throws RepositoryException when a category cannot be read
     */
    static List<ChoiceListValue> statuses(JCRSessionWrapper session) throws RepositoryException {
        List<ChoiceListValue> choices = new ArrayList<>();
        if (!session.nodeExists(ROOT_PATH)) {
            return choices;
        }
        for (JCRNodeWrapper status : session.getNode(ROOT_PATH).getNodes()) {
            if (status.isNodeType(CATEGORY)) {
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
