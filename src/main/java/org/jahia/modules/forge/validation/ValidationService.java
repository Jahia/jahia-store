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

import org.jahia.modules.forge.company.Companies;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.jcr.RepositoryException;
import org.apache.commons.lang.StringUtils;
import org.jahia.api.Constants;
import org.jahia.services.cache.CacheHelper;
import org.jahia.services.content.JCRNodeWrapper;
import org.jahia.services.content.JCRSessionWrapper;
import org.jahia.services.content.JCRTemplate;
import org.jahia.services.sites.JahiaSitesService;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.component.annotations.ReferenceCardinality;
import org.osgi.service.component.annotations.ReferencePolicy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The validation of the versions of the modules (docs/validation.md): runs every registered
 * {@link ModuleValidator} on a version, keeps the record of each check beside the version, takes
 * the answer of a human for a check that waits for one, and says whether a version may reach the
 * public. Every write runs in a system session and is published, and the statuses are cached.
 */
@Component(service = ValidationService.class, immediate = true)
public class ValidationService {

    private static final Logger LOGGER = LoggerFactory.getLogger(ValidationService.class);

    private final List<ModuleValidator> validators = new CopyOnWriteArrayList<>();
    /** The status of each version this instance read or wrote, by {@code site/module/version}. */
    private final Map<String, ValidationStatus> statuses = new ConcurrentHashMap<>();
    /** The SHA-256 each of these versions was validated with, empty for none, by the same key. */
    private final Map<String, String> fingerprints = new ConcurrentHashMap<>();
    /** When this node read each record, to read it again after {@link #CACHE_MILLIS}. */
    private final Map<String, Long> readAt = new ConcurrentHashMap<>();
    static final long CACHE_MILLIS = 30_000L;

    @Reference
    private ValidationSettings settings;

    @Reference(cardinality = ReferenceCardinality.MULTIPLE, policy = ReferencePolicy.DYNAMIC)
    public void addValidator(ModuleValidator validator) {
        validators.add(validator);
        LOGGER.info("Validation check registered: {} ({})", validator.getKey(), validator.getLabel());
    }

    public void removeValidator(ModuleValidator validator) {
        validators.remove(validator);
    }

    /** The registered checks, in the order of their steps. */
    public List<ModuleValidator> getValidators() {
        List<ModuleValidator> sorted = new ArrayList<>(validators);
        sorted.sort((a, b) -> a.getOrder() != b.getOrder() ? Integer.compare(a.getOrder(), b.getOrder()) : a.getKey().compareTo(b.getKey()));
        return sorted;
    }

    public ValidationSettings getSettings() {
        return settings;
    }

    /** How the reason starts when a version is rejected for stating another archive than the one the store checked. */
    static final String ARCHIVE_CHANGED = "The archive of a version cannot change";

    /**
     * Validate a version: a new record with one check per validator, then every validator run,
     * each failure read as a check waiting for review. Returns the record. A version that states
     * another archive than the one the store checked for it is rejected instead.
     */
    public ValidationRecord request(ModuleArtifact artifact, String requestedBy) throws RepositoryException {
        return request(artifact, requestedBy, null);
    }

    /** Why the company of a git-backed module refuses the group id the module states, or null (docs/companies.md). */
    private static String companyRefusal(ModuleArtifact artifact) {
        // The rule is for a git-backed module: an uploaded module has no company yet.
        if (artifact.getGroupId() == null || !artifact.isExternal()) {
            return null;
        }
        try {
            return Companies.groupIdRefusal(artifact.getSiteKey(), artifact.getModuleName(), artifact.getGroupId());
        } catch (RepositoryException | RuntimeException e) {
            // A rule that cannot be read is not a rule that passes.
            LOGGER.warn("The companies of {} could not be read for {} {}", artifact.getSiteKey(), artifact.getModuleName(),
                    artifact.getVersion(), e);
            return "The companies of the store could not be read, so the group id " + artifact.getGroupId()
                    + " was not checked. Refresh the version to validate it again.";
        }
    }

