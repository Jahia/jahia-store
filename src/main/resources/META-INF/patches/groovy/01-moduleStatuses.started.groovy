import org.apache.jackrabbit.core.fs.FileSystem
import org.jahia.api.Constants
import org.jahia.services.content.JCRCallback
import org.jahia.services.content.JCRNodeWrapper
import org.jahia.services.content.JCRPublicationService
import org.jahia.services.content.JCRSessionFactory
import org.jahia.services.content.JCRSessionWrapper
import org.jahia.services.content.JCRTemplate
import org.jahia.services.sites.JahiaSitesService
import org.jahia.services.usermanager.JahiaUserManagerService

// Creates contents/module-statuses in each store, a site on the template set jahia-store-template, with one
// jnt:forgeModuleStatus per module status and their texts in English and French, and publishes them. A new store gets
// the same statuses from the import of the template set. ForgeStatusChoiceListInitializer offers them, and the
// storefront reads them in the live workspace. An existing status keeps its texts, so an edited status is never
// overwritten. The patch publishes a whole list when it is not live, else only the statuses it created. Jahia runs this
// patch once per module, even after a failure, so each failure logs the manual fix.

String templateSet = 'jahia-store-template'
String listName = 'module-statuses'
Map listTitle = [en: 'Module statuses', fr: 'Statuts des modules']
List<Map> statuses = [
        [name      : 'community',
         title     : [en: 'Community',
                      fr: 'Community'],
         summary   : [en: 'Contributed by a Jahian or a community member. Jahia does not check its quality or support it.',
                      fr: 'Proposé par un Jahien ou un membre de la communauté. Jahia ne contrôle pas sa qualité et ne le supporte pas.'],
         definition: [en: '<p>Contributed by a Jahian or by an external member of the community. Jahia does not check its quality and does not support it.</p>',
                      fr: '<p>Proposé par un Jahien ou par un membre externe de la communauté. Jahia ne contrôle pas sa qualité et ne le supporte pas.</p>']],
        [name      : 'community-reviewed',
         title     : [en: 'Community (reviewed)',
                      fr: 'Community (reviewed)'],
         summary   : [en: 'Reviewed by Jahia and safe to use in production. An active maintainer fixes issues on a best-effort basis. Not covered by Jahia Support.',
                      fr: 'Revu par Jahia et utilisable en production en toute sécurité. Un mainteneur actif corrige les problèmes au mieux. Non couvert par le support Jahia.'],
         definition: [en: '<p>A community module that Jahia has reviewed against the standards of its own modules, and that is safe to use in production. Jahia Support does not cover it, but an active maintainer answers issues on its GitHub repository on a best-effort basis.</p><p>Before a module gets this status:</p><ul><li>A Jahia designer and product manager review its interface, which uses Moonstone, the Jahia Design System.</li><li>The module is available in English, French and German.</li><li>The module is tested on a website with 10,000 pages.</li><li>Automated Cypress tests check its features at every change.</li><li>It passes the Jahia security scan, the Jahia code quality checks in SonarQube, and the Jahia front-end and code review standards.</li><li>Its store page has a description and screenshots.</li></ul>',
                      fr: '<p>Module de la communauté que Jahia a revu selon les standards de ses propres modules, et utilisable en production en toute sécurité. Le support Jahia ne le couvre pas, mais un mainteneur actif répond au mieux aux tickets ouverts sur son dépôt GitHub.</p><p>Avant qu\'un module obtienne ce statut :</p><ul><li>Un designer et un product manager de Jahia revoient son interface, qui utilise Moonstone, le design system de Jahia.</li><li>Le module est disponible en anglais, en français et en allemand.</li><li>Le module est testé sur un site de 10 000 pages.</li><li>Des tests Cypress automatisés vérifient ses fonctionnalités à chaque modification.</li><li>Il passe le scan de sécurité de Jahia, les contrôles de qualité de code Jahia dans SonarQube, ainsi que les standards front-end et de revue de code de Jahia.</li><li>Sa page sur le store présente une description et des captures d\'écran.</li></ul>']],
        [name      : 'labs',
         title     : [en: 'Labs',
                      fr: 'Labs'],
         summary   : [en: 'A Jahia proof of concept, released to gauge interest. Not supported, not for production.',
                      fr: 'Preuve de concept de Jahia, publiée pour mesurer l\'intérêt. Non supporté, déconseillé en production.'],
         definition: [en: '<p>Usually comes from a proof of concept. Jahia releases it to gauge interest in its features, so it can be incomplete. Jahia does not support it and does not recommend it for production use.</p>',
                      fr: '<p>Vient le plus souvent d\'une preuve de concept. Jahia le publie pour mesurer l\'intérêt pour ses fonctionnalités, donc il peut être incomplet. Jahia ne le supporte pas et ne le recommande pas pour la production.</p>']],
        [name      : 'supported',
         title     : [en: 'Supported',
                      fr: 'Supported'],
         summary   : [en: 'Officially supported by Jahia. The support team helps you with any issue.',
                      fr: 'Supporté officiellement par Jahia. L\'équipe support vous aide en cas de problème.'],
         definition: [en: '<p>Built by the Jahia engineering team and officially supported by Jahia. If you have an issue with the module, the Jahia support team helps you.</p>',
                      fr: '<p>Développé par l\'équipe d\'ingénierie de Jahia et supporté officiellement par Jahia. En cas de problème avec le module, l\'équipe support de Jahia vous aide.</p>']],
        [name      : 'legacy',
         title     : [en: 'Legacy',
                      fr: 'Legacy'],
         summary   : [en: 'Its source repository is archived. The module stays available, with no new development.',
                      fr: 'Son dépôt de code est archivé. Le module reste disponible, sans nouveau développement.'],
         definition: [en: '<p>Its source repository is archived, so the module gets no new development. The module stays available in the store, and you can still fork its repository.</p>',
                      fr: '<p>Son dépôt de code est archivé, donc le module ne reçoit plus de développement. Il reste disponible dans le store, et vous pouvez toujours forker son dépôt.</p>']]
]

