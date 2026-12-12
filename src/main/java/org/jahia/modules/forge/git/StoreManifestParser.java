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
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses a {@code store.json}: the fields of the module, its versions, its tabs and its
 * translations. The rules are the ones of docs/git-backed-modules.md.
 */
public final class StoreManifestParser {

    static final String FILE_NAME = "store.json";
    static final String FIELD_NAME = "name";
    static final String FIELD_GROUP_ID = "groupId";
    static final String FIELD_TITLE = "title";
    static final String FIELD_DESCRIPTION = "description";
    static final String FIELD_LICENSE = "license";
    static final String FIELD_ICON = "icon";
    static final String FIELD_SCREENSHOTS = "screenshots";
    static final String FIELD_VIDEO = "video";
    static final String FIELD_AUTHOR = "author";
    static final String FIELD_AUTHOR_URL = "authorUrl";
    static final String FIELD_AUTHOR_EMAIL = "authorEmail";
    static final String FIELD_CATEGORIES = "categories";
    static final String FIELD_TAGS = "tags";
    static final String FIELD_REQUIRED_VERSION = "requiredVersion";
    static final String FIELD_DEPENDENCIES = "dependencies";
    static final String FIELD_VERSIONS = "versions";
    static final String FIELD_TABS = "tabs";
    static final String FIELD_TRANSLATIONS = "translations";

    static final String FIELD_VERSION = "version";
    static final String FIELD_ARTIFACT = "artifact";
    static final String FIELD_SHA256 = "sha256";
    static final String FIELD_DATE = "date";
    static final String FIELD_DISABLED = "disabled";
    static final String FIELD_TAG = "tag";
    static final String FIELD_TAG_URL = "tagUrl";
    static final String FIELD_CHANGELOG = "changelog";
    static final String FIELD_NOTES = "notes";
    static final String FIELD_FILE = "file";

    /** A placeholder the artefact URL may carry, replaced by the version number. */
    static final String VERSION_PLACEHOLDER = "{version}";

    private static final Pattern SHA256 = Pattern.compile("^[0-9a-fA-F]{64}$");
    /** A language as a site names it: {@code fr}, {@code fr_CH}. */
    private static final Pattern LANGUAGE = Pattern.compile("^[a-z]{2,3}(_[A-Z]{2})?$");
    private static final String VIDEO_ID = "([A-Za-z0-9_-]+)";
    private static final Pattern[] YOUTUBE = {
            Pattern.compile("^https?://(?:www\\.|m\\.)?youtube\\.com/watch\\?(?:.*&)?v=" + VIDEO_ID + "(?:[&#].*)?$"),
            Pattern.compile("^https?://(?:www\\.)?youtube(?:-nocookie)?\\.com/embed/" + VIDEO_ID + "(?:[?#].*)?$"),
            Pattern.compile("^https?://youtu\\.be/" + VIDEO_ID + "(?:[?#].*)?$")};
    private static final Pattern[] VIMEO = {
            Pattern.compile("^https?://(?:www\\.)?vimeo\\.com/([0-9]+)(?:[/?#].*)?$"),
            Pattern.compile("^https?://player\\.vimeo\\.com/video/([0-9]+)(?:[?#].*)?$")};

    private StoreManifestParser() {
    }

    /**
     * @throws StoreManifestException when the file fails the contract; the message names the cause
     */
    public static StoreManifest parse(String content) {
        JsonFields doc = JsonFields.parse(FILE_NAME, content).allow(FIELD_NAME, FIELD_GROUP_ID, FIELD_TITLE, FIELD_DESCRIPTION,
                FIELD_LICENSE, FIELD_ICON, FIELD_SCREENSHOTS, FIELD_VIDEO, FIELD_AUTHOR, FIELD_AUTHOR_URL, FIELD_AUTHOR_EMAIL,
                FIELD_CATEGORIES, FIELD_TAGS, FIELD_REQUIRED_VERSION, FIELD_DEPENDENCIES, FIELD_VERSIONS, FIELD_TABS,
                FIELD_TRANSLATIONS);
        String name = doc.coordinate(FIELD_NAME);
        String groupId = doc.coordinate(FIELD_GROUP_ID);
        String title = doc.mandatory(FIELD_TITLE);

        List<StoreManifest.Version> versions = new ArrayList<>();
        Set<String> seenVersions = new HashSet<>();
        for (JsonFields entry : doc.objects(FIELD_VERSIONS, "version")) {
            versions.add(version(entry, seenVersions));
        }
        List<StoreManifest.Tab> tabs = new ArrayList<>();
        Set<String> seenTabs = new HashSet<>();
        for (JsonFields entry : doc.objects(FIELD_TABS, "tab")) {
            tabs.add(tab(entry, seenTabs));
        }
        Map<String, StoreManifest.Translation> translations = new LinkedHashMap<>();
        for (String language : doc.keys(FIELD_TRANSLATIONS)) {
            checkLanguage(doc.where(), language);
            JsonFields entry = doc.object(FIELD_TRANSLATIONS, language, "translation")
                    .allow(FIELD_TITLE, FIELD_DESCRIPTION, FIELD_LICENSE);
            translations.put(language, new StoreManifest.Translation(entry.optional(FIELD_TITLE),
                    entry.markdownFile(FIELD_DESCRIPTION), entry.optional(FIELD_LICENSE)));
        }

        return new StoreManifest(name, groupId, title, doc.markdownFile(FIELD_DESCRIPTION), doc.optional(FIELD_LICENSE),
                doc.repositoryPath(FIELD_ICON), doc.repositoryPaths(FIELD_SCREENSHOTS), video(doc),
                doc.optional(FIELD_AUTHOR), doc.url(FIELD_AUTHOR_URL), doc.optional(FIELD_AUTHOR_EMAIL),
                doc.stringList(FIELD_CATEGORIES), doc.stringList(FIELD_TAGS),
                doc.optional(FIELD_REQUIRED_VERSION), doc.stringList(FIELD_DEPENDENCIES), versions, tabs, translations);
    }

