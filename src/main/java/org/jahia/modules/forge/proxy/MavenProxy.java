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
 *     For questions regarding licensing, support, production usage...
 *     please contact our team at sales@jahia.com or go to http://www.jahia.com/license.
 *
 * ==========================================================================================
 */
package org.jahia.modules.forge.proxy;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.concurrent.TimeUnit;
import org.apache.commons.codec.binary.Hex;
import org.apache.commons.lang.StringUtils;
import org.apache.jackrabbit.core.fs.FileSystem;
import org.apache.xerces.impl.dv.util.Base64;
import org.jahia.services.sites.JahiaSitesService;
import org.jahia.modules.forge.validation.ModuleArtifact;
import org.jahia.data.templates.ModuleReleaseInfo;
import org.jahia.modules.forge.actions.ActionSecurityUtils;
import org.jahia.modules.forge.settings.ForgeSettings;
import org.jahia.modules.forge.settings.ForgeSettingsService;
import org.jahia.modules.forge.visibility.StoreVisibility;
import org.jahia.services.content.JCRNodeIteratorWrapper;
import org.jahia.services.content.JCRNodeWrapper;
import org.jahia.services.content.JCRSessionFactory;
import org.jahia.services.content.JCRSessionWrapper;

import javax.jcr.Binary;
import org.apache.commons.io.IOUtils;
import org.jahia.services.content.JCRTemplate;
import org.jahia.modules.forge.git.JcrArtefactStorage;
import javax.jcr.RepositoryException;
import javax.jcr.query.Query;
import javax.servlet.Servlet;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.CloseableHttpResponse;
import org.apache.hc.core5.http.ConnectionRequestTimeoutException;
import org.apache.hc.core5.http.HttpEntity;
import org.jahia.services.notification.HttpClientService;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * HTTP servlet exposed on /modules/mavenproxy/{siteName}/** that streams artifacts from the
 * site's configured Maven repository, forwarding credentials from the site's forgeSettings.
 * A version of a git-backed module has its own branch: the archive the store kept, else the
 * declared URL checked against its SHA-256 (docs/git-backed-modules.md, Downloads).
 */
@Component(service = { HttpServlet.class, Servlet.class }, property = { "alias=/mavenproxy" })
public class MavenProxy extends HttpServlet {

    private static final long serialVersionUID = 1L;
    private static final Logger LOGGER = LoggerFactory.getLogger(MavenProxy.class);
    private static final String MODULE_TYPE = "jnt:forgeModule";
    private static final String VERSION_TYPE = "jnt:forgeModuleVersion";
    private static final int BUFFER_SIZE = 8 * 1024;

    /**
     * The bounds of one proxied download (SEC-1037). The proxy serves anonymous callers on a public
     * store, and core's shared HTTP pool lends only 2 connections per upstream host. Without these
     * bounds, a slow or very large upstream body holds the request thread, and every caller queued
     * behind it, for as long as the upstream takes.
     */
    static final class TransferLimits {
        static final TransferLimits DEFAULT = new TransferLimits(
                TimeUnit.SECONDS.toMillis(10), TimeUnit.MINUTES.toMillis(5), 200L * 1024 * 1024);

        /** How long a caller waits for a pooled upstream connection, then gets 503. */
        final long leaseTimeoutMillis;
        /** The total time of one download, from the upstream request to the last byte relayed. */
        final long deadlineMillis;
        /** The largest body relayed. It is the same as the store's upload limit. */
        final long maxBytes;

        TransferLimits(long leaseTimeoutMillis, long deadlineMillis, long maxBytes) {
            this.leaseTimeoutMillis = leaseTimeoutMillis;
            this.deadlineMillis = deadlineMillis;
            this.maxBytes = maxBytes;
        }
    }

    /** A download stopped by one of the {@link TransferLimits}; {@code status} answers a caller who got no byte yet. */
    static final class TransferLimitException extends IOException {
        private static final long serialVersionUID = 1L;
        private final int status;

        TransferLimitException(String message, int status) {
            super(message);
            this.status = status;
        }
    }

