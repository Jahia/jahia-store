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
 * What the store knows of a git-backed module at one point in time: the manifest, the description
 * rendered with the files it shows, the versions with their files, the icon and the screenshots.
 * Immutable, so a read never sees a half refresh.
 */
public final class GitModule {

    /** One version: its entry of {@code store.json}, its release notes rendered, and the files beside its notes. */
    public static final class Version {
        private final String number;
        private final String artifactUrl;
        private final String sha256;
        private final boolean disabled;
        private final String tag;
        private final String tagUrl;
        private final String changelogUrl;
        private final String notesHtml;
        private final String requiredVersion;
        private final List<String> dependencies;
        private final Instant date;
        private final List<GitFile> files;
        private final String fingerprint;

        @SuppressWarnings("java:S107")
        Version(String number, String artifactUrl, String sha256, boolean disabled, String tag, String tagUrl, String changelogUrl,
                String notesHtml, String requiredVersion, List<String> dependencies, Instant date, List<GitFile> files,
                String fingerprint) {
            this.fingerprint = fingerprint;
            this.number = number;
            this.artifactUrl = artifactUrl;
            this.sha256 = sha256;
            this.disabled = disabled;
            this.tag = tag;
            this.tagUrl = tagUrl;
            this.changelogUrl = changelogUrl;
            this.notesHtml = notesHtml;
            this.requiredVersion = requiredVersion;
            this.dependencies = dependencies == null ? Collections.emptyList() : Collections.unmodifiableList(dependencies);
            this.date = date;
            this.files = files == null ? Collections.emptyList() : Collections.unmodifiableList(files);
        }

        public String getNumber() {
            return number;
        }

        public String getArtifactUrl() {
            return artifactUrl;
        }

        /** The SHA-256 the repository states for the artefact, in lowercase hexadecimal, or null. */
        public String getSha256() {
            return sha256;
        }

        /** A digest of what the repository states for the version: another value means the version changed. */
        public String getFingerprint() {
            return fingerprint;
        }

        /** True when the repository disables the version: served unpublished, for the editors of the module only. */
        public boolean isDisabled() {
            return disabled;
        }

        /** The git tag of the version, or null. */
        public String getTag() {
            return tag;
        }

        /** The page of the tag on the git host, or null. */
        public String getTagUrl() {
            return tagUrl;
        }

        /** The page of the changelog of the version on the git host, or null. */
        public String getChangelogUrl() {
            return changelogUrl;
        }

        /** The release notes as HTML, or null when the version has none. */
        public String getNotesHtml() {
            return notesHtml;
        }

        public String getRequiredVersion() {
            return requiredVersion;
        }

        public List<String> getDependencies() {
            return dependencies;
        }

        public Instant getDate() {
            return date;
        }

        /** The files of the folder of the release notes, served beside the version, other than its Markdown files. */
        public List<GitFile> getFiles() {
            return files;
        }

        public GitFile file(String name) {
            return GitModule.file(files, name);
        }
    }

    /** One tab of the page of the module: its title, its node name and its content rendered. */
    public static final class Tab {
        private final String title;
        private final Map<String, String> translatedTitles;
        private final String name;
        private final String contentHtml;

        Tab(String title, Map<String, String> translatedTitles, String name, String contentHtml) {
            this.title = title;
            this.translatedTitles = translatedTitles;
            this.name = name;
            this.contentHtml = contentHtml;
        }

        public String getTitle() {
            return title;
        }

        /** The title in a language, which is the title of the tab when the language does not translate it. */
        public String getTitle(String language) {
            return translatedTitles.getOrDefault(language, title);
        }

        /** The node name of the tab: the title in lowercase with every run of other characters as one dash. */
        public String getName() {
            return name;
        }

        public String getContentHtml() {
            return contentHtml;
        }

        static String nameOf(String title) {
            String name = title.toLowerCase().replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
            return name.isEmpty() ? "tab" : name;
        }
    }

