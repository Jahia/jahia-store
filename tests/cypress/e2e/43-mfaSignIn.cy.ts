import {Result} from 'axe-core';
import {
    addNode,
    createSite,
    createUser,
    deleteSite,
    deleteUser,
    enableModule,
    publishAndWaitJobEnding
} from '@jahia/cypress';
import {
    armTotpEnforcement,
    enableSiteTotp,
    fillOtp,
    flushHtmlCache,
    installMfaModules,
    removeMfaModules,
    resetMfaPolicy,
    setSignInPage
} from '../support/mfa';
import {totpCode} from '../support/totp';

/**
 * JAHIACOM-1752 — sign-in on a store that enforces TOTP.
 *
 * With TOTP enforced, the MFA modules refuse the credential POST to /cms/login, which is the
 * only thing the header sign-in form of jahia-store-template can do. The template set
 * therefore:
 *
 *  1. keeps the header form while Jahia resolves /cms/login as the login URL;
 *  2. renders a link to the configured sign-in page otherwise, with the current page as the
 *     return address;
 *  3. ships a "login" page template with no store header or footer, because the MFA login
 *     component renders its own <header>, <main> and <h1>;
 *  4. hides that page from the header navigation;
 *  5. shows a notice in place of the form to a public edge visitor, who is always a guest.
 *
 * The contexts below follow the order of a deployment: modules installed, then the sign-in
 * page, then the enforcement. Each one sets the whole configuration that it needs, so it also
 * runs alone. after() removes the enforcement and the modules: cy.login() posts to /cms/login
 * and only checks for a 302, which the MFA gate also answers, so a leftover enforcement
 * would turn every later spec into a guest without an error. The support file repairs the
 * policy that a killed run leaves (restoreNeutralMfaPolicy).
 *
 * The accounts under test are ordinary users. root is the JCR system user and proves
 * nothing about what a member of staff gets.
 */
