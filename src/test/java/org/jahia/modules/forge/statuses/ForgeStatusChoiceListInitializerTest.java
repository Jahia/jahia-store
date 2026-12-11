package org.jahia.modules.forge.statuses;

import org.jahia.services.content.JCRCallback;
import org.jahia.services.content.JCRNodeIteratorWrapper;
import org.jahia.services.content.JCRNodeWrapper;
import org.jahia.services.content.JCRSessionWrapper;
import org.jahia.services.content.JCRTemplate;
import org.jahia.services.content.decorator.JCRSiteNode;
import org.jahia.services.content.nodetypes.initializers.ChoiceListValue;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.jcr.Node;
import javax.jcr.Property;
import javax.jcr.RepositoryException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The {@code status} field offers the module statuses of the store of the edited module: the stored value is the
 * name of a status node, the shown label its title.
 */
class ForgeStatusChoiceListInitializerTest {

    private static final String ROOT = "/sites/store/contents/module-statuses";

    private JCRTemplate jcrTemplate;
    private JCRSessionWrapper session;
    private JCRNodeWrapper root;
    private JCRNodeWrapper parent;

    @BeforeEach
    void setUp() throws Exception {
        jcrTemplate = mock(JCRTemplate.class);
        session = mock(JCRSessionWrapper.class);
        root = mock(JCRNodeWrapper.class);
        when(jcrTemplate.doExecuteWithSystemSessionAsUser(isNull(), eq("default"), eq(Locale.FRENCH), any()))
                .thenAnswer(inv -> inv.<JCRCallback<?>>getArgument(3).doInJCR(session));
        when(session.nodeExists(ROOT)).thenReturn(true);
        when(session.getNode(ROOT)).thenReturn(root);
        parent = inSite("/sites/store");
    }

    @Test
    @DisplayName("registers under the name the CND gives, and reads the status list under the contents of a site")
    void keyAndRoot() throws Exception {
        final String cnd = new String(Files.readAllBytes(Paths.get("src/main/resources/META-INF/definitions.cnd")),
                StandardCharsets.UTF_8);
        assertThat(cnd).contains("choicelist[" + new ForgeStatusChoiceListInitializer().getKey() + "]");
        assertThat(ForgeStatusChoiceListInitializer.LIST_PATH).isEqualTo("contents/module-statuses");
    }

    @Test
    @DisplayName("offers each status of the store of the new module in order, valued by its name and labeled by its title")
    void offersEachStatus() throws Exception {
        JCRNodeWrapper supported = status("supported", "Supporté");
        englishTitle(supported, "Supported");
        children(supported, status("community-reviewed", "Community (revu)"));

        List<ChoiceListValue> choices = choices();

        assertThat(choices).extracting(ChoiceListValue::getDisplayName).containsExactly("Supporté", "Community (revu)");
        assertThat(choices).extracting(c -> c.getValue().getString()).containsExactly("supported", "community-reviewed");
    }

    @Test
    @DisplayName("labels a status with its English title in a language that has no title")
    void englishTitleFallback() throws Exception {
        JCRNodeWrapper reviewed = status("community-reviewed", "community-reviewed");
        englishTitle(reviewed, "Community (reviewed)");
        children(reviewed);

        assertThat(choices()).extracting(ChoiceListValue::getDisplayName).containsExactly("Community (reviewed)");
    }

    @Test
    @DisplayName("labels a status with its name when its English title cannot be read, and keeps the other statuses")
    void unreadableTitle() throws Exception {
        JCRNodeWrapper reviewed = status("community-reviewed", "community-reviewed");
        when(reviewed.hasI18N(Locale.ENGLISH)).thenThrow(new RepositoryException("broken translation"));
        children(status("labs", "Labs"), reviewed);

        assertThat(choices()).extracting(ChoiceListValue::getDisplayName).containsExactly("Labs", "community-reviewed");
    }

    @Test
    @DisplayName("skips a child that is not a module status")
    void skipsOtherNodes() throws Exception {
        JCRNodeWrapper other = mock(JCRNodeWrapper.class);
        children(status("labs", "Labs"), other);

        assertThat(choices()).extracting(ChoiceListValue::getDisplayName).containsExactly("Labs");
    }

