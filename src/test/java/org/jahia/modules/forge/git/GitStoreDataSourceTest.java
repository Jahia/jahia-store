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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.function.BiPredicate;
import javax.jcr.PathNotFoundException;
import javax.jcr.RepositoryException;
import org.apache.commons.io.FileUtils;
import org.eclipse.jgit.api.Git;
import org.jahia.modules.external.ExternalData;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The data source over a real repository, built with JGit in a temporary directory and read
 * through its file URL: no network, and the same code path as an HTTP remote.
 */
class GitStoreDataSourceTest {

    @TempDir
    static Path tmp;

    private static Path work;
    private static String url;
    private static File cacheDir;

    /** Types as the Jahia registry would answer them for the types this test queries. */
    private static final BiPredicate<String, String> TYPES = (type, queried) -> type.equals(queried)
            || ("jmix:forgeElement".equals(queried) && "jnt:forgeModule".equals(type));

    private static final String SHA256 = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";

    private static final String V_1_1_0 = "{\"version\": \"1.1.0\", \"artifact\": \"https://example.com/new/{version}.jar\", \"sha256\": \"" + SHA256
            + "\", \"date\": \"2026-03-04\", \"requiredVersion\": \"8.2.1.0\", \"tag\": \"v1.1.0\","
            + " \"tagUrl\": \"https://example.com/tags/v1.1.0\", \"notes\": \"store/1.1.0/notes.md\"}";
    private static final String V_1_0_0 = "{\"version\": \"1.0.0\", \"artifact\": \"https://example.com/old/1.0.0.jar\","
            + " \"date\": \"2025-01-02\", \"notes\": \"store/1.0.0/notes.md\"}";
    private static final String V_0_9_0 = "{\"version\": \"0.9.0\", \"artifact\": \"https://example.com/old/0.9.0.jar\","
            + " \"date\": \"2024-01-02\", \"disabled\": true}";
    private static final String TABS = "  \"tabs\": [\n"
            + "    {\"title\": \"How to install\", \"file\": \"store/install.md\", \"translations\": {\"fr\": {\"title\": \"Mise en place\"}}},\n"
            + "    {\"title\": \"License\", \"file\": \"store/license.md\"}\n"
            + "  ],\n";

    /** A {@code store.json} with the versions and the tabs given, each already written as JSON. */
    private static String storeJson(String tabs, String... versions) {
        return "{\n"
                + "  \"name\": \"sample\",\n"
                + "  \"groupId\": \"org.example\",\n"
                + "  \"title\": \"Sample Module\",\n"
                + "  \"description\": \"store/description.md\",\n"
                + "  \"icon\": \"store/icon.png\",\n"
                + "  \"screenshots\": [\"store/shot.png\"],\n"
                + "  \"video\": \"https://vimeo.com/76979871\",\n"
                + "  \"license\": \"MIT\",\n"
                + "  \"categories\": [\"Administration\", \"Unknown\"],\n"
                + "  \"tags\": [\"monitoring\", \"health\"],\n"
                + "  \"requiredVersion\": \"8.2.0.0\",\n"
                + "  \"dependencies\": [\"default\"],\n"
                + tabs
                + "  \"translations\": {\"fr\": {\"title\": \"Module exemple\", \"description\": \"store/description.fr.md\"}},\n"
                + "  \"versions\": [" + String.join(",\n    ", versions) + "]\n"
                + "}\n";
    }

