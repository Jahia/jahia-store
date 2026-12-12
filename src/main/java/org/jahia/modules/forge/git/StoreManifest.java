/*
 * ==========================================================================================
 * =                            JAHIA'S ENTERPRISE DISTRIBUTION                             =
 * ==========================================================================================
 *
 *                                  http://www.jahia.com
 *
 * JAHIA'S ENTERPRISE DISTRIBUTIONS LICENSING - IMPORTANT INFORMATION
 * ==========================================================================================
 *
 *     Copyright (C) 2002-2026 Jahia Solutions Group. All rights reserved.
 *
 *     This file is part of a Jahia's Enterprise Distribution.
 *
 *     Jahia's Enterprise Distributions must be used in accordance with the terms
 *     contained in the Jahia Solutions Group Terms & Conditions as well as
 *     the Jahia Sustainable Enterprise License (JSEL).
 *
 *     For questions regarding licensing, production usage...
 *     please contact our team at sales@jahia.com or go to http://www.jahia.com/license.
 *
 * ==========================================================================================
 */
package org.jahia.modules.forge.git;

import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * The content of a {@code store.json}, as docs/git-backed-modules.md states it: the fields of the
 * module, its versions, its tabs and its translations. It names the Markdown files that hold the
 * prose and never holds prose itself. Immutable; built by {@link StoreManifestParser}.
 */
public final class StoreManifest {

    /** One entry of {@code versions}. */
    public static final class Version {
        private final String number;
        private final String artifactUrl;
        private final String sha256;
        private final boolean disabled;
        private final Instant date;
        private final String tag;
        private final String tagUrl;
        private final String changelogUrl;
        private final String requiredVersion;
        private final List<String> dependencies;
        private final String notesFile;

        Version(String number, String artifactUrl, String sha256, boolean disabled, Instant date, String tag, String tagUrl,
                String changelogUrl, String requiredVersion, List<String> dependencies, String notesFile) {
            this.number = number;
            this.artifactUrl = artifactUrl;
            this.sha256 = sha256;
            this.disabled = disabled;
            this.date = date;
            this.tag = tag;
            this.tagUrl = tagUrl;
            this.changelogUrl = changelogUrl;
            this.requiredVersion = requiredVersion;
            this.dependencies = dependencies == null ? Collections.emptyList() : Collections.unmodifiableList(dependencies);
            this.notesFile = notesFile;
        }

        public String getNumber() {
            return number;
        }

        /** The artefact URL, absolute, with the version placeholder replaced. */
        public String getArtifactUrl() {
            return artifactUrl;
        }

        /** The SHA-256 of the artefact, in lowercase hexadecimal, or null when the version states none. */
        public String getSha256() {
            return sha256;
        }

        /** True when the version is disabled: the store shows it to the editors of the module only. */
        public boolean isDisabled() {
            return disabled;
        }

        /** The release date, or null when the version states none. */
        public Instant getDate() {
            return date;
        }

        /** The git tag of the version, or null. */
        public String getTag() {
            return tag;
        }

        /** The page of the tag, or null when the version names none. */
        public String getTagUrl() {
            return tagUrl;
        }

        /** The page of the changelog of the version, or null when the version names none. */
        public String getChangelogUrl() {
            return changelogUrl;
        }

        /** The lowest Jahia version, or null when the version states none. */
        public String getRequiredVersion() {
            return requiredVersion;
        }

        /** The dependencies, empty when the version states none. */
        public List<String> getDependencies() {
            return dependencies;
        }

        /** The Markdown file of the release notes, relative to the root of the repository, or null. */
        public String getNotesFile() {
            return notesFile;
        }
    }

    /** One entry of {@code tabs}: the title of the tab, the Markdown file of its content and its translated titles. */
    public static final class Tab {
        private final String title;
        private final String file;
        private final Map<String, String> translatedTitles;

        Tab(String title, String file, Map<String, String> translatedTitles) {
            this.title = title;
            this.file = file;
            this.translatedTitles = translatedTitles == null ? Collections.emptyMap() : Collections.unmodifiableMap(translatedTitles);
        }

        public String getTitle() {
            return title;
        }

        /** The Markdown file, relative to the root of the repository. */
        public String getFile() {
            return file;
        }

        /** The title of the tab by language, for the languages that translate it. */
        public Map<String, String> getTranslatedTitles() {
            return translatedTitles;
        }
    }