    /**
     * Validate a version that changed and kept its archive: the checks of the archive that passed
     * in the previous record are kept, and the other checks run.
     *
     * @param previous the record whose checks of the archive are kept, or null to run every check
     */
    private ValidationRecord request(ModuleArtifact artifact, String requestedBy, ValidationRecord previous) throws RepositoryException {
        // The archive of a version never changes once the store checked it: the version is rejected.
        ValidationRecord existing = read(artifact.getSiteKey(), artifact.getModuleName(), artifact.getVersion());
        if (changesArchive(existing, artifact)) {
            return invalidate(artifact.getSiteKey(), artifact.getModuleName(), artifact.getVersion(),
                    ARCHIVE_CHANGED + ": the store checked the archive of SHA-256 " + existing.getSha256() + ", and the version now states "
                            + StringUtils.defaultIfBlank(artifact.getSha256(), "none") + ". Release the new archive as a new version.", requestedBy, true);
        }
        List<ModuleValidator> checks = getValidators();
        Map<String, ValidationResult> results = new LinkedHashMap<>();
        for (ModuleValidator validator : checks) {
            ValidationResult result = kept(validator, previous);
            try {
                result = result != null ? result : validator.validate(artifact);
            } catch (RuntimeException e) {
                LOGGER.warn("The check {} failed on {} {}", validator.getKey(), artifact.getModuleName(), artifact.getVersion(), e);
                result = ValidationResult.review(null, "The check failed: " + e.getMessage());
            }
            results.put(validator.getKey(), result);
        }
        ValidationRecord record = writeInBothWorkspaces(session -> {
            JCRNodeWrapper node = ValidationRecords.create(session, artifact, requestedBy, checks);
            for (ModuleValidator validator : checks) {
                ValidationRecords.writeCheck(node, validator.getKey(), validator.getLabel(), results.get(validator.getKey()), validator.getKey());
            }
            return node;
        });
        remember(record);
        flush(artifact.getSiteKey());
        LOGGER.info("Validation of {} {} requested by {}: {}", artifact.getModuleName(), artifact.getVersion(), requestedBy, record.getStatus());
        // Every validation of a version passes here, the one a refresh starts included.
        String refusal = companyRefusal(artifact);
        if (refusal != null) {
            return invalidate(artifact.getSiteKey(), artifact.getModuleName(), artifact.getVersion(), refusal, requestedBy, true);
        }
        return record;
    }

    /** What a caller is told when {@link #requestMissing} left versions out, or null when it left none. */
    public static String notValidatedWarning(List<String> notValidated) {
        return notValidated.isEmpty() ? null
                : "The store could not validate the versions " + String.join(", ", notValidated)
                + ", which stay out of the public: refresh the module to validate them again";
    }

    /**
     * Validate the versions of a module that were never validated, each once, and the ones that
     * changed: a version with another fingerprint than the one it was validated with, which a new
     * SHA-256 of its archive gives too. The new validation replaces the record. With the same
     * SHA-256, the checks of the archive that passed are kept and only the other checks start again.
     */
    public List<String> requestMissing(List<ModuleArtifact> artifacts, String requestedBy) {
        List<String> notValidated = new ArrayList<>();
        for (ModuleArtifact artifact : artifacts) {
            try {
                ValidationRecord record = read(artifact.getSiteKey(), artifact.getModuleName(), artifact.getVersion());
                boolean sameArchive = record != null && artifact.getSha256() != null && artifact.getSha256().equals(record.getSha256());
                // A version rejected for another archive is validated again once it states the checked archive again.
                boolean restored = sameArchive && StringUtils.startsWith(record.getReason(), ARCHIVE_CHANGED);
                if (record == null || restored
                        || !StringUtils.defaultString(record.getFingerprint()).equals(StringUtils.defaultString(artifact.getFingerprint()))) {
                    request(artifact, requestedBy, sameArchive ? record : null);
                }
            } catch (RepositoryException | RuntimeException e) {
                LOGGER.warn("Cannot validate {} {}", artifact.getModuleName(), artifact.getVersion(), e);
                notValidated.add(artifact.getVersion());
            }
        }
        return notValidated;
    }

    /**
     * True when a version states another SHA-256 than the one of the archive the store checked for
     * it: its integrity check passed with the SHA-256 of the record.
     */
    static boolean changesArchive(ValidationRecord record, ModuleArtifact artifact) {
        if (record == null || StringUtils.isBlank(record.getSha256()) || record.getSha256().equals(artifact.getSha256())) {
            return false;
        }
        for (ValidationRecord.Check check : record.getChecks()) {
            if (IntegrityValidator.KEY.equals(check.getKey()) && check.getStatus() == ValidationStatus.APPROVED) {
                return true;
            }
        }
        return false;
    }

