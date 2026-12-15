package org.jahia.modules.forge.proxy;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.apache.hc.client5.http.config.Configurable;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.CloseableHttpResponse;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManager;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.core5.util.Timeout;
import org.jahia.modules.forge.settings.ForgeSettings;
import org.jahia.modules.forge.settings.ForgeSettingsService;
import org.jahia.services.content.JCRNodeIteratorWrapper;
import org.jahia.services.content.JCRSessionFactory;
import org.jahia.services.content.JCRSessionWrapper;
import org.jahia.services.content.JCRWorkspaceWrapper;
import org.jahia.services.content.QueryManagerWrapper;
import org.jahia.services.notification.HttpClientService;
import org.jahia.services.query.QueryResultWrapper;
import org.jahia.services.query.QueryWrapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import javax.jcr.query.Query;
import javax.servlet.ServletOutputStream;
import javax.servlet.WriteListener;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * SEC-1037: the limits on one proxied download, run against a real upstream (a local HTTP server)
 * through a real HttpClient 5 pool, because the defect lives in how the client holds and releases a
 * connection, which a mocked client cannot show.
 * <ul>
 *   <li>A body that arrives slowly is stopped at the deadline.</li>
 *   <li>A body larger than the cap is refused (announced) or stopped at the cap (not announced).</li>
 *   <li>A caller who finds every pooled connection busy gets 503 after the lease timeout.</li>
 *   <li>Each stopped download drops its upstream connection: closing a response whose body is not
 *       read to its end would read the rest first, for as long as the upstream takes.</li>
 *   <li>Positive control: a normal body is relayed whole, with its length, and its connection goes
 *       back to the pool.</li>
 * </ul>
 * Every call runs under a hang guard far above the limits, so a regression fails instead of
 * blocking the build.
 */
class MavenProxyTransferLimitsTest {

    private static final String REPO_NODE = "/sites/store/contents/modules-repository";
    private static final String ARTIFACT = "/store/org/acme/m/1.0/m-1.0.jar";
    private static final int CAP = 64 * 1024;
    private static final long LEASE_MS = 300;
    private static final long DEADLINE_MS = 600;
    private static final Duration HANG_GUARD = Duration.ofSeconds(20);
    /** Well under the time the slow upstream needs for its body, well over the limits. */
    private static final long PROMPT_MS = 5_000;
    /** A body under the cap that the slow upstream would take more than 5 minutes to send. */
    private static final int SLOW_BODY_BYTES = CAP / 2;

    private enum Upstream { SLOW, FAST, ANNOUNCED_OVERSIZE, UNANNOUNCED_OVERSIZE, ERROR_WITH_SLOW_BODY }

    private final AtomicInteger requestsSeen = new AtomicInteger();
    private final CountDownLatch requestArrived = new CountDownLatch(1);
    private final CountDownLatch connectionDropped = new CountDownLatch(1);
    /** Released at teardown: a slow upstream stops dripping as soon as its test ends. */
    private final CountDownLatch upstreamStopped = new CountDownLatch(1);
    private final byte[] fastBody = new byte[CAP - 1];

    private volatile Upstream upstream = Upstream.FAST;
    private HttpServer server;
    private ExecutorService serverThreads;
    private PoolingHttpClientConnectionManager pool;
    private CloseableHttpClient client;
    private HttpClientService http;

    @BeforeEach
    void startUpstream() throws IOException {
        Arrays.fill(fastBody, (byte) 'J');
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        serverThreads = Executors.newCachedThreadPool();
        server.setExecutor(serverThreads);
        server.createContext("/repo/", this::serve);
        server.start();
        // Like core's HttpClientService: one shared pool with a per-route cap, and default timeouts.
        pool = PoolingHttpClientConnectionManagerBuilder.create().setMaxConnPerRoute(1).setMaxConnTotal(2).build();
        client = HttpClients.custom().setConnectionManager(pool)
                .setDefaultRequestConfig(RequestConfig.custom().setResponseTimeout(Timeout.ofSeconds(10)).build())
                .build();
        http = mock(HttpClientService.class);
        when(http.getHttpClient(anyString())).thenReturn(client);
        // Core's implementation: a copy of the client's own default configuration.
        when(http.getRequestConfigBuilder(client)).thenAnswer(inv -> RequestConfig.copy(((Configurable) client).getConfig()));
    }

    @AfterEach
    void stopUpstream() throws IOException {
        upstreamStopped.countDown();
        server.stop(0);
        serverThreads.shutdownNow();
        client.close();
    }