    private final HttpClientService httpClientService;
    private final ForgeSettingsService forgeSettingsService;
    private final TransferLimits limits;

    @Activate
    public MavenProxy(@Reference HttpClientService httpClientService,
                      @Reference ForgeSettingsService forgeSettingsService) {
        this(httpClientService, forgeSettingsService, TransferLimits.DEFAULT);
    }

    MavenProxy(HttpClientService httpClientService, ForgeSettingsService forgeSettingsService, TransferLimits limits) {
        this.httpClientService = httpClientService;
        this.forgeSettingsService = forgeSettingsService;
        this.limits = limits;
    }

    @Override
    protected void doGet(HttpServletRequest request, HttpServletResponse response) {
        try {
            JCRSessionWrapper session = JCRSessionFactory.getInstance().getCurrentUserSession("live");

            String pathInfo = StringUtils.defaultString(request.getPathInfo());
            if (pathInfo.startsWith("/")) {
                pathInfo = pathInfo.substring(1);
            }
            String siteName = StringUtils.substringBefore(pathInfo, "/");
            String path = "/" + StringUtils.substringAfter(pathInfo, "/");

            // Reject path traversal and absolute-URL injection to prevent SSRF: the caller must
            // not be able to escape the configured repository root or point at another host. The
            // siteName segment is validated separately (it is concatenated into a JCR path).
            if (isSuspicious(path) || !isValidSiteName(siteName)) {
                // siteName/path are raw request input reaching this sink BEFORE validation (a CR/LF
                // in path is exactly what trips isSuspicious), so sanitize to prevent log forging
                // (CWE-117) on this anonymous-reachable branch (SECURITY-571 #58).
                LOGGER.warn("MavenProxy: rejected suspicious request site='{}' path='{}'",
                        ActionSecurityUtils.sanitizeForLog(siteName), ActionSecurityUtils.sanitizeForLog(path));
                trySendError(response, HttpServletResponse.SC_BAD_REQUEST);
                return;
            }

            // Authorization (SECURITY-571 B1): serve a site's modules only to a caller who can
            // READ that site's module repository in their OWN session. modules-repository is
            // jmix:accessControlled, so this single repository-level gate handles both cases:
            //   - PUBLIC store (world-readable repository): anonymous/guest visitors can download
            //     — the public-app-store use case. The site's STORED Maven credentials are used
            //     SERVER-SIDE only (to fetch from Nexus) and are NEVER returned to the client, so
            //     forwarding them on behalf of an anonymous request is safe.
            //   - PRIVATE store (restrictive inherited ACL): guest/foreign callers are blocked.
            // (A blanket "no anonymous" rule used to sit in front of this; it broke downloads on
            // public stores and was redundant with this gate, so it was removed.) The proxy
            // intentionally serves raw Maven coordinates (not only catalogued modules), so the
            // gate is repository-level, not an allow-list of catalogued artifacts; the artifact-level
            // rules are the deny of catalogued DRAFTS and the branch of a git-backed version, both below. Residual: a store whose catalogue is
            // PUBLIC but whose artifacts must stay private needs a restrictive ACL on its
            // modules-repository node (operational prerequisite).
            if (!callerCanAccessRepository(session, siteName)) {
                final String caller = (session.getUser() != null) ? session.getUser().getName() : "<none>";
                LOGGER.warn("MavenProxy: caller '{}' is not authorized for site '{}' module repository",
                        ActionSecurityUtils.sanitizeForLog(caller), ActionSecurityUtils.sanitizeForLog(siteName));
                trySendError(response, HttpServletResponse.SC_FORBIDDEN);
                return;
            }

            // Published-only rule (JSTORE-SEC-005): an artifact of a catalogued module or version that is
            // still a draft answers 404, like a missing artifact, unless the caller can write the draft
            // (owner preview). Raw coordinates the catalogue does not list are still served (see above).
            if (isDraftArtifact(session, siteName, path)) {
                LOGGER.debug("MavenProxy: refused an artifact of a draft store module on site '{}'",
                        ActionSecurityUtils.sanitizeForLog(siteName));
                trySendError(response, HttpServletResponse.SC_NOT_FOUND);
                return;
            }

            // A git-backed module declares the artefact URL of each version on its version node
            // (docs/git-backed-modules.md), and the store holds no Maven repository for it.
            final JCRNodeWrapper declaredVersion = declaredVersion(session, siteName, path);
            final URI declared = artifactOf(declaredVersion);
            if (declared != null) {
                // A version that is not public, such as a disabled or a rejected one, answers 404 like
                // a draft, unless the caller manages the store or registered the module. A version
                // that states no SHA-256 is never relayed: the store would serve what any host answers.
                if (!servedTo(session, siteName, declaredVersion) || !declaredVersion.hasProperty("sha256")) {
                    trySendError(response, HttpServletResponse.SC_NOT_FOUND);
                    return;
                }
                // The archive the store kept when it validated the version, when it has one: no call to its host.
                if (serveKept(siteName, declaredVersion, response)) {
                    return;
                }
                streamArtifact(declared, null, declared.toString(), response, declaredVersion.getProperty("sha256").getString());
                return;
            }

            ModuleReleaseInfo releaseInfo = getModuleReleaseInfo(siteName);

            String repositoryUrl = releaseInfo.getRepositoryUrl();
            if (StringUtils.isBlank(repositoryUrl)) {
                LOGGER.warn("MavenProxy: site '{}' has no configured repository URL",
                        ActionSecurityUtils.sanitizeForLog(siteName));
                trySendError(response, HttpServletResponse.SC_BAD_REQUEST);
                return;
            }
            // Normalize the root to a single trailing slash so the boundary check below cannot be
            // satisfied by a sibling-prefix host (e.g. root ".../foo" must not accept ".../foobar").
            final String repositoryRoot = StringUtils.removeEnd(repositoryUrl, "/") + "/";
            String url = StringUtils.removeEnd(repositoryUrl, "/") + path;
            // Canonicalize and confirm the resolved URL still lives under the repository root.
            final URI resolvedUri = UriComponentsBuilder.fromHttpUrl(url).build(false).toUri().normalize();
            if (!resolvedUri.toString().startsWith(repositoryRoot)) {
                LOGGER.warn("MavenProxy: resolved URL '{}' escapes repository root '{}'",
                        ActionSecurityUtils.sanitizeForLog(resolvedUri.toString()), repositoryRoot);
                trySendError(response, HttpServletResponse.SC_BAD_REQUEST);
                return;
            }
            streamArtifact(resolvedUri, releaseInfo, url, response, null);
        } catch (ConnectionRequestTimeoutException ex) {
            // Every pooled connection to the repository host is busy: answer now, rather than keep
            // this request thread waiting in the queue (SEC-1037).
            LOGGER.warn("MavenProxy: no connection to the repository was free within {} ms", limits.leaseTimeoutMillis);
            trySendError(response, HttpServletResponse.SC_SERVICE_UNAVAILABLE);
        } catch (TransferLimitException ex) {
            stopDownload(response, ex);
        } catch (RepositoryException ex) {
            LOGGER.error("MavenProxy: repository access failed", ex);
            trySendError(response, HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
        } catch (IOException ex) {
            LOGGER.error(ex.getMessage(), ex);
            trySendError(response, HttpServletResponse.SC_BAD_REQUEST);
        }
    }

    /**
     * @param releaseInfo the credentials of the Maven repository of the site, or null for an artefact fetched without any
     * @param sha256      the SHA-256 the artefact must have, in hexadecimal, or null to serve it unchecked
     */
    private void streamArtifact(URI resolvedUri, ModuleReleaseInfo releaseInfo, String url, HttpServletResponse response,
                                String sha256) throws IOException {
        final long deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(limits.deadlineMillis);
        final CloseableHttpClient httpClient = httpClientService.getHttpClient(url);
        final HttpGet httpMethod = new HttpGet(resolvedUri);
        // Keep the client's own settings (core's connect and response timeouts) and bound the wait
        // for a pooled connection, which is 3 minutes by default (SEC-1037).
        httpMethod.setConfig(httpClientService.getRequestConfigBuilder(httpClient)
                .setConnectionRequestTimeout(limits.leaseTimeoutMillis, TimeUnit.MILLISECONDS).build());
        if (releaseInfo != null) {
            httpMethod.addHeader("Authorization", "Basic " + Base64.encode((releaseInfo.getUsername() + ":" + releaseInfo.getPassword()).getBytes()));
        }
        try (final CloseableHttpResponse httpResponse = httpClient.execute(httpMethod)) {
            boolean bodyRead = false;
            try {
                bodyRead = sha256 == null ? relay(httpResponse, response, deadlineNanos)
                        : relayChecked(httpResponse, response, deadlineNanos, sha256, url);
            } finally {
                if (!bodyRead) {
                    // Closing a response whose body is not read to its end first reads the rest of
                    // the body, for as long as the upstream takes. Drop the connection instead.
                    httpMethod.cancel();
                }
            }
        }
    }

    /** Relays one upstream answer to the caller; true when its body was read to the end. */
    private boolean relay(CloseableHttpResponse httpResponse, HttpServletResponse response, long deadlineNanos) throws IOException {
        if (httpResponse.getCode() != HttpServletResponse.SC_OK) {
            trySendError(response, httpResponse.getCode());
            return false;
        }
        final HttpEntity entity = httpResponse.getEntity();
        final long length = entity.getContentLength();
        if (length > limits.maxBytes) {
            throw tooLarge();
        }
        // Force a download and forbid MIME sniffing: the proxy serves anonymous callers and
        // mirrors the upstream Content-Type, so a compromised/misconfigured Nexus returning
        // text/html with a script body must not be rendered in the Jahia origin (stored XSS).
        response.setHeader("Content-Disposition", "attachment");
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setContentType(entity.getContentType());
        if (length >= 0) {
            // With the length announced, a client also sees a download that a limit stopped as incomplete.
            response.setContentLengthLong(length);
        }
        try {
            copyWithinLimits(entity.getContent(), response.getOutputStream(), deadlineNanos);
            return true;
        } catch (UnsupportedOperationException ex) {
            LOGGER.error("MavenProxy: response entity content not readable", ex);
            trySendError(response, HttpServletResponse.SC_BAD_GATEWAY);
            return false;
        }
    }

    /**
     * Relays one upstream answer once its SHA-256 is the one its version states; true when its
     * body was read to the end. The artefact goes through a temporary file, within the transfer
     * limits, because the response cannot be taken back once its first byte is sent.
     */
    boolean relayChecked(CloseableHttpResponse httpResponse, HttpServletResponse response, long deadlineNanos,
                                 String sha256, String url) throws IOException {
        if (httpResponse.getCode() != HttpServletResponse.SC_OK) {
            trySendError(response, httpResponse.getCode());
            return false;
        }
        final HttpEntity entity = httpResponse.getEntity();
        if (entity.getContentLength() > limits.maxBytes) {
            throw tooLarge();
        }
        final MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IOException("SHA-256 is not available", e);
        }
        final Path buffered = Files.createTempFile("mavenproxy-", ".artifact");
        try {
            try (InputStream in = new DigestInputStream(entity.getContent(), digest); OutputStream out = Files.newOutputStream(buffered)) {
                copyWithinLimits(in, out, deadlineNanos);
            }
            final String actual = Hex.encodeHexString(digest.digest());
            if (!actual.equalsIgnoreCase(sha256)) {
                LOGGER.warn("MavenProxy: the artefact of {} has the SHA-256 {} and its version states {}",
                        ActionSecurityUtils.sanitizeForLog(url), actual, ActionSecurityUtils.sanitizeForLog(sha256));
                trySendError(response, HttpServletResponse.SC_BAD_GATEWAY);
                return true;
            }
            response.setHeader("Content-Disposition", "attachment");
            response.setHeader("X-Content-Type-Options", "nosniff");
            response.setContentType(entity.getContentType());
            response.setContentLengthLong(Files.size(buffered));
            Files.copy(buffered, response.getOutputStream());
            return true;
        } finally {
            Files.deleteIfExists(buffered);
        }
    }