    private static StoreManifest.Version version(JsonFields entry, Set<String> seen) {
        entry.allow(FIELD_VERSION, FIELD_ARTIFACT, FIELD_SHA256, FIELD_DATE, FIELD_DISABLED, FIELD_TAG, FIELD_TAG_URL,
                FIELD_CHANGELOG, FIELD_REQUIRED_VERSION, FIELD_DEPENDENCIES, FIELD_NOTES);
        String number = entry.mandatory(FIELD_VERSION);
        if (!VersionNumbers.isValid(number)) {
            throw new StoreManifestException(FILE_NAME + " names a version that is not a Maven version: " + number);
        }
        if (!seen.add(number)) {
            throw new StoreManifestException(FILE_NAME + " names the version " + number + " twice");
        }
        JsonFields fields = entry.named(FILE_NAME + " version " + number);
        String artifact = fields.mandatory(FIELD_ARTIFACT).replace(VERSION_PLACEHOLDER, number);
        // The placeholder is not a URL character, so the URL is checked once it is replaced.
        JsonFields.checkUrl(fields.where(), FIELD_ARTIFACT, artifact);
        String sha256 = fields.optional(FIELD_SHA256);
        if (sha256 != null && !SHA256.matcher(sha256).matches()) {
            throw new StoreManifestException(fields.where() + " field '" + FIELD_SHA256 + "' must be 64 hexadecimal digits");
        }
        return new StoreManifest.Version(number, artifact, sha256 == null ? null : sha256.toLowerCase(),
                fields.bool(FIELD_DISABLED, false), date(fields), fields.optional(FIELD_TAG), fields.url(FIELD_TAG_URL),
                fields.url(FIELD_CHANGELOG), fields.optional(FIELD_REQUIRED_VERSION), fields.stringList(FIELD_DEPENDENCIES),
                fields.markdownFile(FIELD_NOTES));
    }

    private static StoreManifest.Tab tab(JsonFields entry, Set<String> seen) {
        entry.allow(FIELD_TITLE, FIELD_FILE, FIELD_TRANSLATIONS);
        String title = entry.mandatory(FIELD_TITLE);
        if (!seen.add(title.toLowerCase())) {
            throw new StoreManifestException(FILE_NAME + " names the tab " + title + " twice");
        }
        JsonFields fields = entry.named(FILE_NAME + " tab " + title);
        String file = fields.markdownFile(FIELD_FILE);
        if (file == null) {
            throw new StoreManifestException(fields.where() + " lacks the mandatory field '" + FIELD_FILE + "'");
        }
        Map<String, String> titles = new LinkedHashMap<>();
        for (String language : fields.keys(FIELD_TRANSLATIONS)) {
            checkLanguage(fields.where(), language);
            titles.put(language, fields.object(FIELD_TRANSLATIONS, language, "translation").allow(FIELD_TITLE).mandatory(FIELD_TITLE));
        }
        return new StoreManifest.Tab(title, file, titles);
    }

    private static void checkLanguage(String where, String language) {
        if (!LANGUAGE.matcher(language).matches()) {
            throw new StoreManifestException(where + " field '" + FIELD_TRANSLATIONS + "' names a language as 'fr' or 'fr_CH', not as: " + language);
        }
    }

    /** A {@code YYYY-MM-DD} date, at midnight UTC, or null when absent. */
    private static Instant date(JsonFields fields) {
        String value = fields.optional(FIELD_DATE);
        if (value == null) {
            return null;
        }
        try {
            return LocalDate.parse(value).atStartOfDay(ZoneOffset.UTC).toInstant();
        } catch (DateTimeParseException e) {
            throw new StoreManifestException(fields.where() + " field '" + FIELD_DATE + "' must be a YYYY-MM-DD date: " + value, e);
        }
    }

    /** The video a YouTube or Vimeo page URL names, or null when the file names none. */
    private static StoreManifest.Video video(JsonFields doc) {
        String url = doc.url(FIELD_VIDEO);
        if (url == null) {
            return null;
        }
        for (Pattern pattern : YOUTUBE) {
            Matcher matcher = pattern.matcher(url);
            if (matcher.matches()) {
                return new StoreManifest.Video("youtube", matcher.group(1));
            }
        }
        for (Pattern pattern : VIMEO) {
            Matcher matcher = pattern.matcher(url);
            if (matcher.matches()) {
                return new StoreManifest.Video("vimeo", matcher.group(1));
            }
        }
        throw new StoreManifestException(doc.where() + " field '" + FIELD_VIDEO + "' must be the page of a YouTube or Vimeo video: " + url);
    }
}
