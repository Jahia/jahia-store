/**
 * The page of a module in the storefront: its header, its tabs, its versions dialog, and the bar
 * the editors of a git-backed module get. Every selector of the page lives here.
 */
export class ModulePage {
    static visit(siteKey: string, moduleName: string): ModulePage {
        cy.visit(`/cms/render/live/en/sites/${siteKey}/contents/modules-repository/${moduleName}.html`);
        return new ModulePage();
    }

    /** The page is not there: the storefront answers an error page for a module that is gone. */
    static expectGone(siteKey: string, moduleName: string): void {
        cy.request({
            url: `/cms/render/live/en/sites/${siteKey}/contents/modules-repository/${moduleName}.html`,
            failOnStatusCode: false
        })
            .its('status')
            .should('eq', 404);
    }

    expectTitle(title: string): ModulePage {
        cy.get('h1', {timeout: 20000}).should('contain.text', title);
        return this;
    }

    /** The icon of the module is served from the module itself and loads. */
    expectIcon(): ModulePage {
        cy.get('[data-detail] header img')
            .should('have.attr', 'src')
            .and('match', /\/icon\/[^/]+$/);
        cy.get('[data-detail] header img').should($img => {
            expect(($img[0] as unknown as {naturalWidth: number}).naturalWidth).to.be.greaterThan(0);
        });
        return this;
    }

    expectOverview(text: string): ModulePage {
        cy.get('[data-detail-panel="overview"]').should('contain.text', text);
        return this;
    }

    /** An image of the overview is served beside the module and loads. */
    expectOverviewImage(fileName: string): ModulePage {
        cy.get(`[data-detail-panel="overview"] img[src$="/files/${fileName}"]`).should($img => {
            expect(($img[0] as unknown as {naturalWidth: number}).naturalWidth).to.be.greaterThan(0);
        });
        return this;
    }

    /** The prominent download of the header names the version and links its artefact. */
    expectDownloadOf(version: string, artifactUrl: string): ModulePage {
        cy.get('[data-latest-download]', {timeout: 20000})
            .should('contain.text', version)
            .and('have.attr', 'href', artifactUrl);
        return this;
    }

    /** The overview embeds the video of the module, from YouTube. */
    expectYoutubeVideo(identifier: string): ModulePage {
        cy.get(`iframe[src*="youtube.com/embed/${identifier}"]`).should('exist');
        return this;
    }

    tab(title: string): ModuleTab {
        return new ModuleTab(title);
    }

    expectNoTab(title: string): ModulePage {
        cy.get('[role="tablist"][aria-label="Module sections"]').should('not.contain.text', title);
        return this;
    }

    /** The page offers no version at all: nothing is released. */
    expectNoVersions(): ModulePage {
        cy.get('h1', {timeout: 20000});
        cy.get('[data-versions-open]').should('not.exist');
        cy.get('[data-latest-download]').should('not.exist');
        return this;
    }

    openVersions(): VersionsDialog {
        cy.get('[data-versions-open][data-versions-ready="true"]', {timeout: 20000}).click();
        cy.get('[data-versions-dialog][open]', {timeout: 20000}).should('be.visible');
        return new VersionsDialog();
    }

    /** The bar of the editors of a git-backed module names the repository the module is read from. */
    expectReadFrom(repositoryUrl: string): ModulePage {
        cy.get('[data-git-bar]', {timeout: 20000}).should('contain.text', repositoryUrl);
        return this;
    }

    /** No editor, publish toggle nor upload: the module is read from its repository. */
    expectNoEditor(): ModulePage {
        cy.get('[data-owner-bar]').should('not.exist');
        cy.get('[data-add-version]').should('not.exist');
        return this;
    }

    /** A visitor gets neither the git bar nor an editor. */
    expectNoControls(): ModulePage {
        cy.get('[data-git-bar]').should('not.exist');
        cy.get('[data-owner-bar]').should('not.exist');
        return this;
    }

