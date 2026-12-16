import {createSite, createUser, deleteSite, deleteUser, getNodeByPath, grantRoles, publishAndWaitJobEnding} from '@jahia/cypress';
import {GitModule, GitRepositoryInJahia, gitModulesOf, proxyUrl, storeBranchSetting, storeFiles, unregisterGitModule} from '../support/gitStore';
import {MyModulesPage} from '../page-object/MyModulesPage';
import {ModulePage} from '../page-object/ModulePage';
import {Catalogue} from '../page-object/Catalogue';
import {Storefront} from '../page-object/Storefront';
import {validationOf} from '../support/validation';
import {SHARED_CATEGORIES_PATH, createSharedCategory, deleteSharedCategory} from '../support/sharedCategories';
import {DocumentNode} from 'graphql';

/**
 * A module read from a git repository (docs/git-backed-modules.md): a store developer registers
 * the repository, the store serves the module from its store.json and the Markdown files it names, and
 * nothing is edited in the store. The repository is served by Jahia itself, from the files of
 * the site, so the suite needs no git host.
 *
 * Requires the JS build of jahia-store-template.
 */
describe('A module read from a git repository', () => {
    const siteKey = 'gitstore';
    const developer = {username: 'gitdev', password: 'Gitdev#1234'};
    const repository = new GitRepositoryInJahia(siteKey, 'cy-git-module');
    // The store branch the instance had before the spec pinned it to the default branch of each repository.
    let storeBranchBefore = '';
    const islandBundle = '/modules/jahia-store-template/dist/client/components/forge/GitRefreshButton.client.tsx.js';

    const rootCategoryName = 'cy-28-root-categories';
    const setRootCategoryDoc: DocumentNode = require('graphql-tag/loader!../fixtures/graphql/mutation/setRootCategory.graphql');
    const addCategoryDoc: DocumentNode = require('graphql-tag/loader!../fixtures/graphql/mutation/addForgeCategory.graphql');
    // The categories of the store, by name: the module names the first one and never the second.
    const categories: Record<string, string> = {};

    const artifact = (version: string): string => `https://downloads.example.com/cy-git-module/cy-git-module-${version}.jar`;

    const sampleModule: GitModule = {
        name: 'cy-git-module',
        groupId: 'org.example.modules',
        title: 'Cypress Git Module',
        description: 'A module whose **description, versions and artefacts** live in a git repository. ![Overview](overview.png)',
        iconFile: 'assets/icon.png',
        video: 'https://www.youtube.com/watch?v=dQw4w9WgXcQ',
        categories: ['monitoring', 'a-category-the-store-lacks'],
        tags: ['probes', 'health'],
        tabs: {
            Installation: 'Drop the jar in the **modules** folder of Jahia.',
            License: 'MIT, in full.'
        },
        versions: [
            {
                number: '1.1.0',
                artifact: artifact('1.1.0'),
                date: '2026-02-15',
                tag: 'v1.1.0',
                tagUrl: 'https://git.example.com/cy-git-module/tags/v1.1.0',
                changelog: 'https://git.example.com/cy-git-module/changes/v1.1.0',
                notes: 'Second release, with a **faster** probe.'
            },
            {number: '1.0.0', artifact: artifact('1.0.0'), date: '2026-01-15', tag: 'v1.0.0', notes: 'First release.'},
            {number: '2.0.0', artifact: artifact('2.0.0'), date: '2026-03-15', disabled: true, notes: 'Not released yet.'}
        ]
    };

    /** The same module once 2.0.0 is released. */
    const sampleModuleWith200Released: GitModule = {
        ...sampleModule,
        versions: sampleModule.versions.map(v => (v.number === '2.0.0' ? {...v, disabled: false, notes: 'Released at last.'} : v))
    };

    /** A module whose store data is on another branch than the default one of its repository. */
    const branchModule: GitModule = {
        name: 'cy-branch-module',
        groupId: 'org.example.modules',
        title: 'Cypress Branch Module',
        description: 'A module described on a branch of its own.',
        versions: [{number: '1.0.0', artifact: artifact('1.0.0'), date: '2026-01-15', notes: 'First release.'}]
    };

    /** A store administrator, who manages every module of the store without owning one. */
    const manager = 'gitmanager';

    const filesWithOverview = (module: GitModule) => ({...storeFiles(module), 'store/overview.png': {file: 'assets/icon.png'}});

    before(function () {
        cy.request({url: islandBundle, failOnStatusCode: false}).then(res => {
            if (res.status !== 200) {
                cy.log('jahia-store-template JS module not deployed — skipping git-backed modules spec');
                this.skip();
            }
        });
        cy.login();
        unregisterGitModule(siteKey, sampleModule.name);
        storeBranchSetting.read().then(branch => {
            storeBranchBefore = branch;
        });
        storeBranchSetting.write('');
        try {
            deleteSite(siteKey);
        } catch {
            // Ignore — first run.
        }

        createSite(siteKey, {languages: 'en', templateSet: 'jahia-store-template', serverName: 'gitstore.local', locale: 'en'});
        createUser(developer.username, developer.password);
        grantRoles(`/sites/${siteKey}`, ['store-developer'], developer.username, 'USER');
        createUser(manager, developer.password);
        grantRoles(`/sites/${siteKey}`, ['store-administrator'], manager, 'USER');
        // The root category of a store is in the shared tree of the categories (JSTORE-SEC-001).
        createSharedCategory(rootCategoryName).then(rootCategoryUuid => {
            cy.apollo({mutation: setRootCategoryDoc, variables: {siteKey, rootCategoryUuid}});
        });
        for (const name of ['monitoring', 'reporting']) {
            cy.apollo({mutation: addCategoryDoc, variables: {siteKey, name}}).then(result => {
                categories[name] = result.data.forge.addCategory;
            });
        }

        publishAndWaitJobEnding(`${SHARED_CATEGORIES_PATH}/${rootCategoryName}`, ['en']);
        publishAndWaitJobEnding(`/sites/${siteKey}`, ['en']);
        repository.publish(filesWithOverview(sampleModule));
    });

    after(() => {
        cy.login();
        unregisterGitModule(siteKey, sampleModule.name);
        unregisterGitModule(siteKey, branchModule.name);
        deleteSite(siteKey);
        deleteSharedCategory(rootCategoryName);
        deleteUser(developer.username);
        deleteUser(manager);
        storeBranchSetting.write(storeBranchBefore);
    });

    it('a store developer registers the repository from the My modules page, and finds the module there, marked as read from git', () => {
        cy.login(developer.username, developer.password);
        MyModulesPage.visit(siteKey)
            .registerRepository(repository.url())
            .module(sampleModule.title)
            .expectReadFromGit();
        gitModulesOf(siteKey).should(modules => {
            expect(modules.map(m => m.name)).to.include(sampleModule.name);
            expect(modules.find(m => m.name === sampleModule.name).mountStatus).to.equal('mounted');
        });
    });

    it('the page of the module shows what store.json says: the icon, the overview with its image, the tabs, and the download of the newest released version', () => {
        cy.logout();
        ModulePage.visit(siteKey, sampleModule.name)
            .expectTitle(sampleModule.title)
            .expectIcon()
            .expectOverview('live in a git repository')
            .expectOverviewImage('overview.png')
            .expectYoutubeVideo('dQw4w9WgXcQ')
            .expectDownloadOf('1.1.0', proxyUrl(siteKey, sampleModule, '1.1.0'))
            .expectNoControls()
            .tab('Installation')
            .open()
            .expectContent('Drop the jar in the modules folder');
        ModulePage.visit(siteKey, sampleModule.name).tab('License').open().expectContent('MIT, in full');
    });

    it('the storefront finds the module by a word of its title and by the category it names, and by no other', () => {
        cy.logout();
        Storefront.visit(siteKey).expectModule(sampleModule.title);
        Storefront.visit(siteKey, {terms: 'cypress git'}).expectModule(sampleModule.title);
        Storefront.visit(siteKey, {terms: 'no module says this'}).expectNoModule(sampleModule.title);
        cy.then(() => {
            Storefront.visit(siteKey, {categories: [categories.monitoring]})
                .expectCategory(categories.monitoring)
                .expectModule(sampleModule.title);
            Storefront.visit(siteKey, {categories: [categories.reporting]})
                .expectCategory(categories.reporting)
                .expectNoModule(sampleModule.title);
        });
    });

    it('a visitor sees the released versions only, each with its notes, its download through the store, its tag and its changelog', () => {
        cy.logout();
        const versions = ModulePage.visit(siteKey, sampleModule.name).openVersions();
        versions.expectCount(2).expectAbsent('2.0.0');
        versions
            .version('1.1.0')
            .expectReleased()
            .expectNotes('faster')
            .expectDownload(proxyUrl(siteKey, sampleModule, '1.1.0'))
            .expectTag('v1.1.0', 'https://git.example.com/cy-git-module/tags/v1.1.0')
            .expectChangelogLink('https://git.example.com/cy-git-module/changes/v1.1.0');
        versions.version('1.0.0').expectReleased().expectNotes('First release');
    });

    it('the developer who registered the module sees the disabled version marked as such, and no editor', () => {
        cy.login(developer.username, developer.password);
        const page = ModulePage.visit(siteKey, sampleModule.name).expectReadFrom(repository.url()).expectNoEditor();
        page.openVersions().expectCount(3).version('2.0.0').expectDisabled().expectNotes('Not released yet');
    });

    it('the catalogue that Jahia servers read lists the released versions only', () => {
        Catalogue.of(siteKey).expectVersions(sampleModule.name, ['1.1.0', '1.0.0']);
    });

    it('a release pushed to the repository shows once the developer refreshes the module', () => {
        cy.login();
        repository.publish(filesWithOverview(sampleModuleWith200Released), 'release 2.0.0');
        cy.login(developer.username, developer.password);
        const page = ModulePage.visit(siteKey, sampleModule.name).expectDownloadOf('1.1.0', proxyUrl(siteKey, sampleModule, '1.1.0'));
        page.refreshFromGit().expectDownloadOf('2.0.0', proxyUrl(siteKey, sampleModule, '2.0.0'));
        page.openVersions().version('2.0.0').expectReleased().expectNotes('Released at last');
        Catalogue.of(siteKey).expectVersions(sampleModule.name, ['2.0.0', '1.1.0', '1.0.0']);
    });

    it('the developer sets the status of the module, which the store keeps and a refresh does not change', () => {
        cy.login(developer.username, developer.password);
        const page = ModulePage.visit(siteKey, sampleModule.name).expectStatus('community');
        page.setGitStatus('community-reviewed').expectStatus('community-reviewed');
        page.refreshFromGit().expectStatus('community-reviewed');
        // A status the store does not have is refused, and the module keeps its own.
        cy.window().then(win => new Cypress.Promise<string>(resolve => {
            const xhr = new win.XMLHttpRequest();
            xhr.open('POST', `/cms/render/live/en/sites/${siteKey}/contents/modules-repository/${sampleModule.name}.setGitModuleStatus.do?status=no-such-status`, true);
            xhr.setRequestHeader('Accept', 'application/json');
            xhr.onload = () => resolve(xhr.responseText);
            xhr.onerror = () => resolve('network error');
            xhr.send();
        })).should('contain', 'The status must be one of the module statuses of the store');
        ModulePage.visit(siteKey, sampleModule.name).expectStatus('community-reviewed');
        // A visitor sees the status, and has no control to change it.
        cy.logout();
        ModulePage.visit(siteKey, sampleModule.name).expectStatus('community-reviewed');
        cy.get('[data-git-status]').should('not.exist');
    });

    it('a store developer who did not register the module refreshes it, sets its status and removes it in vain', () => {
        const other = 'gitotherdev';
        cy.login();
        createUser(other, developer.password);
        grantRoles(`/sites/${siteKey}`, ['store-developer'], other, 'USER');
        cy.login(other, developer.password);
        ModulePage.visit(siteKey, sampleModule.name);
        cy.get('[data-git-refresh]').should('not.exist');
        // The page of the module carries the CSRF token of the store, so the action itself answers.
        const base = `/cms/render/live/en/sites/${siteKey}/contents/modules-repository/${sampleModule.name}`;
        for (const call of ['refreshGitModule.do', 'setGitModuleStatus.do?status=supported', 'unregisterGitModule.do']) {
            cy.window().then(win => new Cypress.Promise<string>(resolve => {
                const xhr = new win.XMLHttpRequest();
                xhr.open('POST', `${base}.${call}`, true);
                xhr.setRequestHeader('Accept', 'application/json');
                xhr.onload = () => resolve(xhr.responseText);
                xhr.onerror = () => resolve('network error');
                xhr.send();
            })).should('contain', 'Only the developer who registered this module');
        }

        cy.login();
        gitModulesOf(siteKey).should(modules => {
            expect(modules.map(m => m.name)).to.include(sampleModule.name);
        });
        cy.logout();
        ModulePage.visit(siteKey, sampleModule.name).expectStatus('community-reviewed');
        cy.login();
        deleteUser(other);
    });

    it('a repository that fails the contract is refused with the reason', () => {
        cy.login();
        new GitRepositoryInJahia(siteKey, 'broken-module').publish({'README.md': 'No store.json here.\n'});
        cy.login(developer.username, developer.password);
        MyModulesPage.visit(siteKey).registerRepositoryRefused(new GitRepositoryInJahia(siteKey, 'broken-module').url(), 'store.json');
    });

    it('a registration names the branch that holds store.json, and a refresh reads that branch again', () => {
        cy.login();
        unregisterGitModule(siteKey, branchModule.name);
        const branchRepository = new GitRepositoryInJahia(siteKey, 'cy-branch-module');
        // The default branch holds no store.json: only the branch `store-data` describes the module.
        branchRepository.publish({'README.md': 'The code of the module.\n'}, 'code', {'store-data': storeFiles(branchModule)});
        cy.login(developer.username, developer.password);
        MyModulesPage.visit(siteKey).registerRepositoryRefused(branchRepository.url(), 'store.json');
        MyModulesPage.visit(siteKey)
            .registerRepository(branchRepository.url(), 'store-data')
            .module(branchModule.title)
            .expectReadFromGit();

        cy.login();
        branchRepository.publish({'README.md': 'The code of the module.\n'}, 'code', {
            'store-data': storeFiles({...branchModule, title: 'Cypress Branch Module, renamed'})
        });
        cy.login(developer.username, developer.password);
        ModulePage.visit(siteKey, branchModule.name).refreshFromGit();
        MyModulesPage.visit(siteKey).module('Cypress Branch Module, renamed').expectReadFromGit();
    });

    it('a store administrator removes a module they did not register, and its validations go with it', () => {
        cy.login();
        validationOf(siteKey, branchModule.name, '1.0.0').should('not.be.null');
        cy.login(manager, developer.password);
        ModulePage.visit(siteKey, branchModule.name).removeFromStore();
        cy.login();
        gitModulesOf(siteKey).should(modules => {
            expect(modules.map(m => m.name)).to.not.include(branchModule.name);
        });
        getNodeByPath(`/sites/${siteKey}/contents/validations/${branchModule.name}`, [], 'en', [], 'EDIT', {errorPolicy: 'all', fetchPolicy: 'no-cache'})
            .its('data.jcr.nodeByPath').should('not.exist');
        Catalogue.of(siteKey).expectNoModule(branchModule.name);

        // Nothing of the first registration is left: the same repository registers again.
        cy.login(developer.username, developer.password);
        MyModulesPage.visit(siteKey)
            .registerRepository(new GitRepositoryInJahia(siteKey, 'cy-branch-module').url(), 'store-data')
            .module('Cypress Branch Module, renamed')
            .expectReadFromGit();
    });

    it('the developer removes the module from the store, and the repository is untouched', () => {
        cy.login(developer.username, developer.password);
        ModulePage.visit(siteKey, sampleModule.name).removeFromStore();
        new MyModulesPage(siteKey).expectNoModule(sampleModule.title);
        gitModulesOf(siteKey).should(modules => {
            expect(modules.map(m => m.name)).to.not.include(sampleModule.name);
        });
        Catalogue.of(siteKey).expectNoModule(sampleModule.name);
        cy.request(`${repository.externalUrl()}/HEAD`).its('body').should('contain', 'refs/heads/main');
    });
});