    @BeforeAll
    static void repository() throws Exception {
        work = tmp.resolve("work");
        Files.createDirectories(work.resolve("store/1.0.0"));
        Files.createDirectories(work.resolve("store/1.1.0"));
        cacheDir = tmp.resolve("cache").toFile();
        try (Git git = Git.init().setDirectory(work.toFile()).setInitialBranch("main").call()) {
            write(work, "store.json", storeJson(TABS, V_1_1_0, V_1_0_0, V_0_9_0));
            write(work, "store/description.md", "A **sample** module. ![Overview](overview.svg)\n");
            write(work, "store/description.fr.md", "Un module **exemple**.\n");
            Files.write(work.resolve("store/icon.png"), new byte[]{(byte) 0x89, 'P', 'N', 'G'});
            Files.write(work.resolve("store/shot.png"), new byte[]{(byte) 0x89, 'P', 'N', 'G', 1});
            write(work, "store/overview.svg", "<svg xmlns=\"http://www.w3.org/2000/svg\"/>");
            write(work, "store/install.md", "Drop the **jar** in. ![Steps](install.png)\n");
            Files.write(work.resolve("store/install.png"), new byte[]{(byte) 0x89, 'P', 'N', 'G', 3});
            write(work, "store/license.md", "MIT, in full.\n");
            write(work, "store/1.0.0/notes.md", "- first\n");
            write(work, "store/1.1.0/notes.md", "- second ![shot](shot-1.1.0.png)\n");
            Files.write(work.resolve("store/1.1.0/shot-1.1.0.png"), new byte[]{(byte) 0x89, 'P', 'N', 'G', 2});
            commit(git, "store data");
        }
        url = work.toUri().toString();
    }

    /** The copy of a module kept in memory, through its archive as the JCR keeps it. */
    private static final class MemoryStorage implements StoreCopyStorage {
        private byte[] bytes;

        @Override
        public StoreCopy read() throws IOException {
            return bytes == null ? null : StoreCopy.fromBytes(bytes);
        }

        @Override
        public String revision() throws IOException {
            return bytes == null ? null : StoreCopy.fromBytes(bytes).revision();
        }

        @Override
        public void write(StoreCopy copy) throws IOException {
            bytes = copy.toBytes();
        }

        @Override
        public void delete() {
            bytes = null;
        }
    }

    private static void write(Path dir, String name, String content) throws Exception {
        Files.write(dir.resolve(name), content.getBytes(StandardCharsets.UTF_8));
    }

    private static void commit(Git git, String message) throws Exception {
        git.add().addFilepattern(".").call();
        git.commit().setSign(false).setMessage(message).setAuthor("t", "t@example.com").setCommitter("t", "t@example.com").call();
    }

    private static GitStoreDataSource dataSource() throws Exception {
        GitStoreDataSource ds = new GitStoreDataSource(url, cacheDir, new MemoryStorage(), null, new HashSet<>(Arrays.asList("en", "fr")),
                "/sites/store/contents/modules-repository/sample", "/files/live/sites/store/contents/modules-repository/sample", TYPES);
        ds.setCategoryResolver(name -> "Administration".equals(name) ? "uuid-of-administration" : null);
        ds.refresh();
        return ds;
    }

    @Test
    @DisplayName("the root is the module, with its title, groupId, categories and tags")
    void rootIsModule() throws Exception {
        ExternalData root = dataSource().getItemByPath("/");

        assertThat(root.getType()).isEqualTo("jnt:forgeModule");
        assertThat(root.getProperties().get("jcr:title")).containsExactly("Sample Module");
        assertThat(root.getProperties().get("groupId")).containsExactly("org.example");
        assertThat(root.getProperties().get("published")).containsExactly("true");
        assertThat(root.getProperties().get("codeRepository")).containsExactly(url);
        assertThat(root.getProperties().get("j:tagList")).containsExactly("monitoring", "health");
        assertThat(root.getProperties().get("j:defaultCategory")).as("a category the store does not have is left out")
                .containsExactly("uuid-of-administration");
    }