    /** Press "Refresh from git" and wait for the page to reload with the new reading. */
    /** Choose a status for a git-backed module; the page reloads with the status. */
    setGitStatus(status: string): ModulePage {
        this.waitForReload(() => cy.get('[data-git-status-ready="true"] [data-git-status]', {timeout: 20000}).select(status));
        return this;
    }

    /** The status badge of the module. */
    expectStatus(status: string): ModulePage {
        cy.get(`[data-status="${status}"]`, {timeout: 20000}).should('exist');
        return this;
    }

    refreshFromGit(): ModulePage {
        this.waitForReload(() => cy.get('[data-git-refresh-ready="true"] [data-git-refresh]', {timeout: 20000}).click());
        return this;
    }

    /** Press "Remove from the store" and confirm; the browser lands on the My modules page. */
    removeFromStore(): void {
        // The removal ends with a page load, which would break an assertion pending on the location.
        this.waitForReload(() => {
            cy.get('[data-module-delete="git"][data-module-delete-ready="true"]', {timeout: 20000}).within(() => {
                cy.get('button').first().click();
                cy.get('button.store-btn--danger').click();
            });
        });
        cy.location('pathname', {timeout: 30000}).should('include', 'my-modules.html');
    }

    /**
     * Stamp the window, act, and wait until the stamp is gone: a reload replaces the window, and
     * a DOM node would detach mid-navigation.
     */
    private waitForReload(action: () => void): void {
        cy.window().then(w => {
            (w as unknown as {__beforeReload?: boolean}).__beforeReload = true;
        });
        action();
        cy.window({timeout: 30000}).should(w => {
            expect((w as unknown as {__beforeReload?: boolean}).__beforeReload).to.be.undefined;
        });
    }
}

/** One tab of the page: Overview, Installation, License, or one the module declares. */
export class ModuleTab {
    private readonly title: string;

    constructor(title: string) {
        this.title = title;
    }

    open(): ModuleTab {
        // The tabs are an island: a click before it is hydrated changes nothing.
        cy.get('[data-detail-tabs-ready="true"][role="tablist"][aria-label="Module sections"]', {timeout: 20000})
            .contains('[role="tab"]', this.title)
            .click()
            .should('have.attr', 'aria-selected', 'true');
        return this;
    }

    expectContent(text: string): ModuleTab {
        cy.get('[data-detail-panel]:visible').should('contain.text', text);
        return this;
    }
}

/** The versions dialog of the page. */
export class VersionsDialog {
    version(number: string): VersionEntry {
        return new VersionEntry(number);
    }

    expectAbsent(number: string): VersionsDialog {
        cy.get('[data-versions-dialog][open]').within(() => {
            cy.contains('[data-forge-version]', number).should('not.exist');
        });
        return this;
    }

    expectCount(count: number): VersionsDialog {
        cy.get('[data-versions-dialog][open] [data-forge-version]').should('have.length', count);
        return this;
    }
}

/** One version of the dialog. */
export class VersionEntry {
    private readonly number: string;

    constructor(number: string) {
        this.number = number;
    }

    private entry(): Cypress.Chainable<JQuery> {
        return cy.get('[data-versions-dialog][open]').contains('[data-forge-version]', this.number);
    }

    expectDisabled(): VersionEntry {
        this.entry().should('contain.text', 'disabled');
        return this;
    }

    expectReleased(): VersionEntry {
        this.entry().should('not.contain.text', 'disabled').and('not.contain.text', 'draft');
        return this;
    }

    expectNotes(text: string): VersionEntry {
        this.entry().should('contain.text', text);
        return this;
    }

    expectDownload(artifactUrl: string): VersionEntry {
        this.entry().find('a').filter(`[href="${artifactUrl}"]`).should('exist');
        return this;
    }

    expectTag(name: string, url: string): VersionEntry {
        this.entry().find('[data-version-tag] a').should('have.text', name).and('have.attr', 'href', url);
        return this;
    }

