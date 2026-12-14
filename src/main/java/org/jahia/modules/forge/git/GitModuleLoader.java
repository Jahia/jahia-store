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

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.apache.commons.codec.binary.Hex;
import org.apache.commons.io.FileUtils;
import org.apache.commons.lang.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Builds a {@link GitModule} from the store branch of a repository, as docs/git-backed-modules.md
 * states: the root {@code store.json}, then the Markdown files it names for the description, the
 * tabs and the release notes, with the files that each one shows.
 */
public final class GitModuleLoader {

    static final String STORE_JSON = StoreManifestParser.FILE_NAME;
    /** The folder of the module under which the files of the description and of the tabs are served. */
    static final String FILES_FOLDER = "files";

    private static final Logger LOGGER = LoggerFactory.getLogger(GitModuleLoader.class);

    private GitModuleLoader() {
    }

    /** Where a reading takes the files of the store data from: the repository, or the copy of the store. */
    interface Source {
        String getUrl();

        /** The date of the commit the files are read at. */
        Instant getTipDate() throws IOException;

        /** The content of a file, or null when the source holds no such file. */
        byte[] readFile(String path) throws IOException;

        /** The names of the files directly in a folder, sorted. */
        List<String> listFiles(String folder) throws IOException;
    }

    /** A module read from its repository, with the copy of the files the reading used. */
    public static final class Fetched {
        private final GitModule module;
        private final StoreCopy copy;

        private Fetched(GitModule module, StoreCopy copy) {
            this.module = module;
            this.copy = copy;
        }

        public GitModule getModule() {
            return module;
        }

        public StoreCopy getCopy() {
            return copy;
        }
    }

    /**
     * Fetch the store branch of a repository and read the module from it. The clone lives in a
     * folder of its own under the working directory, removed before the method returns: the copy
     * the caller keeps is all that stays.
     *
     * @param workDir      the directory a fetch works in
     * @param branch       the store branch, or null for the default branch of the repository
     * @param filesBaseUrl the URL under which the files of the module are served, without a
     *                     trailing slash, or null to leave the relative links of the Markdown as they are
     * @throws IOException            when the remote cannot be read
     * @throws StoreManifestException when the repository fails the contract
     */
    public static Fetched fetch(File workDir, String url, String branch, String filesBaseUrl) throws IOException {
        Files.createDirectories(workDir.toPath());
        File clone = Files.createTempDirectory(workDir.toPath(), "fetch-").toFile();
        try (GitRepositoryReader reader = new GitRepositoryReader(clone, url)) {
            String branchName = StringUtils.isBlank(branch) ? reader.defaultBranch() : branch.trim();
            String ref = reader.fetchBranch(branchName);
            StoreCopy copy = new StoreCopy(url, branchName, reader.commitDate(ref));
            // Every file the reading takes from the repository goes to the copy, so the copy reads the same.
            GitModule module = read(new Source() {
                @Override
                public String getUrl() {
                    return url;
                }

                @Override
                public Instant getTipDate() {
                    return copy.getTipDate();
                }

                @Override
                public byte[] readFile(String path) throws IOException {
                    byte[] content = reader.readFile(ref, path);
                    if (content != null) {
                        copy.put(path, content);
                    }
                    return content;
                }

                @Override
                public List<String> listFiles(String folder) throws IOException {
                    return reader.listFiles(ref, folder);
                }
            }, branchName, filesBaseUrl);
            return new Fetched(module, copy);
        } finally {
            FileUtils.deleteQuietly(clone);
        }
    }

    /**
     * Read the module from the copy that the store keeps of its repository, with no call to the remote.
     *
     * @throws StoreManifestException when the copy fails the contract
     */
    public static GitModule read(StoreCopy copy, String filesBaseUrl) throws IOException {
        return read(copy, copy.getBranch(), filesBaseUrl);
    }

