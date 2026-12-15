import gql from 'graphql-tag';
import {createSite, createUser, deleteSite, deleteUser, getNodeByPath, grantRoles, publishAndWaitJobEnding} from '@jahia/cypress';
import {GitModule, GitRepositoryInJahia, proxyUrl, publishArtefact, storeBranchSetting, storeFiles, unregisterGitModule} from '../support/gitStore';
import {answerCheck, approveVersion, setApprovalRequired, validationOf} from '../support/validation';
import {MyModulesPage} from '../page-object/MyModulesPage';
import {ModulePage} from '../page-object/ModulePage';
import {ValidationDashboardPage} from '../page-object/ValidationDashboardPage';
import {Catalogue} from '../page-object/Catalogue';

/**
 * The archive of a git-backed module is on another host, and the store answers for it
 * (docs/git-backed-modules.md, Downloads): every download goes through the store, and a version
 * is validated with the SHA-256 it states. A version that states none is rejected, one whose
 * archive has another SHA-256 is rejected and never served, and a version that changes its
 * archive after its validation leaves the public until it is validated again.
 */
describe('Integrity of the archives of a git-backed module', () => {
    const siteKey = 'artefactintegrity';
    const developer = {username: 'integritydev', password: 'Integrity-dev-2026'};
    const islandBundle = '/modules/jahia-store-template/dist/client/components/forge/RequestValidationButton.client.tsx.js';
    const repository = new GitRepositoryInJahia(siteKey, 'cy-checked-module');

    const firstArchive = 'cy artefact, first content\n';
    const firstSha256 = 'bd873124c89f5ecf0e97103b23b2671514d5f7024a0a1c18b9aabb5cf6710c37';
    const secondArchive = 'cy artefact, second content\n';
    const secondSha256 = 'cf907fdbb475738df90e82fc5534deb0a2339f102fd88e1af4f51fc971dfe28b';

    let storeBranchBefore = '';
    let checkedModule: GitModule;
    let checkedModuleWithAnotherArchive: GitModule;

    const integrityOf = (version: string) =>
        validationOf(siteKey, checkedModule.name, version).then(record => ({
            status: record.status,
            integrity: record.checks.find(check => check.key === 'integrity')
        }));

    before(function () {
        cy.request({url: islandBundle, failOnStatusCode: false}).then(res => {
            if (res.status !== 200) {
                cy.log('jahia-store-template JS module not deployed — skipping the integrity spec');
                this.skip();
            }
        });
        cy.login();
        unregisterGitModule(siteKey, 'cy-checked-module');
        storeBranchSetting.read().then(branch => {
            storeBranchBefore = branch;
        });
        storeBranchSetting.write('');
        try {
            deleteSite(siteKey);
        } catch {
            // Ignore — first run.
        }

        createSite(siteKey, {languages: 'en', templateSet: 'jahia-store-template', serverName: 'integrity.local', locale: 'en'});
        createUser(developer.username, developer.password);
        grantRoles(`/sites/${siteKey}`, ['store-developer'], developer.username, 'USER');
        publishAndWaitJobEnding(`/sites/${siteKey}`, ['en']);

        const first = publishArtefact(siteKey, 'cy-checked-module-first.jar', firstArchive);
        const second = publishArtefact(siteKey, 'cy-checked-module-second.jar', secondArchive);
        checkedModule = {
            name: 'cy-checked-module',
            groupId: 'org.example.checked',
            title: 'Cypress Checked Module',
            description: 'A module whose archives the store checks.',
            versions: [
                {number: '1.2.0', artifact: first, sha256: secondSha256, date: '2026-03-01', notes: 'States the SHA-256 of another archive.'},
                {number: '1.1.0', artifact: first, date: '2026-02-01', notes: 'States no SHA-256.'},
                {number: '1.0.0', artifact: first, sha256: firstSha256, date: '2026-01-01', notes: 'States the SHA-256 of its archive.'}
            ]
        };
        // The repository replaces the archive of 1.0.0 and states the SHA-256 of the new one.
        checkedModuleWithAnotherArchive = {
            ...checkedModule,
            versions: checkedModule.versions.map(v => (v.number === '1.0.0' ? {...v, artifact: second, sha256: secondSha256} : v))
        };
        repository.publish(storeFiles(checkedModule));
        setApprovalRequired(true);
    });

    after(() => {
        cy.login();
        cy.apolloClient();
        setApprovalRequired(false);
        unregisterGitModule(siteKey, 'cy-checked-module');
        deleteSite(siteKey);
        deleteUser(developer.username);
        storeBranchSetting.write(storeBranchBefore);
    });

    it('the registration checks every archive: the stated SHA-256 passes, a missing one and another one are rejected', () => {
        cy.login(developer.username, developer.password);
        MyModulesPage.visit(siteKey).registerRepository(repository.url()).module(checkedModule.title).expectReadFromGit();
        cy.login();
        integrityOf('1.0.0').should(v => {
            expect(v.integrity.status).to.equal('approved');
            expect(v.integrity.comments.join(' ')).to.contain(firstSha256);
            expect(v.status).to.equal('review');
        });
        integrityOf('1.1.0').should(v => {
            expect(v.integrity.status).to.equal('rejected');
            expect(v.integrity.comments.join(' ')).to.contain('states no sha256');
            expect(v.status).to.equal('rejected');
        });
        integrityOf('1.2.0').should(v => {
            expect(v.integrity.status).to.equal('rejected');
            expect(v.integrity.comments.join(' ')).to.contain(firstSha256).and.to.contain(secondSha256);
            expect(v.status).to.equal('rejected');
        });
    });

    it('an approval of the other checks does not publish a version whose archive is not the stated one', () => {
        cy.login();
        approveVersion(siteKey, checkedModule.name, '1.1.0');
        approveVersion(siteKey, checkedModule.name, '1.2.0');
        integrityOf('1.1.0').its('status').should('eq', 'rejected');
        integrityOf('1.2.0').its('status').should('eq', 'rejected');
        cy.logout();
        ModulePage.visit(siteKey, checkedModule.name).expectNoVersions();
    });

    it('the store never serves an archive that has another SHA-256 than the stated one', () => {
        cy.login();
        cy.request({url: proxyUrl(siteKey, checkedModule, '1.2.0'), failOnStatusCode: false}).its('status').should('eq', 502);
    });

    it('once approved, a visitor downloads the version from the store, and gets the checked archive', () => {
        cy.login();
        approveVersion(siteKey, checkedModule.name, '1.0.0');
        integrityOf('1.0.0').its('status').should('eq', 'approved');
        cy.logout();
        ModulePage.visit(siteKey, checkedModule.name).expectDownloadOf('1.0.0', proxyUrl(siteKey, checkedModule, '1.0.0'));
        ModulePage.visit(siteKey, checkedModule.name).openVersions().expectCount(1).expectAbsent('1.1.0').expectAbsent('1.2.0');
        Catalogue.of(siteKey).expectVersions(checkedModule.name, ['1.0.0']);
        cy.request(proxyUrl(siteKey, checkedModule, '1.0.0')).its('body').should('eq', firstArchive);

        // The store kept the archive it checked, and serves that one: a download calls no other host.
        cy.login();
        getNodeByPath(`/sites/${siteKey}/contents/git-store-data/${checkedModule.groupId}.${checkedModule.name}/1.0.0`, ['sha256'], 'en', [], 'EDIT', {fetchPolicy: 'no-cache'})
            .its('data.jcr.nodeByPath.properties.0.value').should('eq', firstSha256);
        getNodeByPath(`/sites/${siteKey}/contents/git-store-data/${checkedModule.groupId}.${checkedModule.name}/1.2.0`, [], 'en', [], 'EDIT', {errorPolicy: 'all', fetchPolicy: 'no-cache'})
            .its('data.jcr.nodeByPath').should('not.exist');

        // The host loses the archive: the store still serves the one it kept.
        const hosted = `/sites/${siteKey}/files/artefacts/cy-checked-module-first.jar`;
        for (const workspace of ['EDIT', 'LIVE']) {
            cy.apollo({
                mutation: gql`mutation ($path: String!, $workspace: Workspace!) { jcr(workspace: $workspace) { deleteNode(pathOrId: $path) } }`,
                variables: {path: hosted, workspace}
            });
        }

        cy.request({url: `/files/live${hosted}`, failOnStatusCode: false}).its('status').should('eq', 404);
        cy.logout();
        cy.request(proxyUrl(siteKey, checkedModule, '1.0.0')).its('body').should('eq', firstArchive);
    });

    it('the developer who registered the module neither approves a version nor deletes an archive by a write of their own', () => {
        const data = `/sites/${siteKey}/contents/git-store-data/${checkedModule.groupId}.${checkedModule.name}`;
        const record = `/sites/${siteKey}/contents/validations/${checkedModule.name}/1.2.0`;
        const attempts: {document: string; path: string}[] = [
            {document: 'mutateNode(pathOrId: $path) { mutateProperty(name: "status") { setValue(value: "approved") } }', path: record},
            {document: 'deleteNode(pathOrId: $path)', path: record},
            {document: 'deleteNode(pathOrId: $path)', path: `${data}/1.0.0`},
            {document: 'mutateNode(pathOrId: $path) { mutateProperty(name: "gitUrl") { setValue(value: "https://rogue.example.com/repo") } }', path: data},
            {document: 'addNode(parentPathOrId: $path, name: "rogue", primaryNodeType: "jnt:forgeGitCopy") { uuid }', path: `/sites/${siteKey}/contents/git-store-data`}
        ];
        for (const {document, path} of attempts) {
            for (const workspace of ['EDIT', 'LIVE']) {
                cy.apolloClient(developer, {log: false, setCurrentApolloClient: false})
                    .apollo({mutation: gql`mutation ($path: String!) { jcr(workspace: ${workspace}) { ${document} } }`, variables: {path}, errorPolicy: 'all'})
                    .then(result => {
                        expect(result.errors, `in ${workspace} on ${path}: ${document.slice(0, 40)}`).to.not.be.undefined;
                    });
            }
        }

        for (const workspace of ['default', 'live']) {
            cy.request({method: 'DELETE', url: `/repository/${workspace}${data}/1.0.0`, auth: {user: developer.username, pass: developer.password}, failOnStatusCode: false})
                .its('status').should('be.gte', 400);
        }

        cy.login();
        for (const workspace of ['EDIT', 'LIVE'] as const) {
            getNodeByPath(record, ['status'], 'en', [], workspace, {fetchPolicy: 'no-cache'})
                .its('data.jcr.nodeByPath.properties.0.value').should('eq', 'rejected');
        }

        getNodeByPath(`${data}/1.0.0`, ['sha256'], 'en', [], 'EDIT', {fetchPolicy: 'no-cache'})
            .its('data.jcr.nodeByPath.properties.0.value').should('eq', firstSha256);
        getNodeByPath(`/sites/${siteKey}/contents/git-store-data/rogue`, [], 'en', [], 'EDIT', {errorPolicy: 'all', fetchPolicy: 'no-cache'})
            .its('data.jcr.nodeByPath').should('not.exist');
        // The host of the archive lost it in the test before: the store still serves the one it kept.
        cy.logout();
        cy.request(proxyUrl(siteKey, checkedModule, '1.0.0')).its('body').should('eq', firstArchive);
    });

    it('the store serves no archive of a version that is not public, of one that states no SHA-256, or under another group id', () => {
        // A visitor gets no archive of a rejected version.
        cy.logout();
        cy.request({url: proxyUrl(siteKey, checkedModule, '1.2.0'), failOnStatusCode: false}).its('status').should('eq', 404);
        cy.request({url: proxyUrl(siteKey, checkedModule, '1.1.0'), failOnStatusCode: false}).its('status').should('eq', 404);
        // The coordinates name the module in full: the approved version is not served under another group id.
        cy.request({url: proxyUrl(siteKey, {...checkedModule, groupId: 'x.y'}, '1.0.0'), failOnStatusCode: false})
            .its('status').should('not.eq', 200);
        // The store relays nothing it cannot check, to an administrator either.
        cy.login();
        cy.request({url: proxyUrl(siteKey, checkedModule, '1.1.0'), failOnStatusCode: false}).its('status').should('eq', 404);
    });

    it('a version that changes its archive after its validation is rejected, until it states the checked archive again', () => {
        cy.login();
        repository.publish(storeFiles(checkedModuleWithAnotherArchive), 'replace the archive of 1.0.0');
        cy.login(developer.username, developer.password);
        ModulePage.visit(siteKey, checkedModule.name).refreshFromGit();
        cy.login();
        // The archive of a version never changes: the version is rejected, and the store keeps the archive it checked.
        validationOf(siteKey, checkedModule.name, '1.0.0').should(record => {
            expect(record.status).to.equal('rejected');
            expect(record.reason).to.contain('The archive of a version cannot change');
            expect(record.reason).to.contain(firstSha256).and.to.contain(secondSha256);
        });
        integrityOf('1.0.0').should(v => {
            expect(v.integrity.status).to.equal('approved');
            expect(v.integrity.comments.join(' ')).to.contain(firstSha256);
        });
        cy.logout();
        ModulePage.visit(siteKey, checkedModule.name).expectNoVersions();
        Catalogue.of(siteKey).expectVersions(checkedModule.name, []);

        // An approval of the version does not bring it back while it states the other archive.
        cy.login(developer.username, developer.password);
        ModulePage.visit(siteKey, checkedModule.name).refreshFromGit();
        cy.login();
        validationOf(siteKey, checkedModule.name, '1.0.0').its('status').should('eq', 'rejected');

        // The repository states the checked archive again: the checks of the archive are kept, the version waits for its approval.
        repository.publish(storeFiles(checkedModule), 'restore the archive of 1.0.0');
        cy.login(developer.username, developer.password);
        ModulePage.visit(siteKey, checkedModule.name).refreshFromGit();
        cy.login();
        validationOf(siteKey, checkedModule.name, '1.0.0').should(record => {
            expect(record.status).to.equal('review');
            expect(record.checks.find(check => check.key === 'integrity').status).to.equal('approved');
        });
        answerCheck({siteKey, moduleName: checkedModule.name, version: '1.0.0', check: 'version', answer: 'approved: the archive is the checked one'});
        cy.logout();
        ModulePage.visit(siteKey, checkedModule.name).expectDownloadOf('1.0.0', proxyUrl(siteKey, checkedModule, '1.0.0'));
        cy.request(proxyUrl(siteKey, checkedModule, '1.0.0')).its('body').should('eq', firstArchive);
    });

    it('a refresh that changes nothing keeps the validation; a change that keeps the archive asks for the approval of the version only', () => {
        cy.login(developer.username, developer.password);
        ModulePage.visit(siteKey, checkedModule.name).refreshFromGit();
        cy.login();
        integrityOf('1.0.0').its('status').should('eq', 'approved');

        // Same archive, same SHA-256: only the notes of the version change.
        repository.publish(storeFiles({
            ...checkedModule,
            versions: checkedModule.versions.map(v => (v.number === '1.0.0' ? {...v, notes: 'Notes written again.'} : v))
        }), 'rewrite the notes of 1.0.0');
        cy.login(developer.username, developer.password);
        ModulePage.visit(siteKey, checkedModule.name).refreshFromGit();
        cy.login();
        validationOf(siteKey, checkedModule.name, '1.0.0').should(record => {
            const statusOf = (key: string) => record.checks.find(check => check.key === key).status;
            expect(record.status).to.equal('review');
            expect(statusOf('version'), 'the version waits for an administrator').to.equal('review');
            expect(statusOf('integrity'), 'the checks of the archive are kept').to.equal('approved');
            expect(statusOf('code-review')).to.equal('approved');
            expect(statusOf('security')).to.equal('approved');
        });
        cy.logout();
        ModulePage.visit(siteKey, checkedModule.name).expectNoVersions();
        Catalogue.of(siteKey).expectVersions(checkedModule.name, []);
        cy.login();
        answerCheck({siteKey, moduleName: checkedModule.name, version: '1.0.0', check: 'version', answer: 'approved: notes read'});
        cy.logout();
        Catalogue.of(siteKey).expectVersions(checkedModule.name, ['1.0.0']);
    });

    it('an administrator sets the status of the module on the validation dashboard', () => {
        cy.login();
        ValidationDashboardPage.visit(siteKey)
            .setStatus(checkedModule.name, 'community-reviewed')
            .expectStatus(checkedModule.name, 'community-reviewed');
        ModulePage.visit(siteKey, checkedModule.name).expectStatus('community-reviewed');
    });
});