    @Test
    @DisplayName("a language reads its translation, and the fields of the module where it has none")
    void translations() throws Exception {
        GitStoreDataSource ds = dataSource();
        ExternalData root = ds.getItemByPath("/");

        assertThat(root.getI18nProperties()).containsOnlyKeys("en", "fr");
        assertThat(root.getI18nProperties().get("en").get("jcr:title")).containsExactly("Sample Module");
        assertThat(root.getI18nProperties().get("en").get("description")[0]).contains("<strong>sample</strong>")
                .contains("src=\"/files/live/sites/store/contents/modules-repository/sample/files/overview.svg\"");
        assertThat(root.getI18nProperties().get("fr").get("jcr:title")).containsExactly("Module exemple");
        assertThat(root.getI18nProperties().get("fr").get("description")[0]).contains("<strong>exemple</strong>");
        assertThat(root.getI18nProperties().get("en")).as("the License tab takes the place of the license field").doesNotContainKey("license");
        assertThat(ds.getI18nPropertyValues("/", "fr", "jcr:title")).containsExactly("Module exemple");
        assertThat(ds.getI18nPropertyValues("/", "en", "jcr:title")).containsExactly("Sample Module");
        assertThat(ds.getI18nPropertyValues("/tabs/how-to-install", "fr", "jcr:title")).containsExactly("Mise en place");
        assertThat(ds.getI18nPropertyValues("/tabs/license", "fr", "jcr:title")).containsExactly("License");
    }

    @Test
    @DisplayName("the children are the icon folder, the screenshots list, the files, the tabs, the video and every version, newest first")
    void childrenAreVersionsAndFolders() throws Exception {
        List<String> children = dataSource().getChildren("/");

        assertThat(children).containsExactly("icon", "screenshots", "files", "tabs", "video", "1.1.0", "1.0.0", "0.9.0");
    }

    @Test
    @DisplayName("the video is served as a video streaming node with its provider and its identifier")
    void video() throws Exception {
        ExternalData video = dataSource().getItemByPath("/video");

        assertThat(video.getType()).isEqualTo("jnt:videostreaming");
        assertThat(video.getProperties().get("provider")).containsExactly("vimeo");
        assertThat(video.getProperties().get("identifier")).containsExactly("76979871");
    }

    @Test
    @DisplayName("a tab is served under tabs with its title and its content, and the files it shows under files")
    void tabs() throws Exception {
        GitStoreDataSource ds = dataSource();

        assertThat(ds.getChildren("/tabs")).containsExactly("how-to-install", "license");
        ExternalData tab = ds.getItemByPath("/tabs/how-to-install");
        assertThat(tab.getType()).isEqualTo("jnt:forgeTab");
        assertThat(tab.getProperties().get("jcr:title")).containsExactly("How to install");
        assertThat(tab.getProperties().get("content")[0]).contains("<strong>jar</strong>")
                .contains("src=\"/files/live/sites/store/contents/modules-repository/sample/files/install.png\"");
        assertThat(ds.getChildren("/files")).containsExactly("overview.svg", "install.png");
        assertThat(ds.itemExists("/tabs/nope")).isFalse();
    }

    @Test
    @DisplayName("a disabled version is served unpublished, and a file the description shows is served under files")
    void disabledVersionAndDescriptionFiles() throws Exception {
        GitStoreDataSource ds = dataSource();

        assertThat(ds.getItemByPath("/0.9.0").getProperties().get("published")).containsExactly("false");
        assertThat(ds.getItemByPath("/1.0.0").getProperties().get("published")).containsExactly("true");
        assertThat(ds.getChildren("/files")).contains("overview.svg");
        assertThat(ds.getItemByPath("/files/overview.svg/jcr:content").getProperties().get("jcr:mimeType")).containsExactly("application/octet-stream");
    }

