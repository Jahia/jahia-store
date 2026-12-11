import {DocumentNode} from 'graphql';
import {createSite, deleteSite, publishAndWaitJobEnding} from '@jahia/cypress';

/**
 * Verify that the JCR node types declared in jahia-store's definitions.cnd
 * are actually registered after the module is started. If the CND failed to
 * load (e.g. malformed definition, missing dependency) the bundle may still
 * be ACTIVE but its types will be silently missing — which is why this is a
 * distinct test from the bundle-state smoke check.
 */
describe('Forge node types registered', () => {
    const getNodeTypeByName: DocumentNode = require('graphql-tag/loader!../fixtures/graphql/query/getNodeTypeByName.graphql');

    before(() => {
        cy.login();
    });

    const primaryTypes = [
        'jnt:forgeModule',
        'jnt:forgePackage',
        'jnt:forgeModuleVersion',
        'jnt:forgePackageVersion',
        'jnt:forgeModulesList',
        'jnt:forgeMyModulesList',
        'jnt:forgeScreenshotsList',
        'jnt:forgeSettings',
        'jnt:review',
        'jnt:reviews',
        'jnt:addReview',
        'jnt:forgeModuleStatusList',
        'jnt:forgeModuleStatus'
    ];

    primaryTypes.forEach(typeName => {
        it(`registers primary type ${typeName}`, () => {
            cy.apollo({query: getNodeTypeByName, variables: {name: typeName}})
                .its('data.jcr.nodeTypeByName')
                .should((nt: { name: string; mixin: boolean }) => {
                    expect(nt, `node type ${typeName} should exist`).to.not.be.null;
                    expect(nt.name).to.equal(typeName);
                    expect(nt.mixin).to.equal(false);
                });
        });
    });

    const mixinTypes = ['jmix:forge', 'jmix:forgeElement', 'jmix:reviews', 'jmix:reportedReview'];

    mixinTypes.forEach(typeName => {
        it(`registers mixin type ${typeName}`, () => {
            cy.apollo({query: getNodeTypeByName, variables: {name: typeName}})
                .its('data.jcr.nodeTypeByName')
                .should((nt: { name: string; mixin: boolean }) => {
                    expect(nt, `mixin ${typeName} should exist`).to.not.be.null;
                    expect(nt.name).to.equal(typeName);
                    expect(nt.mixin).to.equal(true);
                });
        });
    });
});