    /** One entry of {@code translations}: what a language says in place of the fields of the module. */
    public static final class Translation {
        private final String title;
        private final String descriptionFile;
        private final String license;

        Translation(String title, String descriptionFile, String license) {
            this.title = title;
            this.descriptionFile = descriptionFile;
            this.license = license;
        }

        /** The title in the language, or null to keep the title of the module. */
        public String getTitle() {
            return title;
        }

        /** The Markdown file of the description in the language, or null to keep the one of the module. */
        public String getDescriptionFile() {
            return descriptionFile;
        }

        /** The license in the language, or null to keep the one of the module. */
        public String getLicense() {
            return license;
        }
    }

    /** The video of the module: the host that streams it and its identifier there. */
    public static final class Video {
        private final String provider;
        private final String identifier;

        Video(String provider, String identifier) {
            this.provider = provider;
            this.identifier = identifier;
        }

        /** {@code youtube} or {@code vimeo}. */
        public String getProvider() {
            return provider;
        }

        public String getIdentifier() {
            return identifier;
        }
    }

    private final String name;
    private final String groupId;
    private final String title;
    private final String descriptionFile;
    private final String license;
    private final String icon;
    private final List<String> screenshots;
    private final Video video;
    private final String author;
    private final String authorUrl;
    private final String authorEmail;
    private final List<String> categories;
    private final List<String> tags;
    private final String requiredVersion;
    private final List<String> dependencies;
    private final List<Version> versions;
    private final List<Tab> tabs;
    private final Map<String, Translation> translations;

    @SuppressWarnings("java:S107")
    StoreManifest(String name, String groupId, String title, String descriptionFile, String license, String icon,
                  List<String> screenshots, Video video, String author, String authorUrl, String authorEmail,
                  List<String> categories, List<String> tags, String requiredVersion, List<String> dependencies,
                  List<Version> versions, List<Tab> tabs, Map<String, Translation> translations) {
        this.name = name;
        this.groupId = groupId;
        this.title = title;
        this.descriptionFile = descriptionFile;
        this.license = license;
        this.icon = icon;
        this.screenshots = unmodifiable(screenshots);
        this.video = video;
        this.author = author;
        this.authorUrl = authorUrl;
        this.authorEmail = authorEmail;
        this.categories = unmodifiable(categories);
        this.tags = unmodifiable(tags);
        this.requiredVersion = requiredVersion;
        this.dependencies = unmodifiable(dependencies);
        this.versions = unmodifiable(versions);
        this.tabs = unmodifiable(tabs);
        this.translations = translations == null ? Collections.emptyMap() : Collections.unmodifiableMap(translations);
    }

    private static <T> List<T> unmodifiable(List<T> list) {
        return list == null ? Collections.emptyList() : Collections.unmodifiableList(list);
    }

    public String getName() {
        return name;
    }

    public String getGroupId() {
        return groupId;
    }

    public String getTitle() {
        return title;
    }

    /** The Markdown file of the description, relative to the root of the repository, or null. */
    public String getDescriptionFile() {
        return descriptionFile;
    }

    public String getLicense() {
        return license;
    }

    /** The path of the icon inside the repository, or null. */
    public String getIcon() {
        return icon;
    }

    /** The paths of the screenshots inside the repository. */
    public List<String> getScreenshots() {
        return screenshots;
    }

    /** The video of the module, or null. */
    public Video getVideo() {
        return video;
    }

    public String getAuthor() {
        return author;
    }

    public String getAuthorUrl() {
        return authorUrl;
    }

    public String getAuthorEmail() {
        return authorEmail;
    }

    /** The categories of the module, as the store names them. */
    public List<String> getCategories() {
        return categories;
    }

    public List<String> getTags() {
        return tags;
    }

    /** The lowest Jahia version, for a version that states none; or null. */
    public String getRequiredVersion() {
        return requiredVersion;
    }

    /** The dependencies, for a version that states none. */
    public List<String> getDependencies() {
        return dependencies;
    }

    /** The versions, in the order of the file. */
    public List<Version> getVersions() {
        return versions;
    }

    /** The tabs, in the order of the file. */
    public List<Tab> getTabs() {
        return tabs;
    }

    /** The translations by language. */
    public Map<String, Translation> getTranslations() {
        return translations;
    }
}
