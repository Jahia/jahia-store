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

import org.slf4j.LoggerFactory;
import org.slf4j.Logger;
import org.jahia.services.content.JCRTemplate;
import org.jahia.modules.forge.git.JcrStoreCopyStorage;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.regex.Pattern;
import javax.jcr.RepositoryException;
import javax.jcr.Value;
import org.apache.commons.lang.StringUtils;
import org.apache.jackrabbit.core.fs.FileSystem;
import org.jahia.services.content.JCRNodeWrapper;
import org.jahia.services.content.JCRSessionWrapper;
import org.jahia.services.sites.JahiaSitesService;

/**
 * The validation records in the JCR (docs/validation.md): one {@code jnt:forgeValidation} per
 * version under {@code <site>/contents/validations/<module>/<version>}, or under the folder of the company that holds the data of
 * the module, {@code <site>/companies/<company>/modules/<module>/validations/<version>}, with one
 * {@code jnt:forgeValidationCheck} child per check. The store writes a record in both workspaces,
 * so the storefront reads it in the live workspace beside the version.
 */
public final class ValidationRecords {

    public static final String FOLDER = "validations";
    public static final String TYPE_RECORD = "jnt:forgeValidation";
    public static final String TYPE_CHECK = "jnt:forgeValidationCheck";
    private static final String CONTENT_FOLDER = "jnt:forgeValidationFolder";

    static final String P_STATUS = "status";
    static final String P_MODULE = "moduleName";
    static final String P_VERSION = "versionNumber";
    static final String P_ARTIFACT_URL = "artifactUrl";
    static final String P_SHA256 = "sha256";
    static final String P_FINGERPRINT = "fingerprint";
    static final String P_REQUESTED_BY = "requestedBy";
    static final String P_REQUESTED_AT = "requestedAt";
    static final String P_REASON = "reason";
    static final String P_REJECTED_BY_RULE = "rejectedByRule";
    static final String P_CHECK_KEY = "checkKey";
    static final String P_LABEL = "label";
    static final String P_DESCRIPTION = "description";
    static final String P_STEP_ORDER = "stepOrder";
    static final String P_COMMENTS = "comments";
    static final String P_PROMPT = "prompt";
    static final String P_UPDATED_BY = "updatedBy";
    static final String P_UPDATED_AT = "updatedAt";

    private static final Pattern SAFE_SEGMENT = Pattern.compile("^(?!\\.{1,2}$)[A-Za-z0-9._-]+$");

    private static final Logger LOGGER = LoggerFactory.getLogger(ValidationRecords.class);

    private ValidationRecords() {
    }

    /** The path of the record of a version, whether it exists or not. */
    public static String path(String siteKey, String moduleName, String version) throws RepositoryException {
        for (String segment : new String[]{siteKey, moduleName, version}) {
            if (segment == null || !SAFE_SEGMENT.matcher(segment).matches()) {
                throw new IllegalArgumentException("Not a name of a site, a module or a version: " + segment);
            }
        }
        return moduleFolder(siteKey, moduleName) + "/" + version;
    }

    /**
     * The folder of the records of a module: in the folder of its company when a company holds
     * the data of the module, so the records of a company stay with it, and under
     * {@code <site>/contents/validations} otherwise.
     */
    static String moduleFolder(String siteKey, String moduleName) throws RepositoryException {
        // A read that fails is no answer: a guess would put the record of a company outside its folder.
        String data = JCRTemplate.getInstance().doExecuteWithSystemSession(session ->
                JcrStoreCopyStorage.companyOf(session, siteKey, moduleName) == null ? null : JcrStoreCopyStorage.locate(session, siteKey, moduleName));
        return data == null ? folderPath(siteKey) + "/" + moduleName : data + "/" + FOLDER;
    }

