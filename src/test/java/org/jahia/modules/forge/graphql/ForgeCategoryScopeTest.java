package org.jahia.modules.forge.graphql;

import org.jahia.services.content.JCRNodeWrapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.jcr.RepositoryException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * A store's root category is a category of the shared tree, except the module statuses, which every store reads.
 */
class ForgeCategoryScopeTest {

    @ParameterizedTest
    @ValueSource(strings = {"/sites/systemsite/categories", "/sites/systemsite/categories/store",
            "/sites/systemsite/categories/module-statuses-archive"})
    @DisplayName("accepts the shared category tree and a category below it as a store root")
    void acceptsSharedCategories(String path) throws RepositoryException {
        assertThat(ForgeCategoryScope.isAllowedRoot(category(path))).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/sites/systemsite/categories/module-statuses",
            "/sites/systemsite/categories/module-statuses/supported"})
    @DisplayName("refuses the module statuses and a status as a store root")
    void refusesStatuses(String path) throws RepositoryException {
        assertThat(ForgeCategoryScope.isAllowedRoot(category(path))).isFalse();
    }

    private static JCRNodeWrapper category(String path) throws RepositoryException {
        JCRNodeWrapper node = mock(JCRNodeWrapper.class);
        when(node.isNodeType("jnt:category")).thenReturn(true);
        when(node.getPath()).thenReturn(path);
        return node;
    }
}
