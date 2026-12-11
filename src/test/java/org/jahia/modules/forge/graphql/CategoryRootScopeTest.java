package org.jahia.modules.forge.graphql;

import org.jahia.modules.forge.settings.ForgeSettings;
import org.jahia.modules.forge.settings.ForgeSettingsService;
import org.jahia.osgi.BundleUtils;
import org.jahia.services.content.JCRCallback;
import org.jahia.services.content.JCRContentUtils;
import org.jahia.services.content.JCRNodeIteratorWrapper;
import org.jahia.services.content.JCRNodeWrapper;
import org.jahia.services.content.JCRSessionFactory;
import org.jahia.services.content.JCRSessionWrapper;
import org.jahia.services.content.JCRTemplate;
import org.jahia.services.content.decorator.JCRSiteNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import javax.jcr.ItemNotFoundException;
import java.util.Collections;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * JSTORE-SEC-001 — a store's root category must be a category of the shared tree
 * {@code /sites/systemsite/categories} (that node itself or below). The category operations run in
 * an ACL-bypassing system session, so the rule is checked when the root is stored
 * ({@code setRootCategory}, S1) and again on every use of the stored value: the read
 * ({@code categorySettings}, S2), the add ({@code addCategory}, S3), the title update and the delete
 * ({@code assertManagedBySite}, S5). A stored root outside the tree reads as "no root" and every write
 * under it is refused.
 *
 * <p>SEC-1013 — that tree is shared by every site, so the caller's own JCR rights decide which of its
 * categories they may change: {@code setRootCategory} requires write on the chosen category, and the
 * add and the delete run in the caller's own session after the same check.
 */
class CategoryRootScopeTest {

    private static final String SITE = "store";
    private static final String SITE_PATH = "/sites/store";
    private static final String ROOT_UUID = "root-uuid";
    private static final String SHARED_ROOT = "/sites/systemsite/categories/store";

    private JCRSessionWrapper systemSession;
    private JCRSessionWrapper callerSession;
    private ForgeSettingsService service;
    private MockedStatic<JCRTemplate> template;
    private MockedStatic<JCRSessionFactory> factory;
    private MockedStatic<BundleUtils> bundles;

    @BeforeEach
    void wireGate() throws Exception {
        systemSession = mock(JCRSessionWrapper.class);
        when(systemSession.nodeExists(SITE_PATH)).thenReturn(true);

        callerSession = mock(JCRSessionWrapper.class);
        ForgeSiteAccessTest.JCRNodeStub.wireAllowedCaller(callerSession, SITE_PATH);

        template = Mockito.mockStatic(JCRTemplate.class);
        final JCRTemplate jcrTemplate = mock(JCRTemplate.class);
        template.when(JCRTemplate::getInstance).thenReturn(jcrTemplate);
        when(jcrTemplate.doExecuteWithSystemSession(any())).thenAnswer(inv -> {
            final JCRCallback<?> cb = inv.getArgument(0);
            return cb.doInJCR(systemSession);
        });

        factory = Mockito.mockStatic(JCRSessionFactory.class);
        final JCRSessionFactory sessionFactory = mock(JCRSessionFactory.class);
        factory.when(JCRSessionFactory::getInstance).thenReturn(sessionFactory);
        when(sessionFactory.getCurrentUserSession()).thenReturn(callerSession);
        when(sessionFactory.getCurrentUserSession("default")).thenReturn(callerSession);

        service = mock(ForgeSettingsService.class);
        bundles = Mockito.mockStatic(BundleUtils.class);
        bundles.when(() -> BundleUtils.getOsgiService(eq(ForgeSettingsService.class), isNull())).thenReturn(service);
    }

    @AfterEach
    void closeStatics() {
        bundles.close();
        factory.close();
        template.close();
    }

    /**
     * A category as both sessions see it: {@code system} in the ACL-bypassing session, {@code caller} in
     * the caller's own session. The caller can read and write it unless a test says otherwise, as a
     * server administrator can.
     */
    private static final class Category {
        final JCRNodeWrapper system;
        final JCRNodeWrapper caller;

        Category(JCRNodeWrapper system, JCRNodeWrapper caller) {
            this.system = system;
            this.caller = caller;
        }
    }

    private Category category(String uuid, String path) throws Exception {
        return new Category(node(systemSession, uuid, path), callerNode(uuid, path, true));
    }

    private JCRNodeWrapper callerNode(String uuid, String path, boolean canWrite) throws Exception {
        final JCRNodeWrapper node = node(callerSession, uuid, path);
        when(node.hasPermission("jcr:write")).thenReturn(canWrite);
        return node;
    }