    @Test
    @DisplayName("a version reads its entry: the artefact, the checksum, the date, the notes and the fields it inherits")
    void versionReadsItsEntry() throws Exception {
        GitStoreDataSource ds = dataSource();
        ExternalData old = ds.getItemByPath("/1.0.0");
        ExternalData recent = ds.getItemByPath("/1.1.0");

        assertThat(old.getType()).isEqualTo("jnt:forgeModuleVersion");
        assertThat(old.getProperties().get("url")).containsExactly("https://example.com/old/1.0.0.jar");
        assertThat(old.getProperties().get("changeLog")[0]).contains("first");
        assertThat(old.getProperties().get("uploadDate")[0]).startsWith("2025-01-02");
        assertThat(old.getProperties().get("references")).containsExactly("default");
        assertThat(old.getProperties()).doesNotContainKey("sha256");
        assertThat(recent.getProperties().get("url")).containsExactly("https://example.com/new/1.1.0.jar");
        assertThat(recent.getProperties().get("sha256")).containsExactly(SHA256);
        assertThat(recent.getProperties().get("versionNumber")).containsExactly("1.1.0");
        assertThat(recent.getProperties().get("changeLog")[0]).contains("second")
                .contains("src=\"/files/live/sites/store/contents/modules-repository/sample/1.1.0/shot-1.1.0.png\"");
        assertThat(recent.getProperties().get("uploadDate")[0]).startsWith("2026-03-04");
        assertThat(recent.getProperties().get("tag")).containsExactly("v1.1.0");
        assertThat(recent.getProperties().get("tagUrl")).containsExactly("https://example.com/tags/v1.1.0");
        assertThat(recent.getProperties()).as("the host of a file URL is not known").doesNotContainKey("changelogUrl");
        assertThat(old.getProperties()).doesNotContainKey("tag");
        assertThat(ds.getItemByPath("/0.9.0").getProperties()).as("a version without notes has no change log").doesNotContainKey("changeLog");
    }

    @Test
    @DisplayName("the files of the folder of the notes are served beside the version")
    void versionFiles() throws Exception {
        GitStoreDataSource ds = dataSource();

        assertThat(ds.getChildren("/1.1.0")).containsExactly("shot-1.1.0.png");
        assertThat(ds.getChildren("/1.0.0")).isEmpty();
        assertThat(ds.getChildren("/0.9.0")).isEmpty();
        ExternalData file = ds.getItemByPath("/1.1.0/shot-1.1.0.png");
        assertThat(file.getType()).isEqualTo("jnt:file");
        assertThat(ds.getItemByPath("/1.1.0/shot-1.1.0.png/jcr:content").getBinaryProperties().get("jcr:data")[0].getSize()).isEqualTo(5);
    }

    @Test
    @DisplayName("the icon and the screenshots are served as files with their binary content")
    void iconAndScreenshots() throws Exception {
        GitStoreDataSource ds = dataSource();

        assertThat(ds.getChildren("/icon")).containsExactly("icon.png");
        ExternalData file = ds.getItemByPath("/icon/icon.png");
        assertThat(file.getType()).isEqualTo("jnt:file");
        assertThat(file.getMixin()).contains("jmix:image");
        ExternalData content = ds.getItemByPath("/icon/icon.png/jcr:content");
        assertThat(content.getProperties().get("jcr:mimeType")).containsExactly("image/png");
        assertThat(content.getBinaryProperties().get("jcr:data")[0].getSize()).isEqualTo(4);
        assertThat(ds.getChildren("/screenshots")).containsExactly("shot.png");
        assertThat(ds.getItemByPath("/screenshots/shot.png/jcr:content").getBinaryProperties().get("jcr:data")[0].getSize()).isEqualTo(5);
    }

    @Test
    @DisplayName("an unknown path does not exist")
    void unknownPath() throws Exception {
        GitStoreDataSource ds = dataSource();

        assertThat(ds.itemExists("/9.9.9")).isFalse();
        assertThatThrownBy(() -> ds.getItemByPath("/nope")).isInstanceOf(PathNotFoundException.class);
    }

