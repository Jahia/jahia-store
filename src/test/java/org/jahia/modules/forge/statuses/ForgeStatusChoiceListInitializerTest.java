package org.jahia.modules.forge.statuses;

import org.jahia.services.content.JCRCallback;
import org.jahia.services.content.JCRNodeIteratorWrapper;
import org.jahia.services.content.JCRNodeWrapper;
import org.jahia.services.content.JCRSessionWrapper;
import org.jahia.services.content.JCRTemplate;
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
import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The {@code status} field offers the subcategories of {@code module-statuses}: the stored value is the name of a
 * subcategory, the shown label its title.
 */
class ForgeStatusChoiceListInitializerTest {

    private static final String ROOT = "/sites/systemsite/categories/module-statuses";

    private JCRTemplate jcrTemplate;
    private JCRSessionWrapper session;
    private JCRNodeWrapper root;

    @BeforeEach
    void setUp() throws Exception {
        jcrTemplate = mock(JCRTemplate.class);
        session = mock(JCRSessionWrapper.class);
        root = mock(JCRNodeWrapper.class);
        when(jcrTemplate.doExecuteWithSystemSessionAsUser(isNull(), eq("default"), eq(Locale.FRENCH), any()))
                .thenAnswer(inv -> inv.<JCRCallback<?>>getArgument(3).doInJCR(session));
        when(session.nodeExists(ROOT)).thenReturn(true);
        when(session.getNode(ROOT)).thenReturn(root);
    }

    @Test
    @DisplayName("registers under the name the CND gives, and reads the status category of the system site")
    void keyAndRoot() throws Exception {
        final String cnd = new String(Files.readAllBytes(Paths.get("src/main/resources/META-INF/definitions.cnd")),
                StandardCharsets.UTF_8);
        assertThat(cnd).contains("choicelist[" + new ForgeStatusChoiceListInitializer().getKey() + "]");
        assertThat(ForgeStatusChoiceListInitializer.ROOT_PATH).isEqualTo(ROOT);
    }

    @Test
    @DisplayName("offers each status subcategory in order, valued by its name and labeled by its title")
    void offersEachStatus() throws Exception {
        JCRNodeWrapper supported = category("supported", "Supporté");
        englishTitle(supported, "Supported");
        children(supported, category("community-reviewed", "Community (revu)"));

        List<ChoiceListValue> choices = choices();

        assertThat(choices).extracting(ChoiceListValue::getDisplayName).containsExactly("Supporté", "Community (revu)");
        assertThat(choices).extracting(c -> c.getValue().getString()).containsExactly("supported", "community-reviewed");
    }

    @Test
    @DisplayName("labels a status with its English title in a language that has no title")
    void englishTitleFallback() throws Exception {
        JCRNodeWrapper reviewed = category("community-reviewed", "community-reviewed");
        englishTitle(reviewed, "Community (reviewed)");
        children(reviewed);

        assertThat(choices()).extracting(ChoiceListValue::getDisplayName).containsExactly("Community (reviewed)");
    }

    @Test
    @DisplayName("labels a status with its name when its English title cannot be read, and keeps the other statuses")
    void unreadableTitle() throws Exception {
        JCRNodeWrapper reviewed = category("community-reviewed", "community-reviewed");
        when(reviewed.hasI18N(Locale.ENGLISH)).thenThrow(new RepositoryException("broken translation"));
        children(category("labs", "Labs"), reviewed);

        assertThat(choices()).extracting(ChoiceListValue::getDisplayName).containsExactly("Labs", "community-reviewed");
    }

    @Test
    @DisplayName("skips a child that is not a category")
    void skipsOtherNodes() throws Exception {
        JCRNodeWrapper other = mock(JCRNodeWrapper.class);
        children(category("labs", "Labs"), other);

        assertThat(choices()).extracting(ChoiceListValue::getDisplayName).containsExactly("Labs");
    }

    @Test
    @DisplayName("offers nothing when the status category is missing")
    void noRoot() throws RepositoryException {
        when(session.nodeExists(ROOT)).thenReturn(false);

        assertThat(choices()).isEmpty();
        verify(session, never()).getNode(ROOT);
    }

    @Test
    @DisplayName("keeps the choices it received, and does not throw, when the categories cannot be read")
    void readFails() throws Exception {
        when(session.getNode(ROOT)).thenThrow(new RepositoryException("no access"));
        List<ChoiceListValue> received = Collections.singletonList(new ChoiceListValue("Community", "community"));

        assertThat(choices(received)).isSameAs(received);
    }

    private List<ChoiceListValue> choices() {
        return choices(Collections.emptyList());
    }

    private List<ChoiceListValue> choices(List<ChoiceListValue> received) {
        return new ForgeStatusChoiceListInitializer(jcrTemplate)
                .getChoiceListValues(null, null, received, Locale.FRENCH, Collections.emptyMap());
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

    private static JCRNodeWrapper category(String name, String title) throws RepositoryException {
        JCRNodeWrapper node = mock(JCRNodeWrapper.class);
        when(node.isNodeType("jnt:category")).thenReturn(true);
        when(node.getName()).thenReturn(name);
        when(node.getDisplayableName()).thenReturn(title);
        return node;
    }
}
