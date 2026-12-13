package org.jahia.modules.forge.graphql;

import org.jahia.services.content.JCRCallback;
import org.jahia.services.content.JCRNodeIteratorWrapper;
import org.jahia.services.content.JCRNodeWrapper;
import org.jahia.services.content.JCRSessionFactory;
import org.jahia.services.content.JCRSessionWrapper;
import org.jahia.services.content.JCRTemplate;
import org.jahia.services.content.JCRWorkspaceWrapper;
import org.jahia.services.content.QueryManagerWrapper;
import org.jahia.services.query.QueryResultWrapper;
import org.jahia.services.query.QueryWrapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import javax.jcr.query.Query;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * SEC-1016 — the store's role screen must not let a site administrator plant principals that do not
 * exist, and its read must not run one JCR query per ACL entry. Before the fix, {@code grantRole}
 * wrote an ACE for any name, and {@code manageRolesSettings} resolved each stored principal with its
 * own SQL2 query, so 24 fabricated principals made the screen about 100 times slower.
 */
class ManageRolesPrincipalCheckTest {

    private static final String SITE_KEY = "mysite";
    private static final String SITE_PATH = "/sites/" + SITE_KEY;
    private static final String READER = "reader";

    private JCRSessionWrapper systemSession;
    private JCRNodeWrapper site;
    private final Map<String, List<String[]>> acl = new LinkedHashMap<>();
    /** Principals that exist, by query node type ("jnt:user" / "jnt:group"), name to display name. */
    private final Map<String, Map<String, String>> existing = new LinkedHashMap<>();
    /** A second principal of the same name and type, as when a site user and a global user share it. */
    private final Map<String, String> sameNameElsewhere = new LinkedHashMap<>();
    /**
     * The only statement shape the fake engine accepts: the name predicates grouped in parentheses
     * before the scope, so an OR list of names can never match outside the site, /users and /groups,
     * and every literal closed by an undoubled quote.
     */
    private static final Pattern STATEMENT_SHAPE = Pattern.compile(
            "select \\* from \\[jnt:(user|group)] as p where "
                    + "\\(localname\\(p\\) = '(?:[^']|'')*'(?: or localname\\(p\\) = '(?:[^']|'')*')*\\) "
                    + "and \\(isdescendantnode\\(p, \\['" + SITE_PATH + "']\\) "
                    + "or isdescendantnode\\(p, \\['/users']\\) or isdescendantnode\\(p, \\['/groups']\\)\\)");
    /** Every SQL2 statement the code under test ran, in order. */
    private final List<String> statements = new ArrayList<>();
    private MockedStatic<JCRTemplate> template;
    private MockedStatic<JCRSessionFactory> factory;

    @BeforeEach
    void wire() throws Exception {
        existing.put("jnt:user", new LinkedHashMap<>());
        existing.put("jnt:group", new LinkedHashMap<>());

        systemSession = mock(JCRSessionWrapper.class);
        site = mock(JCRNodeWrapper.class);
        when(systemSession.nodeExists(SITE_PATH)).thenReturn(true);
        when(systemSession.getNode(SITE_PATH)).thenReturn(site);
        when(site.getPath()).thenReturn(SITE_PATH);
        when(site.getAclEntries()).thenReturn(acl);
        wireQueries();

        final JCRSessionWrapper callerSession = mock(JCRSessionWrapper.class);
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
    }

    @AfterEach
    void closeStatics() {
        factory.close();
        template.close();
    }

    /**
     * A fake query engine: a statement returns the existing principals of its node type whose name
     * appears in it as a {@code localname(p) = '<name>'} literal, written the way JCR-SQL2 reads a
     * string literal (a single quote doubled once).
     */
    private void wireQueries() throws Exception {
        final JCRWorkspaceWrapper workspace = mock(JCRWorkspaceWrapper.class);
        final QueryManagerWrapper queryManager = mock(QueryManagerWrapper.class);
        when(systemSession.getWorkspace()).thenReturn(workspace);
        when(workspace.getQueryManager()).thenReturn(queryManager);
        when(queryManager.createQuery(anyString(), eq(Query.JCR_SQL2))).thenAnswer(inv -> {
            final String statement = inv.getArgument(0);
            assertThat(statement).as("the shape of a principal lookup").matches(STATEMENT_SHAPE);
            statements.add(statement);
            final QueryWrapper query = mock(QueryWrapper.class);
            final QueryResultWrapper result = mock(QueryResultWrapper.class);
            when(query.execute()).thenReturn(result);
            when(result.getNodes()).thenAnswer(ignored -> iteratorOver(matches(statement)));
            return query;
        });
    }