    @Test
    @DisplayName("offers nothing when the store has no status list")
    void noRoot() throws RepositoryException {
        when(session.nodeExists(ROOT)).thenReturn(false);

        assertThat(choices()).isEmpty();
        verify(session, never()).getNode(ROOT);
    }

    @Test
    @DisplayName("keeps the choices it received, and does not throw, when the statuses cannot be read")
    void readFails() throws Exception {
        when(session.getNode(ROOT)).thenThrow(new RepositoryException("no access"));
        List<ChoiceListValue> received = Collections.singletonList(new ChoiceListValue("Community", "community"));

        assertThat(choices(received)).isSameAs(received);
    }

    @Test
    @DisplayName("reads the store of the edited module before the store of its parent")
    void editedNodeFirst() throws Exception {
        JCRNodeWrapper edited = inSite("/sites/other");
        JCRSessionWrapper other = mock(JCRSessionWrapper.class);
        when(jcrTemplate.doExecuteWithSystemSessionAsUser(isNull(), eq("default"), eq(Locale.FRENCH), any()))
                .thenAnswer(inv -> inv.<JCRCallback<?>>getArgument(3).doInJCR(other));
        Map<String, Object> context = new HashMap<>();
        context.put("contextNode", edited);
        context.put("contextParent", parent);
        new ForgeStatusChoiceListInitializer(jcrTemplate)
                .getChoiceListValues(null, null, Collections.emptyList(), Locale.FRENCH, context);
        verify(other).nodeExists("/sites/other/contents/module-statuses");
    }

    @Test
    @DisplayName("keeps the choices it received when the form names no node, as outside a site")
    void noNode() throws Exception {
        List<ChoiceListValue> received = Collections.singletonList(new ChoiceListValue("Community", "community"));
        assertThat(new ForgeStatusChoiceListInitializer(jcrTemplate)
                .getChoiceListValues(null, null, received, Locale.FRENCH, Collections.emptyMap())).isSameAs(received);
        verify(jcrTemplate, never()).doExecuteWithSystemSessionAsUser(any(), any(), any(), any());
    }

    private List<ChoiceListValue> choices() {
        return choices(Collections.emptyList());
    }

    private List<ChoiceListValue> choices(List<ChoiceListValue> received) {
        return new ForgeStatusChoiceListInitializer(jcrTemplate)
                .getChoiceListValues(null, null, received, Locale.FRENCH,
                        Collections.singletonMap("contextParent", parent));
    }

    private void children(JCRNodeWrapper... nodes) throws RepositoryException {
        JCRNodeIteratorWrapper iterator = mock(JCRNodeIteratorWrapper.class);
        when(iterator.iterator()).thenReturn(Arrays.asList(nodes).iterator());
        when(root.getNodes()).thenReturn(iterator);
    }

    private static void englishTitle(JCRNodeWrapper node, String title) throws RepositoryException {
        Node english = mock(Node.class);
        Property property = mock(Property.class);
        when(node.hasI18N(Locale.ENGLISH)).thenReturn(true);
        when(node.getI18N(Locale.ENGLISH)).thenReturn(english);
        when(english.hasProperty("jcr:title")).thenReturn(true);
        when(english.getProperty("jcr:title")).thenReturn(property);
        when(property.getString()).thenReturn(title);
    }

    private static JCRNodeWrapper inSite(String sitePath) throws RepositoryException {
        JCRNodeWrapper node = mock(JCRNodeWrapper.class);
        JCRSiteNode site = mock(JCRSiteNode.class);
        when(site.getPath()).thenReturn(sitePath);
        when(node.getResolveSite()).thenReturn(site);
        return node;
    }

    private static JCRNodeWrapper status(String name, String title) throws RepositoryException {
        JCRNodeWrapper node = mock(JCRNodeWrapper.class);
        when(node.isNodeType("jnt:forgeModuleStatus")).thenReturn(true);
        when(node.getName()).thenReturn(name);
        when(node.getDisplayableName()).thenReturn(title);
        return node;
    }
}
