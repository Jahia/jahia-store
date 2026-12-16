package org.jahia.modules.forge.security;

import org.apache.jackrabbit.core.fs.FileSystem;
import org.jahia.services.content.JCRNodeWrapper;
import org.jahia.services.sites.JahiaSitesService;

import javax.jcr.RepositoryException;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * The folders of a site that hold what the store trusts: the companies with their rules, the
 * copies and the archives of the git-backed modules, and the validation records. The store
 * writes them in a system session, and {@link AdvisoriesLock} keeps the store developers, whose
 * role writes the whole site, out of them as it keeps them out of the advisories.
 */
public final class StoreFolders {

    private static final String GRANT = "GRANT";
    private static final String DENY = "DENY";

    private StoreFolders() {
    }

    /** The trusted folders of a site, whether the site has them yet or not. */
    public static List<String> paths(String siteKey) {
        String site = JahiaSitesService.SITES_JCR_PATH + FileSystem.SEPARATOR + siteKey + FileSystem.SEPARATOR;
        return Arrays.asList(site + "companies", site + "contents/git-store-data", site + "contents/validations");
    }

    /**
     * Deny the role of the store developers on the folder to each principal that holds it from
     * above, in the workspace of the node. Does not save the session.
     */
    public static JCRNodeWrapper lock(JCRNodeWrapper folder) throws RepositoryException {
        Map<String, List<String[]>> entries = folder.getAclEntries();
        if (entries == null) {
            // getAclEntries() answers null on a repository error: never read that as "no grant".
            throw new RepositoryException("Cannot read the ACL of " + folder.getPath());
        }
        Set<String> granted = new TreeSet<>();
        Set<String> denied = new TreeSet<>();
        for (Map.Entry<String, List<String[]>> entry : entries.entrySet()) {
            for (String[] row : entry.getValue()) {
                if (!AdvisoriesLock.ROLE.equals(row[2])) {
                    continue;
                }
                boolean own = folder.getPath().equals(row[0]);
                if (!own && GRANT.equals(row[1])) {
                    granted.add(entry.getKey());
                } else if (own && DENY.equals(row[1])) {
                    denied.add(entry.getKey());
                }
            }
        }
        granted.removeAll(denied);
        for (String principal : granted) {
            folder.denyRoles(principal, Collections.singleton(AdvisoriesLock.ROLE));
        }
        return folder;
    }
}