    /**
     * Copies the upstream body until its end, the byte cap or the deadline. The deadline is checked
     * after each read, so one stalled read can still last the client's response timeout (60 s in core).
     */
    private void copyWithinLimits(InputStream in, OutputStream out, long deadlineNanos) throws IOException {
        final byte[] buffer = new byte[BUFFER_SIZE];
        long copied = 0;
        int read = in.read(buffer);
        while (read != -1) {
            copied += read;
            if (copied > limits.maxBytes) {
                throw tooLarge();
            }
            if (System.nanoTime() - deadlineNanos > 0) {
                throw new TransferLimitException("the download took longer than " + limits.deadlineMillis + " ms",
                        HttpServletResponse.SC_GATEWAY_TIMEOUT);
            }
            out.write(buffer, 0, read);
            read = in.read(buffer);
        }
    }

    private TransferLimitException tooLarge() {
        return new TransferLimitException("the artifact is larger than " + limits.maxBytes + " bytes",
                HttpServletResponse.SC_BAD_GATEWAY);
    }

    /** Ends a download that a transfer limit stopped: with its error status while nothing is sent yet. */
    private static void stopDownload(HttpServletResponse response, TransferLimitException ex) {
        LOGGER.warn("MavenProxy: download stopped: {}", ex.getMessage());
        if (response.isCommitted()) {
            abortCommittedResponse(ex);
        } else {
            response.reset();
            trySendError(response, ex.status);
        }
    }

