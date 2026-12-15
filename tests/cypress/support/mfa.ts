/**
 * Helpers for 43-mfaSignIn: install the MFA modules, drive their configuration and answer the
 * prompts of the MFA sign-in page.
 *
 * The MFA modules are NOT part of the provisioning manifest. A store without them is the
 * baseline that every other spec tests, so this spec installs them itself and removes them
 * when it ends. `restoreNeutralMfaPolicy` covers a run that never reached that end.
 *
 * ConfigAdmin hands a changed configuration to the MFA components asynchronously. No helper
 * here waits a fixed time for it. `armTotpEnforcement` and `resetMfaPolicy` poll the gate that
 * they change. `setSignInPage` and `enableSiteTotp` return at once, and their caller waits for
 * the state that it needs, as their comments say.
 */
import {fetchBundleReport, isStartedModule} from './bundles';

/** Releases under test: the ones a deployment installs today. */
const UPA_VERSION = '0.2.0';
const MFA_VERSION = '0.4.0';

/**
 * The login UI is a JavaScript module, published on the Jahia store and not on Nexus. The `js:`
 * prefix hands the package to the JavaScript modules engine: without it, Jahia refuses the
 * `.tgz` as "not a valid Jahia module JAR" and the provisioning call still answers 200.
 */
const LOGIN_UI_PACKAGE = 'js:' + [
    'https://store.jahia.com/files/live/sites/store/contents/modules-repository/org/jahia/community',
    'mfa-factors-login-ui',
    `mfa-factors-login-ui-${MFA_VERSION}`,
    `mfa-factors-login-ui-${MFA_VERSION}.tgz`
].join('/');

/** The bundle that holds the login gate and the login URL provider. */
const EXTENSIONS_BUNDLE = `mfa-factors-extensions/${MFA_VERSION}`;

/**
 * Symbolic name and version of each bundle that `installMfaModules` must leave started, in
 * the order of the installation: a module needs the ones before it.
 */
const MFA_BUNDLES = [
    `user-password-authentication-api/${UPA_VERSION}`,
    EXTENSIONS_BUNDLE,
    `mfa-factors-totp/${MFA_VERSION}`,
    `mfa-factors-login-ui/${MFA_VERSION}`
];

const UPA_PID = 'org.jahia.modules.upa';
const MFA_PID = 'org.jahia.modules.mfa.extensions';
const MFA_SITE_FACTORY_PID = 'org.jahia.modules.mfa.extensions.site';

const LOGIN_SERVLET = '/cms/login';
const HTTP_FOUND = 302;
const HTTP_FORBIDDEN = 403;

const INSTALL_TIMEOUT_MS = 300000;
const BUNDLE_TIMEOUT_MS = 60000;
const BUNDLE_POLL_MS = 2000;
const GATE_TIMEOUT_MS = 30000;
const GATE_POLL_MS = 500;

type ProvisioningOperation = Record<string, unknown>;

/**
 * Runs provisioning operations as root, with the time that the download of a module can take.
 * The script goes as a file: the command types an inline script as a list of string maps,
 * which an operation with a list or a nested map is not.
 */
function provision(operations: ProvisioningOperation[]): void {
    cy.runProvisioningScript({
        script: {fileContent: JSON.stringify(operations), type: 'application/json'},
        requestOptions: {timeout: INSTALL_TIMEOUT_MS}
    });
}

/** True when every cluster node reports the bundle as an active, started module. */
function isBundleStarted(key: string): Cypress.Chainable<boolean> {
    return fetchBundleReport(key).then(({status, nodes}) =>
        status === 200 && nodes.length > 0 && nodes.every(isStartedModule));
}

/**
 * True when a cluster node still holds the bundle, in any state. Module Management answers 200
 * for a key with no bundle, so another status is a failed probe, and not an absent bundle.
 */
function isBundleInstalled(key: string): Cypress.Chainable<boolean> {
    return fetchBundleReport(key).then(({status, nodes}) => {
        expect(status, `GET _info for ${key}`).to.equal(200);
        return nodes.some(info => Boolean(info?.osgiState));
    });
}

/**
 * Whether the MFA gate answers for the login servlet. With a factor enforced, the gate answers
 * a request with no credentials by a redirect to the sign-in page, or by 403 when there is no
 * such page. With no enforcement, Jahia answers with its own login form and no redirect.
 */
function isLoginGated(): Cypress.Chainable<boolean> {
    return cy
        .request({url: LOGIN_SERVLET, followRedirect: false, failOnStatusCode: false})
        .then(response => response.status === HTTP_FOUND || response.status === HTTP_FORBIDDEN);
}

/** Waits until the gate of the login servlet is closed (`true`) or open (`false`). */
function waitForLoginGate(isGated: boolean): void {
    // The gate is read as a guest: drop the session of an earlier test.
    cy.clearCookies();
    cy.waitUntil(() => isLoginGated().then(isNowGated => isNowGated === isGated), {
        errorMsg: `the MFA gate of ${LOGIN_SERVLET} is not ${isGated ? 'closed' : 'open'}`,
        timeout: GATE_TIMEOUT_MS,
        interval: GATE_POLL_MS
    });
}

/**
 * Installs UPA and the MFA factor modules, then sets the two UPA values a TOTP deployment
 * needs. UPA ships `loginUrl=/sites/systemSite/login.html`: left as is, its own provider
 * answers for every site and the store header links to a page that does not exist.
 */