    /**
     * The folder of the records of a module, created with its parents when the workspace lacks
     * them: the live workspace holds no company, so it gets the nodes that lead to the records.
     */
    private static JCRNodeWrapper moduleFolderNode(JCRSessionWrapper session, String siteKey, String moduleName) throws RepositoryException {
        String path = moduleFolder(siteKey, moduleName);
        if (session.nodeExists(path)) {
            return session.getNode(path);
        }
        String sitePath = JahiaSitesService.SITES_JCR_PATH + FileSystem.SEPARATOR + siteKey;
        JCRNodeWrapper node = session.getNode(sitePath);
        for (String name : StringUtils.split(path.substring(sitePath.length()), '/')) {
            if (node.hasNode(name)) {
                node = node.getNode(name);
                continue;
            }
            String parentType = node.getPrimaryNodeTypeName();
            if ("jnt:forgeCompanies".equals(parentType)) {
                node = node.addNode(name, "jnt:forgeCompany");
                node.setProperty("companyName", name);
            } else if ("jnt:forgeCompany".equals(parentType)) {
                node = node.addNode(name, "jnt:forgeGitCopyFolder");
            } else if ("jnt:forgeGitCopyFolder".equals(parentType)) {
                node = node.addNode(name, "jnt:forgeGitCopy");
                node.setProperty(JcrStoreCopyStorage.P_MODULE, moduleName);
            } else if ("companies".equals(name) && node.getPath().equals(sitePath)) {
                node = node.addNode(name, "jnt:forgeCompanies");
            } else {
                node = node.addNode(name, CONTENT_FOLDER);
            }
        }
        return node;
    }

    /** The folders that hold the records of the modules of a site: the one of the store, and one per module of a company. */
    private static List<JCRNodeWrapper> moduleFolders(JCRSessionWrapper session, String siteKey) throws RepositoryException {
        List<JCRNodeWrapper> folders = new ArrayList<>();
        if (session.nodeExists(folderPath(siteKey))) {
            for (JCRNodeWrapper module : session.getNode(folderPath(siteKey)).getNodes()) {
                folders.add(module);
            }
        }
        String companies = JahiaSitesService.SITES_JCR_PATH + FileSystem.SEPARATOR + siteKey + "/companies";
        if (session.nodeExists(companies)) {
            for (JCRNodeWrapper company : session.getNode(companies).getNodes()) {
                if (!company.hasNode(JcrStoreCopyStorage.COMPANY_FOLDER)) {
                    continue;
                }
                for (JCRNodeWrapper module : company.getNode(JcrStoreCopyStorage.COMPANY_FOLDER).getNodes()) {
                    if (module.hasNode(FOLDER)) {
                        folders.add(module.getNode(FOLDER));
                    }
                }
            }
        }
        return folders;
    }

    /**
     * Remove every record of a module from a workspace, wherever it is, with the nodes that only
     * led to them. The caller saves.
     */
    static void forget(JCRSessionWrapper session, String siteKey, String moduleName) throws RepositoryException {
        String inStore = folderPath(siteKey) + "/" + moduleName;
        if (session.nodeExists(inStore)) {
            session.getNode(inStore).remove();
        }
        String companies = JahiaSitesService.SITES_JCR_PATH + FileSystem.SEPARATOR + siteKey + "/companies";
        if (!session.nodeExists(companies)) {
            return;
        }
        for (JCRNodeWrapper company : session.getNode(companies).getNodes()) {
            String path = JcrStoreCopyStorage.find(session, company.getPath() + "/" + JcrStoreCopyStorage.COMPANY_FOLDER, moduleName);
            if (path == null) {
                continue;
            }
            JCRNodeWrapper module = session.getNode(path);
            if (!module.hasProperty("data")) {
                module.remove();
            } else if (module.hasNode(FOLDER)) {
                module.getNode(FOLDER).remove();
            }
        }
    }

    static String folderPath(String siteKey) {
        return JahiaSitesService.SITES_JCR_PATH + FileSystem.SEPARATOR + siteKey + "/contents/" + FOLDER;
    }

