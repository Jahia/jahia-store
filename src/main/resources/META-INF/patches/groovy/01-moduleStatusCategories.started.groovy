import org.jahia.api.Constants
import org.jahia.services.content.JCRCallback
import org.jahia.services.content.JCRPublicationService
import org.jahia.services.content.JCRSessionWrapper
import org.jahia.services.content.JCRTemplate

// Creates /sites/systemsite/categories/module-statuses and one subcategory per module status, with the titles,
// summaries and definitions in English and French. ForgeStatusChoiceListInitializer offers these subcategories,
// and the storefront reads them. An existing category keeps its texts, so an edited status is never overwritten.

String categoriesPath = '/sites/systemsite/categories'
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
         summary   : [en: 'Matches the Jahia technical stack, scanned for security vulnerabilities and actively maintained. Not supported by Jahia.',
                      fr: 'Conforme à la stack technique de Jahia, analysé pour les failles de sécurité et activement maintenu. Non supporté par Jahia.'],
         definition: [en: 'Matches the Jahia technical stack, has been scanned for security vulnerabilities and is actively maintained. Jahia does not support it, but you can open issues on its GitHub repository.',
                      fr: 'Conforme à la stack technique de Jahia, analysé pour détecter les failles de sécurité et activement maintenu. Jahia ne le supporte pas, mais vous pouvez ouvrir des tickets sur son dépôt GitHub.']],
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

// Creates the missing categories, and returns each one with its texts.
List<Map> created = jcrTemplate.doExecuteWithSystemSessionAsUser(null, Constants.EDIT_WORKSPACE, Locale.ENGLISH, { JCRSessionWrapper session ->
    List<Map> added = []
    def categories = session.getNode(categoriesPath)
    def root = categories.hasNode(rootName) ? categories.getNode(rootName) : null
    if (root == null) {
        root = categories.addNode(rootName, 'jnt:category')
        added << [path: root.path, texts: [title: rootTitle]]
    }
    statuses.each { status ->
        if (!root.hasNode(status.name)) {
            def node = root.addNode(status.name, 'jnt:category')
            node.addMixin('jmix:forgeStatusInfo')
            added << [path: node.path, texts: status]
        }
    }
    session.save()
    return added
} as JCRCallback<List<Map>>)

if (created.isEmpty()) {
    log.info('The module status categories exist under {}/{}: nothing to create', categoriesPath, rootName)
    return
}

['en', 'fr'].each { language ->
    jcrTemplate.doExecuteWithSystemSessionAsUser(null, Constants.EDIT_WORKSPACE, new Locale(language), { JCRSessionWrapper session ->
        created.each { category ->
            def node = session.getNode(category.path)
            node.setProperty('jcr:title', category.texts.title[language])
            if (category.texts.summary) {
                node.setProperty('summary', category.texts.summary[language])
                node.setProperty('definition', category.texts.definition[language])
            }
        }
        session.save()
        return null
    } as JCRCallback)
}

// The storefront reads the categories in the live workspace.
jcrTemplate.doExecuteWithSystemSessionAsUser(null, Constants.EDIT_WORKSPACE, null, { JCRSessionWrapper session ->
    String rootId = session.getNode(categoriesPath + '/' + rootName).identifier
    JCRPublicationService.getInstance().publishByMainId(rootId, Constants.EDIT_WORKSPACE, Constants.LIVE_WORKSPACE,
            ['en', 'fr'] as Set, true, null)
    return null
} as JCRCallback)

log.info('Created {} module status categories under {}/{}', created.size(), categoriesPath, rootName)
