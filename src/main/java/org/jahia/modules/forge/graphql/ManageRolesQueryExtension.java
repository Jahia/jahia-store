package org.jahia.modules.forge.graphql;

import org.apache.commons.lang.StringUtils;
import org.apache.jackrabbit.core.fs.FileSystem;
import org.jahia.services.content.JCRContentUtils;
import org.jahia.services.content.JCRNodeWrapper;
import org.jahia.services.content.JCRSessionFactory;
import org.jahia.services.content.JCRSessionWrapper;
import org.jahia.services.sites.JahiaSitesService;
import org.jahia.services.content.JCRTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.jcr.AccessDeniedException;
import javax.jcr.NodeIterator;
import javax.jcr.RepositoryException;
import javax.jcr.query.Query;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;

/**
 * Logic holder for the Private App Store role-management read operations. The GraphQL surface is
 * {@code query { forge { manageRolesSettings / searchPrincipals } }} — see {@link ForgeQuery},
 * which delegates here. (Formerly a flat {@code @GraphQLTypeExtension} contributing
 * {@code manageRolesSettings} and {@code searchForgePrincipals} straight onto the root Query.)
 */
public final class ManageRolesQueryExtension {

    private static final Logger LOGGER = LoggerFactory.getLogger(ManageRolesQueryExtension.class);
    private static final String PERMISSION = "siteAdminForgeSettings";
    private static final String SITES_PATH = JahiaSitesService.SITES_JCR_PATH + FileSystem.SEPARATOR;
    private static final String GRANT = "GRANT";

    // Roles intentionally exposed by the Private App Store admin UI. Order is
    // preserved in the response so the screen renders them top-to-bottom in
    // the order admins expect to see them. Package-private so the grant mutation
    // can reuse it as its allowlist (one source of truth — the set of roles the
    // store admin may assign can never drift from the set the UI renders).
    static final List<String> FORGE_ROLES = Arrays.asList(
            "store-administrator",
            "store-developer",
            "reader");

    // Names per display-name query (SEC-1016). Each name is one OR clause, and Lucene refuses a
    // query of more than 1024 clauses, so a large ACL is resolved in batches of this size.
    static final int RESOLVE_BATCH_SIZE = 100;

    private ManageRolesQueryExtension() {
    }

    public static GqlManageRolesSettings getManageRolesSettings(final String siteKey) {
        ForgeSettingsMutationExtension.validateSiteKey(siteKey);
        try {
            return JCRTemplate.getInstance().doExecuteWithSystemSession(session ->
                    readManageRolesSettings(session, siteKey));
        } catch (RepositoryException e) {
            LOGGER.error("Error reading manage-roles settings for site {}", siteKey, e);
            return null;
        }
    }

    private static GqlManageRolesSettings readManageRolesSettings(JCRSessionWrapper session, String siteKey)
            throws RepositoryException {
        final String sitePath = SITES_PATH + siteKey;
        if (!session.nodeExists(sitePath)) {
            return null;
        }

        ensureCallerHasPermission(sitePath);

        final JCRNodeWrapper site = session.getNode(sitePath);
        final Map<String, List<String>> rolesByPrincipal = directForgeRolesByPrincipal(site, sitePath);
        final Map<String, GqlPrincipal> principals = resolvePrincipals(session, siteKey, rolesByPrincipal.keySet());
        final Map<String, List<GqlPrincipal>> membersByRole = emptyMembersByRole();
        for (Map.Entry<String, List<String>> grants : rolesByPrincipal.entrySet()) {
            for (String role : grants.getValue()) {
                membersByRole.get(role).add(principals.get(grants.getKey()));
            }
        }

        final List<GqlRoleGrants> roles = new ArrayList<>(FORGE_ROLES.size());
        for (String role : FORGE_ROLES) {
            roles.add(new GqlRoleGrants(role, membersByRole.get(role)));
        }

        return new GqlManageRolesSettings(siteKey, roles);
    }

