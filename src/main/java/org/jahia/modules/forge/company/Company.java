package org.jahia.modules.forge.company;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * A company of a store: the Maven group ids of the git-backed modules its members may register, the Jahia groups
 * whose members belong to it, and the prefixes of the git URLs its members may register.
 */
public final class Company {

    private final String id;
    private final String name;
    private final List<String> groupIds;
    private final List<String> groups;
    private final List<String> gitUrlPrefixes;

    public Company(String id, String name, List<String> groupIds, List<String> groups, List<String> gitUrlPrefixes) {
        this.id = id;
        this.name = name;
        this.groupIds = Collections.unmodifiableList(new ArrayList<>(groupIds));
        this.groups = Collections.unmodifiableList(new ArrayList<>(groups));
        this.gitUrlPrefixes = Collections.unmodifiableList(new ArrayList<>(gitUrlPrefixes));
    }

    /** The name of the node of the company. */
    public String getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public List<String> getGroupIds() {
        return groupIds;
    }

    /** The names of the Jahia groups whose members belong to the company. */
    public List<String> getGroups() {
        return groups;
    }

    public List<String> getGitUrlPrefixes() {
        return gitUrlPrefixes;
    }

    /** True when the company allows the group id: one of its own, or one under it. */
    public boolean allowsGroupId(String groupId) {
        if (groupId == null) {
            return false;
        }
        for (String allowed : groupIds) {
            if (groupId.equals(allowed) || groupId.startsWith(allowed + ".")) {
                return true;
            }
        }
        return false;
    }

    /**
     * True when the git URL is under one of the prefixes of the company. A prefix ends at a path
     * boundary: {@code https://github.com/Jahia} allows {@code https://github.com/Jahia/x} and
     * not {@code https://github.com/JahiaOther/x}.
     */
    public boolean allowsGitUrl(String url) {
        if (url == null) {
            return false;
        }
        String candidate = url.toLowerCase(Locale.ROOT);
        for (String allowed : gitUrlPrefixes) {
            String prefix = allowed.toLowerCase(Locale.ROOT);
            if (candidate.equals(prefix) || candidate.startsWith(prefix.endsWith("/") ? prefix : prefix + "/")) {
                return true;
            }
        }
        return false;
    }
}