    expectChangelogLink(url: string): VersionEntry {
        this.entry().find('[data-version-changelog]').should('have.attr', 'href', url);
        return this;
    }

    /** The validation block of the version says the status, or "none" when it was never validated. */
    expectValidation(status: 'none' | 'pending' | 'approved' | 'review' | 'rejected'): VersionEntry {
        this.entry().find('[data-validation]').should('have.attr', 'data-validation', status);
        return this;
    }

    /** A visitor sees no validation block: it is for the owner of the module and a store administrator. */
    expectNoValidation(): VersionEntry {
        this.entry().find('[data-validation]').should('not.exist');
        return this;
    }

    /**
     * One step of the validation chain, by the key of its check: grey while it is to do, orange while
     * it is in progress, green once done, red once failed; with a comment the step shows.
     */
    expectStep(checkKey: string, state: 'todo' | 'progress' | 'done' | 'failed', comment?: string): VersionEntry {
        this.entry().find(`[data-validation-step="${checkKey}"]`).should('have.attr', 'data-step-state', state);
        if (comment) {
            this.entry().find(`[data-validation-step="${checkKey}"]`).should('contain.text', comment);
        }

        return this;
    }

    /** The steps of the chain, in order, each with its name and its description. */
    expectSteps(steps: {key: string; name: string; description: string}[]): VersionEntry {
        this.entry()
            .find('[data-validation-steps] [data-validation-step]')
            .should('have.length', steps.length + 1)
            .each(($step, index) => {
                if (index === steps.length) {
                    expect($step.attr('data-validation-step')).to.equal('validated');
                    return;
                }

                expect($step.attr('data-validation-step')).to.equal(steps[index].key);
                expect($step.text()).to.contain(steps[index].name).and.to.contain(steps[index].description);
            });
        return this;
    }

    /** The last step of the chain, "Validated", in its state. */
    expectValidated(state: 'todo' | 'done' | 'failed'): VersionEntry {
        return this.expectStep('validated', state);
    }

    /** The owner cannot publish the version yet: the publish control gives way to the reason. */
    expectPublishBlocked(): VersionEntry {
        this.entry().find('[data-publish-blocked]').should('be.visible');
        this.entry().find('[data-publish-scope="version"]').should('not.exist');
        return this;
    }

    expectPublishControl(): VersionEntry {
        this.entry().find('[data-publish-scope="version"]').should('exist');
        this.entry().find('[data-publish-blocked]').should('not.exist');
        return this;
    }

    /** A step waits for a human: the chain offers nothing to start until the answer is recorded. */
    expectNoValidateControl(): VersionEntry {
        this.entry().find('[data-validation-steps]').should('exist');
        this.entry().find(`[data-request-validation="${this.number}"]`).should('not.exist');
        return this;
    }

    /** Press "Start the validation" or "Validate again": the store runs the checks and the page reloads. */
    validate(): VersionEntry {
        // Stamp the window, click, and wait until the stamp is gone: a reload replaces the window,
        // whereas a DOM node would detach mid-navigation.
        cy.window().then(w => {
            (w as unknown as {__beforeReload?: boolean}).__beforeReload = true;
        });
        this.entry().find(`[data-request-validation="${this.number}"][data-request-validation-ready="true"] button`, {timeout: 20000}).click();
        cy.window({timeout: 30000}).should(w => {
            expect((w as unknown as {__beforeReload?: boolean}).__beforeReload).to.be.undefined;
        });
        return this;
    }

    /** Publish the version through its control; the control reads published afterwards. */
    publish(): VersionEntry {
        this.entry().find('[data-publish-scope="version"][data-publish-ready="true"] button', {timeout: 20000}).click();
        this.entry().find('[data-publish-scope="version"]', {timeout: 20000}).should('have.attr', 'data-published', 'true');
        return this;
    }
}