    /**
     * Fails a download whose response is already committed. Part of the body is sent, so no error
     * page can follow, and returning normally would end a chunked response as if it were complete.
     * The exception makes the container drop the connection, so the client sees the download
     * fail. As the response is committed, the container sends nothing about the exception to the
     * client.
     */
    private static void abortCommittedResponse(TransferLimitException ex) {
        throw new UncheckedIOException(ex);
    }

    private static void trySendError(HttpServletResponse response, int code) {
        try {
            response.sendError(code);
        } catch (IOException ex) {
            LOGGER.warn("MavenProxy: failed to send error {} to client", code, ex);
        }
    }

    static boolean isSuspicious(String path) {
        // Block raw AND percent-encoded traversal / scheme-injection sequences. The proxy now
        // serves anonymous callers on public stores, so harden the SSRF guard against encoded
        // variants regardless of how the downstream URI builder normalizes them. Legitimate
        // Maven coordinate paths never contain these.
        final String p = path.toLowerCase();
        return p.contains("..") || p.contains("\\") || p.contains("://")
                || p.contains("\n") || p.contains("\r")
                || p.contains("%2e") || p.contains("%2f") || p.contains("%5c");
    }

    /** A site key is a simple identifier; reject anything that could alter the JCR path. The
     *  charset permits dots, so ".." is rejected explicitly (it would otherwise match the pattern). */
    static boolean isValidSiteName(String siteName) {
        return StringUtils.isNotBlank(siteName) && siteName.matches("[A-Za-z0-9._-]+")
                && !siteName.contains("..");
    }