    private static JCRNodeWrapper node(JCRSessionWrapper session, String uuid, String path) throws Exception {
        final JCRNodeWrapper node = mock(JCRNodeWrapper.class);
        when(session.getNodeByIdentifier(uuid)).thenReturn(node);
        when(node.isNodeType("jnt:category")).thenReturn(true);
        when(node.getIdentifier()).thenReturn(uuid);
        when(node.getPath()).thenReturn(path);
        return node;
    }

    private void storeRoot(String uuid) {
        when(service.get(SITE)).thenReturn(ForgeSettings.builder().rootCategoryUuid(uuid).build());
    }

    // ---- S1: setRootCategory ---------------------------------------------------------------

    @ParameterizedTest(name = "setRootCategory refuses a root at {0}")
    @ValueSource(strings = {"/sites/other/categories/root", "/sites/store/cy-cats", "/sites/systemsite/categoriesX/a",
            "/sites/systemsite/other", "/sites/systemsite", "/foreign"})
    @DisplayName("S1: setRootCategory refuses a category outside /sites/systemsite/categories and stores nothing")
    void setRootCategory_outsideSharedTree_refused(String path) throws Exception {
        category("foreign-uuid", path);
        when(service.get(SITE)).thenReturn(ForgeSettings.builder().build());

        assertThatThrownBy(() -> CategorySettingsMutationExtension.setRootCategory(SITE, "foreign-uuid"))
                .isInstanceOf(ForgeSettingsException.class);
        verify(service, never()).save(anyString(), any());
    }

    @ParameterizedTest(name = "setRootCategory stores a root at {0}")
    @ValueSource(strings = {"/sites/systemsite/categories", SHARED_ROOT, "/sites/systemsite/categories/a/b"})
    @DisplayName("S1: setRootCategory stores a category of /sites/systemsite/categories (the tree root included)")
    void setRootCategory_inSharedTree_stored(String path) throws Exception {
        category(ROOT_UUID, path);
        when(service.get(SITE)).thenReturn(ForgeSettings.builder().build());

        assertThat(CategorySettingsMutationExtension.setRootCategory(SITE, ROOT_UUID)).isTrue();

        final ArgumentCaptor<ForgeSettings> saved = ArgumentCaptor.forClass(ForgeSettings.class);
        verify(service).save(eq(SITE), saved.capture());
        assertThat(saved.getValue().getRootCategoryUuid()).isEqualTo(ROOT_UUID);
    }

    // ---- S3: addCategory under a stored foreign root ---------------------------------------

    @Test
    @DisplayName("S3: addCategory refuses to add under a stored root outside the shared tree")
    void addForgeCategory_storedForeignRoot_refused() throws Exception {
        final Category root = category(ROOT_UUID, "/sites/other/categories/root");
        storeRoot(ROOT_UUID);

        assertThatThrownBy(() -> CategorySettingsMutationExtension.addForgeCategory(SITE, "widgets"))
                .isInstanceOf(ForgeSettingsException.class);
        verify(root.system, never()).addNode(anyString(), anyString());
        verify(root.caller, never()).addNode(anyString(), anyString());
        verify(systemSession, never()).save();
        verify(callerSession, never()).save();
    }

    // ---- S5: delete / title update keyed to a stored foreign root --------------------------

    @Test
    @DisplayName("S5: deleteCategory refuses a child of a stored root outside the shared tree")
    void deleteForgeCategory_underStoredForeignRoot_refused() throws Exception {
        category(ROOT_UUID, "/sites/other/categories/root");
        final Category victim = category("victim", "/sites/other/categories/root/victim");
        storeRoot(ROOT_UUID);

        assertThatThrownBy(() -> CategorySettingsMutationExtension.deleteForgeCategory(SITE, "victim"))
                .isInstanceOf(ForgeSettingsException.class);
        verify(victim.system, never()).remove();
        verify(victim.caller, never()).remove();
        verify(systemSession, never()).save();
        verify(callerSession, never()).save();
    }

    @Test
    @DisplayName("S5 / SEC-1013: deleteCategory deletes a child of a root in the shared tree, as the caller")
    void deleteForgeCategory_underSharedRoot_deletedAsCaller() throws Exception {
        category(ROOT_UUID, SHARED_ROOT);
        final Category child = category("child", SHARED_ROOT + "/child");
        storeRoot(ROOT_UUID);

        assertThat(CategorySettingsMutationExtension.deleteForgeCategory(SITE, "child")).isTrue();
        verify(child.caller).remove();
        verify(callerSession).save();
        verify(child.system, never()).remove();
        verify(systemSession, never()).save();
    }

