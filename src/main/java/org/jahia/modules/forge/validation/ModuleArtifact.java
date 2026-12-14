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
package org.jahia.modules.forge.validation;

/** The version of a module a check validates: its coordinates, where its archive is and the SHA-256 it states. */
public final class ModuleArtifact {

    private final String siteKey;
    private final String moduleName;
    private final String version;
    private final String groupId;
    private final String artifactUrl;
    private final String sourceUrl;
    private final String sha256;
    private final String fingerprint;

    /** A version that states no SHA-256 of its archive. */
    public ModuleArtifact(String siteKey, String moduleName, String version, String groupId, String artifactUrl, String sourceUrl) {
        this(siteKey, moduleName, version, groupId, artifactUrl, sourceUrl, null);
    }

    /**
     * @param artifactUrl where the archive of the version is: an absolute URL, or a path of the
     *                    store such as its Maven proxy
     * @param sourceUrl   the repository of the module, or null
     * @param sha256      the SHA-256 the version states for its archive, in hexadecimal, or null
     */
    public ModuleArtifact(String siteKey, String moduleName, String version, String groupId, String artifactUrl, String sourceUrl,
                          String sha256) {
        this(siteKey, moduleName, version, groupId, artifactUrl, sourceUrl, sha256, null);
    }

    /**
     * @param fingerprint a digest of what the version states, or null: a validation holds for the
     *                    fingerprint it was made with, and for no other
     */
    @SuppressWarnings("java:S107")
    public ModuleArtifact(String siteKey, String moduleName, String version, String groupId, String artifactUrl, String sourceUrl,
                          String sha256, String fingerprint) {
        this.fingerprint = fingerprint == null || fingerprint.trim().isEmpty() ? null : fingerprint.trim();
        this.siteKey = siteKey;
        this.moduleName = moduleName;
        this.version = version;
        this.groupId = groupId;
        this.artifactUrl = artifactUrl;
        this.sourceUrl = sourceUrl;
        this.sha256 = sha256 == null || sha256.trim().isEmpty() ? null : sha256.trim().toLowerCase();
    }

    public String getSiteKey() {
        return siteKey;
    }

    public String getModuleName() {
        return moduleName;
    }

    public String getVersion() {
        return version;
    }

    public String getGroupId() {
        return groupId;
    }

    public String getArtifactUrl() {
        return artifactUrl;
    }

    public String getSourceUrl() {
        return sourceUrl;
    }

    /** The SHA-256 the version states for its archive, in lowercase hexadecimal, or null. */
    public String getSha256() {
        return sha256;
    }

    /** A digest of what the version states, or null when it states none. */
    public String getFingerprint() {
        return fingerprint;
    }

    /** True when the archive is on another host than the store, which serves it through its proxy. */
    public boolean isExternal() {
        return isRemoteUrl(artifactUrl);
    }

    /** True for an http or https URL, whatever the case of its scheme, which a URL does not carry. */
    public static boolean isRemoteUrl(String url) {
        return url != null && (url.regionMatches(true, 0, "https://", 0, 8) || url.regionMatches(true, 0, "http://", 0, 7));
    }
}
