package org.jahia.modules.forge.company;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import javax.jcr.RepositoryException;
import javax.jcr.Value;
import org.apache.commons.lang.StringUtils;
import org.apache.jackrabbit.core.fs.FileSystem;
import org.jahia.api.Constants;
import org.jahia.services.content.JCRContentUtils;
import org.jahia.services.content.JCRNodeWrapper;
import org.jahia.services.content.JCRSessionWrapper;
import org.jahia.services.content.JCRTemplate;
import org.jahia.services.content.decorator.JCRGroupNode;
import org.jahia.services.content.decorator.JCRUserNode;
import org.jahia.services.sites.JahiaSitesService;
import org.jahia.services.usermanager.JahiaGroupManagerService;
import org.jahia.services.usermanager.JahiaUserManagerService;

/**
 * The companies of a store, kept under {@code <site>/companies}, one node each, and the two rules
 * they set: the group id of an uploaded module, and the URL of a registered git repository. A
 * group of a company holds the role {@value #ROLE} on the node of the company.
 */
public final class Companies {

    public static final String FOLDER = "companies";
    static final String FOLDER_TYPE = "jnt:forgeCompanies";
    static final String TYPE = "jnt:forgeCompany";
    static final String P_NAME = "companyName";
    static final String P_GROUP_IDS = "groupIds";
    static final String P_GROUPS = "groups";
    static final String P_GIT_URL_PREFIXES = "gitUrlPrefixes";
    /** The role a group of a company holds on the node of the company. */
    static final String ROLE = "reader";
    private static final String GROUP_PREFIX = "g:";
    private static final String[] MANAGER_PERMISSIONS = {"siteAdminForgeSettings", "jahiaForgeModerateModule"};
    private static final Pattern GROUP_ID = Pattern.compile("[A-Za-z0-9_-]+(\\.[A-Za-z0-9_-]+)*");
    private static final int MAX_NAME = 200;

    private Companies() {
    }

    private static String sitePath(String siteKey) {
        return JahiaSitesService.SITES_JCR_PATH + FileSystem.SEPARATOR + siteKey;
    }

    static String folderPath(String siteKey) {
        return sitePath(siteKey) + FileSystem.SEPARATOR + FOLDER;
    }