    private static GitModule read(Source reader, String branchName, String filesBaseUrl) throws IOException {
        byte[] content = reader.readFile(STORE_JSON);
        if (content == null) {
            throw new StoreManifestException("The repository holds no " + STORE_JSON + " on the branch " + branchName);
        }
        StoreManifest manifest = StoreManifestParser.parse(new String(content, StandardCharsets.UTF_8));
        Instant tipDate = reader.getTipDate();

        // The descriptions and the tabs show files of the repository, served under one folder.
        List<GitFile> files = new ArrayList<>();
        String filesUrl = filesBaseUrl == null ? null : filesBaseUrl + "/" + FILES_FOLDER + "/";
        String descriptionHtml = manifest.getDescriptionFile() == null ? null
                : renderFile(reader, manifest.getDescriptionFile(), "The description", filesUrl, files);
        Map<String, String> translatedDescriptions = new LinkedHashMap<>();
        for (Map.Entry<String, StoreManifest.Translation> translation : manifest.getTranslations().entrySet()) {
            String file = translation.getValue().getDescriptionFile();
            if (file != null) {
                translatedDescriptions.put(translation.getKey(), renderFile(reader, file,
                        "The description of the language " + translation.getKey(), filesUrl, files));
            }
        }
        List<GitModule.Tab> tabs = new ArrayList<>();
        for (StoreManifest.Tab tab : manifest.getTabs()) {
            String tabName = GitModule.Tab.nameOf(tab.getTitle());
            if (tabs.stream().anyMatch(t -> t.getName().equals(tabName))) {
                throw new StoreManifestException("The tabs " + tab.getTitle() + " and another one share the node name " + tabName);
            }
            tabs.add(new GitModule.Tab(tab.getTitle(), tab.getTranslatedTitles(), tabName,
                    renderFile(reader, tab.getFile(), "The tab " + tab.getTitle(), filesUrl, files)));
        }

        List<StoreManifest.Version> listed = new ArrayList<>(manifest.getVersions());
        listed.sort((a, b) -> VersionNumbers.newestFirst().compare(a.getNumber(), b.getNumber()));
        List<GitModule.Version> versions = new ArrayList<>();
        for (int i = 0; i < listed.size(); i++) {
            // The changelog of a version on GitHub is its changes since the version before it.
            String previousTag = i + 1 < listed.size() ? listed.get(i + 1).getTag() : null;
            versions.add(readVersion(reader, manifest, listed.get(i), previousTag, tipDate, filesBaseUrl));
        }

        GitFile icon = manifest.getIcon() == null ? null : readDeclaredFile(reader, manifest.getIcon(), "icon");
        List<GitFile> screenshots = new ArrayList<>();
        for (String path : manifest.getScreenshots()) {
            GitFile screenshot = readDeclaredFile(reader, path, "screenshot");
            if (screenshot != null) {
                screenshots.add(screenshot);
            }
        }
        return new GitModule(reader.getUrl(), branchName, manifest, descriptionHtml, translatedDescriptions, files, tabs, versions,
                icon, screenshots);
    }

    /**
     * Render a Markdown file that {@code store.json} names, and read the files it shows, each once.
     *
     * @param what     what the file is, for the refusal of a file the repository does not hold
     * @param filesUrl the URL the relative references of the file are served under, or null
     */
    private static String renderFile(Source reader, String path, String what, String filesUrl,
                                     List<GitFile> files) throws IOException {
        byte[] content = reader.readFile(path);
        if (content == null) {
            throw new StoreManifestException(what + " names " + path + ", which the repository does not hold");
        }
        String markdown = new String(content, StandardCharsets.UTF_8);
        String baseDir = path.contains("/") ? StringUtils.substringBeforeLast(path, "/") : "";
        for (String reference : Markdown.relativeReferences(markdown)) {
            if (GitModule.file(files, Markdown.baseName(reference)) != null) {
                continue;
            }
            GitFile file = readDeclaredFile(reader, (baseDir.isEmpty() ? "" : baseDir + "/") + StringUtils.removeStart(reference, "./"),
                    "referenced file");
            if (file != null) {
                files.add(file);
            }
        }
        return Markdown.toHtml(markdown, filesUrl);
    }

