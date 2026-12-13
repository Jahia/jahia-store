package org.jahia.modules.forge.statuses;

import org.apache.jackrabbit.core.fs.FileSystem;
import org.jahia.services.content.JCRCallback;
import org.jahia.services.content.JCRNodeIteratorWrapper;
import org.jahia.services.content.JCRNodeWrapper;
import org.jahia.services.content.JCRPropertyWrapper;
import org.jahia.services.content.JCRSessionWrapper;
import org.jahia.services.content.JCRTemplate;
import org.jahia.services.content.decorator.JCRSiteNode;
import org.jahia.services.content.nodetypes.initializers.ChoiceListValue;
import org.jahia.services.sites.JahiaSitesService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.jcr.RepositoryException;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ForgeStatusChoiceListInitializerTest {

    private static final String STORE = JahiaSitesService.SITES_JCR_PATH + FileSystem.SEPARATOR + "store";
    private static final String LIST = STORE + FileSystem.SEPARATOR + ForgeStatusChoiceListInitializer.LIST_PATH;
    private static final List<ChoiceListValue> RECEIVED =
            Collections.singletonList(new ChoiceListValue("Community", "community"));

    private JCRTemplate jcrTemplate;
    private ForgeStatusChoiceListInitializer initializer;
    private JCRSessionWrapper session;
    private JCRNodeWrapper list;
    private JCRNodeWrapper parent;

    @BeforeEach
    void setUp() throws Exception {
        jcrTemplate = mock(JCRTemplate.class);
        initializer = new ForgeStatusChoiceListInitializer(jcrTemplate);
        session = mock(JCRSessionWrapper.class);
        list = mock(JCRNodeWrapper.class);
        when(jcrTemplate.doExecuteWithSystemSessionAsUser(isNull(), eq("default"), eq(Locale.FRENCH), any()))
                .thenAnswer(inv -> inv.<JCRCallback<?>>getArgument(3).doInJCR(session));
        when(session.nodeExists(LIST)).thenReturn(true);
        when(session.getNode(LIST)).thenReturn(list);
        parent = mock(JCRNodeWrapper.class);
        JCRSiteNode site = mock(JCRSiteNode.class);
        when(site.getPath()).thenReturn(STORE);
        when(parent.getResolveSite()).thenReturn(site);
    }

    @Test
    @DisplayName("offers each status of the store in order, valued by its name and labeled by its title")
    void offersEachStatus() throws Exception {
        List<JCRNodeWrapper> nodes = Arrays.asList(status("supported", "Supported"), mock(JCRNodeWrapper.class),
                status("community-reviewed", "Community (reviewed)"));
        JCRNodeIteratorWrapper children = mock(JCRNodeIteratorWrapper.class);
        when(children.iterator()).thenReturn(nodes.iterator());
        when(list.getNodes()).thenReturn(children);

        List<ChoiceListValue> choices = choices();

        assertThat(choices).extracting(ChoiceListValue::getDisplayName).containsExactly("Supported", "Community (reviewed)");
        assertThat(choices).extracting(c -> c.getValue().getString()).containsExactly("supported", "community-reviewed");
    }

    @Test
    @DisplayName("offers nothing when the store has no status list, and re-arms its warning once the list has statuses")
    void noList() throws Exception {
        when(session.nodeExists(LIST)).thenReturn(false);

        assertThat(choices()).isEmpty();
        assertThat(initializer.warned).containsExactly(LIST);

        when(session.nodeExists(LIST)).thenReturn(true);
        List<JCRNodeWrapper> nodes = Collections.singletonList(status("community", "Community"));
        JCRNodeIteratorWrapper children = mock(JCRNodeIteratorWrapper.class);
        when(children.iterator()).thenReturn(nodes.iterator());
        when(list.getNodes()).thenReturn(children);

        assertThat(choices()).hasSize(1);
        assertThat(initializer.warned).isEmpty();
    }

    @Test
    @DisplayName("offers the stored value that no status matches, so a save in jContent keeps it")
    void keepsStoredValue() throws Exception {
        when(session.nodeExists(LIST)).thenReturn(false);
        JCRNodeWrapper module = mock(JCRNodeWrapper.class);
        JCRSiteNode site = parent.getResolveSite();
        when(module.getResolveSite()).thenReturn(site);
        JCRPropertyWrapper status = mock(JCRPropertyWrapper.class);
        when(status.getString()).thenReturn("prereleased");
        when(module.hasProperty("status")).thenReturn(true);
        when(module.getProperty("status")).thenReturn(status);

        List<ChoiceListValue> choices = initializer.getChoiceListValues(null, null, RECEIVED, Locale.FRENCH,
                Collections.singletonMap("contextNode", module));

        assertThat(choices).extracting(c -> c.getValue().getString()).containsExactly("prereleased");
    }

    @Test
    @DisplayName("keeps the choices it received when the statuses cannot be read")
    void readFails() throws Exception {
        when(session.getNode(LIST)).thenThrow(new RepositoryException("no access"));

        assertThat(choices()).isSameAs(RECEIVED);
    }

    private List<ChoiceListValue> choices() {
        return initializer.getChoiceListValues(null, null, RECEIVED, Locale.FRENCH,
                Collections.singletonMap("contextParent", parent));
    }

    private static JCRNodeWrapper status(String name, String title) throws RepositoryException {
        JCRNodeWrapper node = mock(JCRNodeWrapper.class);
        when(node.isNodeType("jnt:forgeModuleStatus")).thenReturn(true);
        when(node.getName()).thenReturn(name);
        when(node.getDisplayableName()).thenReturn(title);
        return node;
    }
}