JCRTemplate jcrTemplate = JCRTemplate.getInstance()
List<String> languages = ['en', 'fr']
// The manual fix that a failure logs, after "in jContent, ".
String createList = "create in the contents folder of the store a \"Module statuses\" list named ${listName} if it has none, " +
        "then in that list a \"Module status\" named ${statuses*.name.join(', ')}, and publish the list"

// Writes the texts of a node in each language, on its translation nodes, so one save holds them all.
def writeTexts = { JCRNodeWrapper node, Map texts ->
    languages.each { language ->
        def translation = node.getOrCreateI18N(new Locale(language))
        translation.setProperty('jcr:title', texts.title[language])
        if (texts.summary) {
            translation.setProperty('summary', texts.summary[language])
            translation.setProperty('definition', texts.definition[language])
        }
    }
}

// Lists the stores, the sites on the template set.
List<String> storePaths
try {
    storePaths = jcrTemplate.doExecuteWithSystemSessionAsUser(null, Constants.EDIT_WORKSPACE, null, { JCRSessionWrapper session ->
        JahiaSitesService.getInstance().getSitesNodeList(session).findAll { site ->
            site.hasProperty('j:templatesSet') && site.getProperty('j:templatesSet').string == templateSet
        }*.path
    } as JCRCallback<List>)
} catch (Exception e) {
    log.error('Cannot list the stores. Jahia does not run this patch again: in jContent, for each store, {}', createList, e)
    throw e
}
if (storePaths.isEmpty()) {
    log.info('No site uses the template set {}: no module status to create', templateSet)
    return
}

// Creates the missing statuses of each store with their texts. Each store saves in its own session, so a store that
// fails logs its manual fix and leaves no change to the next store. stores keeps each store that saved, with what it
// created, so the publication also reaches an existing list that is not live.
List<Map> stores = []
storePaths.each { String sitePath ->
    try {
        Map saved = jcrTemplate.doExecuteWithSystemSessionAsUser(null, Constants.EDIT_WORKSPACE, null, { JCRSessionWrapper session ->
            def contents = session.getNode(sitePath + FileSystem.SEPARATOR + 'contents')
            Map store = [path: contents.path + FileSystem.SEPARATOR + listName, ids: [], names: []]
            def list = contents.hasNode(listName) ? contents.getNode(listName) : null
            if (list == null) {
                list = contents.addNode(listName, 'jnt:forgeModuleStatusList')
                writeTexts(list, [title: listTitle])
                store.ids << list.identifier
            } else if (!list.isNodeType('jnt:forgeModuleStatusList')) {
                log.error('Cannot create the module statuses of the store {}: its contents/{} is not a "Module statuses" '
                        + 'list. Jahia does not run this patch again: in jContent, rename or delete that node, then {}',
                        sitePath, listName, createList)
                return null
            }
            statuses.each { status ->
                if (!list.hasNode(status.name)) {
                    def node = list.addNode(status.name, 'jnt:forgeModuleStatus')
                    writeTexts(node, status)
                    store.ids << node.identifier
                    store.names << status.name
                }
            }
            store.listId = list.identifier
            session.save()
            return store
        } as JCRCallback<Map>)
        if (saved != null) {
            stores << saved
        }
    } catch (Exception e) {
        log.error('Cannot create the module statuses of the store {}. Jahia does not run this patch again: in jContent, {}',
                sitePath, createList, e)
    }
}
if (stores.isEmpty()) {
    return
}

// The storefront reads the statuses in the live workspace, so the patch publishes them. The publication reads the
// session of the current user, so it runs as root.
JCRSessionFactory sessionFactory = JCRSessionFactory.getInstance()
def previousUser = sessionFactory.getCurrentUser()
try {
    sessionFactory.setCurrentUser(JahiaUserManagerService.getInstance().lookupRootUser().getJahiaUser())
    def publication = JCRPublicationService.getInstance()
    stores.each { Map store ->
        String done = store.names ? "Created the module statuses ${store.names.join(', ')} under ${store.path}" :
                "Found the module statuses under ${store.path}"
        try {
            boolean live = jcrTemplate.doExecuteWithSystemSessionAsUser(null, Constants.LIVE_WORKSPACE, null, { JCRSessionWrapper session ->
                session.nodeExists(store.path)
            } as JCRCallback<Boolean>)
            if (store.ids.isEmpty() && live) {
                log.info('{}: nothing to create', done)
                return
            }
            if (live) {
                store.ids.each { String id ->
                    publication.publishByMainId(id, Constants.EDIT_WORKSPACE, Constants.LIVE_WORKSPACE, languages as Set, false, null)
                }
            } else {
                publication.publishByMainId(store.listId, Constants.EDIT_WORKSPACE, Constants.LIVE_WORKSPACE,
                        languages as Set, true, null)
            }
            log.info('{}, and published them', done)
        } catch (Exception e) {
            log.error('{}, but cannot publish them: publish {} in jContent', done, store.path, e)
        }
    }
} catch (Exception e) {
    log.error('Cannot publish the module statuses. Jahia does not run this patch again: publish {} in jContent',
            stores*.path.join(', '), e)
    throw e
} finally {
    try {
        // A thread with no request has no filter that closes the sessions of the publication.
        if (previousUser == null && sessionFactory.getCurrentUser() != null) {
            sessionFactory.closeAllSessions()
        }
    } finally {
        sessionFactory.setCurrentUser(previousUser)
    }
}
