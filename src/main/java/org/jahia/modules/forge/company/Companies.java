package org.jahia.modules.forge.company;

import org.jahia.modules.forge.git.JcrStoreCopyStorage;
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
    /**
     * The role a group of a company holds on the node of the company and on its folder: its
     * members read and write the data of the modules, and hold {@link #PERMISSION_MANAGE}.
     */
    public static final String ROLE = "store-module-manager";
    static final String FOLDER_ROLE = ROLE;
    /** The permission to register a git repository for a company, and to refresh its modules. */
    public static final String PERMISSION_MANAGE = "jahiaForgeManageGitModule";
    static final String MODULES_FOLDER_TYPE = "jnt:forgeGitCopyFolder";
    static final String MODULE_DATA_TYPE = "jnt:forgeGitCopy";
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
        JCRNodeWrapper modules = node.hasNode(JcrStoreCopyStorage.COMPANY_FOLDER) ? node.getNode(JcrStoreCopyStorage.COMPANY_FOLDER)
                : node.addNode(JcrStoreCopyStorage.COMPANY_FOLDER, MODULES_FOLDER_TYPE);
        for (String group : before) {
            if (!cleanGroups.contains(group)) {
                node.revokeRolesForPrincipal(GROUP_PREFIX + group);
                modules.revokeRolesForPrincipal(GROUP_PREFIX + group);
            }
        }
        for (String group : cleanGroups) {
            // The role replaces whatever the group held here before, such as the roles of an earlier version.
            node.revokeRolesForPrincipal(GROUP_PREFIX + group);
            modules.revokeRolesForPrincipal(GROUP_PREFIX + group);
            node.grantRoles(GROUP_PREFIX + group, Collections.singleton(ROLE));
            modules.grantRoles(GROUP_PREFIX + group, Collections.singleton(FOLDER_ROLE));
        }
        session.save();
        return read(node);
    }

    /**
     * Write a company to the live workspace as it is in the default one, with its groups on its
     * node and on its folder: the pages of the store run in live, and the registration of a git
     * repository is an action on the node of the company. Nothing is written for a site live lacks.
     */
    public static void mirror(String siteKey, Company company) throws RepositoryException {
        JCRTemplate.getInstance().doExecuteWithSystemSession(null, Constants.LIVE_WORKSPACE, live -> {
            if (!live.nodeExists(sitePath(siteKey))) {
                return null;
            }
            JCRNodeWrapper site = live.getNode(sitePath(siteKey));
            JCRNodeWrapper folder = site.hasNode(FOLDER) ? site.getNode(FOLDER) : site.addNode(FOLDER, FOLDER_TYPE);
            JCRNodeWrapper node = folder.hasNode(company.getId()) ? folder.getNode(company.getId()) : folder.addNode(company.getId(), TYPE);
            Set<String> before = new HashSet<>(values(node, P_GROUPS));
            node.setProperty(P_NAME, company.getName());
            node.setProperty(P_GROUP_IDS, company.getGroupIds().toArray(new String[0]));
            node.setProperty(P_GROUPS, company.getGroups().toArray(new String[0]));
            node.setProperty(P_GIT_URL_PREFIXES, company.getGitUrlPrefixes().toArray(new String[0]));
            JCRNodeWrapper modules = node.hasNode(JcrStoreCopyStorage.COMPANY_FOLDER) ? node.getNode(JcrStoreCopyStorage.COMPANY_FOLDER)
                    : node.addNode(JcrStoreCopyStorage.COMPANY_FOLDER, MODULES_FOLDER_TYPE);
            for (String group : before) {
                if (!company.getGroups().contains(group)) {
                    node.revokeRolesForPrincipal(GROUP_PREFIX + group);
                    modules.revokeRolesForPrincipal(GROUP_PREFIX + group);
                }
            }
            for (String group : company.getGroups()) {
                node.revokeRolesForPrincipal(GROUP_PREFIX + group);
                modules.revokeRolesForPrincipal(GROUP_PREFIX + group);
                node.grantRoles(GROUP_PREFIX + group, Collections.singleton(ROLE));
                modules.grantRoles(GROUP_PREFIX + group, Collections.singleton(FOLDER_ROLE));
            }
            live.save();
            return null;
        });
    }

    /** Remove a company. Saves the session. False when the store has no such company. */
    public static boolean delete(JCRSessionWrapper session, String siteKey, String id) throws RepositoryException {
        String path = folderPath(siteKey) + FileSystem.SEPARATOR + id;
        if (StringUtils.isBlank(id) || id.indexOf('/') >= 0 || !session.nodeExists(path) || !session.getNode(path).isNodeType(TYPE)) {
            return false;
        }
        JCRNodeWrapper node = session.getNode(path);
        if (node.hasNode(JcrStoreCopyStorage.COMPANY_FOLDER)) {
            // The folder also holds its own ACL node: only the data of a module keeps the company.
            for (JCRNodeWrapper child : node.getNode(JcrStoreCopyStorage.COMPANY_FOLDER).getNodes()) {
                if (child.isNodeType(MODULE_DATA_TYPE)) {
                    throw new IllegalArgumentException("The folder of the company " + read(node).getName()
                            + " holds the data of modules: remove these modules from the store first");
                }
            }
        }
        node.remove();
        session.save();
        // The live workspace holds the nodes that led to the validation records of the company.
        JCRTemplate.getInstance().doExecuteWithSystemSession(null, Constants.LIVE_WORKSPACE, live -> {
            if (live.nodeExists(path)) {
                live.getNode(path).remove();
                live.save();
            }
            return null;
        });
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

    /** A group of a user that a company names: what a user registers a module for. */
    public static final class Membership {
        private final String group;
        private final Company company;

        Membership(String group, Company company) {
            this.group = group;
            this.company = company;
        }

        public String getGroup() {
            return group;
        }

        public Company getCompany() {
            return company;
        }
    }

    /** The groups of a user that a company of the store names, each with its company. */
    public static List<Membership> memberships(String siteKey, String username) throws RepositoryException {
        List<Membership> memberships = new ArrayList<>();
        JCRUserNode user = userOf(siteKey, username);
        if (user == null) {
            return memberships;
        }
        for (Company company : JCRTemplate.getInstance().doExecuteWithSystemSession(session -> list(session, siteKey))) {
            for (String name : company.getGroups()) {
                JCRGroupNode group = groupOf(siteKey, name);
                if (group != null && group.isMember(user)) {
                    memberships.add(new Membership(name, company));
                }
            }
        }
        return memberships;
    }

    /**
     * Where the data of a git repository a user registers goes: the company of the group the
     * user chose, or the one of their only group. Null for the folder of the store, which takes
     * the module of a user no rule binds and who chose no group.
     *
     * @param group the group the user chose, or null
     * @throws IllegalArgumentException when the store refuses the registration, with the reason
     */
    public static Membership placement(String siteKey, String username, String group, String url) throws RepositoryException {
        List<Membership> mine = memberships(siteKey, username);
        Membership chosen = null;
        if (StringUtils.isNotBlank(group)) {
            for (Membership membership : mine) {
                if (membership.getGroup().equals(group.trim())) {
                    chosen = membership;
                }
            }
            if (chosen == null) {
                throw new IllegalArgumentException("The user " + username + " belongs to no group " + group.trim() + " that a company of the store names.");
            }
        } else if (mine.size() == 1) {
            chosen = mine.get(0);
        }
        boolean bound = companiesBinding(siteKey, username) != null;
        if (chosen == null) {
            if (!bound) {
                return null;
            }
            String refusal = gitUrlRefusal(siteKey, username, url);
            throw new IllegalArgumentException(refusal != null ? refusal : "Choose the group the module is registered for.");
        }
        if (bound && !chosen.getCompany().allowsGitUrl(url)) {
            throw new IllegalArgumentException("The company " + chosen.getCompany().getName() + " does not allow the repository " + url + ".");
        }
        return chosen;
    }

    /**
     * Where the data of a git repository goes when a user registers it on the node of a company:
     * that company, for the group the user chose among the ones of the company they belong to,
     * or for their first one. A user who manages the store registers for any company.
     *
     * @throws IllegalArgumentException when the store refuses the registration, with the reason
     */
    public static Membership placementIn(String siteKey, String username, String companyId, String group, String url)
            throws RepositoryException {
        Company company = null;
        for (Company candidate : JCRTemplate.getInstance().doExecuteWithSystemSession(session -> list(session, siteKey))) {
            if (candidate.getId().equals(companyId)) {
                company = candidate;
            }
        }
        if (company == null) {
            throw new IllegalArgumentException("The store has no company " + companyId + ".");
        }
        Membership chosen = null;
        for (Membership membership : memberships(siteKey, username)) {
            if (membership.getCompany().getId().equals(companyId)
                    && (chosen == null || membership.getGroup().equals(StringUtils.trimToNull(group)))) {
                chosen = membership;
            }
        }
        if (StringUtils.isNotBlank(group) && (chosen == null || !chosen.getGroup().equals(group.trim()))) {
            throw new IllegalArgumentException("The user " + username + " belongs to no group " + group.trim() + " of the company "
                    + company.getName() + ".");
        }
        boolean bound = companiesBinding(siteKey, username) != null;
        if (chosen == null && bound) {
            throw new IllegalArgumentException("The user " + username + " does not belong to the company " + company.getName() + ".");
        }
        if (bound && !company.allowsGitUrl(url)) {
            throw new IllegalArgumentException("The company " + company.getName() + " does not allow the repository " + url + ".");
        }
        return chosen != null ? chosen : new Membership(null, company);
    }

    private static JCRUserNode userOf(String siteKey, String username) {
        if (username == null) {
            return null;
        }
        JCRUserNode user = JahiaUserManagerService.getInstance().lookupUser(username, siteKey);
        return user != null ? user : JahiaUserManagerService.getInstance().lookupUser(username);
    }

    /**
     * Why the store refuses the group id that a git-backed module states, or null when it accepts
     * it: the company whose folder holds the data of the module allows the group id, or no
     * company holds that data. The rule is on the module, whoever asks for its validation.
     */
    public static String groupIdRefusal(String siteKey, String moduleName, String groupId) throws RepositoryException {
        return JCRTemplate.getInstance().doExecuteWithSystemSession(session -> {
            String companyId = JcrStoreCopyStorage.companyOf(session, siteKey, moduleName);
            if (companyId == null) {
                return null;
            }
            for (Company company : list(session, siteKey)) {
                if (company.getId().equals(companyId) && !company.allowsGroupId(groupId)) {
                    return "The company " + company.getName() + " does not allow the group id " + groupId + ".";
                }
            }
            return null;
        });
    }

    /**
     * Why the store refuses the git URL a user registers, or null when it accepts it. A store
     * with no company refuses nothing, and neither does a user who manages the store. Any other
     * user registers under the prefixes of the companies they belong to, and nowhere else.
     */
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