    @Test
    @DisplayName("S5: updateCategoryTitles refuses a child of a stored root outside the shared tree")
    void updateForgeCategoryTitles_underStoredForeignRoot_refused() throws Exception {
        category(ROOT_UUID, "/sites/other/categories/root");
        final Category victim = category("victim", "/sites/other/categories/root/victim");
        storeRoot(ROOT_UUID);

        assertThatThrownBy(() -> CategorySettingsMutationExtension.updateForgeCategoryTitles(SITE, "victim",
                Collections.singletonList(new InputCategoryTitle("en", "Hijacked"))))
                .isInstanceOf(ForgeSettingsException.class);
        verify(victim.system, never()).setProperty(anyString(), anyString());
        verify(victim.caller, never()).setProperty(anyString(), anyString());
    }

    // ---- SEC-1013: the caller's own JCR rights decide ---------------------------------------
    // The shared tree serves every site, so the site permission that opens these operations does not
    // say which categories the caller may change. A site administrator holds no write there unless a
    // server administrator granted it.

    @ParameterizedTest(name = "setRootCategory refuses {0} when the caller cannot write it")
    @ValueSource(strings = {"/sites/systemsite/categories", SHARED_ROOT})
    @DisplayName("SEC-1013: setRootCategory refuses a category of the shared tree the caller cannot write, and stores nothing")
    void setRootCategory_callerCannotWrite_refused(String path) throws Exception {
        node(systemSession, ROOT_UUID, path);
        callerNode(ROOT_UUID, path, false);
        when(service.get(SITE)).thenReturn(ForgeSettings.builder().build());

        assertThatThrownBy(() -> CategorySettingsMutationExtension.setRootCategory(SITE, ROOT_UUID))
                .isInstanceOf(ForgeSettingsException.class);
        verify(service, never()).save(anyString(), any());
    }

    @Test
    @DisplayName("SEC-1013: setRootCategory refuses a category the caller cannot read, and stores nothing")
    void setRootCategory_callerCannotRead_refused() throws Exception {
        node(systemSession, ROOT_UUID, SHARED_ROOT);
        when(callerSession.getNodeByIdentifier(ROOT_UUID)).thenThrow(new ItemNotFoundException(ROOT_UUID));
        when(service.get(SITE)).thenReturn(ForgeSettings.builder().build());

        assertThatThrownBy(() -> CategorySettingsMutationExtension.setRootCategory(SITE, ROOT_UUID))
                .isInstanceOf(ForgeSettingsException.class);
        verify(service, never()).save(anyString(), any());
    }

    @Test
    @DisplayName("SEC-1013: addCategory refuses to add under a root of the shared tree the caller cannot write")
    void addForgeCategory_callerCannotWriteRoot_refused() throws Exception {
        final JCRNodeWrapper systemRoot = node(systemSession, ROOT_UUID, SHARED_ROOT);
        final JCRNodeWrapper callerRoot = callerNode(ROOT_UUID, SHARED_ROOT, false);
        storeRoot(ROOT_UUID);

        // Stub the name lookup for any node, so a missing check would reach addNode and fail below.
        try (MockedStatic<JCRContentUtils> utils = Mockito.mockStatic(JCRContentUtils.class)) {
            utils.when(() -> JCRContentUtils.findAvailableNodeName(any(), anyString())).thenReturn("widgets");
            assertThatThrownBy(() -> CategorySettingsMutationExtension.addForgeCategory(SITE, "widgets"))
                    .isInstanceOf(ForgeSettingsException.class);
        }
        verify(systemRoot, never()).addNode(anyString(), anyString());
        verify(callerRoot, never()).addNode(anyString(), anyString());
        verify(systemSession, never()).save();
        verify(callerSession, never()).save();
    }

    @Test
    @DisplayName("SEC-1013: addCategory adds under a root of the shared tree as the caller")
    void addForgeCategory_callerCanWriteRoot_addedAsCaller() throws Exception {
        final Category root = category(ROOT_UUID, SHARED_ROOT);
        final JCRNodeWrapper added = mock(JCRNodeWrapper.class);
        when(added.getIdentifier()).thenReturn("added-uuid");
        when(root.caller.addNode("widgets", "jnt:category")).thenReturn(added);
        storeRoot(ROOT_UUID);

        // findAvailableNodeName reads Jahia's SettingsBean, which a unit test does not start.
        try (MockedStatic<JCRContentUtils> utils = Mockito.mockStatic(JCRContentUtils.class)) {
            utils.when(() -> JCRContentUtils.findAvailableNodeName(root.caller, "widgets")).thenReturn("widgets");
            assertThat(CategorySettingsMutationExtension.addForgeCategory(SITE, "widgets")).isEqualTo("added-uuid");
        }
        verify(callerSession).save();
        verify(root.system, never()).addNode(anyString(), anyString());
        verify(systemSession, never()).save();
    }