    private List<JCRNodeWrapper> matches(String statement) {
        final String nodeType = statement.contains("[jnt:group]") ? "jnt:group" : "jnt:user";
        final List<JCRNodeWrapper> nodes = new ArrayList<>();
        for (Map.Entry<String, String> principal : existing.get(nodeType).entrySet()) {
            // The literal ends at a quote that is not doubled: "'alice'' or ...'" is one literal, not 'alice'.
            final String literal = "localname(p) = '" + principal.getKey().replace("'", "''") + "'";
            if (Pattern.compile(Pattern.quote(literal) + "(?!')").matcher(statement).find()) {
                nodes.add(principalNode(principal.getKey(), principal.getValue()));
                if (sameNameElsewhere.containsKey(principal.getKey())) {
                    nodes.add(principalNode(principal.getKey(), sameNameElsewhere.get(principal.getKey())));
                }
            }
        }
        return nodes;
    }

    private static JCRNodeWrapper principalNode(String name, String displayName) {
        final JCRNodeWrapper node = mock(JCRNodeWrapper.class);
        when(node.getName()).thenReturn(name);
        when(node.getDisplayableName()).thenReturn(displayName);
        return node;
    }

    private static JCRNodeIteratorWrapper iteratorOver(List<JCRNodeWrapper> nodes) {
        final Iterator<JCRNodeWrapper> backing = nodes.iterator();
        final JCRNodeIteratorWrapper it = mock(JCRNodeIteratorWrapper.class);
        when(it.hasNext()).thenAnswer(inv -> backing.hasNext());
        when(it.nextNode()).thenAnswer(inv -> backing.next());
        return it;
    }

    private void grantedOnSite(String principalKey, String... roles) {
        final List<String[]> rows = new ArrayList<>();
        for (String role : roles) {
            rows.add(new String[]{SITE_PATH, "GRANT", role});
        }
        acl.put(principalKey, rows);
    }

    private long queriesOn(String nodeType) {
        return statements.stream().filter(s -> s.contains("[" + nodeType + "]")).count();
    }

    private static List<String> displayNames(GqlManageRolesSettings settings, String role) {
        return settings.getRoles().stream()
                .filter(r -> r.getRole().equals(role))
                .flatMap(r -> r.getMembers().stream())
                .map(GqlPrincipal::getDisplayName)
                .collect(Collectors.toList());
    }

    @ParameterizedTest
    @ValueSource(strings = {"ghost", "alice' or localname(p) like '%", "' or '1'='1"})
    @DisplayName("grantRole refuses a user that does not exist, an injection attempt included, and writes no ACE")
    void grant_refusesUnknownUser(String name) throws Exception {
        existing.get("jnt:user").put("alice", "Alice A");

        assertThatThrownBy(() ->
                ManageRolesMutationExtension.grantSiteRole(SITE_KEY, READER, name, PrincipalType.USER))
                .isInstanceOf(ForgeSettingsException.class)
                .hasMessageContaining("No such user or group");

        verify(site, never()).grantRoles(anyString(), any());
        verify(systemSession, never()).save();
    }

    @Test
    @DisplayName("grantRole finds an existing user whose name holds a single quote")
    void grant_grantsUserWithQuoteInName() throws Exception {
        existing.get("jnt:user").put("o'brien", "Pat O'Brien");

        ManageRolesMutationExtension.grantSiteRole(SITE_KEY, READER, "o'brien", PrincipalType.USER);

        verify(site).grantRoles("u:o'brien", new HashSet<>(Collections.singletonList(READER)));
        assertThat(statements.get(0)).contains("localname(p) = 'o''brien'");
    }

    @Test
    @DisplayName("grantRole refuses a group that does not exist, even when a user has that name")
    void grant_refusesUnknownGroup() throws Exception {
        existing.get("jnt:user").put("alice", "Alice A");

        assertThatThrownBy(() ->
                ManageRolesMutationExtension.grantSiteRole(SITE_KEY, READER, "alice", PrincipalType.GROUP))
                .isInstanceOf(ForgeSettingsException.class)
                .hasMessageContaining("No such user or group");

        verify(site, never()).grantRoles(anyString(), any());
    }

    @Test
    @DisplayName("grantRole grants an existing user, after an exact-name lookup in the screen's scope")
    void grant_grantsExistingUser() throws Exception {
        existing.get("jnt:user").put("alice", "Alice A");

        final Boolean granted = ManageRolesMutationExtension.grantSiteRole(SITE_KEY, READER, "alice", PrincipalType.USER);

        assertThat(granted).isTrue();
        verify(site).grantRoles("u:alice", new HashSet<>(Collections.singletonList(READER)));
        verify(systemSession).save();
        assertThat(statements).hasSize(1);
        assertThat(statements.get(0))
                .contains("[jnt:user]", "localname(p) = 'alice'", "['" + SITE_PATH + "']", "['/users']", "['/groups']");
    }

