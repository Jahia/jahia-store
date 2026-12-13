import {DocumentNode} from 'graphql';
import {createSite, createUser, deleteSite, deleteUser, grantRoles} from '@jahia/cypress';

/**
 * The store's role screen grants roles to existing users and groups only (SEC-1016).
 *
 * `forge { grantRole }` wrote an ACL entry for any principal name, and `forge { manageRolesSettings }`
 * then ran one JCR query per entry to find its display name. A site administrator who stored 24
 * fabricated principals made the screen about 100 times slower. Jahia's own `grantRoles` mutation
 * already refuses an unknown user; the store now does the same, and its read resolves names in batches.
 *
 * The arms run as a real site administrator, never as root. Two controls keep them honest:
 *   - actor control: the same user reads the store roles of the site, so a refusal is not the site
 *     gate refusing everything;
 *   - positive control: the same user grants `reader` to a user and to a group that exist. Each refused
 *     grant below sends the same role and the same principal type as one of these, so the name is the
 *     only input that differs. Jahia's GraphQL error handler hides the server message ("No such user
 *     or group") from the client, so this pairing, and the entry that is not written, are what tie the
 *     refusal to the name.
 * Entries written before the fix stay listed and can still be revoked.
 *
 * The arms run in order and share the site: the last one expects the member the positive control granted.
 */
const grantSiteRole: DocumentNode = require('graphql-tag/loader!../fixtures/graphql/mutation/grantSiteRole.graphql');
const revokeSiteRole: DocumentNode = require('graphql-tag/loader!../fixtures/graphql/mutation/revokeSiteRole.graphql');
const getManageRolesSettings: DocumentNode = require('graphql-tag/loader!../fixtures/graphql/query/getManageRolesSettings.graphql');

type GqlMember = { name: string; type: string; displayName: string }
type GqlRole = { role: string; members: GqlMember[] }
type GqlResult = { errors?: readonly unknown[]; data?: Record<string, Record<string, unknown>> | null }