    private static Map<String, List<GqlPrincipal>> emptyMembersByRole() {
        final Map<String, List<GqlPrincipal>> membersByRole = new LinkedHashMap<>();
        for (String role : FORGE_ROLES) {
            membersByRole.put(role, new ArrayList<>());
        }

        return membersByRole;
    }

    /**
     * The store roles each principal holds directly on the site, in ACL order. Inherited grants and
     * DENY entries are skipped — admins manage direct site grants here, inherited entries are
     * tracked at their origin node.
     */
    private static Map<String, List<String>> directForgeRolesByPrincipal(JCRNodeWrapper site, String sitePath) {
        final Map<String, List<String>> rolesByPrincipal = new LinkedHashMap<>();
        for (Map.Entry<String, List<String[]>> entry : site.getAclEntries().entrySet()) {
            for (String[] grant : entry.getValue()) {
                if (isDirectForgeGrant(grant, sitePath)) {
                    rolesByPrincipal.computeIfAbsent(entry.getKey(), key -> new ArrayList<>()).add(grant[2]);
                }
            }
        }

        return rolesByPrincipal;
    }

    private static boolean isDirectForgeGrant(String[] grant, String sitePath) {
        // JCRNodeWrapperImpl.getAclEntries returns String[] of [path, aceType, roleName].
        // [0] = node path where the ACE lives (direct grants → site path; inherited → ancestor path)
        // [1] = "GRANT" | "DENY" | "EXTERNAL"
        // [2] = role name (or "role/externalPermissionName" for EXTERNAL)
        return grant.length >= 3
                && GRANT.equals(grant[1])
                && sitePath.equals(grant[0])
                && FORGE_ROLES.contains(grant[2]);
    }

    public static List<GqlPrincipal> searchForgePrincipals(final String siteKey, final String searchTerm,
                                                           final PrincipalType type) {
        ForgeSettingsMutationExtension.validateSiteKey(siteKey);
        if (StringUtils.isBlank(searchTerm)) {
            return Collections.emptyList();
        }

        try {
            return JCRTemplate.getInstance().doExecuteWithSystemSession(session -> {
                ensureCallerHasPermission(SITES_PATH + siteKey);
                return searchPrincipalNodes(session, siteKey, type, searchTerm.trim());
            });
        } catch (RepositoryException e) {
            LOGGER.error("Error searching principals for site {}", siteKey, e);
            return Collections.emptyList();
        }
    }

    private static void ensureCallerHasPermission(String sitePath) throws RepositoryException {
        final JCRSessionWrapper callerSession = JCRSessionFactory.getInstance().getCurrentUserSession();
        if (!callerSession.nodeExists(sitePath)
                || !callerSession.getNode(sitePath).hasPermission(PERMISSION)) {
            throw new AccessDeniedException(PERMISSION);
        }
    }

    private static List<GqlPrincipal> searchPrincipalNodes(JCRSessionWrapper session, String siteKey,
                                                          PrincipalType type, String term) throws RepositoryException {
        final NodeIterator it = runPrincipalQuery(session, siteKey, type,
                "localname(p) like '%" + sqlSafe(term) + "%'");
        final List<GqlPrincipal> results = new ArrayList<>();
        while (it.hasNext()) {
            final JCRNodeWrapper node = (JCRNodeWrapper) it.nextNode();
            results.add(new GqlPrincipal(node.getName(), type, node.getDisplayableName()));
        }

        return results;
    }

    /**
     * Whether a user or group of this name exists in the scope the screen searches: the site's own
     * principals plus the global {@code /users} and {@code /groups}. The grant checks it first, so
     * the store writes no ACE for a principal nobody can log in as or belong to (SEC-1016).
     */
    static boolean principalExists(JCRSessionWrapper session, String siteKey, PrincipalType type, String name)
            throws RepositoryException {
        return runPrincipalQuery(session, siteKey, type, exactLocalName(name)).hasNext();
    }

