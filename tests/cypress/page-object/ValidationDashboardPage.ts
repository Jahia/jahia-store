import {waitForReload} from '../support/reload';

/**
 * The validation dashboard of the store, for its administrators: the versions waiting for a
 * check, the rejected ones, the approved ones. Every selector of the page lives here.
 */
export class ValidationDashboardPage {
    static visit(siteKey: string): ValidationDashboardPage {
        cy.visit(`/cms/render/live/en/sites/${siteKey}/home/validations.html`);
        return new ValidationDashboardPage();
    }

    /** The page refuses a visitor who does not administer the store. */
    expectForbidden(): ValidationDashboardPage {
        cy.get('[data-validation-dashboard]').should('not.exist');
        cy.contains('store administrators', {timeout: 20000}).should('be.visible');
        return this;
    }

    /** The version sits in the section: waiting, rejected or approved. */
    expectInSection(section: 'waiting' | 'rejected' | 'approved', moduleName: string, version: string): ValidationDashboardPage {
        // The dashboard lists a version on the line of its module: a section is the status of that line.
        const statuses = section === 'waiting' ? ['pending', 'review'] : [section];
        cy.get(`[data-validation-record="${moduleName}/${version}"]`, {timeout: 20000})
            .should($row => expect(statuses).to.include($row.attr('data-validation-status')));
        return this;
    }

    expectAbsent(moduleName: string, version: string): ValidationDashboardPage {
        cy.get('[data-validation-dashboard]', {timeout: 20000});
        cy.get(`[data-validation-record="${moduleName}/${version}"]`).should('not.exist');
        return this;
    }

    /** Choose the status of a git-backed module beside its name; the page reloads with the status. */
    setStatus(moduleName: string, status: string): ValidationDashboardPage {
        waitForReload(() => cy.get(`[data-validation-module="${moduleName}"] [data-git-status-ready="true"] [data-git-status]`, {timeout: 20000})
            .select(status));
        return this;
    }

    expectStatus(moduleName: string, status: string): ValidationDashboardPage {
        cy.get(`[data-validation-module="${moduleName}"] [data-git-status]`, {timeout: 20000}).should('have.value', status);
        return this;
    }

    record(moduleName: string, version: string): DashboardRecord {
        return new DashboardRecord(moduleName, version);
    }
}

/** One version on the dashboard. */
export class DashboardRecord {
    private readonly moduleName: string;
    private readonly version: string;

    constructor(moduleName: string, version: string) {
        this.moduleName = moduleName;
        this.version = version;
    }

    private root(): Cypress.Chainable<JQuery> {
        return cy.get(`[data-validation-record="${this.moduleName}/${this.version}"]`, {timeout: 20000});
    }

    /**
     * What the page shows under the table for the version, once the assistant checks of its
     * module are open: the comments of its checks and the prompts to answer.
     */
    private details(): Cypress.Chainable<JQuery> {
        const details = `[data-validation-details="${this.moduleName}/${this.version}"]`;
        cy.get(`[data-validation-module="${this.moduleName}"]`, {timeout: 20000}).then($module => {
            if ($module.find(details).length === 0) {
                cy.wrap($module).find(`[data-validation-assistant="${this.moduleName}"]`).click();
            }
        });
        return cy.get(details, {timeout: 20000});
    }

    /** The table of the module, once its controls answer. */
    private whenReady(): void {
        cy.get(`[data-validation-table="${this.moduleName}"][data-validation-table-ready="true"]`, {timeout: 20000});
    }

    /** Tick or untick the box of a step on the line of the version, and wait for the page that follows. */
    toggleCheck(checkKey: string): DashboardRecord {
        this.whenReady();
        this.reloading(() => this.root().find(`[data-validation-check="${checkKey}"] input[type="checkbox"]`).click());
        return this;
    }

    /** Approve every step of the version with one click. */
    checkAll(): DashboardRecord {
        this.whenReady();
        this.reloading(() => this.root().find('[data-check-all]').click());
        return this;
    }

    /** Read the module again and download the archive of the version again. */
    refresh(): DashboardRecord {
        this.whenReady();
        this.reloading(() => this.root().find('[data-version-refresh]').click());
        return this;
    }

    /** Act, and wait until the page that the action reloads replaced the window. */
    private reloading(action: () => void): void {
        waitForReload(action, 60000);
        // The page confirms the action on the table of the module once it is back.
        cy.get(`[data-validation-table="${this.moduleName}"] [data-validation-feedback="saved"]`, {timeout: 20000})
            .should('contain.text', this.version);
    }

    expectStatus(status: string): DashboardRecord {
        this.root().should('have.attr', 'data-validation-status', status);
        return this;
    }

    expectReason(reason: string): DashboardRecord {
        this.root().find('[data-decline-reason]').should('have.value', reason);
        return this;
    }

    /** A check that waits for a human shows the prompt to give to the assistant, naming the version. */
    expectPromptOf(checkKey: string, text: string): DashboardRecord {
        this.details().find(`[data-check-answer="${checkKey}"] pre`).should('contain.text', text);
        return this;
    }

    /** Paste the answer of the assistant for a check and record it; the page reloads. */
    answerCheck(checkKey: string, answer: string): DashboardRecord {
        this.details()
            .find(`[data-check-answer="${checkKey}"][data-check-answer-ready="true"]`, {timeout: 20000})
            .within(() => {
                cy.get('textarea').clear().type(answer, {parseSpecialCharSequences: false, delay: 0});
                cy.contains('button', 'Record').click();
            });
        cy.get(`[data-validation-details="${this.moduleName}/${this.version}"] [data-check-answer="${checkKey}"]`, {timeout: 30000}).should('not.exist');
        return this;
    }

    expectCheck(checkKey: string, status: string, comment?: string): DashboardRecord {
        this.root().find(`[data-validation-check="${checkKey}"]`).should('have.attr', 'data-validation-status', status);
        this.root().find(`[data-validation-check="${checkKey}"] input[type="checkbox"]`).should(status === 'approved' ? 'be.checked' : 'not.be.checked');
        if (comment) {
            this.details().find(`[data-validation-check-details="${checkKey}"]`).should('contain.text', comment);
        }

        return this;
    }

    /** Invalidate the version with a reason; the page reloads with the version rejected. */
    invalidate(reason: string): DashboardRecord {
        this.whenReady();
        this.root().find('[data-decline-reason]').clear().type(reason);
        this.reloading(() => this.root().find('[data-decline]').click());
        this.root().should('have.attr', 'data-validation-status', 'rejected');
        return this;
    }
}