describe('Store roles are granted to existing users and groups only (SEC-1016)', () => {
    const siteKey = 'grantRolePrincipalSite';
    const sitePath = `/sites/${siteKey}`;
    const SITE_ADMIN = 'rolesiteadmin';
    const SITE_ADMIN_PWD = 'Rolesiteadmin#1234';
    const MEMBER = 'rolemember';
    const MEMBER_PWD = 'Rolemember#1234';
    const GHOST = 'sec1016-ghost';
    const STALE = ['sec1016-stale0', 'sec1016-stale1', 'sec1016-stale2'];

    /** Run a GraphQL operation as the site administrator, without replacing root's client. */
    const asSiteAdmin = (options: Record<string, unknown>) =>
        cy
            .apolloClient({username: SITE_ADMIN, password: SITE_ADMIN_PWD}, {setCurrentApolloClient: false})
            .apollo({errorPolicy: 'all', fetchPolicy: 'no-cache', ...options});

    const grantAsSiteAdmin = (role: string, principalName: string, principalType: 'USER' | 'GROUP') =>
        asSiteAdmin({mutation: grantSiteRole, variables: {siteKey, role, principalName, principalType}});

    /**
     * The names of one store role's members, of one principal type or of both, read as root so the
     * answer does not depend on the actor.
     */
    const membersOf = (role: string, type?: 'USER' | 'GROUP'): Cypress.Chainable<string[]> =>
        cy
            .apollo({query: getManageRolesSettings, variables: {siteKey}, errorPolicy: 'all', fetchPolicy: 'no-cache'})
            .then((res: GqlResult) => {
                const settings = res?.data?.forge?.manageRolesSettings as { roles: GqlRole[] } | null;
                expect(settings, 'the store roles of the site').to.not.equal(null);
                const entry = settings.roles.find(r => r.role === role);
                const members: GqlMember[] = entry ? entry.members : [];
                return members.filter(m => !type || m.type === type).map(m => m.name);
            });

    before(() => {
        cy.login();
        try {
            deleteSite(siteKey);
        } catch {
            // Ignore — first run.
        }

        createSite(siteKey, {
            languages: 'en',
            templateSet: 'jahia-store-template',
            serverName: 'grantroleprincipal.local',
            locale: 'en'
        });
        createUser(SITE_ADMIN, SITE_ADMIN_PWD);
        createUser(MEMBER, MEMBER_PWD);
        grantRoles(sitePath, ['site-administrator'], SITE_ADMIN, 'USER');
    });

    after(() => {
        cy.login();
        deleteSite(siteKey);
        deleteUser(SITE_ADMIN);
        deleteUser(MEMBER);
    });

    it('actor control: the site administrator reads the store roles of their site', () => {
        asSiteAdmin({query: getManageRolesSettings, variables: {siteKey}}).then((res: GqlResult) => {
            expect(res?.errors, 'no error').to.be.undefined;
            expect(res?.data?.forge?.manageRolesSettings, 'settings').to.have.property('siteKey', siteKey);
        });
    });

    it('positive control: the site administrator grants a role to a user and a group that exist', () => {
        grantAsSiteAdmin('reader', MEMBER, 'USER').then((res: GqlResult) => {
            expect(res?.errors, 'no error').to.be.undefined;
            expect(res?.data?.forge?.grantRole, 'granted').to.equal(true);
        });
        grantAsSiteAdmin('reader', 'site-privileged', 'GROUP').then((res: GqlResult) => {
            expect(res?.errors, 'no error').to.be.undefined;
            expect(res?.data?.forge?.grantRole, 'granted').to.equal(true);
        });
        membersOf('reader', 'USER').should('include', MEMBER);
        membersOf('reader', 'GROUP').should('include', 'site-privileged');
    });

    it('a site administrator cannot grant a role to a user that does not exist, and no entry is written', () => {
        // Same role and type as the positive control's user grant: only the name differs.
        grantAsSiteAdmin('reader', GHOST, 'USER').then((res: GqlResult) => {
            expect(res?.errors?.length ?? 0, 'the grant is refused').to.be.greaterThan(0);
            expect(res?.data?.forge?.grantRole ?? null, 'nothing granted').to.equal(null);
        });
        membersOf('reader').should('not.include', GHOST);
    });

    it('a site administrator cannot grant a role to a group that does not exist, even one named like a user', () => {
        // Same role and type as the positive control's group grant: only the name differs, and it is a user's.
        grantAsSiteAdmin('reader', MEMBER, 'GROUP').then((res: GqlResult) => {
            expect(res?.errors?.length ?? 0, 'the grant is refused').to.be.greaterThan(0);
            expect(res?.data?.forge?.grantRole ?? null, 'nothing granted').to.equal(null);
        });
        membersOf('reader', 'GROUP').should('not.include', MEMBER);
    });

    it('entries written before the fix stay listed, and the site administrator can still revoke them', () => {
        cy.executeGroovy('groovy/seedStaleSiteGrants.groovy', {
            SITE_PLACEHOLDER: siteKey,
            NAMES_PLACEHOLDER: STALE.join(' ')
        }).then(result => {
            const text = typeof result === 'string' ? result : JSON.stringify(result);
            expect(text, 'the stale entries were written').to.equal(`SEEDED=${STALE.join(' ')}`);
        });
        membersOf('reader').should('include.members', STALE);

        asSiteAdmin({
            mutation: revokeSiteRole,
            variables: {siteKey, role: 'reader', principalName: STALE[0], principalType: 'USER'}
        }).then((res: GqlResult) => {
            expect(res?.errors, 'no error').to.be.undefined;
        });
        membersOf('reader').then((readers: string[]) => {
            expect(readers, 'the revoked entry is gone').to.not.include(STALE[0]);
            expect(readers, 'the other stale entries are still listed').to.include.members(STALE.slice(1));
            expect(readers, 'the real member is still listed').to.include(MEMBER);
        });
    });
});