export function installMfaModules(): void {
    provision([
        {
            installBundle: [
                `mvn:org.jahia.modules/user-password-authentication-api/${UPA_VERSION}`,
                `mvn:org.jahia.community/mfa-factors-extensions/${MFA_VERSION}`,
                `mvn:org.jahia.community/mfa-factors-totp/${MFA_VERSION}`
            ],
            autoStart: true,
            uninstallPreviousVersion: true
        },
        {installBundle: [LOGIN_UI_PACKAGE], autoStart: true, uninstallPreviousVersion: true},
        {editConfiguration: UPA_PID, properties: {loginUrl: '', mfaEnabledFactors: 'totp'}}
    ]);
    // The provisioning API answers 200 for a bundle it could not install: check each one.
    MFA_BUNDLES.forEach(key => {
        cy.waitUntil(() => isBundleStarted(key), {
            errorMsg: `bundle ${key} is not started`,
            timeout: BUNDLE_TIMEOUT_MS,
            interval: BUNDLE_POLL_MS
        });
    });
}

/**
 * Uninstalls the modules of `installMfaModules` and deletes the site configurations that
 * `enableSiteTotp` wrote, so that the next spec tests a store without the MFA modules.
 */
export function removeMfaModules(): void {
    cy.executeGroovy('groovy/deleteMfaSiteConfigurations.groovy').then(result => {
        expect(result, 'deletion of the MFA site configurations').to.match(/^DELETED=\d+$/);
    });
    // A module goes before the ones it needs.
    const lastFirst = [...MFA_BUNDLES].reverse();
    provision(lastFirst.map(key => ({uninstallBundle: key})));
    lastFirst.forEach(key => {
        cy.waitUntil(() => isBundleInstalled(key).then(isInstalled => !isInstalled), {
            errorMsg: `bundle ${key} is still installed`,
            timeout: BUNDLE_TIMEOUT_MS,
            interval: BUNDLE_POLL_MS
        });
    });
}

/**
 * Sets the platform-wide sign-in page. `resetMfaPolicy` clears it.
 *
 * The change shows in the header of a page once the login URL provider has it and the HTML
 * cache is flushed. The caller waits for the header that it expects.
 */
export function setSignInPage(loginUrl: string): void {
    provision([{editConfiguration: MFA_PID, properties: {loginUrl}}]);
}

/**
 * Enables the TOTP factor on one site. The value has an effect only once a factor is
 * enforced: `armTotpEnforcement` waits for the gate, which closes for an enabled site only.
 */
export function enableSiteTotp(siteKey: string): void {
    provision([{
        editConfiguration: MFA_SITE_FACTORY_PID,
        configIdentifier: siteKey,
        properties: {siteKey, 'totp.enabled': 'true'}
    }]);
}

/**
 * Enforces TOTP platform-wide, with no grace period, and waits until the gate of the login
 * servlet is closed.
 *
 * The Basic auth gate is opened in the same update. This harness authenticates its API calls
 * with Basic auth (createSite, addNode, the provisioning API): with the gate closed, the
 * spec could not call `resetMfaPolicy` and the policy would leak into the next run.
 * The gate itself is covered by the tests of mfa-community-parent.
 */
export function armTotpEnforcement(): void {
    provision([{
        editConfiguration: MFA_PID,
        properties: {enforcedFactors: 'totp', graceDays: '0', 'loginGate.gateBasicAuth': 'false'}
    }]);
    waitForLoginGate(true);
}

/**
 * Back to a platform where the MFA modules change nothing: no enforced factor, no sign-in
 * page, and the Basic auth gate closed again (its default). One update, so that a failure
 * cannot leave half of it. Waits until the gate of the login servlet is open. Safe to call
 * when nothing is set.
 */
export function resetMfaPolicy(): void {
    provision([{
        editConfiguration: MFA_PID,
        properties: {enforcedFactors: '', graceDays: '0', loginUrl: '', 'loginGate.gateBasicAuth': 'true'}
    }]);
    waitForLoginGate(false);
}

/** Flushes the HTML caches: the cached store header keeps the previous login URL. */
export function flushHtmlCache(): void {
    cy.executeGroovy('groovy/flushOutputCaches.groovy').then(result => {
        expect(result, 'HTML cache flush').to.eq('FLUSHED');
    });
}

/**
 * Repairs the store after a run of 43-mfaSignIn that was killed before its `after()`. The
 * support file calls it at the start of every spec file.
 *
 * Such a run can leave TOTP enforced. `cy.login()` posts to the login servlet and only checks
 * for a 302, which the MFA gate also answers: every spec would then run as a guest with no
 * error. On a store with no MFA module, which is what a complete run leaves, this costs one
 * request.
 */
export function restoreNeutralMfaPolicy(): void {
    isBundleInstalled(EXTENSIONS_BUNDLE).then(isLeftOver => {
        if (!isLeftOver) {
            return;
        }

        cy.log('MFA modules left by an earlier run of 43-mfaSignIn: resetting their policy');
        resetMfaPolicy();
        flushHtmlCache();
    });
}

/**
 * Types a code in the segmented one-time-code input of the sign-in page: one box for each
 * digit (`<group>-<index>`), verified by the page when the last box is filled.
 */
export function fillOtp(groupTestId: string, code: string): void {
    code.split('').forEach((digit, index) => {
        cy.get(`[data-testid="${groupTestId}-${index}"]`).type(digit);
    });
}