    /** The record of a version, or null when the version was never validated. */
    public static ValidationRecord read(JCRSessionWrapper session, String siteKey, String moduleName, String version) throws RepositoryException {
        String path = path(siteKey, moduleName, version);
        return session.nodeExists(path) ? read(session.getNode(path)) : null;
    }

    public static ValidationRecord read(JCRNodeWrapper node) throws RepositoryException {
        List<ValidationRecord.Check> checks = new ArrayList<>();
        for (JCRNodeWrapper child : node.getNodes()) {
            if (child.isNodeType(TYPE_CHECK)) {
                checks.add(new ValidationRecord.Check(string(child, P_CHECK_KEY), string(child, P_LABEL), string(child, P_DESCRIPTION),
                        child.hasProperty(P_STEP_ORDER) ? (int) child.getProperty(P_STEP_ORDER).getLong() : 100,
                        ValidationStatus.of(string(child, P_STATUS)), strings(child, P_COMMENTS), string(child, P_PROMPT),
                        string(child, P_UPDATED_BY), date(child, P_UPDATED_AT)));
            }
        }
        checks.sort((a, b) -> a.getOrder() != b.getOrder() ? Integer.compare(a.getOrder(), b.getOrder()) : a.getKey().compareTo(b.getKey()));
        String siteKey = StringUtils.substringBetween(node.getPath(), JahiaSitesService.SITES_JCR_PATH + "/", "/");
        return new ValidationRecord(siteKey, string(node, P_MODULE), string(node, P_VERSION),
                ValidationStatus.of(string(node, P_STATUS)), string(node, P_ARTIFACT_URL), string(node, P_SHA256),
                string(node, P_FINGERPRINT),
                string(node, P_REQUESTED_BY),
                date(node, P_REQUESTED_AT), string(node, P_REASON), checks);
    }

    /** Every record of a site, the newest request first. */
    public static List<ValidationRecord> list(JCRSessionWrapper session, String siteKey) throws RepositoryException {
        List<ValidationRecord> records = new ArrayList<>();
        for (JCRNodeWrapper module : moduleFolders(session, siteKey)) {
            for (JCRNodeWrapper version : module.getNodes()) {
                if (version.isNodeType(TYPE_RECORD)) {
                    records.add(read(version));
                }
            }
        }
        records.sort((a, b) -> {
            Date da = a.getRequestedAt() == null ? new Date(0) : a.getRequestedAt();
            Date db = b.getRequestedAt() == null ? new Date(0) : b.getRequestedAt();
            return db.compareTo(da);
        });
        return records;
    }

    /**
     * Create or replace the record of a version with its checks all pending, and return its node.
     * The caller saves.
     */
    public static JCRNodeWrapper create(JCRSessionWrapper session, ModuleArtifact artifact, String requestedBy,
                                        List<ModuleValidator> validators) throws RepositoryException {
        JCRNodeWrapper module = moduleFolderNode(session, artifact.getSiteKey(), artifact.getModuleName());
        if (module.hasNode(artifact.getVersion())) {
            module.getNode(artifact.getVersion()).remove();
        }
        JCRNodeWrapper record = module.addNode(artifact.getVersion(), TYPE_RECORD);
        record.setProperty(P_MODULE, artifact.getModuleName());
        record.setProperty(P_VERSION, artifact.getVersion());
        record.setProperty(P_ARTIFACT_URL, StringUtils.defaultString(artifact.getArtifactUrl()));
        record.setProperty(P_SHA256, StringUtils.defaultString(artifact.getSha256()));
        record.setProperty(P_FINGERPRINT, StringUtils.defaultString(artifact.getFingerprint()));
        record.setProperty(P_REQUESTED_BY, StringUtils.defaultString(requestedBy));
        record.setProperty(P_REQUESTED_AT, Calendar.getInstance());
        record.setProperty(P_STATUS, ValidationStatus.PENDING.key());
        for (ModuleValidator validator : validators) {
            JCRNodeWrapper check = record.addNode(validator.getKey(), TYPE_CHECK);
            check.setProperty(P_CHECK_KEY, validator.getKey());
            check.setProperty(P_LABEL, validator.getLabel());
            check.setProperty(P_DESCRIPTION, StringUtils.defaultString(validator.getDescription()));
            check.setProperty(P_STEP_ORDER, validator.getOrder());
            check.setProperty(P_STATUS, ValidationStatus.PENDING.key());
        }
        return record;
    }

