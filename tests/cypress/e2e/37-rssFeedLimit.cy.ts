import {DocumentNode} from 'graphql';
import {createSite, deleteSite, publishAndWaitJobEnding, setNodeProperty} from '@jahia/cypress';

/**
 * SEC-876 — the module-list RSS feed (served anonymously at `<site>/feed.xml`) is cached for a day, but any
 * visitor forces a cache miss with an `ec` parameter. One miss must therefore not read, sort and render every
 * version of the store: the view lists the newest 50 published versions, newest first. The query filters on
 * the version's `published` flag, so the limit is not spent on drafts; StoreVisibility still drops the
 * versions of a draft module (spec 34).
 *
 * The fixture: one published module with 52 published versions, created one after the other so each one has
 * its own jcr:lastModified, then 3 draft versions, the newest of all. Without the limit the feed lists 52
 * items. With a limit that also counts the drafts, it lists 47. The expected items are computed from the
 * dates read back in LIVE, not assumed from the creation order.
 */
describe('The module-list RSS feed is bounded (SEC-876)', () => {
    const siteKey = 'rssFeedLimit';
    const repo = `/sites/${siteKey}/contents/modules-repository`;
    const moduleName = 'feedlimit';
    const modulePath = `${repo}/${moduleName}`;
    const rssUrl = `/en/sites/${siteKey}/contents/modules-repository.moduleList.rss`;

    const FEED_LIMIT = 50;
    const PUBLISHED_VERSIONS = 52;
    const DRAFT_VERSIONS = 3;

    const createForgeModule: DocumentNode = require('graphql-tag/loader!../fixtures/graphql/mutation/createForgeModule.graphql');
    const addNodeWithProps: DocumentNode = require('graphql-tag/loader!../fixtures/graphql/mutation/addNodeWithProperties.graphql');
    const getLiveVersionDates: DocumentNode = require('graphql-tag/loader!../fixtures/graphql/query/getLiveVersionDates.graphql');

    interface LiveVersion {
        name: string
        lastModified: number
        published: boolean
    }

    const addVersion = (version: string, published: boolean) => {
        cy.apollo({
            mutation: addNodeWithProps,
            variables: {
                parentPath: modulePath,
                name: `${moduleName}-${version}`,
                primaryNodeType: 'jnt:forgeModuleVersion',
                properties: [
                    {name: 'versionNumber', value: version},
                    {name: 'published', value: String(published)}
                ]
            }
        });
    };

    /** The names of the RSS items, in feed order. The item title is "<version node name>, <version number>". */
    const itemNames = (body: string): string[] =>
        body
            .split('<item>')
            .slice(1)
            .map(item => {
                const match = /<title>([^,<]*),/.exec(item);
                return match ? match[1] : '';
            });

    /** The versions as LIVE stores them, newest first. */
    const liveVersionsNewestFirst = () =>
        cy.apollo({query: getLiveVersionDates, variables: {path: modulePath}}).then(result => {
            const nodes = result.data.jcr.nodeByPath.children.nodes;
            const versions: LiveVersion[] = nodes.map(node => ({
                name: node.name,
                lastModified: Date.parse(node.lastModified.value),
                published: node.published?.value === 'true'
            }));
            return versions.sort((a, b) => b.lastModified - a.lastModified);
        });

    before(() => {
        cy.login();
        try {
            deleteSite(siteKey);
        } catch {
            // First run
        }

        createSite(siteKey, {
            languages: 'en',
            templateSet: 'jahia-store-template',
            serverName: 'localhost',
            locale: 'en'
        });
        cy.apollo({
            mutation: createForgeModule,
            variables: {parentPath: repo, name: moduleName, title: 'Feed limit'}
        });
        setNodeProperty(modulePath, 'groupId', 'org.cypress.feedlimit', 'en');
        setNodeProperty(modulePath, 'published', 'true', 'en');

        for (let n = 1; n <= PUBLISHED_VERSIONS; n++) {
            addVersion(`1.0.${n}`, true);
        }

        for (let n = 1; n <= DRAFT_VERSIONS; n++) {
            addVersion(`2.0.${n}`, false);
        }

        publishAndWaitJobEnding(`/sites/${siteKey}`, ['en']);
    });

    after(() => {
        cy.login();
        deleteSite(siteKey);
    });

    it('fixture: LIVE holds every version, and the drafts are the newest', () => {
        liveVersionsNewestFirst().then(versions => {
            expect(versions, 'versions in LIVE').to.have.length(PUBLISHED_VERSIONS + DRAFT_VERSIONS);
            expect(
                versions.filter(v => v.published),
                'published versions in LIVE'
            ).to.have.length(PUBLISHED_VERSIONS);
            expect(
                versions.slice(0, DRAFT_VERSIONS).every(v => !v.published),
                'the drafts are the newest versions'
            ).to.equal(true);
        });
    });

    it('lists the newest 50 published versions only, newest first', () => {
        liveVersionsNewestFirst().then(versions => {
            const published = versions.filter(v => v.published);
            expect(published[FEED_LIMIT - 1].lastModified, 'fixture: no tie at the limit').to.be.greaterThan(
                published[FEED_LIMIT].lastModified
            );
            const expected = published.slice(0, FEED_LIMIT).map(v => v.name);

            cy.logout();
            cy.request({url: rssUrl, failOnStatusCode: false}).then(res => {
                expect(res.status).to.equal(200);
                const names = itemNames(String(res.body));
                expect(names, 'the feed lists the newest published versions, in order').to.deep.equal(expected);
                expect(
                    names.some(name => name.startsWith(`${moduleName}-2.0.`)),
                    'no draft version'
                ).to.equal(false);
            });
        });
    });
});
