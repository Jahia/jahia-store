import { DocumentNode } from 'graphql'
import { createSite, createUser, deleteSite, deleteUser, grantRoles } from '@jahia/cypress'
import { createSharedCategory, deleteSharedCategory, SHARED_CATEGORIES_PATH } from '../support/sharedCategories'

/**
 * The shared category tree is changed only where the caller's own JCR rights allow it (SEC-1013).
 *
 * Jahia keeps categories in one tree, /sites/systemsite/categories, shared by every site. The store's
 * category operations are opened by `siteAdminForgeSettings` on ONE site, then ran in a system session,
 * so a site administrator could set their store's root to any shared category, even the top of the
 * tree, and add or delete categories that every other site uses. Now the caller must hold jcr:write on
 * the category: to set it as the root, and on each add and delete.
 *
 * The negative arms run as a real site administrator, never as root, which holds every right. Two
 * controls keep them honest:
 *   - actor control: the same user reads the store's category settings, so a refusal is not the site
 *     gate refusing everything;
 *   - positive control: once a server administrator grants the user `editor` on a category subtree,
 *     the user sets it as the root and adds and deletes categories in it.
 */
const setRootCategory: DocumentNode = require('graphql-tag/loader!../fixtures/graphql/mutation/setRootCategory.graphql')
const addForgeCategory: DocumentNode = require('graphql-tag/loader!../fixtures/graphql/mutation/addForgeCategory.graphql')
const deleteForgeCategory: DocumentNode = require('graphql-tag/loader!../fixtures/graphql/mutation/deleteForgeCategory.graphql')
const getCategorySettings: DocumentNode = require('graphql-tag/loader!../fixtures/graphql/query/getCategorySettings.graphql')
const getNodeByPath: DocumentNode = require('graphql-tag/loader!../fixtures/graphql/query/getNodeByPath.graphql')
const addNode: DocumentNode = require('graphql-tag/loader!../fixtures/graphql/mutation/addNodeForTest.graphql')
const grantNodeRoles: DocumentNode = require('graphql-tag/loader!../fixtures/graphql/mutation/grantNodeRoles.graphql')

type GqlResult = { errors?: readonly unknown[]; data?: Record<string, Record<string, unknown>> | null }