describe('JAHIACOM-1752 — sign-in through the MFA page when TOTP is enforced', () => {
    const siteKey = 'mfasignin';
    const sitePath = `/sites/${siteKey}`;
    const home = `${sitePath}/home.html`;
    const signInPage = `${sitePath}/home/login.html`;

    const STAFF = 'mfa-staff';
    const STAFF_PWD = 'Staffmfa#1234';

    /** Server-rendered trigger of the header sign-in form (see Login.client.tsx). */
    const FORM_MARKER = 'aria-controls="login-panel"';
    /** Header link to the sign-in page. */
    const LINK_MARKER = 'data-login-link';
    /** Notice of the "login" template on the public edge. */
    const NOTICE_MARKER = 'data-login-unavailable';
    /** Username field of the MFA login component. */
    const MFA_FORM_MARKER = 'data-testid="login-username"';
    /** Header account menu, rendered for a signed-in user only. */
    const ACCOUNT_MARKER = 'data-account-name';

    const TIMEOUT_MS = 30000;
    const HEADER_POLL_MS = 1000;
    const TOTP_WINDOW_SECONDS = 30;
    /** WCAG 2.2 SC 2.5.5 (level AAA): a target is 44 by 44 CSS pixels at least. */
    const MIN_TARGET_PX = 44;

    // Same ladder as 20-accessibility: WCAG up to AAA, plus the landmark best practices.
    const AXE_RUN: {runOnly: {type: 'tag'; values: string[]}} = {
        runOnly: {
            type: 'tag',
            values: ['wcag2a', 'wcag2aa', 'wcag2aaa', 'wcag21a', 'wcag21aa', 'wcag21aaa', 'wcag22aa', 'best-practice']
        }
    };

    const logViolations = (violations: Result[]) => {
        cy.log(`a11y: ${violations.length} violation(s)`);
        violations.forEach(v => {
            cy.log(`[${v.impact}] ${v.id}: ${v.help}`);
            v.nodes.forEach(n => cy.log(`  → ${n.target.join(', ')}`));
        });
    };

    /** GET of a live page with the cookies of the current test, optionally from an edge. */
    const fetchPage = (url: string, edge?: string) =>
        cy.request({url, headers: edge ? {'X-Jahia-Edge': edge} : {}, failOnStatusCode: false});

    /** The credential POST that the header form and cy.login() both send. */
    const postPasswordLogin = () =>
        cy.request({
            method: 'POST',
            url: '/cms/login',
            form: true,
            body: {username: STAFF, password: STAFF_PWD, redirect: home},
            followRedirect: false
        });

    /**
     * Waits until React has hydrated a server-rendered element. The MFA form is rendered on
     * the server and exposes no "ready" marker: text typed before hydration is lost when
     * React takes over the inputs, and the form then posts an empty username. React attaches
     * a `__reactProps$…` key to each DOM node it owns, which is the signal read here.
     */
    const waitForHydration = (selector: string) =>
        cy.get(selector, {timeout: TIMEOUT_MS}).should($el => {
            const isHydrated = Object.keys($el[0]).some(key => key.startsWith('__reactProps'));
            expect(isHydrated, `${selector} is hydrated`).to.eq(true);
        });

    /**
     * Waits until the header of the home page carries the given sign-in entry, for a guest.
     * ConfigAdmin hands a changed login URL to its provider asynchronously, and Jahia caches
     * the header with the page: flush and read until the entry is the expected one.
     */
    const waitForHeaderEntry = (marker: string) => {
        cy.clearCookies();
        cy.waitUntil(
            () => {
                flushHtmlCache();
                return fetchPage(home).then(res => (res.body as string).includes(marker));
            },
            {
                errorMsg: `the header of ${home} does not carry ${marker}`,
                timeout: TIMEOUT_MS,
                interval: HEADER_POLL_MS
            }
        );
    };

    /** The configuration of a store with a sign-in page, and no enforced factor yet. */
    const configureSignInPage = () => {
        enableSiteTotp(siteKey);
        setSignInPage(signInPage);
        waitForHeaderEntry(LINK_MARKER);
    };

    /** Asserts the target size of a control. axe checks the 24 px of level AA only. */
    const haveTargetSize = ($control: JQuery<HTMLElement>) => {
        const {width, height} = $control[0].getBoundingClientRect();
        expect(height, 'height of the control').to.be.at.least(MIN_TARGET_PX);
        expect(width, 'width of the control').to.be.at.least(MIN_TARGET_PX);
    };

    const submitPassword = () => {
        waitForHydration('[data-testid="login-username"]');
        cy.get('[data-testid="login-username"]').type(STAFF).should('have.value', STAFF);
        cy.get('[data-testid="login-password"]').type(STAFF_PWD).should('have.value', STAFF_PWD);
        cy.get('[data-testid="login-submit"]').click();
    };

    /** TOTP counter of the test runner: the number of the current 30 s window. */
    const totpWindow = () => Math.floor(Date.now() / 1000 / TOTP_WINDOW_SECONDS);

    /**
     * Waits for the home page of the signed-in user, after a sign-in that navigates on its own.
     * The first command stands alone on purpose. The error logger of @jahia/cypress adds
     * commands when a page loads: they would run between a query and its `should`, and the
     * assertion would then read their result. The sign-in page has no account name.
     */
    const expectSignedInOnHome = () => {
        cy.contains('header [data-account-name]', STAFF, {timeout: TIMEOUT_MS});
        cy.location('pathname').should('eq', home);
    };

    before(() => {
        installMfaModules();
        // Start from a neutral policy, whatever the configuration files of the modules hold.
        resetMfaPolicy();
        // Both helpers accept a site or a user that does not exist.
        deleteSite(siteKey);
        deleteUser(STAFF);

        createSite(siteKey, {
            languages: 'en',
            templateSet: 'jahia-store-template',
            serverName: 'mfasignin.local',
            locale: 'en'
        });
        enableModule('mfa-factors-login-ui', siteKey);
        // The sign-in page: the "login" template of jahia-store-template, with the MFA login
        // component in its only area.
        addNode({
            parentPathOrId: `${sitePath}/home`,
            name: 'login',
            primaryNodeType: 'jnt:page',
            properties: [
                {name: 'jcr:title', value: 'Sign in', language: 'en'},
                {name: 'j:templateName', value: 'login'}
            ]
        });
        addNode({
            parentPathOrId: `${sitePath}/home/login`,
            name: 'main',
            primaryNodeType: 'jnt:contentList',
            properties: []
        });
        addNode({
            parentPathOrId: `${sitePath}/home/login/main`,
            name: 'authentication',
            primaryNodeType: 'totpui:authentication',
            properties: []
        });
        publishAndWaitJobEnding(sitePath, ['en']);
        createUser(STAFF, STAFF_PWD);
    });

    after(() => {
        // The last test ends signed in as an ordinary user. Drop that session, so that the
        // calls below are root's Basic auth and nothing else.
        cy.clearCookies();
        // First, and in one update: a failure further down must not leave TOTP enforced.
        resetMfaPolicy();
        flushHtmlCache();
        deleteSite(siteKey);
        deleteUser(STAFF);
        // Last: the other specs test a store without the MFA modules.
        removeMfaModules();
    });

    context('MFA modules installed, no sign-in page configured', () => {
        before(() => {
            waitForHeaderEntry(FORM_MARKER);
        });

        it('keeps the header sign-in form', () => {
            fetchPage(home).its('body').should('include', FORM_MARKER).and('not.include', LINK_MARKER);
        });

        it('does not list the sign-in page in the header navigation', () => {
            // Nothing links to the page yet: the header shows the form, and the navigation
            // must skip a page on the "login" template.
            fetchPage(home).its('body').should('not.include', '/home/login.html');
            // Control: a sibling page on the default template is listed.
            fetchPage(home).its('body').should('include', '/home/module-statuses.html');
        });

        it('signs a user in with the password alone, as before', () => {
            // Control for the refusal asserted once TOTP is enforced: the same POST works here.
            postPasswordLogin().then(res => {
                expect(res.status).to.eq(302);
                expect(res.headers.location).to.contain(home);
            });
            fetchPage(home).its('body').should('include', ACCOUNT_MARKER);
        });
    });

    context('sign-in page configured, TOTP enabled on the site', () => {
        before(() => {
            configureSignInPage();
        });

        it('turns the header sign-in entry into a link that returns to the current page', () => {
            cy.visit(home);
            cy.get('header [data-login-link]', {timeout: TIMEOUT_MS})
                .should('be.visible')
                .should(haveTargetSize)
                .invoke('attr', 'href')
                .then(href => {
                    const target = new URL(href as string, Cypress.config('baseUrl') as string);
                    expect(target.pathname, 'link target').to.eq(signInPage);
                    expect(target.searchParams.getAll('redirect'), 'return address').to.deep.eq([home]);
                });
            cy.get('header [aria-controls="login-panel"]').should('not.exist');
        });

        it('gives each page its own return address', () => {
            const statuses = `${sitePath}/home/module-statuses.html`;
            cy.visit(statuses);
            cy.get('header [data-login-link]', {timeout: TIMEOUT_MS})
                .invoke('attr', 'href')
                .then(href => {
                    const target = new URL(href as string, Cypress.config('baseUrl') as string);
                    expect(target.searchParams.getAll('redirect')).to.deep.eq([statuses]);
                });
        });

        it('renders the sign-in page with the MFA form and no store header or footer', () => {
            cy.visit(signInPage);
            cy.get('[data-testid="login-username"]', {timeout: TIMEOUT_MS}).should('be.visible');
            // The MFA component owns the landmarks: one <main>, one <h1>.
            cy.get('main').should('have.length', 1);
            cy.get('h1').should('have.length', 1);
            // None of the store chrome: skip link, <main> of Layout, footer, sign-in entry.
            cy.get('#store-main').should('not.exist');
            cy.get('a[href="#store-main"]').should('not.exist');
            cy.get('footer').should('not.exist');
            cy.get('[data-login-link]').should('not.exist');
            cy.title().should('include', 'Sign in');
            cy.get('html').should('have.attr', 'lang', 'en');
        });

        it('sign-in page has no WCAG 2.2 AAA violations', () => {
            cy.visit(signInPage);
            cy.get('[data-testid="login-username"]', {timeout: TIMEOUT_MS}).should('be.visible');
            cy.injectAxe();
            cy.checkA11y(undefined, AXE_RUN, logViolations);
        });

        it('header with the sign-in link has no WCAG 2.2 AAA violations', () => {
            cy.visit(home);
            cy.get('header [data-login-link]', {timeout: TIMEOUT_MS}).should('be.visible');
            cy.injectAxe();
            cy.checkA11y('header', AXE_RUN, logViolations);
        });

        it('shows a notice in place of the form to a public edge visitor', () => {
            // Control first: the trusted render carries the form, so the absence below is not
            // an empty or failed page.
            fetchPage(signInPage, 'vpn').its('body').should('include', MFA_FORM_MARKER);
            fetchPage(signInPage, 'public').then(res => {
                expect(res.status).to.eq(200);
                expect(res.body).to.include(NOTICE_MARKER);
                expect(res.body).to.not.include(MFA_FORM_MARKER);
                // The notice leads back to the store.
                expect(res.body).to.include(`href="${home}"`);
            });
        });

        it('keeps the public and the trusted sign-in page in separate cache entries', () => {
            // Interleaved on purpose, as in 27-edgeOrigin: one order alone would pass with a
            // shared cache entry.
            fetchPage(signInPage, 'public').its('body').should('include', NOTICE_MARKER);
            fetchPage(signInPage, 'vpn').its('body').should('include', MFA_FORM_MARKER).and('not.include', NOTICE_MARKER);
            fetchPage(signInPage, 'public').its('body').should('include', NOTICE_MARKER).and('not.include', MFA_FORM_MARKER);
            fetchPage(signInPage).its('body').should('include', MFA_FORM_MARKER);
        });

        it('offers no sign-in entry in the header on the public edge', () => {
            fetchPage(home, 'vpn').its('body').should('include', LINK_MARKER);
            fetchPage(home, 'public').its('body').should('not.include', LINK_MARKER).and('not.include', FORM_MARKER);
            fetchPage(home, 'vpn').its('body').should('include', LINK_MARKER);
        });

        it('public edge notice has no WCAG 2.2 AAA violations', () => {
            // The header is sent with the document request only, which is the one that renders.
            cy.visit(signInPage, {headers: {'X-Jahia-Edge': 'public'}});
            cy.get('[data-login-unavailable]', {timeout: TIMEOUT_MS}).should('be.visible');
            cy.get('main').should('have.length', 1);
            cy.get('h1').should('have.length', 1);
            cy.get('[data-login-unavailable] a').should('have.length', 1).should(haveTargetSize);
            cy.injectAxe();
            cy.checkA11y(undefined, AXE_RUN, logViolations);
        });
    });

    context('TOTP enforced', () => {
        before(() => {
            configureSignInPage();
            armTotpEnforcement();
        });

        it('refuses the password-only login that the header form would send', () => {
            // The same POST signed this user in before the enforcement (first context): the
            // credentials are valid, so the refusal comes from the MFA gate.
            postPasswordLogin().then(res => {
                expect(res.status).to.eq(302);
                expect(res.headers.location).to.contain(signInPage);
            });
            // No session came out of it: the page still renders for a guest.
            fetchPage(home).its('body').should('include', LINK_MARKER).and('not.include', ACCOUNT_MARKER);
        });

        it('enrolls a user at the first sign-in, then asks for a code at the next one', () => {
            // A user with no authenticator, also on a retry: an earlier attempt can have
            // enrolled this one, and the enrollment goes with the user.
            deleteUser(STAFF);
            createUser(STAFF, STAFF_PWD);

            // First sign-in, from the header link of the page the user reads.
            cy.visit(home);
            cy.get('header [data-login-link]', {timeout: TIMEOUT_MS}).click();
            cy.location('pathname', {timeout: TIMEOUT_MS}).should('eq', signInPage);
            submitPassword();

            // No factor yet and no grace period: enrollment on the same page.
            cy.get('[data-testid="enroll-qr"]', {timeout: TIMEOUT_MS}).should('be.visible');
            cy.get('[data-testid="enroll-secret"]')
                .invoke('text')
                .then(rawSecret => {
                    const secret = rawSecret.replace(/\s+/g, '');
                    expect(secret, 'displayed secret').to.have.length.greaterThan(10);
                    const enrollmentWindow = totpWindow();
                    fillOtp('enroll-code-input', totpCode(secret));
                    cy.get('[data-testid="enroll-backup-ack"]', {timeout: TIMEOUT_MS}).click();

                    // Back on the page the user left, signed in.
                    expectSignedInOnHome();

                    // Sign out with the header, as a user does. The toggle goes away when the
                    // logout navigation has replaced the page.
                    cy.get('header [data-account-toggle]').click();
                    cy.get('header [data-logout]').click();
                    cy.get('header [data-account-toggle]', {timeout: TIMEOUT_MS}).should('not.exist');

                    // Second sign-in: a code prompt, not a new enrollment.
                    cy.visit(home);
                    cy.get('header [data-login-link]', {timeout: TIMEOUT_MS}).click();
                    submitPassword();
                    cy.get('[data-testid="verification-code"]', {timeout: TIMEOUT_MS}).should('be.visible');
                    cy.get('[data-testid="enroll-qr"]').should('not.exist');
                    // The server refuses a code of the window that the enrollment consumed.
                    // Wait for the next window, then send its code.
                    cy.waitUntil(() => totpWindow() > enrollmentWindow, {
                        errorMsg: 'the TOTP window of the enrollment did not end',
                        timeout: 2 * TOTP_WINDOW_SECONDS * 1000,
                        interval: 1000
                    });
                    cy.then(() => fillOtp('verification-code', totpCode(secret)));
                    expectSignedInOnHome();
                });
        });
    });
});