    /**
     * True when the caller's own session can read the site's (access-controlled) module
     * repository node — the prerequisite for using that site's stored Maven credentials.
     * {@code nodeExists} returns false both when the node is absent and when the caller
     * lacks read access, which is exactly the gate we want for a private site.
     */
    private static boolean callerCanAccessRepository(final JCRSessionWrapper session, final String siteName)
            throws RepositoryException {
        return session.nodeExists(StoreVisibility.modulesRepositoryPath(siteName));
    }

    /**
     * True when {@code path} addresses an artifact of a module of the site's catalogue that the caller
     * may not see: the module itself is a draft (every path under {@code /<groupPath>/<name>/}, its
     * {@code maven-metadata.xml} included), or the version directory {@code /<groupPath>/<name>/<version>/}
     * belongs to a draft version. The catalogue is read in the caller's own session, so a module the caller
     * cannot read is not listed and its coordinates are served as raw ones, the documented residual.
     * Candidate modules are found by groupId: every prefix of the path's directories, dots for slashes.
     */
    static boolean isDraftArtifact(JCRSessionWrapper session, String siteName, String path) throws RepositoryException {
        String[] segments = StringUtils.split(path, '/');
        if (segments.length < 3) {
            return false;
        }
        JCRNodeIteratorWrapper modules = session.getWorkspace().getQueryManager()
                .createQuery(catalogueQuery(siteName, segments), Query.JCR_SQL2).execute().getNodes();
        while (modules.hasNext()) {
            JCRNodeWrapper module = (JCRNodeWrapper) modules.nextNode();
            String groupId = module.hasProperty("groupId") ? module.getProperty("groupId").getString() : null;
            String prefix = FileSystem.SEPARATOR + StringUtils.replace(StringUtils.defaultString(groupId), ".", FileSystem.SEPARATOR)
                    + FileSystem.SEPARATOR + module.getName() + FileSystem.SEPARATOR;
            if (StringUtils.isNotBlank(groupId) && path.startsWith(prefix) && isHidden(module, path.substring(prefix.length()))) {
                return true;
            }
        }
        return false;
    }