describe('Shared categories are changed only where the caller may write (SEC-1013)', () => {
    const siteKey = 'categoryCallerAclSite'
    const sitePath = `/sites/${siteKey}`
    const SITE_ADMIN = 'catsiteadmin'
    const SITE_ADMIN_PWD = 'Catsiteadmin#1234'
    const SHARED = 'cy-sec1013-shared'
    const DELEGATED = 'cy-sec1013-delegated'
    const sharedPath = `${SHARED_CATEGORIES_PATH}/${SHARED}`
    const delegatedPath = `${SHARED_CATEGORIES_PATH}/${DELEGATED}`
    let sharedUuid: string
    let victimUuid: string
    let delegatedUuid: string

    /** Run a GraphQL operation as the site administrator, without replacing root's client. */
    const asSiteAdmin = (options: Record<string, unknown>) =>
        cy
            .apolloClient({ username: SITE_ADMIN, password: SITE_ADMIN_PWD }, { setCurrentApolloClient: false })
            .apollo({ errorPolicy: 'all', fetchPolicy: 'no-cache', ...options })

    const expectDenied = (result: GqlResult, what: string) => {
        expect(result?.errors?.length ?? 0, `${what} is refused`).to.be.greaterThan(0)
    }

    /** The node's uuid read as root in EDIT, or null when it does not exist. */
    const uuidAt = (path: string) =>
        cy
            .apollo({ query: getNodeByPath, variables: { path }, errorPolicy: 'all', fetchPolicy: 'no-cache' })
            .then((res: GqlResult) => (res?.data?.jcr?.nodeByPath as { uuid?: string } | null)?.uuid ?? null)

    before(() => {
        cy.login()
        try {
            deleteSite(siteKey)
        } catch {
            // Ignore — first run.
        }

        createSite(siteKey, {
            languages: 'en',
            templateSet: 'jahia-store-template',
            serverName: 'categorycalleracl.local',
            locale: 'en',
        })
        createUser(SITE_ADMIN, SITE_ADMIN_PWD)
        grantRoles(sitePath, ['site-administrator'], SITE_ADMIN, 'USER')
        createSharedCategory(SHARED).then((uuid) => {
            sharedUuid = uuid
        })
        cy.apollo({
            mutation: addNode,
            variables: { parentPath: sharedPath, name: 'victim', primaryNodeType: 'jnt:category' },
        })
            .its('data.jcr.addNode.node.uuid')
            .then((uuid: string) => {
                victimUuid = uuid
            })
        createSharedCategory(DELEGATED).then((uuid) => {
            delegatedUuid = uuid
        })
    })

    after(() => {
        cy.login()
        deleteSite(siteKey)
        deleteUser(SITE_ADMIN)
        deleteSharedCategory(SHARED)
        deleteSharedCategory(DELEGATED)
    })

    it('actor control: the site administrator opens the store category settings of their site', () => {
        asSiteAdmin({ query: getCategorySettings, variables: { siteKey } }).then((res: GqlResult) => {
            expect(res?.errors, 'no error').to.be.undefined
            expect(res?.data?.forge?.categorySettings, 'settings').to.have.property('siteKey', siteKey)
        })
    })

    it('a site administrator cannot set a shared category they cannot write as the root', () => {
        uuidAt(SHARED_CATEGORIES_PATH).then((treeUuid) => {
            asSiteAdmin({ mutation: setRootCategory, variables: { siteKey, rootCategoryUuid: treeUuid } }).then(
                (res: GqlResult) => expectDenied(res, 'the top of the shared tree'),
            )
        })
        cy.then(() =>
            asSiteAdmin({ mutation: setRootCategory, variables: { siteKey, rootCategoryUuid: sharedUuid } }),
        ).then((res: GqlResult) => expectDenied(res, 'a shared category'))

        // Read with then(): its() keeps retrying on a null property, and null is the expected value here.
        cy.apollo({ query: getCategorySettings, variables: { siteKey }, fetchPolicy: 'no-cache' }).then(
            (res: GqlResult) => {
                const settings = res?.data?.forge?.categorySettings as { rootCategoryUuid?: string | null }
                expect(settings?.rootCategoryUuid, 'no root stored').to.equal(null)
            },
        )

        // Root may write the top of the tree, so the refusal above comes from the user's rights.
        uuidAt(SHARED_CATEGORIES_PATH).then((treeUuid) => {
            cy.apollo({ mutation: setRootCategory, variables: { siteKey, rootCategoryUuid: treeUuid } })
                .its('data.forge.setRootCategory')
                .should('equal', true)
        })
    })

    it('a root set by a server administrator does not let a site administrator add or delete where they cannot write', () => {
        cy.apollo({ mutation: setRootCategory, variables: { siteKey, rootCategoryUuid: sharedUuid } })
            .its('data.forge.setRootCategory')
            .should('equal', true)

        asSiteAdmin({ mutation: addForgeCategory, variables: { siteKey, name: 'cy-intruder' } }).then(
            (res: GqlResult) => expectDenied(res, 'the add'),
        )
        cy.then(() => asSiteAdmin({ mutation: deleteForgeCategory, variables: { siteKey, uuid: victimUuid } })).then(
            (res: GqlResult) => expectDenied(res, 'the delete'),
        )

        uuidAt(`${sharedPath}/victim`).should('equal', victimUuid)
        uuidAt(`${sharedPath}/cy-intruder`).should('equal', null)
    })

    it('positive control: with a role on a subtree, the site administrator sets it as the root and manages it', () => {
        cy.apollo({
            mutation: grantNodeRoles,
            variables: {
                workspace: 'EDIT',
                pathOrId: delegatedPath,
                principalType: 'USER',
                principalName: SITE_ADMIN,
                roleNames: ['editor'],
            },
        })
            .its('data.jcr.mutateNode.grantRoles')
            .should('equal', true)

        cy.then(() =>
            asSiteAdmin({ mutation: setRootCategory, variables: { siteKey, rootCategoryUuid: delegatedUuid } }),
        )
            .its('data.forge.setRootCategory')
            .should('equal', true)
        asSiteAdmin({ mutation: addForgeCategory, variables: { siteKey, name: 'cy-delegated-child' } })
            .its('data.forge.addCategory')
            .then((childUuid: string) => {
                uuidAt(`${delegatedPath}/cy-delegated-child`).should('equal', childUuid)
                asSiteAdmin({ mutation: deleteForgeCategory, variables: { siteKey, uuid: childUuid } })
                    .its('data.forge.deleteCategory')
                    .should('equal', true)
            })
        uuidAt(`${delegatedPath}/cy-delegated-child`).should('equal', null)
    })
})