    @Test
    @DisplayName("positive control: a normal body is relayed whole, with its length, and its connection is kept")
    void fastUpstream_relayedWhole_connectionKept() throws Exception {
        upstream = Upstream.FAST;

        Call call = get(proxy(DEADLINE_MS), false);

        assertThat(call.failure).isNull();
        assertThat(call.body.toByteArray()).isEqualTo(fastBody);
        verify(call.response).setContentLengthLong(fastBody.length);
        verify(call.response, never()).sendError(anyInt());
        assertThat(pool.getTotalStats().getLeased()).isZero();
        assertThat(pool.getTotalStats().getAvailable()).as("connection back in the pool").isEqualTo(1);
    }

    @Test
    @DisplayName("a slow body is stopped at the deadline with 504, and its upstream connection is dropped")
    void slowUpstream_stoppedAtDeadline_connectionDropped() throws Exception {
        upstream = Upstream.SLOW;

        Call call = get(proxy(DEADLINE_MS), false);

        assertThat(call.millis).isBetween(DEADLINE_MS, PROMPT_MS);
        verify(call.response).reset();
        verify(call.response).sendError(HttpServletResponse.SC_GATEWAY_TIMEOUT);
        assertConnectionDropped();
    }

    @Test
    @DisplayName("a slow body stopped after the response is committed fails the response instead of ending it")
    void slowUpstream_afterCommit_failsResponse() throws Exception {
        upstream = Upstream.SLOW;

        Call call = get(proxy(DEADLINE_MS), true);

        assertThat(call.millis).isBetween(DEADLINE_MS, PROMPT_MS);
        assertThat(call.failure).as("the container must drop the connection").isInstanceOf(UncheckedIOException.class);
        assertThat(call.body.size()).as("part of the body was sent").isPositive().isLessThan(SLOW_BODY_BYTES);
        verify(call.response, never()).sendError(anyInt());
        assertConnectionDropped();
    }

    @Test
    @DisplayName("a body announced larger than the cap is refused with 502 before any byte is relayed")
    void announcedOversize_refusedAtOnce() throws Exception {
        upstream = Upstream.ANNOUNCED_OVERSIZE;

        Call call = get(proxy(DEADLINE_MS), false);

        assertThat(call.millis).isLessThan(DEADLINE_MS);
        assertThat(call.body.size()).isZero();
        verify(call.response).sendError(HttpServletResponse.SC_BAD_GATEWAY);
        verify(call.response, never()).setContentLengthLong(org.mockito.ArgumentMatchers.anyLong());
        assertConnectionDropped();
    }

    @Test
    @DisplayName("a body that is not announced is stopped at the cap with 502")
    void unannouncedOversize_stoppedAtCap() throws Exception {
        upstream = Upstream.UNANNOUNCED_OVERSIZE;

        Call call = get(proxy(DEADLINE_MS), false);

        assertThat(call.body.size()).isLessThanOrEqualTo(CAP);
        verify(call.response).reset();
        verify(call.response).sendError(HttpServletResponse.SC_BAD_GATEWAY);
        assertConnectionDropped();
    }

    @Test
    @DisplayName("an upstream error with a slow body is answered at once, without reading the body")
    void upstreamErrorWithSlowBody_answeredAtOnce() throws Exception {
        upstream = Upstream.ERROR_WITH_SLOW_BODY;

        Call call = get(proxy(DEADLINE_MS), false);

        assertThat(call.millis).isLessThan(DEADLINE_MS);
        verify(call.response).sendError(HttpServletResponse.SC_NOT_FOUND);
        assertConnectionDropped();
    }