    @Test
    @DisplayName("SEC-1013: deleteCategory refuses a child of the root that the caller cannot write")
    void deleteForgeCategory_callerCannotWriteChild_refused() throws Exception {
        category(ROOT_UUID, SHARED_ROOT);
        final JCRNodeWrapper systemChild = node(systemSession, "child", SHARED_ROOT + "/child");
        final JCRNodeWrapper callerChild = callerNode("child", SHARED_ROOT + "/child", false);
        storeRoot(ROOT_UUID);

        assertThatThrownBy(() -> CategorySettingsMutationExtension.deleteForgeCategory(SITE, "child"))
                .isInstanceOf(ForgeSettingsException.class);
        verify(systemChild, never()).remove();
        verify(callerChild, never()).remove();
        verify(callerSession, never()).save();
        verify(systemSession, never()).save();
    }

    @Test
    @DisplayName("SEC-1013: deleteCategory refuses a child of the root that the caller cannot read")
    void deleteForgeCategory_callerCannotReadChild_refused() throws Exception {
        category(ROOT_UUID, SHARED_ROOT);
        final JCRNodeWrapper systemChild = node(systemSession, "child", SHARED_ROOT + "/child");
        when(callerSession.getNodeByIdentifier("child")).thenThrow(new ItemNotFoundException("child"));
        storeRoot(ROOT_UUID);

        assertThatThrownBy(() -> CategorySettingsMutationExtension.deleteForgeCategory(SITE, "child"))
                .isInstanceOf(ForgeSettingsException.class);
        verify(systemChild, never()).remove();
        verify(systemSession, never()).save();
    }

    // ---- S2: categorySettings read --------------------------------------------------------

    private void wireSiteForRead() throws Exception {
        final JCRSiteNode site = mock(JCRSiteNode.class);
        when(systemSession.getNode(SITE_PATH)).thenReturn(site);
        when(site.getLanguagesAsLocales()).thenReturn(Collections.singletonList(Locale.ENGLISH));
    }

    @ParameterizedTest(name = "categorySettings reads a stored root at {0} as no root")
    @ValueSource(strings = {"/sites/other/categories/root", "/sites/store/cy-cats", "/sites/systemsite/categoriesX/a"})
    @DisplayName("S2: categorySettings reads a stored root outside the shared tree as no root, without reading it")
    void getForgeCategorySettings_storedForeignRoot_readsAsNoRoot(String path) throws Exception {
        wireSiteForRead();
        final JCRNodeWrapper root = category(ROOT_UUID, path).system;
        storeRoot(ROOT_UUID);

        final GqlForgeCategorySettings settings = CategorySettingsQueryExtension.getForgeCategorySettings(SITE);

        assertThat(settings).isNotNull();
        assertThat(settings.getRootCategoryUuid()).isNull();
        assertThat(settings.getRootCategoryPath()).isNull();
        assertThat(settings.getRootCategoryDisplayName()).isNull();
        assertThat(settings.getCategories()).isEmpty();
        assertThat(settings.getSiteLanguages()).containsExactly("en");
        verify(root, never()).getNodes();
        verify(root, never()).getDisplayableName();
    }

    @Test
    @DisplayName("S2: categorySettings reads a stored root that is not a jnt:category as no root")
    void getForgeCategorySettings_storedNonCategoryRoot_readsAsNoRoot() throws Exception {
        wireSiteForRead();
        final JCRNodeWrapper root = category(ROOT_UUID, SHARED_ROOT).system;
        when(root.isNodeType("jnt:category")).thenReturn(false);
        storeRoot(ROOT_UUID);

        final GqlForgeCategorySettings settings = CategorySettingsQueryExtension.getForgeCategorySettings(SITE);

        assertThat(settings.getRootCategoryUuid()).isNull();
        verify(root, never()).getNodes();
    }

    @Test
    @DisplayName("S2: categorySettings returns a stored root of the shared tree")
    void getForgeCategorySettings_sharedRoot_returned() throws Exception {
        wireSiteForRead();
        final JCRNodeWrapper root = category(ROOT_UUID, SHARED_ROOT).system;
        when(root.getDisplayableName()).thenReturn("Store");
        final JCRNodeIteratorWrapper noChildren = mock(JCRNodeIteratorWrapper.class);
        when(noChildren.hasNext()).thenReturn(false);
        when(root.getNodes()).thenReturn(noChildren);
        storeRoot(ROOT_UUID);

        final GqlForgeCategorySettings settings = CategorySettingsQueryExtension.getForgeCategorySettings(SITE);

        assertThat(settings.getRootCategoryUuid()).isEqualTo(ROOT_UUID);
        assertThat(settings.getRootCategoryPath()).isEqualTo(SHARED_ROOT);
        assertThat(settings.getRootCategoryDisplayName()).isEqualTo("Store");
        assertThat(settings.getCategories()).isEmpty();
    }
}