    /** The module is hidden, or the version directory {@code rest} starts with belongs to a hidden version. */
    private static boolean isHidden(JCRNodeWrapper module, String rest) throws RepositoryException {
        if (!StoreVisibility.isVisibleToCaller(module)) {
            return true;
        }
        String versionDirectory = StringUtils.substringBefore(rest, FileSystem.SEPARATOR);
        if (versionDirectory.equals(rest)) {
            return false; // a file of the module directory (maven-metadata.xml): the module is visible
        }
        JCRNodeIteratorWrapper children = module.getNodes();
        while (children.hasNext()) {
            JCRNodeWrapper child = (JCRNodeWrapper) children.nextNode();
            if (child.isNodeType(VERSION_TYPE) && child.hasProperty("versionNumber")
                    && versionDirectory.equals(child.getProperty("versionNumber").getString())
                    && !StoreVisibility.isVisibleToCaller(child)) {
                return true;
            }
        }
        return false;
    }

    /** The modules under the site's repository whose groupId is one of the path's directory prefixes. */
    private static String catalogueQuery(String siteName, String[] segments) {
        StringBuilder query = new StringBuilder("SELECT * FROM [").append(MODULE_TYPE)
                .append("] AS m WHERE ISDESCENDANTNODE(m, '")
                .append(escape(StoreVisibility.modulesRepositoryPath(siteName))).append("') AND (");
        StringBuilder groupId = new StringBuilder();
        // The last segment is a file and the one before it at least the artifactId: never part of the groupId.
        for (int i = 0; i < segments.length - 2; i++) {
            if (i > 0) {
                groupId.append('.');
                query.append(" OR ");
            }
            groupId.append(segments[i]);
            query.append("m.[groupId] = '").append(escape(groupId.toString())).append('\'');
        }
        return query.append(')').toString();
    }

    private static String escape(String literal) {
        return StringUtils.replace(literal, "'", "''");
    }

    /**
     * The artefact URL a version node of the site declares for the requested coordinates, or null
     * when the coordinates name no such version. The URL is the one the repository of a git-backed
     * module declares, and it is served only with an http or https scheme.
     */
    static URI declaredArtifact(final JCRSessionWrapper session, final String siteName, final String path)
            throws RepositoryException {
        return artifactOf(declaredVersion(session, siteName, path));
    }