    @Test
    @DisplayName("a caller who finds every pooled connection busy gets 503 after the lease timeout, not a place in a queue")
    void busyPool_secondCallerGets503() throws Exception {
        upstream = Upstream.SLOW;
        // The first download holds the only connection of the route for 3 s.
        MavenProxy proxy = proxy(3_000);
        ExecutorService first = Executors.newSingleThreadExecutor();
        try {
            Future<Call> holder = first.submit(() -> get(proxy, false));
            assertThat(requestArrived.await(5, TimeUnit.SECONDS)).as("first download reached the upstream").isTrue();

            Call second = get(proxy, false);

            assertThat(second.millis).isBetween(LEASE_MS, 2_000L);
            verify(second.response).sendError(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
            assertThat(requestsSeen.get()).as("the second caller never reached the upstream").isEqualTo(1);
            assertThat(holder.get(10, TimeUnit.SECONDS).failure).isNull();
        } finally {
            first.shutdownNow();
        }
    }

    // ------------------------------------------------------------------------------------ helpers

    @Test
    @DisplayName("a checked relay sends the body whose SHA-256 is the stated one, as a download")
    void checkedRelay_statedArchive_relayedWhole() throws Exception {
        upstream = Upstream.FAST;

        Call call = relayChecked(sha256Of(fastBody));

        assertThat(call.failure).isNull();
        assertThat(call.relayed).isTrue();
        assertThat(call.body.toByteArray()).isEqualTo(fastBody);
        verify(call.response).setContentLengthLong(fastBody.length);
        verify(call.response).setHeader("X-Content-Type-Options", "nosniff");
        verify(call.response, never()).sendError(anyInt());
    }

    @Test
    @DisplayName("a checked relay answers 502 for another SHA-256, relays no byte and leaves no temporary file")
    void checkedRelay_anotherArchive_refused() throws Exception {
        upstream = Upstream.FAST;
        long before = temporaryFiles();

        Call call = relayChecked(sha256Of(new byte[]{1}));

        assertThat(call.relayed).isTrue();
        assertThat(call.body.size()).isZero();
        verify(call.response).sendError(HttpServletResponse.SC_BAD_GATEWAY);
        assertThat(temporaryFiles()).isEqualTo(before);
    }

    @Test
    @DisplayName("a checked relay answers the error of the upstream without reading its body")
    void checkedRelay_upstreamError_answered() throws Exception {
        upstream = Upstream.ERROR_WITH_SLOW_BODY;

        Call call = relayChecked(sha256Of(fastBody));

        assertThat(call.relayed).isFalse();
        assertThat(call.body.size()).isZero();
        assertThat(call.millis).isLessThan(PROMPT_MS);
        verify(call.response).sendError(HttpServletResponse.SC_NOT_FOUND);
    }

    @Test
    @DisplayName("a checked relay refuses a body announced larger than the cap, and leaves no temporary file")
    void checkedRelay_announcedOversize_refused() throws Exception {
        upstream = Upstream.ANNOUNCED_OVERSIZE;
        long before = temporaryFiles();

        Call call = relayChecked(sha256Of(fastBody));

        assertThat(call.failure).isInstanceOf(UncheckedIOException.class);
        assertThat(call.body.size()).isZero();
        assertThat(temporaryFiles()).isEqualTo(before);
    }

    /** Runs the checked relay of a git-backed version on one answer of the upstream. */
    private Call relayChecked(String sha256) {
        return assertTimeoutPreemptively(HANG_GUARD, () -> {
            Call call = new Call();
            when(call.response.getOutputStream()).thenReturn(sink(call.body));
            String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/repo/m-1.0.jar";
            long start = System.nanoTime();
            CloseableHttpResponse answer = client.execute(new HttpGet(url));
            try {
                call.relayed = proxy(DEADLINE_MS).relayChecked(answer, call.response,
                        System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(DEADLINE_MS), sha256, url);
            } catch (IOException e) {
                call.failure = new UncheckedIOException(e);
            } finally {
                // A body that is not read to its end is dropped with its connection, as the proxy does.
                pool.close(org.apache.hc.core5.io.CloseMode.IMMEDIATE);
            }
            call.millis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            return call;
        });
    }

    private static String sha256Of(byte[] content) throws Exception {
        StringBuilder hex = new StringBuilder();
        for (byte b : MessageDigest.getInstance("SHA-256").digest(content)) {
            hex.append(String.format("%02x", b));
        }
        return hex.toString();
    }

    /** The temporary files the checked relay buffers an artefact in. */
    private static long temporaryFiles() throws IOException {
        try (java.util.stream.Stream<Path> files = Files.list(Paths.get(System.getProperty("java.io.tmpdir")))) {
            return files.filter(file -> file.getFileName().toString().startsWith("mavenproxy-")).count();
        }
    }

    private void assertConnectionDropped() throws InterruptedException {
        assertThat(connectionDropped.await(5, TimeUnit.SECONDS)).as("the upstream saw its connection closed").isTrue();
        assertThat(pool.getTotalStats().getLeased()).isZero();
        assertThat(pool.getTotalStats().getAvailable()).as("a stopped download must not go back to the pool").isZero();
    }

    private MavenProxy proxy(long deadlineMillis) {
        return new MavenProxy(http, settings(), new MavenProxy.TransferLimits(LEASE_MS, deadlineMillis, CAP));
    }

    private ForgeSettingsService settings() {
        ForgeSettingsService settings = mock(ForgeSettingsService.class);
        String root = "http://127.0.0.1:" + server.getAddress().getPort() + "/repo/";
        when(settings.get("store")).thenReturn(ForgeSettings.builder().url(root).user("svc").password("pw").build());
        return settings;
    }

    /** The outcome of one doGet: the response mock, the bytes relayed, the time taken, what it threw. */
    private static final class Call {
        final HttpServletResponse response = mock(HttpServletResponse.class);
        final ByteArrayOutputStream body = new ByteArrayOutputStream();
        long millis;
        RuntimeException failure;
        Boolean relayed;
    }

    /** Runs doGet as a caller who can read the repository, in this thread (the static mock is per thread). */
    private static Call get(MavenProxy proxy, boolean committed) {
        return assertTimeoutPreemptively(HANG_GUARD, () -> {
            Call call = new Call();
            when(call.response.isCommitted()).thenReturn(committed);
            when(call.response.getOutputStream()).thenReturn(sink(call.body));
            HttpServletRequest request = mock(HttpServletRequest.class);
            when(request.getPathInfo()).thenReturn(ARTIFACT);
            JCRSessionWrapper session = readableRepository();
            long start = System.nanoTime();
            try (MockedStatic<JCRSessionFactory> factoryStatic = org.mockito.Mockito.mockStatic(JCRSessionFactory.class)) {
                JCRSessionFactory factory = mock(JCRSessionFactory.class);
                factoryStatic.when(JCRSessionFactory::getInstance).thenReturn(factory);
                when(factory.getCurrentUserSession("live")).thenReturn(session);
                proxy.doGet(request, call.response);
            } catch (RuntimeException e) {
                call.failure = e;
            }
            call.millis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            return call;
        });
    }

    /** A live session that can read the repository and whose catalogue lists no module (raw coordinates). */
    private static JCRSessionWrapper readableRepository() throws Exception {
        JCRSessionWrapper session = mock(JCRSessionWrapper.class);
        when(session.nodeExists(REPO_NODE)).thenReturn(true);
        JCRWorkspaceWrapper workspace = mock(JCRWorkspaceWrapper.class);
        QueryManagerWrapper queryManager = mock(QueryManagerWrapper.class);
        QueryWrapper query = mock(QueryWrapper.class);
        QueryResultWrapper result = mock(QueryResultWrapper.class);
        when(session.getWorkspace()).thenReturn(workspace);
        when(workspace.getQueryManager()).thenReturn(queryManager);
        when(queryManager.createQuery(anyString(), eq(Query.JCR_SQL2))).thenReturn(query);
        when(query.execute()).thenReturn(result);
        when(result.getNodes()).thenReturn(mock(JCRNodeIteratorWrapper.class));
        return session;
    }

    private static ServletOutputStream sink(ByteArrayOutputStream body) {
        return new ServletOutputStream() {
            @Override
            public boolean isReady() {
                return true;
            }

            @Override
            public void setWriteListener(WriteListener writeListener) {
                // not used: the proxy writes in blocking mode
            }

            @Override
            public void write(int b) {
                body.write(b);
            }

            @Override
            public void write(byte[] b, int off, int len) {
                body.write(b, off, len);
            }
        };
    }

    // ---------------------------------------------------------------------------- the upstream

    private void serve(HttpExchange exchange) throws IOException {
        requestsSeen.incrementAndGet();
        requestArrived.countDown();
        try {
            switch (upstream) {
                case FAST:
                    exchange.sendResponseHeaders(200, fastBody.length);
                    try (OutputStream out = exchange.getResponseBody()) {
                        out.write(fastBody);
                    }
                    break;
                case SLOW:
                    drip(exchange, 200, SLOW_BODY_BYTES);
                    break;
                case ANNOUNCED_OVERSIZE:
                    drip(exchange, 200, 4L * CAP);
                    break;
                case ERROR_WITH_SLOW_BODY:
                    drip(exchange, 404, SLOW_BODY_BYTES);
                    break;
                case UNANNOUNCED_OVERSIZE:
                default:
                    flood(exchange);
                    break;
            }
        } catch (IOException clientGone) {
            connectionDropped.countDown();
        } finally {
            exchange.close();
        }
    }

    /** Announces {@code length} bytes and sends one every 10 ms, until the test ends. */
    private void drip(HttpExchange exchange, int status, long length) throws IOException {
        exchange.sendResponseHeaders(status, length);
        OutputStream out = exchange.getResponseBody();
        for (long i = 0; i < length; i++) {
            out.write('S');
            out.flush();
            pace(10);
        }
    }

    /** Sends an unannounced (chunked) body far larger than the cap, as fast as the client reads. */
    private static void flood(HttpExchange exchange) throws IOException {
        exchange.sendResponseHeaders(200, 0);
        OutputStream out = exchange.getResponseBody();
        byte[] chunk = new byte[8 * 1024];
        for (int i = 0; i < 64 * 1024; i++) {
            out.write(chunk);
        }
    }

    /** Waits {@code millis} between two bytes; ends the drip at once when the test is over. */
    private void pace(long millis) throws IOException {
        try {
            if (upstreamStopped.await(millis, TimeUnit.MILLISECONDS)) {
                throw new IOException("the test is over");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted", e);
        }
    }
}