describe('Module statuses of a store', () => {
    const getModuleStatuses: DocumentNode = require('graphql-tag/loader!../fixtures/graphql/query/getModuleStatuses.graphql');
    const getStatusFieldChoices: DocumentNode = require('graphql-tag/loader!../fixtures/graphql/query/getStatusFieldChoices.graphql');
    const setPropertyInWorkspace: DocumentNode = require('graphql-tag/loader!../fixtures/graphql/mutation/setPropertyInWorkspace.graphql');
    const deleteNodeInWorkspace: DocumentNode = require('graphql-tag/loader!../fixtures/graphql/mutation/deleteNodeInWorkspace.graphql');
    const addNodeInWorkspace: DocumentNode = require('graphql-tag/loader!../fixtures/graphql/mutation/addNodeInWorkspace.graphql');
    const getCreatableTypes: DocumentNode = require('graphql-tag/loader!../fixtures/graphql/query/getCreatableTypes.graphql');
    const siteKey = 'statusstore';
    const listPath = `/sites/${siteKey}/contents/module-statuses`;
    const statuses = ['community', 'community-reviewed', 'labs', 'supported', 'legacy'];

    type Status = {name: string; displayName: string; summary: {value: string} | null; definition: {value: string} | null};
    type Field = {name: string; valueConstraints: {value: {string: string}; displayValue: string}[]};

    const statusesIn = (workspace: string, language = 'en'): Cypress.Chainable<Status[]> =>
        cy.apollo({query: getModuleStatuses, variables: {listPath, workspace, language}}).its('data.jcr.nodeByPath.children.nodes');
    const setTitle = (status: string, value: string, language: string) =>
        cy.apollo({
            mutation: setPropertyInWorkspace,
            variables: {workspace: 'EDIT', pathOrId: `${listPath}/${status}`, name: 'jcr:title', value, language}
        });
    const runPatch = (): Cypress.Chainable<string> =>
        cy.executeGroovy('groovy/runModuleStatusPatch.groovy', {})
            .then(result => (typeof result === 'string' ? result : JSON.stringify(result)));

    before(() => {
        cy.login();
        try {
            deleteSite(siteKey);
        } catch {
            // ignore
        }

        // The import of the template set seeds the statuses of a new store.
        createSite(siteKey, {languages: 'en,fr', templateSet: 'jahia-store-template', serverName: 'statusstore.local', locale: 'en'});
        publishAndWaitJobEnding(`/sites/${siteKey}`, ['en', 'fr']);
    });

    after(() => {
        deleteSite(siteKey);
    });

    ['EDIT', 'LIVE'].forEach(workspace => {
        it(`gives a new store one status per value, with its texts, in the ${workspace} workspace`, () => {
            statusesIn(workspace).should((nodes: Status[]) => {
                expect(nodes.map(n => n.name)).to.deep.equal(statuses);
                const reviewed = nodes.find(n => n.name === 'community-reviewed');
                expect(reviewed.displayName).to.equal('Community (reviewed)');
                expect(reviewed.summary.value).to.contain('safe to use in production');
                expect(reviewed.definition.value).to.contain('<li>It passes the Jahia security scan');
            });
        });
    });

    it('translates the texts of each status in French', () => {
        cy.apollo({query: getModuleStatuses, variables: {listPath, workspace: 'LIVE', language: 'fr'}})
            .its('data.jcr.nodeByPath')
            .should((list: {displayName: string; children: {nodes: Status[]}}) => {
                expect(list.displayName).to.equal('Statuts des modules');
                const nodes = list.children.nodes;
                expect(nodes.map(n => n.name)).to.deep.equal(statuses);
                nodes.forEach(n => {
                    expect(n.displayName, `the French title of ${n.name}`).to.not.equal(n.name);
                    expect(n.summary?.value, `the French summary of ${n.name}`).to.not.be.empty;
                    expect(n.definition?.value, `the French definition of ${n.name}`).to.not.be.empty;
                });
                const supported = nodes.find(n => n.name === 'supported');
                expect(supported.summary.value).to.contain('Supporté officiellement par Jahia');
                expect(supported.definition.value).to.contain('l\'équipe support de Jahia vous aide');
            });
    });

    it('offers the status list in the contents folder of the store, and a status only in that list', () => {
        type Group = {name: string; children: {name: string}[]};
        const offered = (path: string): Cypress.Chainable<string[]> =>
            cy.apollo({query: getCreatableTypes, variables: {path}}).its('data.forms.contentTypesAsTree')
                .then((groups: Group[]) => groups.flatMap(g => [g.name, ...g.children.map(c => c.name)]));
        offered(`/sites/${siteKey}/contents`).should((types: string[]) => {
            expect(types).to.include('jnt:forgeModuleStatusList');
            expect(types).to.not.include('jnt:forgeModuleStatus');
        });
        offered(listPath).should((types: string[]) => expect(types).to.deep.equal(['jnt:forgeModuleStatus']));
    });

    describe('in the jContent status field of a new module of the store', () => {
        const english = ['Community', 'Community (reviewed)', 'Labs', 'Supported', 'Legacy'];
        // The import seeds the English titles in French too, so one French title differs here. German has no title.
        const labels: Record<string, string[]> = {
            en: english,
            fr: ['Community', 'Communauté (revue)', 'Labs', 'Supported', 'Legacy'],
            de: english
        };

        before(() => setTitle('community-reviewed', 'Communauté (revue)', 'fr'));
        after(() => setTitle('community-reviewed', 'Community (reviewed)', 'fr'));

        Object.keys(labels).forEach(language => {
            it(`offers the statuses of the store, labeled by their titles in ${language}`, () => {
                cy.apollo({query: getStatusFieldChoices, variables: {parentPath: `/sites/${siteKey}/contents/modules-repository`, language}})
                    .its('data.forms.createForm.sections')
                    .should(sections => {
                        const fields: Field[] = sections.flatMap(s => s.fieldSets).flatMap(fs => fs.fields);
                        const status = fields.find(f => f.name === 'status' || f.name.endsWith('_status'));
                        expect(status, 'the status field').to.not.be.undefined;
                        expect(status.valueConstraints.map(c => c.value.string)).to.deep.equal(statuses);
                        expect(status.valueConstraints.map(c => c.displayValue)).to.deep.equal(labels[language]);
                    });
            });
        });
    });

    describe('when the patch runs on a store with no status list, as on an upgrade', () => {
        const brokenKey = 'statusbroken';
        const brokenContents = `/sites/${brokenKey}/contents`;
        // A store created after the broken one, so the patch reaches it after the failure.
        const laterKey = 'statuslater';
        const laterList = `/sites/${laterKey}/contents/module-statuses`;
        let patchResult: string;

        before(() => {
            ['LIVE', 'EDIT'].forEach(workspace =>
                cy.apollo({mutation: deleteNodeInWorkspace, variables: {workspace, pathOrId: listPath}}));
            // A failed delete still yields from cy.apollo, so check that the list is gone before the patch runs.
            // cy.apollo gives null or undefined for a missing node, so the check is "not exist".
            ['EDIT', 'LIVE'].forEach(workspace =>
                cy.apollo({query: getModuleStatuses, variables: {listPath, workspace, language: 'en'}})
                    .its('data.jcr.nodeByPath').should('not.exist'));
            // A second store whose module-statuses is a text, which takes no status, so the patch fails on it alone.
            [brokenKey, laterKey].forEach(key => {
                try {
                    deleteSite(key);
                } catch {
                    // ignore
                }
            });

            createSite(brokenKey, {languages: 'en', templateSet: 'jahia-store-template', serverName: 'statusbroken.local', locale: 'en'});
            cy.apollo({mutation: deleteNodeInWorkspace, variables: {workspace: 'EDIT', pathOrId: `${brokenContents}/module-statuses`}});
            cy.apollo({
                mutation: addNodeInWorkspace,
                variables: {workspace: 'EDIT', parentPath: brokenContents, name: 'module-statuses', primaryNodeType: 'jnt:text'}
            });
            createSite(laterKey, {languages: 'en', templateSet: 'jahia-store-template', serverName: 'statuslater.local', locale: 'en'});
            publishAndWaitJobEnding(`/sites/${laterKey}`, ['en']);
            ['LIVE', 'EDIT'].forEach(workspace =>
                cy.apollo({mutation: deleteNodeInWorkspace, variables: {workspace, pathOrId: laterList}}));
            runPatch().then(result => {
                patchResult = result;
            });
        });

        after(() => {
            deleteSite(brokenKey);
            deleteSite(laterKey);
        });

        it('logs the manual fix of the store that it cannot change, and of no other store', () => {
            expect(patchResult).to.match(
                /^PATCH_ERROR=Cannot create the module statuses of the store \/sites\/statusbroken: its contents\/module-statuses is not a "Module statuses" list\. .*rename or delete that node, then create in the contents folder of the store a "Module statuses" list/);
            expect(patchResult).to.not.contain(' | ');
        });

        it('creates and publishes the statuses of a store that comes after the failed one', () => {
            ['EDIT', 'LIVE'].forEach(workspace => {
                cy.apollo({query: getModuleStatuses, variables: {listPath: laterList, workspace, language: 'en'}})
                    .its('data.jcr.nodeByPath.children.nodes')
                    .should((nodes: Status[]) => expect(nodes.map(n => n.name)).to.deep.equal(statuses));
            });
        });

        it('adds no status list to a site on another template set', () => {
            cy.apollo({query: getModuleStatuses, variables: {listPath: '/sites/systemsite/contents/module-statuses', workspace: 'EDIT', language: 'en'}})
                .its('data.jcr.nodeByPath').should('not.exist');
        });

        it('creates and publishes the statuses of the store, with their texts', () => {
            ['EDIT', 'LIVE'].forEach(workspace => {
                statusesIn(workspace).should((nodes: Status[]) => {
                    expect(nodes.map(n => n.name)).to.deep.equal(statuses);
                    expect(nodes.find(n => n.name === 'labs').summary.value).to.contain('proof of concept');
                });
            });
        });

        it('publishes the French texts of the list and of each status that it creates', () => {
            cy.apollo({query: getModuleStatuses, variables: {listPath, workspace: 'LIVE', language: 'fr'}})
                .its('data.jcr.nodeByPath')
                .should((list: {displayName: string; children: {nodes: Status[]}}) => {
                    expect(list.displayName).to.equal('Statuts des modules');
                    const nodes = list.children.nodes;
                    expect(nodes.find(n => n.name === 'labs').summary.value).to.contain('Preuve de concept de Jahia');
                    expect(nodes.find(n => n.name === 'legacy').definition.value).to.contain('Son dépôt de code est archivé');
                });
        });
    });

    describe('when the patch runs again', () => {
        before(() => {
            setTitle('community', 'Community (edited)', 'en');
            ['LIVE', 'EDIT'].forEach(workspace =>
                cy.apollo({mutation: deleteNodeInWorkspace, variables: {workspace, pathOrId: `${listPath}/legacy`}}));
            ['EDIT', 'LIVE'].forEach(workspace =>
                statusesIn(workspace).should((nodes: Status[]) => expect(nodes.map(n => n.name)).to.not.include('legacy')));
            runPatch().should('equal', 'RAN');
        });

        after(() => {
            setTitle('community', 'Community', 'en');
        });

        it('keeps the title that an administrator edited, and leaves that unpublished edit out of live', () => {
            statusesIn('EDIT').should((nodes: Status[]) => {
                expect(nodes.find(n => n.name === 'community').displayName).to.equal('Community (edited)');
            });
            // The patch publishes only the status it created, so live keeps the title of the last publication.
            statusesIn('LIVE').should((nodes: Status[]) => {
                expect(nodes.find(n => n.name === 'community').displayName).to.equal('Community');
            });
        });

        it('creates and publishes the status that an administrator deleted', () => {
            ['EDIT', 'LIVE'].forEach(workspace => {
                statusesIn(workspace).should((nodes: Status[]) => {
                    expect(nodes.map(n => n.name)).to.deep.equal(statuses);
                    const legacy = nodes.find(n => n.name === 'legacy');
                    expect(legacy.displayName).to.equal('Legacy');
                    expect(legacy.definition.value).to.contain('Its source repository is archived');
                });
            });
        });
    });
});
