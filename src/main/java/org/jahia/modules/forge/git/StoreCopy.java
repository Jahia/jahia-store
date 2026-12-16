package org.jahia.modules.forge.git;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.apache.commons.codec.binary.Hex;
import org.apache.commons.io.IOUtils;

/**
 * The copy that the store keeps of the store data of a repository: the files a reading of the
 * module used, at one commit of one branch. The store serves a module from its copy, so a page
 * never calls the repository. A copy travels as one archive, which the JCR holds.
 */
public final class StoreCopy implements GitModuleLoader.Source {

    private static final String META_ENTRY = "meta.properties";
    private static final String FILES_PREFIX = "files/";
    private static final String META_URL = "url";
    private static final String META_BRANCH = "branch";
    private static final String META_TIP_DATE = "tipDate";

    private final String url;
    private final String branch;
    private final Instant tipDate;
    private final Map<String, byte[]> files = new TreeMap<>();

    StoreCopy(String url, String branch, Instant tipDate) {
        this.url = url;
        this.branch = branch;
        this.tipDate = tipDate;
    }

    void put(String path, byte[] content) {
        files.put(path, content);
    }

    @Override
    public String getUrl() {
        return url;
    }

    /** The branch the copy was read from. */
    public String getBranch() {
        return branch;
    }

    @Override
    public Instant getTipDate() {
        return tipDate;
    }

    @Override
    public byte[] readFile(String path) {
        return files.get(path);
    }

    /** The names of the files of the copy directly in a folder, sorted. */
    @Override
    public List<String> listFiles(String folder) {
        String prefix = folder + "/";
        List<String> names = new ArrayList<>();
        for (String path : files.keySet()) {
            if (path.startsWith(prefix) && path.indexOf('/', prefix.length()) < 0) {
                names.add(path.substring(prefix.length()));
            }
        }
        return names;
    }

    /** The copy as one archive, the same bytes for the same content. */
    public byte[] toBytes() throws IOException {
        Properties meta = new Properties();
        meta.setProperty(META_URL, url);
        meta.setProperty(META_BRANCH, branch);
        meta.setProperty(META_TIP_DATE, Long.toString(tipDate.getEpochSecond()));
        ByteArrayOutputStream metaBytes = new ByteArrayOutputStream();
        // No comment and no date line, so the same copy gives the same bytes.
        for (String key : new String[]{META_BRANCH, META_TIP_DATE, META_URL}) {
            metaBytes.write((key + "=" + escape(meta.getProperty(key)) + "\n").getBytes(StandardCharsets.ISO_8859_1));
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            write(zip, META_ENTRY, metaBytes.toByteArray());
            for (Map.Entry<String, byte[]> file : files.entrySet()) {
                write(zip, FILES_PREFIX + file.getKey(), file.getValue());
            }
        }
        return out.toByteArray();
    }

    private static String escape(String value) {
        StringBuilder sb = new StringBuilder();
        for (char c : value.toCharArray()) {
            sb.append(c < 0x20 || c > 0x7e || c == '\\' ? String.format("\\u%04x", (int) c) : String.valueOf(c));
        }
        return sb.toString();
    }

    private static void write(ZipOutputStream zip, String name, byte[] content) throws IOException {
        ZipEntry entry = new ZipEntry(name);
        entry.setTime(0);
        zip.putNextEntry(entry);
        zip.write(content);
        zip.closeEntry();
    }

    /** Read a copy back from its archive. */
    public static StoreCopy fromBytes(byte[] bytes) throws IOException {
        Properties meta = new Properties();
        Map<String, byte[]> files = new TreeMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                byte[] content = IOUtils.toByteArray(zip);
                if (META_ENTRY.equals(entry.getName())) {
                    meta.load(new ByteArrayInputStream(content));
                } else if (entry.getName().startsWith(FILES_PREFIX)) {
                    files.put(entry.getName().substring(FILES_PREFIX.length()), content);
                }
            }
        }
        if (meta.getProperty(META_URL) == null || meta.getProperty(META_BRANCH) == null || meta.getProperty(META_TIP_DATE) == null) {
            throw new IOException("Not a copy of the store data of a repository");
        }
        final long tipDate;
        try {
            tipDate = Long.parseLong(meta.getProperty(META_TIP_DATE).trim());
        } catch (NumberFormatException e) {
            throw new IOException("Not a copy of the store data of a repository: its date is not a number", e);
        }
        StoreCopy copy = new StoreCopy(meta.getProperty(META_URL), meta.getProperty(META_BRANCH), Instant.ofEpochSecond(tipDate));
        copy.files.putAll(files);
        return copy;
    }

    /** A digest of the copy: another value means another content. */
    public String revision() throws IOException {
        try {
            return Hex.encodeHexString(MessageDigest.getInstance("SHA-256").digest(toBytes()));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