    /**
     * The display data of each principal key. The names are looked up with one query per principal
     * type and per {@link #RESOLVE_BATCH_SIZE} names, never one query per ACL entry: before SEC-1016,
     * 24 fabricated principals made the screen about 100 times slower. A principal no query finds
     * keeps its raw name, so an admin still sees a stale entry and can revoke it.
     */
    private static Map<String, GqlPrincipal> resolvePrincipals(JCRSessionWrapper session, String siteKey,
                                                              Collection<String> principalKeys) {
        final Map<String, GqlPrincipal> principals = new HashMap<>();
        final Map<PrincipalType, List<String>> namesByType = new EnumMap<>(PrincipalType.class);
        for (String principalKey : principalKeys) {
            final PrincipalType type = PrincipalType.fromPrincipalKey(principalKey);
            final String name = PrincipalType.stripPrefix(principalKey);
            if (type == null || name == null) {
                principals.put(principalKey, new GqlPrincipal(principalKey, PrincipalType.USER, principalKey));
            } else {
                principals.put(principalKey, new GqlPrincipal(name, type, name));
                namesByType.computeIfAbsent(type, key -> new ArrayList<>()).add(name);
            }
        }

        for (Map.Entry<PrincipalType, List<String>> names : namesByType.entrySet()) {
            final List<String> all = names.getValue();
            for (int from = 0; from < all.size(); from += RESOLVE_BATCH_SIZE) {
                final List<String> batch = all.subList(from, Math.min(from + RESOLVE_BATCH_SIZE, all.size()));
                resolveDisplayNames(session, siteKey, names.getKey(), batch, principals);
            }
        }

        return principals;
    }

    /** Replaces the raw-name entry of each name the query finds; the first match of a name wins. */
    private static void resolveDisplayNames(JCRSessionWrapper session, String siteKey, PrincipalType type,
                                            List<String> names, Map<String, GqlPrincipal> principals) {
        final Set<String> pending = new HashSet<>(names);
        try {
            final NodeIterator it = runPrincipalQuery(session, siteKey, type, anyLocalName(names));
            while (it.hasNext()) {
                final JCRNodeWrapper node = (JCRNodeWrapper) it.nextNode();
                final String name = node.getName();
                if (pending.remove(name)) {
                    principals.put(type.toPrincipalKey(name), new GqlPrincipal(name, type, node.getDisplayableName()));
                }
            }
        } catch (RepositoryException e) {
            LOGGER.warn("Could not resolve display names of {} {} principals of site {}", names.size(), type, siteKey, e);
        }
    }

    private static String anyLocalName(List<String> names) {
        final StringJoiner predicate = new StringJoiner(" or ");
        for (String name : names) {
            predicate.add(exactLocalName(name));
        }

        return predicate.toString();
    }

    /**
     * An exact name match. {@code sqlEncode} doubles each single quote once, which is how JCR-SQL2
     * reads a string literal; {@link #sqlSafe} doubles it twice, so a name holding a quote would
     * never match it.
     */
    private static String exactLocalName(String name) {
        return "localname(p) = '" + JCRContentUtils.sqlEncode(name) + "'";
    }

    private static NodeIterator runPrincipalQuery(JCRSessionWrapper session, String siteKey,
                                                  PrincipalType type, String localnamePredicate) throws RepositoryException {
        final String nodeType = type == PrincipalType.USER ? "jnt:user" : "jnt:group";
        final String statement = "select * from [" + nodeType + "] as p "
                + "where (" + localnamePredicate + ") "
                + "and (isdescendantnode(p, ['" + SITES_PATH + sqlSafe(siteKey) + "']) "
                + "or isdescendantnode(p, ['/users']) "
                + "or isdescendantnode(p, ['/groups']))";

        return session.getWorkspace().getQueryManager()
                .createQuery(statement, Query.JCR_SQL2)
                .execute().getNodes();
    }

    private static String sqlSafe(String value) {
        return JCRContentUtils.sqlEncode(value).replace("'", "''");
    }
}