    /** The companies of a store, by name. */
    public static List<Company> list(JCRSessionWrapper session, String siteKey) throws RepositoryException {
        List<Company> companies = new ArrayList<>();
        String folder = folderPath(siteKey);
        if (!session.nodeExists(folder)) {
            return companies;
        }
        for (JCRNodeWrapper node : session.getNode(folder).getNodes()) {
            if (node.isNodeType(TYPE)) {
                companies.add(read(node));
            }
        }
        companies.sort((a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        return companies;
    }

    static Company read(JCRNodeWrapper node) throws RepositoryException {
        return new Company(node.getName(), node.hasProperty(P_NAME) ? node.getProperty(P_NAME).getString() : node.getName(),
                values(node, P_GROUP_IDS), values(node, P_GROUPS), values(node, P_GIT_URL_PREFIXES));
    }

    private static List<String> values(JCRNodeWrapper node, String property) throws RepositoryException {
        List<String> values = new ArrayList<>();
        if (node.hasProperty(property)) {
            for (Value value : node.getProperty(property).getValues()) {
                values.add(value.getString());
            }
        }
        return values;
    }

    /**
     * Create a company, or update the one of the given id: its name, its group ids, its git URL
     * prefixes and its groups, each of which gets the role {@value #ROLE} on the node while a
     * group that left loses it. Saves the session.
     *
     * @param id the id of the company to update, or null to create one
     * @throws IllegalArgumentException when a value is refused
     */
    public static Company save(JCRSessionWrapper session, String siteKey, String id, String name, List<String> groupIds,
                               List<String> groups, List<String> gitUrlPrefixes) throws RepositoryException {
        String title = StringUtils.trimToNull(name);
        if (title == null || title.length() > MAX_NAME) {
            throw new IllegalArgumentException("A company needs a name of " + MAX_NAME + " characters at most");
        }
        List<String> cleanGroupIds = clean(groupIds);
        for (String groupId : cleanGroupIds) {
            if (!GROUP_ID.matcher(groupId).matches()) {
                throw new IllegalArgumentException("Not a group id: " + groupId);
            }
        }
        List<String> cleanPrefixes = new ArrayList<>();
        for (String prefix : clean(gitUrlPrefixes)) {
            cleanPrefixes.add(validPrefix(prefix));
        }
        List<String> cleanGroups = clean(groups);
        for (String group : cleanGroups) {
            if (groupOf(siteKey, group) == null) {
                throw new IllegalArgumentException("No such group: " + group);
            }
        }

        JCRNodeWrapper site = session.getNode(sitePath(siteKey));
        JCRNodeWrapper folder = site.hasNode(FOLDER) ? site.getNode(FOLDER) : site.addNode(FOLDER, FOLDER_TYPE);
        JCRNodeWrapper node;
        if (StringUtils.isBlank(id)) {
            for (JCRNodeWrapper other : folder.getNodes()) {
                if (other.isNodeType(TYPE) && title.equalsIgnoreCase(read(other).getName())) {
                    throw new IllegalArgumentException("A company is already named " + title);
                }
            }
            node = folder.addNode(JCRContentUtils.findAvailableNodeName(folder, JCRContentUtils.generateNodeName(title)), TYPE);
        } else {
            if (!folder.hasNode(id) || !folder.getNode(id).isNodeType(TYPE)) {
                throw new IllegalArgumentException("No such company: " + id);
            }
            node = folder.getNode(id);
        }
        Set<String> before = new HashSet<>(values(node, P_GROUPS));
        node.setProperty(P_NAME, title);
        node.setProperty(P_GROUP_IDS, cleanGroupIds.toArray(new String[0]));
        node.setProperty(P_GROUPS, cleanGroups.toArray(new String[0]));
        node.setProperty(P_GIT_URL_PREFIXES, cleanPrefixes.toArray(new String[0]));
        for (String group : before) {
            if (!cleanGroups.contains(group)) {
                node.revokeRolesForPrincipal(GROUP_PREFIX + group);
            }
        }
        for (String group : cleanGroups) {
            node.grantRoles(GROUP_PREFIX + group, Collections.singleton(ROLE));
        }
        session.save();
        return read(node);
    }

    /** Remove a company. Saves the session. False when the store has no such company. */
    public static boolean delete(JCRSessionWrapper session, String siteKey, String id) throws RepositoryException {
        String path = folderPath(siteKey) + FileSystem.SEPARATOR + id;
        if (StringUtils.isBlank(id) || id.indexOf('/') >= 0 || !session.nodeExists(path) || !session.getNode(path).isNodeType(TYPE)) {
            return false;
        }
        session.getNode(path).remove();
        session.save();
        return true;
    }

    private static List<String> clean(List<String> values) {
        Set<String> clean = new LinkedHashSet<>();
        if (values != null) {
            for (String value : values) {
                if (StringUtils.isNotBlank(value)) {
                    clean.add(value.trim());
                }
            }
        }
        return new ArrayList<>(clean);
    }

    /** The prefix of a git URL, checked: an absolute http or https URL with a host, and no query nor fragment. */
    static String validPrefix(String prefix) {
        try {
            URI uri = new URI(prefix);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            if ((!"https".equals(scheme) && !"http".equals(scheme)) || StringUtils.isBlank(uri.getHost()) || uri.getUserInfo() != null
                    || uri.getQuery() != null || uri.getFragment() != null) {
                throw new IllegalArgumentException("Not the prefix of an http or https URL: " + prefix);
            }
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("Not the prefix of an http or https URL: " + prefix, e);
        }
        return prefix;
    }

    private static JCRGroupNode groupOf(String siteKey, String name) {
        JahiaGroupManagerService groups = JahiaGroupManagerService.getInstance();
        JCRGroupNode group = groups.lookupGroup(siteKey, name);
        return group != null ? group : groups.lookupGroup(null, name);
    }

    /** The companies a user belongs to: the ones with a group the user is a member of. */
    static List<Company> of(List<Company> companies, String siteKey, JCRUserNode user) {
        List<Company> mine = new ArrayList<>();
        for (Company company : companies) {
            for (String name : company.getGroups()) {
                JCRGroupNode group = groupOf(siteKey, name);
                if (group != null && group.isMember(user)) {
                    mine.add(company);
                    break;
                }
            }
        }
        return mine;
    }

    /**
     * Why the store refuses the group id of a module a user brings, or null when it accepts it.
     * A store with no company refuses nothing, and neither does a user who manages the store.
     * Any other user brings the group ids of the companies they belong to, and no other.
     */
    public static String groupIdRefusal(String siteKey, String username, String groupId) throws RepositoryException {
        List<Company> mine = companiesBinding(siteKey, username);
        if (mine == null) {
            return null;
        }
        for (Company company : mine) {
            if (company.allowsGroupId(groupId)) {
                return null;
            }
        }
        return refusal(mine, username, "the group id " + groupId);
    }

    /** Why the store refuses the git URL a user registers, or null when it accepts it, by the rule of {@link #groupIdRefusal}. */
    public static String gitUrlRefusal(String siteKey, String username, String url) throws RepositoryException {
        List<Company> mine = companiesBinding(siteKey, username);
        if (mine == null) {
            return null;
        }
        for (Company company : mine) {
            if (company.allowsGitUrl(url)) {
                return null;
            }
        }
        return refusal(mine, username, "the repository " + url);
    }

    private static String refusal(List<Company> mine, String username, String what) {
        if (mine.isEmpty()) {
            return "The user " + username + " belongs to no company of the store, so the store does not accept " + what + ".";
        }
        List<String> names = new ArrayList<>();
        for (Company company : mine) {
            names.add(company.getName());
        }
        return "The company " + StringUtils.join(names, ", ") + " does not allow " + what + ".";
    }

    /** The companies whose rules bind a user, or null when no rule binds them. */
    private static List<Company> companiesBinding(String siteKey, String username) throws RepositoryException {
        List<Company> companies = JCRTemplate.getInstance().doExecuteWithSystemSession(session -> list(session, siteKey));
        if (companies.isEmpty() || username == null) {
            return null;
        }
        JCRUserNode user = JahiaUserManagerService.getInstance().lookupUser(username, siteKey);
        if (user == null) {
            user = JahiaUserManagerService.getInstance().lookupUser(username);
        }
        if (user == null) {
            return Collections.emptyList();
        }
        if (user.isRoot() || managesStore(siteKey, user)) {
            return null;
        }
        return of(companies, siteKey, user);
    }

    private static boolean managesStore(String siteKey, JCRUserNode user) throws RepositoryException {
        return JCRTemplate.getInstance().doExecute(user.getJahiaUser(), Constants.EDIT_WORKSPACE, null, session -> {
            if (!session.nodeExists(sitePath(siteKey))) {
                return Boolean.FALSE;
            }
            JCRNodeWrapper site = session.getNode(sitePath(siteKey));
            for (String permission : MANAGER_PERMISSIONS) {
                if (site.hasPermission(permission)) {
                    return Boolean.TRUE;
                }
            }
            return Boolean.FALSE;
        });
    }
}