    /** The result a check of the archive had in a previous record, when it passed; null to run the check. */
    private static ValidationResult kept(ModuleValidator validator, ValidationRecord previous) {
        if (previous == null || !validator.isAboutArtifact()) {
            return null;
        }
        for (ValidationRecord.Check check : previous.getChecks()) {
            if (check.getKey().equals(validator.getKey()) && check.getStatus() == ValidationStatus.APPROVED) {
                return ValidationResult.of(ValidationStatus.APPROVED, check.getComments());
            }
        }
        return null;
    }

    /**
     * Take the answer of a human for a check: the status and the comments it carries replace the
     * ones of the check, and the status of the version follows.
     *
     * @throws IllegalArgumentException when the version has no record or no such check
     */
    public ValidationRecord answer(String siteKey, String moduleName, String version, String checkKey, ValidationResult result, String by)
            throws RepositoryException {
        ValidationRecord record = writeInBothWorkspaces(session -> {
            String path = ValidationRecords.path(siteKey, moduleName, version);
            if (!session.nodeExists(path)) {
                throw new IllegalArgumentException("The version " + version + " of " + moduleName + " has no validation");
            }
            JCRNodeWrapper node = session.getNode(path);
            if (!node.hasNode(checkKey)) {
                throw new IllegalArgumentException("The version " + version + " of " + moduleName + " has no check " + checkKey);
            }
            ValidationRecords.writeCheck(node, checkKey, null, result, by);
            return node;
        });
        remember(record);
        flush(siteKey);
        LOGGER.info("Check {} of {} {} answered by {}: {}", checkKey, moduleName, version, by, result.getStatus());
        return record;
    }

    /**
     * Reject a version whatever its checks say, with a reason, and withdraw it from the public: a
     * local version is unpublished, a git-backed one stops being served as published.
     */
    public ValidationRecord invalidate(String siteKey, String moduleName, String version, String reason, String by) throws RepositoryException {
        return invalidate(siteKey, moduleName, version, reason, by, false);
    }

    /**
     * @param byRule true when a rule of the store rejects the version, which no answer to a check
     *               lifts; false for the decision of an administrator
     */
    private ValidationRecord invalidate(String siteKey, String moduleName, String version, String reason, String by, boolean byRule)
            throws RepositoryException {
        ValidationRecord record = writeInBothWorkspaces(session -> {
            String path = ValidationRecords.path(siteKey, moduleName, version);
            JCRNodeWrapper node;
            if (session.nodeExists(path)) {
                node = session.getNode(path);
            } else {
                node = ValidationRecords.create(session, new ModuleArtifact(siteKey, moduleName, version, null, null, null), by, getValidators());
            }
            ValidationRecords.writeInvalidation(node, reason, byRule);
            unpublishLocalVersion(session, siteKey, moduleName, version);
            return node;
        });
        remember(record);
        flush(siteKey);
        LOGGER.info("Version {} of {} invalidated by {}: {}", version, moduleName, by, reason);
        return record;
    }

    /** The record of a version, or null when it was never validated. */
    public ValidationRecord read(String siteKey, String moduleName, String version) throws RepositoryException {
        ValidationRecord record = JCRTemplate.getInstance().doExecuteWithSystemSession(session ->
                ValidationRecords.read(session, siteKey, moduleName, version));
        if (record != null) {
            remember(record);
        }
        return record;
    }

    /** Every record of a site, the newest request first. */
    public List<ValidationRecord> list(String siteKey) throws RepositoryException {
        return JCRTemplate.getInstance().doExecuteWithSystemSession(session -> ValidationRecords.list(session, siteKey));
    }

    /** The status of a version, pending when it was never validated. */
    public ValidationStatus status(String siteKey, String moduleName, String version) {
        String key = key(siteKey, moduleName, version);
        ValidationStatus status = statuses.get(key);
        Long read = readAt.get(key);
        // The cache is of this node: another node of a cluster may have written the record since.
        if (status != null && read != null && System.currentTimeMillis() - read < CACHE_MILLIS) {
            return status;
        }
        try {
            ValidationRecord record = read(siteKey, moduleName, version);
            if (record != null) {
                return record.getStatus();
            }
        } catch (RepositoryException | IllegalArgumentException e) {
            // Not cached: the next call reads the record again.
            LOGGER.warn("Cannot read the validation of {} {}, which reads as pending for now", moduleName, version, e);
            return ValidationStatus.PENDING;
        }
        statuses.put(key, ValidationStatus.PENDING);
        fingerprints.put(key, "");
        readAt.put(key, System.currentTimeMillis());
        return ValidationStatus.PENDING;
    }

