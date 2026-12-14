import {DocumentNode} from 'graphql';
import gql from 'graphql-tag';
import {addUserToGroup, createGroup, createSite, createUser, deleteSite, deleteUser, getNodeByPath, grantRoles, publishAndWaitJobEnding, setNodeProperty} from '@jahia/cypress';
import {GitModule, GitRepositoryInJahia, gitModulesOf, storeBranchSetting, storeFiles, unregisterGitModule} from '../support/gitStore';
import {MyModulesPage} from '../page-object/MyModulesPage';
import {ModulePage} from '../page-object/ModulePage';

/**
 * The companies of a store (docs/companies.md): an administrator of the store settings names a
 * company, the group ids it allows, the Jahia groups that belong to it and the prefixes of the
 * git URLs it reads from. A member brings only what the company allows.
 *
 * Requires the JS build of jahia-store-template.
 */
describe('The companies of a store', () => {
    const siteKey = 'companies';
    const repo = `/sites/${siteKey}/contents/modules-repository`;
    const group = 'cy-company-developers';
    const secret = 'Cy-company-1234!';
    const member = {username: 'companydev', password: secret};
    const outsider = {username: 'companyout', password: secret};
    const repository = new GitRepositoryInJahia(siteKey, 'cy-company-module');
    const prefix = `${GitRepositoryInJahia.internalUrl()}/files/live/sites/${siteKey}/files/git`;
    const islandBundle = '/modules/jahia-store-template/dist/client/components/forge/GitRefreshButton.client.tsx.js';
    let storeBranchBefore = '';

    const createForgeModule: DocumentNode = require('graphql-tag/loader!../fixtures/graphql/mutation/createForgeModule.graphql');
    const addNodeWithProps: DocumentNode = require('graphql-tag/loader!../fixtures/graphql/mutation/addNodeWithProperties.graphql');
    const requestValidation: DocumentNode = require('graphql-tag/loader!../fixtures/graphql/mutation/forgeRequestValidation.graphql');

    const companiesQuery = gql`
        query ($siteKey: String!) {
            forge {
                companies(siteKey: $siteKey) {
                    id
                    name
                    groupIds
                    groups
                    gitUrlPrefixes
                }
            }
        }
    `;
    const aclQuery = gql`
        query ($path: String!) {
            jcr {
                nodeByPath(path: $path) {
                    primaryNodeType {
                        name
                    }
                    acl {
                        aclEntries {
                            principal {
                                name
                            }
                            role {
                                name
                            }
                            aclEntryType
                            inherited
                        }
                    }
                }
            }
        }
    `;

    const gitModule: GitModule = {
        name: 'cy-company-module',
        groupId: 'org.cypress.company.modules',
        title: 'Cypress Company Module',
        description: 'A module of a company.',
        versions: [{number: '1.0.0', artifact: 'https://downloads.example.com/cy-company-module-1.0.0.jar', date: '2026-01-15', notes: 'First release.'}]
    };

    /** A module of the member with one version, as an upload leaves it, with the group id given. */
    const uploadedModule = (name: string, groupId: string) => {
        cy.apollo({mutation: createForgeModule, variables: {parentPath: repo, name, title: name}});
        setNodeProperty(`${repo}/${name}`, 'groupId', groupId, 'en');
        cy.apollo({
            mutation: addNodeWithProps,
            variables: {
                parentPath: `${repo}/${name}`,
                name: `${name}-1.0.0`,
                primaryNodeType: 'jnt:forgeModuleVersion',
                properties: [{name: 'versionNumber', value: '1.0.0'}, {name: 'published', value: 'false'}]
            }
        });
        grantRoles(`${repo}/${name}`, ['owner'], member.username, 'USER');
    };

    const input = (id: string) => cy.get(`[data-company-form] input#${id}, [data-company-form] #${id} input`).first();
    const addValue = (id: string, value: string) => {
        input(id).clear().type(value);
        cy.get(`[data-company-add="${id}"]`).click();
        cy.get(`[data-company-form] [data-company-value="${value}"]`).should('exist');
    };

    const record = (name: string) =>
        getNodeByPath(`/sites/${siteKey}/contents/validations/${name}/1.0.0`, ['status', 'reason'], 'en', [], 'EDIT', {errorPolicy: 'all', fetchPolicy: 'no-cache'})
            .then(result => {
                const props: {name: string; value: string}[] = result.data.jcr.nodeByPath.properties;
                return Object.fromEntries(props.map(p => [p.name, p.value]));
            });

    before(function () {
        cy.request({url: islandBundle, failOnStatusCode: false}).then(res => {
            if (res.status !== 200) {
                cy.log('jahia-store-template JS module not deployed — skipping companies spec');
                this.skip();
            }
        });
        cy.login();
        unregisterGitModule(siteKey, gitModule.name);
        storeBranchSetting.read().then(branch => {
            storeBranchBefore = branch;
        });
        storeBranchSetting.write('');
        try {
            deleteSite(siteKey);
        } catch {
            // Ignore — first run.
        }

        createSite(siteKey, {languages: 'en', templateSet: 'jahia-store-template', serverName: 'companies.local', locale: 'en'});
        for (const user of [member, outsider]) {
            createUser(user.username, user.password, []);
            grantRoles(`/sites/${siteKey}`, ['store-developer'], user.username, 'USER');
        }

        createGroup(group, false, siteKey);
        addUserToGroup(member.username, group, siteKey);
        uploadedModule('allowed-module', 'org.cypress.company.modules');
        uploadedModule('foreign-module', 'com.elsewhere.modules');
        publishAndWaitJobEnding(`/sites/${siteKey}`, ['en']);
        repository.publish(storeFiles(gitModule));
    });

    after(() => {
        cy.login();
        unregisterGitModule(siteKey, gitModule.name);
        deleteSite(siteKey);
        deleteUser(member.username);
        deleteUser(outsider.username);
        storeBranchSetting.write(storeBranchBefore);
    });

    it('with no company, the store sets no rule: a version of any group id is validated', () => {
        cy.apolloClient(member, {log: false, setCurrentApolloClient: false})
            .apollo({mutation: requestValidation, variables: {siteKey, moduleName: 'foreign-module', version: '1.0.0'}})
            .its('data.forge.requestValidation.status').should('not.eq', 'rejected');
    });

    it('an administrator creates a company from the site settings: its node holds the values, and its group gets access to it', () => {
        cy.login();
        cy.visit(`/jahia/administration/${siteKey}/storeCompanies`);
        cy.get('[data-store-companies]', {timeout: 60000}).should('contain.text', 'No company yet');
        cy.get('[data-company-new]').click();
        input('company-name').type('Cypress Company');
        addValue('company-groupIds', 'org.cypress.company');
        input('company-groups').type('cy-company');
        cy.get('[data-company-search-groups]').click();
        cy.get(`[data-company-group="${group}"]`, {timeout: 20000}).click();
        cy.get(`[data-company-form] [data-company-value="${group}"]`).should('exist');
        addValue('company-gitUrlPrefixes', 'https://git.example.org/cypress');
        cy.get('[data-company-save]').click();
        cy.get('[data-company-status="success"]', {timeout: 20000}).should('contain.text', 'Cypress Company');
        cy.get('[data-company="cypress-company"]')
            .should('contain.text', 'org.cypress.company')
            .and('contain.text', group)
            .and('contain.text', 'https://git.example.org/cypress');

        cy.apollo({query: aclQuery, variables: {path: `/sites/${siteKey}/companies/cypress-company`}, fetchPolicy: 'no-cache'}).then(result => {
            const node = result.data.jcr.nodeByPath;
            expect(node.primaryNodeType.name).to.eq('jnt:forgeCompany');
            const direct = node.acl.aclEntries.filter((e: {inherited: boolean}) => !e.inherited);
            expect(direct.map((e: {principal: {name: string}; role: {name: string}; aclEntryType: string}) => `${e.aclEntryType} ${e.role.name} ${e.principal.name}`))
                .to.deep.eq([`GRANT reader ${group}`]);
        });
        // The folder of the company, which holds the data of its modules: its group edits it.
        cy.apollo({query: aclQuery, variables: {path: `/sites/${siteKey}/companies/cypress-company/modules`}, fetchPolicy: 'no-cache'}).then(result => {
            const node = result.data.jcr.nodeByPath;
            expect(node.primaryNodeType.name).to.eq('jnt:forgeGitCopyFolder');
            const direct = node.acl.aclEntries.filter((e: {inherited: boolean}) => !e.inherited);
            expect(direct.map((e: {principal: {name: string}; role: {name: string}; aclEntryType: string}) => `${e.aclEntryType} ${e.role.name} ${e.principal.name}`))
                .to.deep.eq([`GRANT editor ${group}`]);
        });
    });

    it('the administrator updates the company from the same page', () => {
        cy.login();
        cy.visit(`/jahia/administration/${siteKey}/storeCompanies`);
        cy.get('[data-company="cypress-company"] [data-company-edit]', {timeout: 60000}).click();
        cy.get('[data-company-form="cypress-company"]').should('exist');
        addValue('company-gitUrlPrefixes', prefix);
        cy.get('[data-company-save]').click();
        cy.get('[data-company-status="success"]', {timeout: 20000}).should('exist');
        cy.apollo({query: companiesQuery, variables: {siteKey}, fetchPolicy: 'no-cache'})
            .its('data.forge.companies.0')
            .should(company => {
                expect(company.name).to.eq('Cypress Company');
                expect(company.groupIds).to.deep.eq(['org.cypress.company']);
                expect(company.groups).to.deep.eq([group]);
                expect(company.gitUrlPrefixes).to.deep.eq(['https://git.example.org/cypress', prefix]);
            });
    });

    it('a member brings a group id of the company, and a version of another group id is invalidated', () => {
        const asMember = () => cy.apolloClient(member, {log: false, setCurrentApolloClient: false});
        asMember()
            .apollo({mutation: requestValidation, variables: {siteKey, moduleName: 'allowed-module', version: '1.0.0'}})
            .its('data.forge.requestValidation.status').should('not.eq', 'rejected');
        asMember()
            .apollo({mutation: requestValidation, variables: {siteKey, moduleName: 'foreign-module', version: '1.0.0'}})
            .its('data.forge.requestValidation.status').should('eq', 'rejected');
        cy.login();
        record('foreign-module').should(props => {
            expect(props.status).to.eq('rejected');
            expect(props.reason).to.contain('The company Cypress Company does not allow the group id com.elsewhere.modules');
        });
    });

    it('a user of no company registers no repository, and a member registers one under a prefix of the company only', () => {
        cy.login(outsider.username, outsider.password);
        MyModulesPage.visit(siteKey).registerRepositoryRefused(repository.url(), 'belongs to no company of the store');
        cy.logout();

        cy.login(member.username, member.password);
        MyModulesPage.visit(siteKey).registerRepositoryRefused('https://git.elsewhere.example/cy-company-module.git', 'The company Cypress Company does not allow the repository');
        // The form lists the groups of the member that a company names, and the one chosen names the folder.
        MyModulesPage.visit(siteKey);
        cy.get('[data-git-register-ready="true"] select[name="companyGroup"]', {timeout: 20000})
            .should('have.value', group)
            .find('option').should('have.length', 1).and('contain.text', 'Cypress Company');
        MyModulesPage.visit(siteKey).registerRepository(repository.url());
        cy.login();
        gitModulesOf(siteKey).should(modules => {
            const registered = (modules as unknown as {name: string; company: string; companyGroup: string}[]).find(m => m.name === gitModule.name);
            expect(registered, 'the registration').to.not.be.undefined;
            expect(registered.company).to.eq('cypress-company');
            expect(registered.companyGroup).to.eq(group);
        });
        // The data of the module is in the folder of the company, and nowhere else.
        getNodeByPath(`/sites/${siteKey}/companies/cypress-company/modules/${gitModule.groupId}.${gitModule.name}`, ['gitUrl'], 'en', [], 'EDIT', {fetchPolicy: 'no-cache'})
            .its('data.jcr.nodeByPath.properties.0.value').should('eq', repository.url());
        getNodeByPath(`/sites/${siteKey}/contents/git-store-data/${gitModule.name}`, [], 'en', [], 'EDIT', {errorPolicy: 'all', fetchPolicy: 'no-cache'})
            .its('data.jcr.nodeByPath').should('not.exist');
        // So are the validation records of its versions, in both workspaces.
        for (const workspace of ['EDIT', 'LIVE'] as const) {
            getNodeByPath(`/sites/${siteKey}/companies/cypress-company/modules/${gitModule.groupId}.${gitModule.name}/validations/1.0.0`, ['moduleName'], 'en', [], workspace, {fetchPolicy: 'no-cache'})
                .its('data.jcr.nodeByPath.properties.0.value').should('eq', gitModule.name);
        }

        getNodeByPath(`/sites/${siteKey}/contents/validations/${gitModule.name}`, [], 'en', [], 'EDIT', {errorPolicy: 'all', fetchPolicy: 'no-cache'})
            .its('data.jcr.nodeByPath').should('not.exist');
        // The owner still reads the validation of the version on the page of the module: the
        // version states no SHA-256, so the integrity step rejects it.
        cy.login(member.username, member.password);
        ModulePage.visit(siteKey, gitModule.name).openVersions().version('1.0.0').expectValidation('rejected');
    });

    it('a company whose folder holds the data of a module is not removed', () => {
        cy.login();
        cy.apollo({
            mutation: gql`mutation ($siteKey: String!) { forge { deleteCompany(siteKey: $siteKey, id: "cypress-company") } }`,
            variables: {siteKey},
            errorPolicy: 'all'
        }).then(result => {
            expect(result.errors?.[0]?.message).to.contain('remove these modules from the store first');
        });
        unregisterGitModule(siteKey, gitModule.name);
        for (const workspace of ['EDIT', 'LIVE'] as const) {
            getNodeByPath(`/sites/${siteKey}/companies/cypress-company/modules/${gitModule.groupId}.${gitModule.name}`, [], 'en', [], workspace, {errorPolicy: 'all', fetchPolicy: 'no-cache'})
                .its('data.jcr.nodeByPath').should('not.exist');
        }
    });

    it('the administrator removes the company, and its node goes', () => {
        cy.login();
        cy.visit(`/jahia/administration/${siteKey}/storeCompanies`);
        cy.on('window:confirm', () => true);
        cy.get('[data-company="cypress-company"] [data-company-delete]', {timeout: 60000}).click();
        cy.get('[data-company-status="success"]', {timeout: 20000}).should('exist');
        cy.get('[data-company="cypress-company"]').should('not.exist');
        cy.apollo({query: companiesQuery, variables: {siteKey}, fetchPolicy: 'no-cache'}).its('data.forge.companies').should('have.length', 0);
    });
});
