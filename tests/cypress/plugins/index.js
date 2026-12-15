/// <reference types="cypress" />
// ***********************************************************
// This example plugins/index.js can be used to load plugins
//
// You can change the location of this file or turn off loading
// the plugins file with the 'pluginsFile' configuration option.
//
// You can read more here:
// https://on.cypress.io/plugins-guide
// ***********************************************************

// This function is called when a project is opened or re-opened (e.g. due to
// the project's config changing)

/**
 * @type {Cypress.PluginConfig}
 */
module.exports = (on, config) => {
    require('cypress-terminal-report/src/installLogsPrinter')(on);

    require('@jahia/cypress/dist/plugins/registerPlugins').registerPlugins(on, config);
    // A git repository the store reads, built as files (see gitRepository.js).
    const {buildGitRepositoryTask} = require('./gitRepository');
    on('task', {buildGitRepository: buildGitRepositoryTask(config.projectRoot)});

    return config;
};
