/**
 * Helpers for 43-mfaSignIn: install the MFA modules, drive their configuration and answer the
 * prompts of the MFA sign-in page.
 *
 * The MFA modules are NOT part of the provisioning manifest. A store without them is the
 * baseline that every other spec tests, so this spec installs them itself and leaves them
 * neutral (no login URL, nothing enforced) when it ends.
 */

/** Releases under test: the ones a deployment installs today. */
export const UPA_VERSION = '0.2.0';
export const MFA_VERSION = '0.4.0';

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

/** Symbolic name and version of each bundle that `installMfaModules` must leave started. */
const MFA_BUNDLES = [
    `user-password-authentication-api/${UPA_VERSION}`,
    `mfa-factors-extensions/${MFA_VERSION}`,
    `mfa-factors-totp/${MFA_VERSION}`,
    `mfa-factors-login-ui/${MFA_VERSION}`
];

const UPA_PID = 'org.jahia.modules.upa';
const MFA_PID = 'org.jahia.modules.mfa.extensions';
const MFA_SITE_FACTORY_PID = 'org.jahia.modules.mfa.extensions.site';

/** Time ConfigAdmin needs to hand a changed configuration to the MFA components. */
const CONFIG_DISPATCH_MS = 2000;
const INSTALL_TIMEOUT_MS = 300000;
const BUNDLE_START_TIMEOUT_MS = 60000;
const BUNDLE_POLL_MS = 2000;

interface BundleInfo {
    osgiState?: string
    moduleState?: string
}

type ProvisioningOperation = Record<string, unknown>;

/**
 * Waits for ConfigAdmin to hand a changed configuration to the MFA components. The update is
 * asynchronous and the modules expose no state to poll for it, so this is a fixed wait, as in
 * the tests of mfa-community-parent.
 */
function waitForConfigDispatch(): void {
    // eslint-disable-next-line cypress/no-unnecessary-waiting
    cy.wait(CONFIG_DISPATCH_MS);
}

/** Runs provisioning operations as root. The provisioning API accepts Basic auth only. */
function provision(operations: ProvisioningOperation[]): Cypress.Chainable<Cypress.Response<unknown>> {
    return cy.request({
        method: 'POST',
        url: '/modules/api/provisioning',
        auth: {user: 'root', pass: Cypress.env('SUPER_USER_PASSWORD') as string},
        headers: {'Content-Type': 'application/json'},
        body: operations,
        timeout: INSTALL_TIMEOUT_MS
    });
}

function editMfaPolicy(properties: Record<string, string>): void {
    provision([{editConfiguration: MFA_PID, properties}]);
    waitForConfigDispatch();
}

/** True when every cluster node reports the bundle as an active, started module. */
function isBundleStarted(key: string): Cypress.Chainable<boolean> {
    return cy
        .request({
            url: `/modules/api/bundles/${key}/_info`,
            auth: {user: 'root', pass: Cypress.env('SUPER_USER_PASSWORD') as string},
            failOnStatusCode: false
        })
        .then(response => {
            const nodes = Object.values((response.body ?? {}) as Record<string, BundleInfo>);
            return response.status === 200 && nodes.length > 0 &&
                nodes.every(info => info.osgiState === 'ACTIVE' && info.moduleState === 'STARTED');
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
            timeout: BUNDLE_START_TIMEOUT_MS,
            interval: BUNDLE_POLL_MS
        });
    });
    waitForConfigDispatch();
}

/** Sets the platform-wide sign-in page. `resetMfaPolicy` clears it. */
export function setSignInPage(loginUrl: string): void {
    editMfaPolicy({loginUrl});
}

/** Enables or disables the TOTP factor on one site. */
export function setSiteTotp(siteKey: string, isEnabled: boolean): void {
    provision([{
        editConfiguration: MFA_SITE_FACTORY_PID,
        configIdentifier: siteKey,
        properties: {siteKey, 'totp.enabled': String(isEnabled)}
    }]);
    waitForConfigDispatch();
}

/**
 * Enforces TOTP platform-wide, with no grace period.
 *
 * The Basic auth gate is opened in the same update. This harness authenticates its API calls
 * with Basic auth (createSite, addNode, the provisioning API): with the gate closed, the
 * spec could not call `resetMfaPolicy` and the policy would leak into the next run.
 * The gate itself is covered by the tests of mfa-community-parent.
 */
export function armTotpEnforcement(): void {
    editMfaPolicy({enforcedFactors: 'totp', graceDays: '0', 'loginGate.gateBasicAuth': 'false'});
}

/**
 * Back to a platform where the MFA modules change nothing: no enforced factor, no sign-in
 * page, and the Basic auth gate closed again (its default). One update, so that a failure
 * cannot leave half of it. Safe to call when nothing is set.
 */
export function resetMfaPolicy(): void {
    editMfaPolicy({enforcedFactors: '', graceDays: '0', loginUrl: '', 'loginGate.gateBasicAuth': 'true'});
}

/** Flushes the HTML caches: the cached store header keeps the previous login URL. */
export function flushHtmlCache(): void {
    cy.executeGroovy('groovy/flushOutputCaches.groovy').then(result => {
        expect(result, 'HTML cache flush').to.eq('FLUSHED');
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