    /** True when the version may reach the public: approved, or approval not required. */
    public boolean mayPublish(String siteKey, String moduleName, String version) {
        return !settings.isApprovalRequired() || status(siteKey, moduleName, version) == ValidationStatus.APPROVED;
    }

    /**
     * True when the version may reach the public as it is now: approved with this fingerprint, or
     * approval not required. A version validated in one state is not validated in another.
     *
     * @param fingerprint the fingerprint of the version now, or null
     */
    public boolean mayPublish(String siteKey, String moduleName, String version, String fingerprint) {
        if (!settings.isApprovalRequired()) {
            return true;
        }
        return status(siteKey, moduleName, version) == ValidationStatus.APPROVED
                && StringUtils.defaultString(fingerprints.get(key(siteKey, moduleName, version))).equals(StringUtils.defaultString(fingerprint));
    }

    /** Forget every record of a module, in both workspaces: the module left the store. */
    public void forget(String siteKey, String moduleName) throws RepositoryException {
        for (String workspace : new String[]{null, Constants.LIVE_WORKSPACE}) {
            JCRTemplate.getInstance().doExecuteWithSystemSession(null, workspace, session -> {
                ValidationRecords.forget(session, siteKey, moduleName);
                session.save();
                return null;
            });
        }
        String prefix = siteKey + "/" + moduleName + "/";
        statuses.keySet().removeIf(key -> key.startsWith(prefix));
        fingerprints.keySet().removeIf(key -> key.startsWith(prefix));
        readAt.keySet().removeIf(key -> key.startsWith(prefix));
        flush(siteKey);
    }

    /** One write of a record, applied to a workspace; returns the node it wrote. */
    private interface RecordWrite {
        JCRNodeWrapper apply(JCRSessionWrapper session) throws RepositoryException;
    }

    /**
     * Apply a write in the default workspace, then the same write in the live one, each in a
     * system session, so the storefront reads the record beside the version whatever the rights
     * of the user who asked. The records are the store's own: no publication is involved.
     */
    private static ValidationRecord writeInBothWorkspaces(RecordWrite write) throws RepositoryException {
        ValidationRecord record = JCRTemplate.getInstance().doExecuteWithSystemSession(session -> {
            JCRNodeWrapper node = write.apply(session);
            session.save();
            return ValidationRecords.read(node);
        });
        JCRTemplate.getInstance().doExecuteWithSystemSession(null, Constants.LIVE_WORKSPACE, session -> {
            write.apply(session);
            session.save();
            return null;
        });
        return record;
    }

    private void remember(ValidationRecord record) {
        statuses.put(key(record.getSiteKey(), record.getModuleName(), record.getVersion()), record.getStatus());
        fingerprints.put(key(record.getSiteKey(), record.getModuleName(), record.getVersion()), StringUtils.defaultString(record.getFingerprint()));
        readAt.put(key(record.getSiteKey(), record.getModuleName(), record.getVersion()), System.currentTimeMillis());
    }

    private static String key(String siteKey, String moduleName, String version) {
        return siteKey + "/" + moduleName + "/" + version;
    }

    /** The storefront renders versions from cached fragments; a verdict must show on the next page. */
    private static void flush(String siteKey) {
        CacheHelper.flushOutputCachesForPath(JahiaSitesService.SITES_JCR_PATH + "/" + siteKey, true);
    }

    /** Withdraw a local version from the public, in both workspaces; a git-backed one has no node to write. */
    private static void unpublishLocalVersion(JCRSessionWrapper session, String siteKey, String moduleName, String version) throws RepositoryException {
        String repository = JahiaSitesService.SITES_JCR_PATH + "/" + siteKey + "/contents/modules-repository";
        if (!session.nodeExists(repository)) {
            return;
        }
        JCRNodeWrapper module = session.getNode(repository).hasNode(moduleName) ? session.getNode(repository).getNode(moduleName) : null;
        if (module == null || !module.getProvider().isDefault()) {
            return;
        }
        for (JCRNodeWrapper child : module.getNodes()) {
            if (child.isNodeType("jnt:forgeModuleVersion") && version.equals(property(child, "versionNumber"))) {
                // The write runs in each workspace in turn, so the version is withdrawn from both.
                child.setProperty("published", false);
            }
        }
    }

    private static String property(JCRNodeWrapper node, String name) throws RepositoryException {
        return node.hasProperty(name) ? StringUtils.trimToNull(node.getProperty(name).getString()) : null;
    }
}
