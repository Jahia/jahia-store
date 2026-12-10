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

// Creates /sites/systemsite/categories/module-statuses and one subcategory per module status, with the titles,
// summaries and definitions in English and French, and publishes them. ForgeStatusChoiceListInitializer offers
// these subcategories, and the storefront reads them in the live workspace. An existing category keeps its texts,
// so an edited status is never overwritten. The patch publishes the whole tree when its root is not live, else only
// the categories it created. Jahia runs this patch once per module, even after a failure, so each failure logs the
// manual fix.

String categoriesPath = JahiaSitesService.SITES_JCR_PATH + FileSystem.SEPARATOR + JahiaSitesService.SYSTEM_SITE_KEY +
        FileSystem.SEPARATOR + 'categories'
String rootName = 'module-statuses'
Map rootTitle = [en: 'Module statuses', fr: 'Statuts des modules']
List<Map> statuses = [
        [name      : 'community',
         title     : [en: 'Community', fr: 'Community'],
         summary   : [en: 'Contributed by a Jahian or a community member. Jahia does not check its quality or support it.',
                      fr: 'Proposé par un Jahien ou un membre de la communauté. Jahia ne contrôle pas sa qualité et ne le supporte pas.'],
         definition: [en: 'Contributed by a Jahian or by an external member of the community. Jahia does not check its quality and does not support it.',
                      fr: 'Proposé par un Jahien ou par un membre externe de la communauté. Jahia ne contrôle pas sa qualité et ne le supporte pas.']],
        [name      : 'community-reviewed',
         title     : [en: 'Community (reviewed)', fr: 'Community (reviewed)'],
         summary   : [en: 'Reviewed by Jahia and safe to use in production. An active maintainer fixes issues on a best-effort basis. Not covered by Jahia Support.',
                      fr: 'Revu par Jahia et utilisable en production en toute sécurité. Un mainteneur actif corrige les problèmes au mieux. Non couvert par le support Jahia.'],
         definition: [en: 'A community module that Jahia has reviewed against the standards of its own modules, and that is safe to use in production. Jahia Support does not cover it, but an active maintainer answers issues on its GitHub repository on a best-effort basis. Before a module gets this status, a Jahia designer and product manager review its interface, which uses Moonstone, the Jahia Design System. The module is available in English, French and German, and is tested on a website with 10,000 pages. Automated Cypress tests check its features at every change. It passes the Jahia security scan, the Jahia code quality checks in SonarQube, and the Jahia front-end and code review standards. Its store page has a description and screenshots.',
                      fr: "Module de la communauté que Jahia a revu selon les standards de ses propres modules, et utilisable en production en toute sécurité. Le support Jahia ne le couvre pas, mais un mainteneur actif répond au mieux aux tickets ouverts sur son dépôt GitHub. Avant d'obtenir ce statut, l'interface du module est revue par un designer et un product manager de Jahia, et elle utilise Moonstone, le design system de Jahia. Le module est disponible en anglais, en français et en allemand, et il est testé sur un site de 10 000 pages. Des tests Cypress automatisés vérifient ses fonctionnalités à chaque modification. Il passe le scan de sécurité de Jahia, les contrôles de qualité de code Jahia dans SonarQube, ainsi que les standards front-end et de revue de code de Jahia. Sa page sur le store présente une description et des captures d'écran."]],
        [name      : 'labs',
         title     : [en: 'Labs', fr: 'Labs'],
         summary   : [en: 'A Jahia proof of concept, released to gauge interest. Not supported, not for production.',
                      fr: "Preuve de concept de Jahia, publiée pour mesurer l'intérêt. Non supporté, déconseillé en production."],
         definition: [en: 'Usually comes from a proof of concept. Jahia releases it to gauge interest in its features, so it can be incomplete. Jahia does not support it and does not recommend it for production use.',
                      fr: "Vient le plus souvent d'une preuve de concept. Jahia le publie pour mesurer l'intérêt pour ses fonctionnalités, donc il peut être incomplet. Jahia ne le supporte pas et ne le recommande pas pour la production."]],
        [name      : 'supported',
         title     : [en: 'Supported', fr: 'Supported'],
         summary   : [en: 'Officially supported by Jahia. The support team helps you with any issue.',
                      fr: "Supporté officiellement par Jahia. L'équipe support vous aide en cas de problème."],
         definition: [en: 'Built by the Jahia engineering team and officially supported by Jahia. If you have an issue with the module, the Jahia support team helps you.',
                      fr: "Développé par l'équipe d'ingénierie de Jahia et supporté officiellement par Jahia. En cas de problème avec le module, l'équipe support de Jahia vous aide."]],
        [name      : 'legacy',
         title     : [en: 'Legacy', fr: 'Legacy'],
         summary   : [en: 'Its source repository is archived. The module stays available, with no new development.',
                      fr: 'Son dépôt de code est archivé. Le module reste disponible, sans nouveau développement.'],
         definition: [en: 'Its source repository is archived, so the module gets no new development. The module stays available in the store, and you can still fork its repository.',
                      fr: 'Son dépôt de code est archivé, donc le module ne reçoit plus de développement. Il reste disponible dans le store, et vous pouvez toujours forker son dépôt.']]
]