    @Test
    @DisplayName("two branches of one repository are read and kept apart")
    void branches() throws Exception {
        Path repo = tmp.resolve("branches");
        Files.createDirectories(repo.resolve("store"));
        String version = "{\"version\": \"1.0.0\", \"artifact\": \"https://example.com/1.0.0.jar\"}";
        String other = "{\"version\": \"2.0.0\", \"artifact\": \"https://example.com/2.0.0.jar\"}";
        File cache = tmp.resolve("cache3").toFile();
        try (Git git = Git.init().setDirectory(repo.toFile()).setInitialBranch("main").call()) {
            write(repo, "store.json", storeJson("", version));
            write(repo, "store/description.md", "A sample.\n");
            write(repo, "store/description.fr.md", "Un exemple.\n");
            commit(git, "main");
            git.checkout().setCreateBranch(true).setName("store-data").call();
            write(repo, "store.json", storeJson("", other));
            commit(git, "store-data");
            String repoUrl = repo.toUri().toString();

            MemoryStorage defaultCopy = new MemoryStorage();
            MemoryStorage branchCopy = new MemoryStorage();
            GitStoreDataSource onDefault = new GitStoreDataSource(repoUrl, cache, defaultCopy, null,
                    Collections.singleton("en"), "/x", null, TYPES);
            GitStoreDataSource onBranch = new GitStoreDataSource(repoUrl, cache, branchCopy, "store-data",
                    Collections.singleton("en"), "/y", null, TYPES);
            onDefault.refresh();
            onBranch.refresh();
            assertThat(onDefault.getChildren("/")).contains("1.0.0").doesNotContain("2.0.0");
            assertThat(onBranch.getChildren("/")).contains("2.0.0").doesNotContain("1.0.0");

            assertThat(cache.list()).as("a fetch leaves nothing on the disk").isEmpty();

            // Each one finds its own copy again after a restart.
            assertThat(new GitStoreDataSource(repoUrl, cache, defaultCopy, null, Collections.singleton("en"), "/x", null, TYPES)
                    .getChildren("/")).contains("1.0.0").doesNotContain("2.0.0");
            assertThat(new GitStoreDataSource(repoUrl, cache, branchCopy, "store-data", Collections.singleton("en"), "/y", null,
                    TYPES).getChildren("/")).contains("2.0.0").doesNotContain("1.0.0");
        }
    }

    @Test
    @DisplayName("a reading is kept until a refresh, and a refresh that fails keeps it")
    void refresh() throws Exception {
        Path repo = tmp.resolve("refresh");
        Files.createDirectories(repo.resolve("store"));
        String oldVersion = "{\"version\": \"1.0.0\", \"artifact\": \"https://example.com/1.0.0.jar\"}";
        String newVersion = "{\"version\": \"1.1.0\", \"artifact\": \"https://example.com/1.1.0.jar\"}";
        try (Git git = Git.init().setDirectory(repo.toFile()).setInitialBranch("main").call()) {
            write(repo, "store.json", storeJson("", oldVersion));
            write(repo, "store/description.md", "A sample.\n");
            write(repo, "store/description.fr.md", "Un exemple.\n");
            commit(git, "1.0.0");
            MemoryStorage copy = new MemoryStorage();
            GitStoreDataSource ds = new GitStoreDataSource(repo.toUri().toString(), tmp.resolve("cache2").toFile(), copy,
                    null, Collections.singleton("en"), "/x", null, TYPES);
            assertThatThrownBy(() -> ds.getChildren("/")).as("a read never calls the repository")
                    .isInstanceOf(RepositoryException.class).hasMessageContaining("keeps no copy");
            ds.refresh();
            assertThat(ds.getChildren("/")).containsExactly("icon", "screenshots", "files", "tabs", "video", "1.0.0");

            write(repo, "store.json", storeJson("", newVersion, oldVersion));
            commit(git, "1.1.0");
            assertThat(ds.getChildren("/")).as("nothing refreshes on its own")
                    .containsExactly("icon", "screenshots", "files", "tabs", "video", "1.0.0");
            ds.refresh();
            assertThat(ds.getChildren("/")).containsExactly("icon", "screenshots", "files", "tabs", "video", "1.1.0", "1.0.0");

            // A version that the repository changes gets another fingerprint; one it leaves alone keeps its own.
            String untouched = ds.getItemByPath("/1.1.0").getProperties().get("fingerprint")[0];
            String before = ds.getItemByPath("/1.0.0").getProperties().get("fingerprint")[0];
            write(repo, "store.json", storeJson("", newVersion, oldVersion.replace("example.com/1.0.0", "example.com/other/1.0.0")));
            commit(git, "another artefact for 1.0.0");
            ds.refresh();
            assertThat(ds.getItemByPath("/1.0.0").getProperties().get("fingerprint")[0]).isNotEqualTo(before);
            assertThat(ds.getItemByPath("/1.1.0").getProperties().get("fingerprint")[0]).isEqualTo(untouched);

            write(repo, "store.json", "not an object\n");
            commit(git, "broken");
            assertThatThrownBy(ds::refresh).isInstanceOf(StoreManifestException.class).hasMessageContaining("JSON object");
            assertThat(ds.getChildren("/")).as("the previous reading stays")
                    .containsExactly("icon", "screenshots", "files", "tabs", "video", "1.1.0", "1.0.0");

            // A store that restarts serves its own copy, the last one that passed, with no repository to call.
            String repoUrl = repo.toUri().toString();
            FileUtils.deleteDirectory(repo.toFile());
            GitStoreDataSource restarted = new GitStoreDataSource(
                    repoUrl, tmp.resolve("cache2").toFile(), copy,
                    null, Collections.singleton("en"), "/x", null, TYPES);
            assertThat(restarted.getChildren("/")).containsExactly("icon", "screenshots", "files", "tabs", "video", "1.1.0", "1.0.0");
        }
    }