    private static GitModule.Version readVersion(Source reader, StoreManifest module,
                                                 StoreManifest.Version version, String previousTag, Instant tipDate,
                                                 String filesBaseUrl) throws IOException {
        String number = version.getNumber();
        String notesHtml = null;
        List<GitFile> files = new ArrayList<>();
        String notesFile = version.getNotesFile();
        byte[] notes = null;
        if (notesFile != null) {
            notes = reader.readFile(notesFile);
            if (notes == null) {
                throw new StoreManifestException("The version " + number + " names " + notesFile + ", which the repository does not hold");
            }
            String markdown = new String(notes, StandardCharsets.UTF_8);
            notesHtml = StringUtils.isBlank(markdown) ? null
                    : Markdown.toHtml(markdown, filesBaseUrl == null ? null : filesBaseUrl + "/" + number + "/");
            // The notes show the files of their own folder, which the store serves beside the version.
            // Notes at the root of the repository have no folder of their own, so they show no file.
            String folder = notesFile.contains("/") ? StringUtils.substringBeforeLast(notesFile, "/") : null;
            if (folder != null) {
                for (String name : reader.listFiles(folder)) {
                    if (!name.toLowerCase().endsWith(".md")) {
                        files.add(new GitFile(name, reader.readFile(folder + "/" + name)));
                    }
                }
            }
        }
        String repositoryUrl = reader.getUrl();
        String tagUrl = version.getTagUrl() != null ? version.getTagUrl() : GitHosting.tagUrl(repositoryUrl, version.getTag());
        String changelogUrl = version.getChangelogUrl() != null ? version.getChangelogUrl()
                : GitHosting.compareUrl(repositoryUrl, previousTag, version.getTag());
        String requiredVersion = StringUtils.defaultIfBlank(version.getRequiredVersion(), module.getRequiredVersion());
        List<String> dependencies = version.getDependencies().isEmpty() ? module.getDependencies() : version.getDependencies();
        return new GitModule.Version(number, version.getArtifactUrl(), version.getSha256(), version.isDisabled(),
                version.getTag(), tagUrl, changelogUrl, notesHtml, requiredVersion, dependencies,
                version.getDate() == null ? tipDate : version.getDate(), files,
                fingerprint(version, requiredVersion, dependencies, notes, files));
    }

    /**
     * A digest of what the repository states for a version: its entry of {@code store.json}, its
     * notes and the files beside them. The switch that disables the version is left out, as are
     * the values the store derives, such as the date of the branch.
     */
    static String fingerprint(StoreManifest.Version version, String requiredVersion, List<String> dependencies, byte[] notes,
                              List<GitFile> files) {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        for (String value : new String[]{version.getNumber(), version.getArtifactUrl(), version.getSha256(), version.getTag(),
                version.getTagUrl(), version.getChangelogUrl(), requiredVersion, String.join(",", dependencies),
                version.getDate() == null ? null : version.getDate().toString()}) {
            update(digest, value == null ? null : value.getBytes(StandardCharsets.UTF_8));
        }
        update(digest, notes);
        for (GitFile file : files) {
            update(digest, file.getName().getBytes(StandardCharsets.UTF_8));
            update(digest, file.getBytes());
        }
        return Hex.encodeHexString(digest.digest());
    }

    /** One field of a fingerprint, with its length, so two fields never read as one. */
    private static void update(MessageDigest digest, byte[] value) {
        digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(value == null ? -1 : value.length).array());
        if (value != null) {
            digest.update(value);
        }
    }

    /** A file that {@code store.json} or a Markdown file names, or null, with a warning, when the repository lacks it. */
    private static GitFile readDeclaredFile(Source reader, String path, String what) throws IOException {
        byte[] bytes = reader.readFile(StringUtils.removeStart(path, "./"));
        if (bytes == null) {
            LOGGER.warn("The repository {} declares the {} {} and does not hold it", reader.getUrl(), what, path);
            return null;
        }
        return new GitFile(Markdown.baseName(path), bytes);
    }
}