    private final String repositoryUrl;
    private final String branch;
    private final StoreManifest manifest;
    private final String descriptionHtml;
    private final Map<String, String> translatedDescriptionsHtml;
    private final List<GitFile> files;
    private final List<Tab> tabs;
    private final List<Version> versions;
    private final GitFile icon;
    private final List<GitFile> screenshots;
    private final Instant readAt;

    @SuppressWarnings("java:S107")
    GitModule(String repositoryUrl, String branch, StoreManifest manifest, String descriptionHtml,
              Map<String, String> translatedDescriptionsHtml, List<GitFile> files,
              List<Tab> tabs, List<Version> versions, GitFile icon, List<GitFile> screenshots) {
        this.repositoryUrl = repositoryUrl;
        this.branch = branch;
        this.manifest = manifest;
        this.descriptionHtml = descriptionHtml;
        this.translatedDescriptionsHtml = translatedDescriptionsHtml == null ? Collections.emptyMap()
                : Collections.unmodifiableMap(translatedDescriptionsHtml);
        this.files = files == null ? Collections.emptyList() : Collections.unmodifiableList(files);
        this.tabs = tabs == null ? Collections.emptyList() : Collections.unmodifiableList(tabs);
        this.versions = Collections.unmodifiableList(versions);
        this.icon = icon;
        this.screenshots = screenshots == null ? Collections.emptyList() : Collections.unmodifiableList(screenshots);
        this.readAt = Instant.now();
    }

    static GitFile file(List<GitFile> files, String name) {
        for (GitFile file : files) {
            if (file.getName().equals(name)) {
                return file;
            }
        }
        return null;
    }

    public String getRepositoryUrl() {
        return repositoryUrl;
    }

    /** The store branch the module was read from. */
    public String getBranch() {
        return branch;
    }

    public StoreManifest getManifest() {
        return manifest;
    }

    /** The description rendered to HTML, its relative images and links pointing at {@link #getFiles()}; null when the module has none. */
    public String getDescriptionHtml() {
        return descriptionHtml;
    }

    /** The description in a language, which is the description of the module when the language does not translate it. */
    public String getDescriptionHtml(String language) {
        return translatedDescriptionsHtml.getOrDefault(language, descriptionHtml);
    }

    /** The title in a language, which is the title of the module when the language does not translate it. */
    public String getTitle(String language) {
        StoreManifest.Translation translation = manifest.getTranslations().get(language);
        return translation == null || translation.getTitle() == null ? manifest.getTitle() : translation.getTitle();
    }

    /** The license in a language, which is the license of the module when the language does not translate it. */
    public String getLicense(String language) {
        StoreManifest.Translation translation = manifest.getTranslations().get(language);
        return translation == null || translation.getLicense() == null ? manifest.getLicense() : translation.getLicense();
    }

    /** The files the descriptions and the tabs show, served under the {@code files} folder of the module. */
    public List<GitFile> getFiles() {
        return files;
    }

    /** The tabs, in the order of {@code store.json}. */
    public List<Tab> getTabs() {
        return tabs;
    }

    public Tab tab(String name) {
        for (Tab tab : tabs) {
            if (tab.getName().equals(name)) {
                return tab;
            }
        }
        return null;
    }

    /** True when a tab carries the title, whatever its case. */
    public boolean hasTab(String title) {
        for (Tab tab : tabs) {
            if (tab.getTitle().equalsIgnoreCase(title)) {
                return true;
            }
        }
        return false;
    }

    /** Every version of the manifest, the disabled ones included, newest first. */
    public List<Version> getVersions() {
        return versions;
    }

    public Version version(String number) {
        for (Version v : versions) {
            if (v.getNumber().equals(number)) {
                return v;
            }
        }
        return null;
    }

    /** The icon, or null when the repository declares none or lacks the file. */
    public GitFile getIcon() {
        return icon;
    }

    /** The screenshots the repository declares and holds. */
    public List<GitFile> getScreenshots() {
        return screenshots;
    }

    public GitFile screenshot(String name) {
        return file(screenshots, name);
    }

    public Instant getReadAt() {
        return readAt;
    }
}