JCRTemplate jcrTemplate = JCRTemplate.getInstance()
String rootPath = categoriesPath + FileSystem.SEPARATOR + rootName
List<String> languages = ['en', 'fr']

// Writes the texts of a category in each language, on its translation nodes, so one save holds them all.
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

// Creates the missing categories with their texts, in one save, and returns the ids and the names it created.
Map created
try {
    created = jcrTemplate.doExecuteWithSystemSessionAsUser(null, Constants.EDIT_WORKSPACE, null, { JCRSessionWrapper session ->
        Map result = [ids: [], names: []]
        def categories = session.getNode(categoriesPath)
        def root = categories.hasNode(rootName) ? categories.getNode(rootName) : null
        if (root == null) {
            root = categories.addNode(rootName, 'jnt:category')
            writeTexts(root, [title: rootTitle])
            result.ids << root.identifier
        }
        statuses.each { status ->
            if (!root.hasNode(status.name)) {
                def node = root.addNode(status.name, 'jnt:category')
                node.addMixin('jmix:forgeStatusInfo')
                writeTexts(node, status)
                result.ids << node.identifier
                result.names << status.name
            }
        }
        session.save()
        result.rootId = root.identifier
        return result
    } as JCRCallback<Map>)
} catch (Exception e) {
    log.error('Cannot create the module status categories under {}. Jahia does not run this patch again: in jContent, '
            + 'create the subcategories {}, each with the mixin "Module status", and publish them', rootPath,
            statuses*.name.join(', '), e)
    throw e
}
String done = created.names ? "Created the module statuses ${created.names.join(', ')} under ${rootPath}" :
        "Found the module statuses under ${rootPath}"

// The storefront reads the categories in the live workspace. A category is jmix:autoPublish, but a save on a thread
// with no user, as at a module start, stays unpublished, so the patch publishes them. The publication reads the
// session of the current user, so it runs as root.
JCRSessionFactory sessionFactory = JCRSessionFactory.getInstance()
def previousUser = sessionFactory.getCurrentUser()
try {
    boolean live = jcrTemplate.doExecuteWithSystemSessionAsUser(null, Constants.LIVE_WORKSPACE, null, { JCRSessionWrapper session ->
        session.nodeExists(rootPath)
    } as JCRCallback<Boolean>)
    if (created.ids.isEmpty() && live) {
        log.info('The module status categories exist under {}: nothing to create', rootPath)
        return
    }
    sessionFactory.setCurrentUser(JahiaUserManagerService.getInstance().lookupRootUser().getJahiaUser())
    def publication = JCRPublicationService.getInstance()
    if (live) {
        created.ids.each { String id ->
            publication.publishByMainId(id, Constants.EDIT_WORKSPACE, Constants.LIVE_WORKSPACE, languages as Set, false, null)
        }
    } else {
        publication.publishByMainId(created.rootId, Constants.EDIT_WORKSPACE, Constants.LIVE_WORKSPACE,
                languages as Set, true, null)
    }
    log.info('{}, and published them', done)
} catch (Exception e) {
    log.error('{}, but cannot publish them: publish {} in jContent', done, rootPath, e)
} finally {
    // A thread with no request has no filter that closes the sessions of the publication.
    if (previousUser == null && sessionFactory.getCurrentUser() != null) {
        sessionFactory.closeAllSessions()
    }
    sessionFactory.setCurrentUser(previousUser)
}
