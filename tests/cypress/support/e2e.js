// ***********************************************************
// This example support/index.js is processed and
// loaded automatically before your test files.
//
// This is a great place to put global configuration and
// behavior that modifies Cypress.
//
// You can change the location of this file or turn off
// automatically serving support files with the
// 'supportFile' configuration option.
//
// You can read more here:
// https://on.cypress.io/configuration
// ***********************************************************

// Import commands.js using ES2015 syntax:

import './commands';
import 'cypress-axe';
import addContext from 'mochawesome/addContext';
import {jsErrorsLogger} from '@jahia/cypress';
import {restoreNeutralMfaPolicy} from './mfa';

// Enable and attach JS Errors Logger
jsErrorsLogger.enable();
// Define allowed JS warnings to ignore them in the logs
jsErrorsLogger.setAllowedJsWarnings([
    'Unsatisfied version',
    'No satisfying version'
]);

require('cypress-terminal-report/src/installLogsCollector')();

require('@jahia/cypress/dist/support/registerSupport').registerSupport();

// A version reaches the public once its validation approves it (jahia-store docs/validation.md).
// 29-validation.cy.ts covers that gate and turns it on for itself; every other spec publishes
// versions as the store did before the gate, so each spec runs with the gate off, and gives
// the store its gate back when it ends.
before(() => {
    cy.login();
    cy.apollo({
        mutationFile: 'graphql/mutation/setValidationRequireApproval.graphql',
        variables: {value: 'false'}
    });
});

after(() => {
    cy.login();
    cy.apollo({
        mutationFile: 'graphql/mutation/setValidationRequireApproval.graphql',
        variables: {value: 'true'}
    });
});

Cypress.on('uncaught:exception', () => {
    // Returning false here prevents Cypress from
    // failing the test
    return false;
});
if (Cypress.browser.family === 'chromium') {
    Cypress.automation('remote:debugger:protocol', {
        command: 'Network.enable',
        params: {}
    });
    Cypress.automation('remote:debugger:protocol', {
        command: 'Network.setCacheDisabled',
        params: {cacheDisabled: true}
    });
}

Cypress.on('test:after:run', (test, runnable) => {
    let videoName = Cypress.spec.relative;
    videoName = videoName.replace('/.cy.*', '').replace('cypress/e2e/', '');
    const videoUrl = 'videos/' + videoName + '.mp4';
    addContext({test}, videoUrl);
    if (test.state === 'failed') {
        const screenshot = `screenshots/${Cypress.spec.relative.replace('cypress/e2e/', '')}/${runnable.parent.title} -- ${test.title} (failed).png`;
        addContext({test}, screenshot);
    }
});

// Runs at the start of every spec file. A run of 43-mfaSignIn that was killed can leave TOTP
// enforced, which turns cy.login() of every spec into a guest login with no error.
before(() => {
    restoreNeutralMfaPolicy();
});