    @Test
    @DisplayName("grantRole grants an existing group")
    void grant_grantsExistingGroup() throws Exception {
        existing.get("jnt:group").put("editors", "Editors");

        ManageRolesMutationExtension.grantSiteRole(SITE_KEY, READER, "editors", PrincipalType.GROUP);

        verify(site).grantRoles("g:editors", new HashSet<>(Collections.singletonList(READER)));
        assertThat(statements).hasSize(1);
        assertThat(statements.get(0)).contains("[jnt:group]");
    }

    @Test
    @DisplayName("revokeRole still removes a principal that does not exist, so stale entries can be cleaned up")
    void revoke_unknownPrincipal_stillCleansUp() throws Exception {
        grantedOnSite("u:ghost", READER);

        final Boolean revoked = ManageRolesMutationExtension.revokeSiteRole(SITE_KEY, READER, "ghost", PrincipalType.USER);

        assertThat(revoked).isTrue();
        verify(site).revokeRolesForPrincipal("u:ghost");
        verify(systemSession).save();
        assertThat(statements).isEmpty();
    }

    @Test
    @DisplayName("the read resolves 24 stored principals with one query, and still lists the ones it cannot resolve")
    void read_resolvesStoredPrincipalsInOneQuery() {
        existing.get("jnt:user").put("alice", "Alice A");
        grantedOnSite("u:alice", READER);
        for (int i = 0; i < 24; i++) {
            grantedOnSite("u:fabricated" + i, READER);
        }

        final GqlManageRolesSettings settings = ManageRolesQueryExtension.getManageRolesSettings(SITE_KEY);

        assertThat(queriesOn("jnt:user")).isEqualTo(1);
        final List<String> readers = displayNames(settings, READER);
        assertThat(readers).hasSize(25).startsWith("Alice A").contains("fabricated0", "fabricated23");
    }

    @Test
    @DisplayName("the read cost grows by one query per 100 principals, and every batch resolves its names")
    void read_batchesLargeAcls() {
        for (int i = 0; i < 250; i++) {
            grantedOnSite("u:user" + i, READER);
        }
        for (int i : new int[]{0, 99, 100, 249}) {
            existing.get("jnt:user").put("user" + i, "User " + i);
        }

        final GqlManageRolesSettings settings = ManageRolesQueryExtension.getManageRolesSettings(SITE_KEY);

        assertThat(queriesOn("jnt:user")).isEqualTo(3);
        final List<String> readers = displayNames(settings, READER);
        assertThat(readers).hasSize(250)
                .contains("User 0", "User 99", "User 100", "User 249")
                .contains("user1", "user98", "user101", "user248")
                .doesNotContain("user0", "user99", "user100", "user249");
    }

    @Test
    @DisplayName("a name found twice, on the site and globally, is listed once with the first match")
    void read_firstMatchWinsForASharedName() {
        existing.get("jnt:user").put("alice", "Alice (site)");
        sameNameElsewhere.put("alice", "Alice (global)");
        grantedOnSite("u:alice", READER);

        final GqlManageRolesSettings settings = ManageRolesQueryExtension.getManageRolesSettings(SITE_KEY);

        assertThat(displayNames(settings, READER)).containsExactly("Alice (site)");
    }

    @Test
    @DisplayName("the read runs one query per principal type, and resolves a principal once for all its roles")
    void read_onePerTypeAndOncePerPrincipal() {
        existing.get("jnt:user").put("alice", "Alice A");
        existing.get("jnt:group").put("editors", "Editors");
        grantedOnSite("u:alice", READER, "store-developer");
        grantedOnSite("g:editors", "store-administrator");

        final GqlManageRolesSettings settings = ManageRolesQueryExtension.getManageRolesSettings(SITE_KEY);

        assertThat(statements).hasSize(2);
        assertThat(queriesOn("jnt:user")).isEqualTo(1);
        assertThat(queriesOn("jnt:group")).isEqualTo(1);
        assertThat(displayNames(settings, READER)).containsExactly("Alice A");
        assertThat(displayNames(settings, "store-developer")).containsExactly("Alice A");
        assertThat(displayNames(settings, "store-administrator")).containsExactly("Editors");
    }

    @Test
    @DisplayName("the read keeps inherited and DENY entries out of the screen, as before")
    void read_skipsInheritedAndDeny() {
        acl.put("u:inherited", Collections.singletonList(new String[]{"/sites", "GRANT", READER}));
        acl.put("u:denied", Collections.singletonList(new String[]{SITE_PATH, "DENY", READER}));
        acl.put("u:editor", Collections.singletonList(new String[]{SITE_PATH, "GRANT", "editor"}));

        final GqlManageRolesSettings settings = ManageRolesQueryExtension.getManageRolesSettings(SITE_KEY);

        assertThat(displayNames(settings, READER)).isEmpty();
        assertThat(statements).isEmpty();
    }
}