    @Test
    @DisplayName("a repository without store.json, or that names a Markdown file it does not hold, is refused with the reason")
    void refusals() throws Exception {
        Path empty = tmp.resolve("empty");
        Files.createDirectories(empty);
        try (Git git = Git.init().setDirectory(empty.toFile()).setInitialBranch("main").call()) {
            write(empty, "README.md", "nothing");
            commit(git, "init");
        }
        assertThatThrownBy(source(empty)::refresh).hasMessageContaining("store.json");

        Path noNotes = tmp.resolve("nonotes");
        Files.createDirectories(noNotes.resolve("store"));
        try (Git git = Git.init().setDirectory(noNotes.toFile()).setInitialBranch("main").call()) {
            write(noNotes, "store.json", storeJson("", V_1_1_0));
            write(noNotes, "store/description.md", "A sample.\n");
            write(noNotes, "store/description.fr.md", "Un exemple.\n");
            commit(git, "init");
        }
        assertThatThrownBy(source(noNotes)::refresh).hasMessageContaining("1.1.0").hasMessageContaining("store/1.1.0/notes.md");

        Path noTabFile = tmp.resolve("notab");
        Files.createDirectories(noTabFile.resolve("store"));
        try (Git git = Git.init().setDirectory(noTabFile.toFile()).setInitialBranch("main").call()) {
            write(noTabFile, "store.json", storeJson(TABS, V_0_9_0));
            write(noTabFile, "store/description.md", "A sample.\n");
            write(noTabFile, "store/description.fr.md", "Un exemple.\n");
            commit(git, "init");
        }
        assertThatThrownBy(source(noTabFile)::refresh).hasMessageContaining("How to install").hasMessageContaining("store/install.md");

        Path noDescription = tmp.resolve("nodescription");
        Files.createDirectories(noDescription);
        try (Git git = Git.init().setDirectory(noDescription.toFile()).setInitialBranch("main").call()) {
            write(noDescription, "store.json", storeJson("", V_0_9_0));
            commit(git, "init");
        }
        assertThatThrownBy(source(noDescription)::refresh).hasMessageContaining("description").hasMessageContaining("store/description.md");
    }

    private static GitStoreDataSource source(Path repository) throws Exception {
        return new GitStoreDataSource(repository.toUri().toString(), cacheDir, new MemoryStorage(), null,
                Collections.singleton("en"), "/x", null, TYPES);
    }
}
