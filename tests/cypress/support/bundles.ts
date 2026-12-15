/**
 * Reads the state of a bundle from Jahia's Module Management REST API:
 *   GET /modules/api/bundles/<symbolicName>/<osgiVersion>/_info
 */

/** State of a bundle on one cluster node. `message` replaces the states when the key resolves to no bundle. */
export interface BundleInfo {
    type?: string
    osgiState?: string
    moduleState?: string
    message?: string
}

export interface BundleReport {
    status: number
    /** One entry for each cluster node: exactly one on a single-node stack. */
    nodes: BundleInfo[]
}

interface BasicAuth {
    username: string
    password: string
}

/** The API accepts Basic auth only. */
const rootAuth = (): BasicAuth => ({username: 'root', password: Cypress.env('SUPER_USER_PASSWORD') as string});

/**
 * Asks every cluster node for the state of a bundle. Module Management answers 200 with
 * `{message, cause}` when the key resolves to no bundle, so the status alone does not tell
 * that the bundle is deployed.
 *
 * @param key `<symbolicName>/<osgiVersion>`
 */
export function fetchBundleReport(key: string, auth: BasicAuth = rootAuth()): Cypress.Chainable<BundleReport> {
    return cy
        .request({url: `/modules/api/bundles/${key}/_info`, auth, failOnStatusCode: false})
        .then(response => ({
            status: response.status,
            nodes: Object.values((response.body ?? {}) as Record<string, BundleInfo>)
        }));
}

/** True when the node reports an active OSGi bundle and a started Jahia module. */
export function isStartedModule(info: BundleInfo): boolean {
    return info.osgiState === 'ACTIVE' && info.moduleState === 'STARTED';
}