    /**
     * The version node of a git-backed module that the requested coordinates name, or null. The
     * coordinates follow the proxy grammar {@code /<groupId as path>/<name>/<version>/<file>}, so
     * the name and the version are the third- and second-to-last segments.
     */
    private static JCRNodeWrapper declaredVersion(final JCRSessionWrapper session, final String siteName, final String path)
            throws RepositoryException {
        final String[] segments = StringUtils.split(path, '/');
        if (segments.length < 4) {
            return null;
        }
        final String name = segments[segments.length - 3];
        final String version = segments[segments.length - 2];
        final String groupId = StringUtils.join(segments, '.', 0, segments.length - 3);
        final String modulePath = StoreVisibility.modulesRepositoryPath(siteName) + "/" + name;
        if (!session.nodeExists(modulePath)) {
            return null;
        }
        final JCRNodeWrapper module = session.getNode(modulePath);
        // Only a module that an external provider serves declares its artefacts. A module of the
        // default provider may still carry a stale `url` from before 5.0.0, which the migration
        // script drops and which must never be served.
        if (!module.isNodeType(MODULE_TYPE) || module.getProvider().isDefault()) {
            return null;
        }
        // The coordinates name the module in full: another group id is another module.
        if (!module.hasProperty("groupId") || !groupId.equals(module.getProperty("groupId").getString())) {
            return null;
        }
        for (JCRNodeWrapper child : module.getNodes()) {
            if (child.isNodeType(VERSION_TYPE) && child.hasProperty("versionNumber")
                    && version.equals(child.getProperty("versionNumber").getString()) && child.hasProperty("url")) {
                return child;
            }
        }
        return null;
    }

    /**
     * Send the archive that the store keeps for a version of a git-backed module, when it keeps
     * one with the SHA-256 the version states now. False when it keeps none: the caller fetches it.
     */
    private static boolean serveKept(final String siteName, final JCRNodeWrapper version, final HttpServletResponse response)
            throws RepositoryException {
        if (!version.hasProperty("sha256")) {
            return false;
        }
        final String sha256 = version.getProperty("sha256").getString();
        final String moduleName = version.getParent().getName();
        final String number = version.getProperty("versionNumber").getString();
        return JCRTemplate.getInstance().doExecuteWithSystemSession(systemSession -> {
            Binary binary = JcrArtefactStorage.binary(systemSession, siteName, moduleName, number, sha256);
            if (binary == null) {
                return Boolean.FALSE;
            }
            try (InputStream in = binary.getStream()) {
                response.setContentType("application/java-archive");
                response.setHeader("Content-Disposition", "attachment");
                response.setHeader("X-Content-Type-Options", "nosniff");
                response.setContentLengthLong(binary.getSize());
                IOUtils.copy(in, response.getOutputStream());
            } catch (IOException e) {
                throw new RepositoryException(e);
            } finally {
                binary.dispose();
            }
            return Boolean.TRUE;
        });
    }

    /** True when the caller gets the archive of this version: it is public, or the caller registered the module or manages the store. */
    private static boolean servedTo(final JCRSessionWrapper session, final String siteName, final JCRNodeWrapper version)
            throws RepositoryException {
        if (version.hasProperty("published") && version.getProperty("published").getBoolean()) {
            return true;
        }
        final JCRNodeWrapper module = version.getParent();
        final String username = session.getUser() == null ? null : session.getUser().getUsername();
        if (username != null && module.hasProperty("jcr:createdBy") && username.equals(module.getProperty("jcr:createdBy").getString())) {
            return true;
        }
        final JCRNodeWrapper site = session.getNode(JahiaSitesService.SITES_JCR_PATH + "/" + siteName);
        return site.hasPermission("siteAdminForgeSettings") || site.hasPermission("jahiaForgeModerateModule");
    }

    /** The artefact URL of a version node, or null when the node is null or its URL is not an http or https one. */
    private static URI artifactOf(final JCRNodeWrapper version) throws RepositoryException {
        if (version == null) {
            return null;
        }
        final String url = version.getProperty("url").getString();
        if (ModuleArtifact.isRemoteUrl(url)) {
            try {
                return new URI(url);
            } catch (URISyntaxException e) {
                LOGGER.warn("MavenProxy: version {} of {} declares an unusable artefact URL", version.getName(), version.getParent().getName());
            }
        }
        return null;
    }

    /** Build the upstream Maven coordinates + credentials from the site's OSGi-config settings. */
    private ModuleReleaseInfo getModuleReleaseInfo(final String siteName) {
        final ForgeSettings settings = forgeSettingsService.get(siteName);
        ModuleReleaseInfo info = new ModuleReleaseInfo();
        info.setRepositoryUrl(settings.getUrl());
        info.setUsername(settings.getUser());
        info.setPassword(settings.getPassword());
        return info;
    }
}