    /** Write the result of a check and the status of the version that follows. The caller saves. */
    public static void writeCheck(JCRNodeWrapper record, String checkKey, String label, ValidationResult result, String by)
            throws RepositoryException {
        JCRNodeWrapper check = record.hasNode(checkKey) ? record.getNode(checkKey) : record.addNode(checkKey, TYPE_CHECK);
        check.setProperty(P_CHECK_KEY, checkKey);
        if (label != null) {
            check.setProperty(P_LABEL, label);
        }
        check.setProperty(P_STATUS, result.getStatus().key());
        check.setProperty(P_COMMENTS, result.getComments().toArray(new String[0]));
        check.setProperty(P_PROMPT, StringUtils.defaultString(result.getPrompt()));
        check.setProperty(P_UPDATED_BY, StringUtils.defaultString(by));
        check.setProperty(P_UPDATED_AT, Calendar.getInstance());
        // An answer to a check comes after the reason an administrator declined a version with, and
        // replaces it. A rule of the store that rejected the version holds until its next validation.
        if (record.hasProperty(P_REASON) && !rejectedByRule(record)) {
            record.getProperty(P_REASON).remove();
        }
        writeOverall(record);
    }

    /** Set the status of the version from its checks. The caller saves. */
    public static ValidationStatus writeOverall(JCRNodeWrapper record) throws RepositoryException {
        List<ValidationStatus> statuses = new ArrayList<>();
        for (JCRNodeWrapper child : record.getNodes()) {
            if (child.isNodeType(TYPE_CHECK)) {
                statuses.add(ValidationStatus.of(string(child, P_STATUS)));
            }
        }
        ValidationStatus overall = rejectedByRule(record) ? ValidationStatus.REJECTED : ValidationStatus.overall(statuses);
        record.setProperty(P_STATUS, overall.key());
        return overall;
    }

    /**
     * Reject the version whatever its checks say, with a reason. The caller saves.
     *
     * @param byRule true when a rule of the store rejects the version, such as the group ids of its
     *               company: no answer to a check lifts it. False for the decision of an administrator.
     */
    public static void writeInvalidation(JCRNodeWrapper record, String reason, boolean byRule) throws RepositoryException {
        record.setProperty(P_STATUS, ValidationStatus.REJECTED.key());
        record.setProperty(P_REASON, StringUtils.defaultString(reason));
        record.setProperty(P_REJECTED_BY_RULE, byRule);
    }

    private static boolean rejectedByRule(JCRNodeWrapper record) throws RepositoryException {
        return record.hasProperty(P_REJECTED_BY_RULE) && record.getProperty(P_REJECTED_BY_RULE).getBoolean();
    }

    private static String string(JCRNodeWrapper node, String property) throws RepositoryException {
        return node.hasProperty(property) ? StringUtils.trimToNull(node.getProperty(property).getString()) : null;
    }

    private static Date date(JCRNodeWrapper node, String property) throws RepositoryException {
        return node.hasProperty(property) ? node.getProperty(property).getDate().getTime() : null;
    }

    private static List<String> strings(JCRNodeWrapper node, String property) throws RepositoryException {
        List<String> values = new ArrayList<>();
        if (node.hasProperty(property)) {
            for (Value value : node.getProperty(property).getValues()) {
                values.add(value.getString());
            }
        }
        return values;
    }
}
