/*
 * set-issues-url.groovy
 * ---------------------------------------------------------------------------
 * Point the authorURL of store modules and packages to where a visitor creates an issue. The module
 * page labels that field "Where to create issues". A supported entry gets Jahia Support. Any other
 * entry gets the issues of its GitHub repository, when that repository is public, not archived and
 * open to issues. MAPPING holds the entries that change, as reviewed on storedev on 2026-12-16:
 * each with the value it held then and its new value. Every other entry keeps its value.
 *
 * The script changes an entry only while it holds its reviewed value. It reports an entry that
 * changed since, or that the store lacks, and leaves it as is. MODE = 'rollback' writes the reviewed
 * values back, under the same condition.
 *
 * SAVES WITH EVENT LISTENERS DISABLED, as backfill-upload-date.groovy does, so jcr:lastModified, which
 * dates and orders the module-list RSS feed, does not move. The script then flushes the render cache
 * of each changed entry, which the disabled listeners would have done.
 *
 * Run from Jahia Tools > Groovy Console or the provisioning API `executeScript`, with DRY_RUN = true
 * first. Run it in 'live': the storefront creates modules there, and storedev holds none in 'default'.
 * ---------------------------------------------------------------------------
 */

import org.jahia.services.content.JCRTemplate
import org.jahia.services.content.JCRSessionWrapper
import org.jahia.services.content.JCRNodeWrapper
import org.jahia.services.content.JCRCallback
import org.jahia.services.content.JCRObservationManager
import org.jahia.services.cache.CacheHelper
import org.jahia.api.Constants
import javax.jcr.RepositoryException

// ============================ CONFIG ============================
def SITE_KEY  = 'store'            // store site holding the modules-repository
def WORKSPACE = 'live'             // 'live', or 'default' for a store edited in jContent
def MODE      = 'apply'            // 'apply' writes the new values, 'rollback' the reviewed ones
def DRY_RUN   = true               // true = preview only, no writes
// ================================================================

def PROPERTY = 'authorURL'
def SUPPORT  = 'https://support.jahia.com/'

// [path under contents/modules-repository, reviewed value, new value]. An empty value is no property.
def MAPPING = [
    ['com/mogobiz/jahia/commerce-factory', 'http://www.jahia.com', SUPPORT],
    ['com/mogobiz/jahia/ecommerce-marketingfactory-plugin-wrapper', 'http://www.jahia.com', SUPPORT],
    ['com/mogobiz/jahia/ecommerce-server-settings', 'http://www.jahia.com', SUPPORT],
    ['com/mogobiz/jahia/sample-commerce-templates', 'http://www.jahia.com', SUPPORT],
    ['org/foo/modules/findservlet', 'http://www.jahia.com', 'https://github.com/wassek/findServlet/issues'],
    ['org/foo/modules/workflow-tasks-cleaner', 'https://github.com/Jahia/workflow-tasks-cleaner', 'https://github.com/Jahia/workflow-tasks-cleaner/issues'],
    ['org/jahia/community/bulk-create-users', 'https://github.com/Jahia/bulk-create-users', 'https://github.com/Jahia/bulk-create-users/issues'],
    ['org/jahia/community/clusterlucenereindex', 'http://www.jahia.com', 'https://github.com/Jahia/clusterlucenereindex/issues'],
    ['org/jahia/community/custom-code-block', 'http://www.jahia.com', 'https://github.com/Jahia/custom-code-block/issues'],
    ['org/jahia/community/favicon-manager', 'https://github.com/Jahia/favicon-manager', 'https://github.com/Jahia/favicon-manager/issues'],
    ['org/jahia/community/graphql-extension-websites', 'https://github.com/Jahia/graphql-extension-websites', 'https://github.com/Jahia/graphql-extension-websites/issues'],
    ['org/jahia/community/jahia-cloud-threads-heap-dumps-provider', 'https://github.com/Jahia/jahia-cloud-threads-heap-dumps-provider', 'https://github.com/Jahia/jahia-cloud-threads-heap-dumps-provider/issues'],
    ['org/jahia/community/jcr-stats', 'http://www.jahia.com', 'https://github.com/Jahia/jcr-stats/issues'],
    ['org/jahia/community/maintenancepersite', 'http://www.jahia.com', 'https://github.com/Jahia/maintenancepersite/issues'],
    ['org/jahia/community/modules/access-rights-utils', 'http://www.jahia.com', 'https://github.com/Jahia/access-rights-utils/issues'],
    ['org/jahia/community/modules/autofileuploader', 'http://www.jahia.com', 'https://github.com/wassek/autofileuploader/issues'],
    ['org/jahia/community/modules/extended-groovy-console', 'http://www.jahia.com', 'https://github.com/Jahia/extended-groovy-console/issues'],
    ['org/jahia/community/modules/prevent-cross-sites-access', 'https://github.com/Jahia/prevent-cross-sites-access', 'https://github.com/Jahia/prevent-cross-sites-access/issues'],
    ['org/jahia/community/modules/store-template', 'http://www.jahia.com', 'https://github.com/Jahia/store-template/issues'],
    ['org/jahia/community/modules/user-cleanup-tool', 'http://www.jahia.com', 'https://github.com/Jahia/user-cleanup-tool/issues'],
    ['org/jahia/community/osgi-configurations-manager', 'http://www.jahia.com', 'https://github.com/Jahia/osgi-configurations-manager/issues'],
    ['org/jahia/community/provisioning-generator', 'http://www.jahia.com', 'https://github.com/Jahia/provisioning-generator/issues'],
    ['org/jahia/community/site-settings-error-pages', 'http://www.jahia.com', 'https://github.com/Jahia/site-settings-error-pages/issues'],
    ['org/jahia/community/versions-cleaner', 'https://github.com/Jahia/versions-cleaner', 'https://github.com/Jahia/versions-cleaner/issues'],
    ['org/jahia/modules/addstuff', 'http://www.jahia.com', 'https://github.com/Jahia/addStuff/issues'],
    ['org/jahia/modules/allsports-commerce-templates', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/animate', 'http://www.jahia.com', 'https://github.com/Jahia/animate/issues'],
    ['org/jahia/modules/app-shell', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/assets', 'http://www.jahia.com', 'https://github.com/Jahia/assets/issues'],
    ['org/jahia/modules/at-internet', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/augmented-search', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/augmented-search-ui', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/autofileuploader', 'http://www.jahia.com', 'https://github.com/wassek/autofileuploader/issues'],
    ['org/jahia/modules/blueimp-gallery', 'https://github.com/DameniMilo/blueimp-gallery', 'https://github.com/DameniMilo/blueimp-gallery/issues'],
    ['org/jahia/modules/bodymovin', 'http://www.jahia.com', 'https://github.com/pvollenweider/bodymovin/issues'],
    ['org/jahia/modules/bootstrap4-components', 'http://www.jahia.com', 'https://github.com/Jahia/bootstrap4/issues'],
    ['org/jahia/modules/bootstrap4-core', 'http://www.jahia.com', 'https://github.com/Jahia/bootstrap4/issues'],
    ['org/jahia/modules/brute-force-login-protection', 'https://github.com/Jahia/brute-force-login-protection', 'https://github.com/Jahia/brute-force-login-protection/issues'],
    ['org/jahia/modules/cas-authentication-valve', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/ckeditor', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/cmis-provider', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/community/customgpt-ai', 'https://github.com/Jahia/customgpt-ai', 'https://github.com/Jahia/customgpt-ai/issues'],
    ['org/jahia/modules/content-editor', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/content-integrity', 'http://www.jahia.com', 'https://github.com/Jahia/content-integrity/issues'],
    ['org/jahia/modules/content-reports', 'http://www.jahia.com', 'https://github.com/Jahia/content-reports/issues'],
    ['org/jahia/modules/content-security-policy', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/cookie-consent', 'http://www.jahia.com', 'https://github.com/Smile-SA/jahia-cookie-consent/issues'],
    ['org/jahia/modules/copy-to-other-languages', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/database-connector', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/dependencies-analyzer', 'https://github.com/Erenthil/dependencies-analyzer', 'https://github.com/Erenthil/dependencies-analyzer/issues'],
    ['org/jahia/modules/digitall', 'http://www.jahia.com', 'https://github.com/Jahia/digitall/issues'],
    ['org/jahia/modules/directive-filter', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/distributed-sessions', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/download-helper', 'http://www.jahia.com', 'https://github.com/Jahia/download-helper/issues'],
    ['org/jahia/modules/dx-base-demo-templates', 'http://www.jahia.com', 'https://github.com/Jahia/jahia-base-demo-templates/issues'],
    ['org/jahia/modules/elasticsearch-client', 'http://www.jahia.com', 'https://github.com/Jahia/elasticsearch-client/issues'],
    ['org/jahia/modules/elasticsearch-connector', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/enlarge-your-session', 'https://github.com/pvollenweider/enlarge-your-session', 'https://github.com/pvollenweider/enlarge-your-session/issues'],
    ['org/jahia/modules/external-provider', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/external-provider-ui', 'http://www.jahia.com', 'https://github.com/Jahia/external-provider/issues'],
    ['org/jahia/modules/formbuilder', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/forms-core', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/forms-extended-inputs', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/forms-nocss-theme', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/forms-prefill', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/forms-snippets-extension', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/full-read-only-notifier', 'https://github.com/Jahia/full-read-only-notifier/releases', 'https://github.com/Jahia/full-read-only-notifier/issues'],
    ['org/jahia/modules/full-sitemap', 'http://www.jahia.com', 'https://github.com/pvollenweider/full-sitemap/issues'],
    ['org/jahia/modules/gateway', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/graphql-dxm-provider', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/healthcheck-cluster', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/highlightjs', 'http://www.jahia.com', 'https://github.com/Jahia/highlight.js/issues'],
    ['org/jahia/modules/html-filtering', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/jaas-authentication-valve', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/jahia-administration', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/jahia-authentication', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/jahia-csrf-guard', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/jahia-dashboard', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/jahia-dashboard-docs', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/jahia-marketo', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/jahia-oauth', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/jahia-page-composer', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/jahia-repository-explorer', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/jahia-translation-globallink', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/jahia-ui-root', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/jahia-user-entries', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/javascript-modules-engine', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/javascript/jahia-store-template', '', 'https://github.com/Jahia/store-template/issues'],
    ['org/jahia/modules/javascript/luxe-jahia-demo', 'https://github.com/Jahia/luxe-jahia-demo/', SUPPORT],
    ['org/jahia/modules/jcifs-authentication-valve', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/jcontent', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/jcr-account-creation-notification', 'https://github.com/Jahia/jcr-account-creation-notification', 'https://github.com/Jahia/jcr-account-creation-notification/issues'],
    ['org/jahia/modules/jcr-auth-provider', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/jcr-oauth-provider', 'http://www.jahia.com', 'https://github.com/Jahia/jcr-auth-provider/issues'],
    ['org/jahia/modules/jcr-remoting', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/jexperience', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/jexperience-auth-data-mapper', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/jexperience-components', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/jexperience-dashboards', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/jexperience-forms-bridge', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/jexperience-queries-components', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/kibana-dashboards-provider', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/ldap', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/legacy-default-components', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/linkedin-oauth-connector', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/local-site-manager', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/luxe-prepackaged-website', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/macros', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/marketing-factory-angular', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/mf-personalized-news-retriever', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/moderate-messages', 'https://github.com/smonier', 'https://github.com/smonier/moderate-messages/issues'],
    ['org/jahia/modules/modulesexporter', 'http://www.jahia.com', 'https://github.com/wmnedel/modulesexporter/issues'],
    ['org/jahia/modules/newsletter', 'http://www.jahia.com', 'https://github.com/Jahia/JahiApp-Newsletter/issues'],
    ['org/jahia/modules/olark', 'https://github.com/pvollenweider/olark', 'https://github.com/pvollenweider/olark/issues'],
    ['org/jahia/modules/page-performance-analyzer', 'http://www.jahia.com', 'https://github.com/Jahia/performance-analyser-panel/issues'],
    ['org/jahia/modules/pagesortmenu', 'http://www.jahia.com', 'https://github.com/wassek/pagesortmenu/issues'],
    ['org/jahia/modules/personal-api-tokens', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/popperjs', 'http://www.jahia.com', 'https://github.com/Jahia/popper.js/issues'],
    ['org/jahia/modules/reading-time', 'https://github.com/pvollenweider/reading-time', 'https://github.com/pvollenweider/reading-time/issues'],
    ['org/jahia/modules/remotepublish', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/richtext-ckeditor5', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/robots', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/robotsnoindex', 'http://www.jahia.com', 'https://github.com/pvollenweider/robotsNoindex/issues'],
    ['org/jahia/modules/robotstxt', 'https://github.com/Erenthil/robotstxt', 'https://github.com/Erenthil/robotstxt/issues'],
    ['org/jahia/modules/root-login-notification', 'https://github.com/Jahia/root-login-notification', 'https://github.com/Jahia/root-login-notification/issues'],
    ['org/jahia/modules/saml-authentication-valve', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/scheduled-publication-workflow', 'http://www.jahia.com', 'https://github.com/Jahia/scheduled-publication-workflow/issues'],
    ['org/jahia/modules/search-provider-elasticsearch', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/search-provider-elasticsearch-facet', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/security-filter-tools', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/securitytxt', 'http://www.jahia.com', 'https://github.com/Erenthil/securitytxt/issues'],
    ['org/jahia/modules/server-availability-manager', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/share-selection', 'https://github.com/pvollenweider/share-selection', 'https://github.com/pvollenweider/share-selection/issues'],
    ['org/jahia/modules/site-settings-error-pages', 'https://github.com/yossBen/jahia/tree/master/site-settings-error-pages/', 'https://github.com/yossBen/jahia/issues'],
    ['org/jahia/modules/site-settings-publication', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/site-settings-seo', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/siteimprove-connector', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/sitemap', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/skins', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/spnego-authentication-valve', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/staticHTML', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/store-template', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/stylish-portfolio-template', 'http://www.jahia.com', 'https://github.com/pvollenweider/stylish-portfolio-template/issues'],
    ['org/jahia/modules/support-token-authentication-valve', 'https://github.com/Jahia/support-token-authentication-valve', 'https://github.com/Jahia/support-token-authentication-valve/issues'],
    ['org/jahia/modules/toc', 'http://www.jahia.com', 'https://github.com/Jahia/toc/issues'],
    ['org/jahia/modules/tomcat-log-provider', 'https://github.com/Jahia/tomcat-log-provider', 'https://github.com/Jahia/tomcat-log-provider/issues'],
    ['org/jahia/modules/tools', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/twitter', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/user-cleanup-tool', 'http://www.jahia.com', 'https://github.com/Jahia/user-cleanup-tool/issues'],
    ['org/jahia/modules/visibilitydashboard', 'http://www.jahia.com', 'https://github.com/smonier/visibilityDashboard/issues'],
    ['org/jahia/modules/webClipping', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/webflow-filter', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/what-is-my-public-server-ip', 'https://github.com/Jahia/what-is-my-public-server-ip', 'https://github.com/Jahia/what-is-my-public-server-ip/issues'],
    ['org/jahia/modules/workflow-extender', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/workspace-factory', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/modules/workspace-factory-management', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/ps/modules/cache-utils', 'http://www.jahia.com', 'https://github.com/Jahia/cache-utils/issues'],
    ['org/jahia/se/modules/cloudinary-picker', 'http://www.jahia.com', 'https://github.com/Jahia/cloudinary-picker/issues'],
    ['org/jahia/se/modules/content-releases', 'https://www.jahia.com', 'https://github.com/Jahia/content-releases/issues'],
    ['org/jahia/se/modules/cron-ui-selector', 'http://www.jahia.com', 'https://github.com/Jahia/cron-ui-selector/issues'],
    ['org/jahia/se/modules/demo-user-portal', 'http://www.jahia.com', 'https://github.com/Jahia/demo-user-portal/issues'],
    ['org/jahia/se/modules/exportContentToCsv', 'http://www.jahia.com', 'https://github.com/smonier/exportContentToCsv/issues'],
    ['org/jahia/se/modules/gemini-ai-prompt/gemini-ai-prompt', 'https://github.com/smonier', 'https://github.com/smonier/gemini-ai-prompt/issues'],
    ['org/jahia/se/modules/importContentFromJson', 'http://www.jahia.com', 'https://github.com/smonier/importContentFromJson/issues'],
    ['org/jahia/se/modules/industrial', 'http://www.jahia.com', 'https://github.com/Jahia/industrial/issues'],
    ['org/jahia/se/modules/industrial-form-theme', 'Hervé Duchesne', 'https://github.com/hduchesne/industrial-form-theme/issues'],
    ['org/jahia/se/modules/industrial-media-component', 'http://www.jahia.com', 'https://github.com/hduchesne/industrial-media-component/issues'],
    ['org/jahia/se/modules/industrial-website', 'http://www.jahia.com', 'https://github.com/Jahia/industrial-website/issues'],
    ['org/jahia/se/modules/keepicker', 'http://www.jahia.com', SUPPORT],
    ['org/jahia/se/modules/meaningCloudServices', 'http://www.jahia.com', 'https://github.com/smonier/meaningCloudServices/issues'],
    ['org/jahia/se/modules/quiz-4-jahia', 'https://github.com/Jahia/quiz-4-jahia', 'https://github.com/Jahia/quiz-4-jahia/issues'],
    ['org/jahia/se/modules/se-jExp-utils', 'http://www.jahia.com', 'https://github.com/Jahia/se-jExp-utils/issues'],
    ['org/jahia/se/modules/se-utils', 'http://www.jahia.com', 'https://github.com/Jahia/se-utils/issues'],
    ['org/jahia/se/modules/semji4jahia', 'http://www.jahia.com', 'https://github.com/Jahia/semj4jahia/issues'],
    ['org/jahia/se/modules/store-locator', 'http://www.jahia.com', 'https://github.com/smonier/store-locator/issues'],
    ['org/jahia/se/modules/translationExportImport', 'http://www.jahia.com', 'https://github.com/smonier/translationExportImport/issues'],
    ['org/jahia/support/modules/forcePublishAll', 'http://www.jahia.com', 'https://github.com/Jahia/force-publish-all/issues'],
    ['org/jahiacommunity/modules/aos', 'http://www.jahia.com', 'https://github.com/pvollenweider/aos/issues'],
    ['org/jahiacommunity/modules/bootstrap-icons', 'http://www.jahia.com', 'https://github.com/Jahia/bootstrap-icons/issues'],
    ['org/jahiacommunity/modules/bootstrap5-components', 'http://www.jahia.com', 'https://github.com/Jahia/bootstrap5/issues'],
    ['org/jahiacommunity/modules/bootstrap5-core', 'http://www.jahia.com', 'https://github.com/Jahia/bootstrap5/issues'],
    ['org/jahiacommunity/modules/bootstrap5-templates-starter', 'http://www.jahia.com', 'https://github.com/Jahia/bootstrap5/issues'],
    ['org/jahiacommunity/modules/html5-elements', 'http://www.jahia.com', 'https://github.com/Jahia/html5-elements/issues'],
    ['org/jahiacommunity/modules/jahia-saml-groups', 'https://github.com/Jahia/jahia-saml-groups', 'https://github.com/Jahia/jahia-saml-groups/issues'],
    ['org/jahiacommunity/modules/llms', 'https://github.com/Jahia/llms/', 'https://github.com/Jahia/llms/issues'],
    ['org/jahiacommunity/modules/permalink-generator', 'http://www.jahia.com', 'https://github.com/Jahia/permalink-generator/issues'],
    ['org/se/modules/bootstrap-social-login', 'https://github.com/smonier/bootstrap-social-login', 'https://github.com/smonier/bootstrap-social-login/issues'],
    ['org/se/modules/cocktail-provider', 'https://github.com/smonier/cocktail-provider', 'https://github.com/smonier/cocktail-provider/issues'],
    ['org/se/modules/currentsapi', 'https://github.com/smonier/currentsapi', 'https://github.com/smonier/currentsapi/issues'],
    ['org/se/modules/jira-portal-client', 'http://www.jahia.com', 'https://github.com/smonier/jira-portal-client/issues'],
    ['org/se/modules/media-galleries', 'http://www.jahia.com', 'https://github.com/Jahia/media-galleries/issues'],
    ['packages/Augmented Search', 'http://www.jahia.com', SUPPORT],
    ['packages/Bootstrap4', 'https://github.com/Jahia/bootstrap4', 'https://github.com/Jahia/bootstrap4/issues'],
    ['packages/Bootstrap5', 'https://github.com/Jahia/bootstrap5', 'https://github.com/Jahia/bootstrap5/issues'],
    ['packages/content-editor-package', '', SUPPORT],
    ['packages/digitall-package', '', 'https://github.com/Jahia/digitall-package/issues'],
    ['packages/ElasticsearchFrontEndSearch', 'https://www.jahia.com', SUPPORT],
    ['packages/Forms', 'http://www.jahia.com', SUPPORT],
    ['packages/MarketingFactory', '', SUPPORT],
    ['packages/seo-package', 'https://www.jahia.com', SUPPORT],
    ['packages/SiteSettingsSEOPackage', 'https://www.jahia.com', SUPPORT],
    ['packages/WsFactory', 'http://www.jahia.com/products/workspace-factory', SUPPORT]
]

def report = new StringBuilder()
def stats  = [changed: 0, alreadySet: 0, changedSince: 0, missing: 0]
def log    = { String msg -> report.append(msg).append('\n'); println msg }

if (!(MODE in ['apply', 'rollback'])) {
    throw new IllegalArgumentException("MODE must be 'apply' or 'rollback', got: ${MODE}")
}
if (WORKSPACE != Constants.LIVE_WORKSPACE && WORKSPACE != Constants.EDIT_WORKSPACE) {
    throw new IllegalArgumentException("WORKSPACE must be 'live' or 'default', got: ${WORKSPACE}")
}

JCRTemplate.getInstance().doExecuteWithSystemSession(null, WORKSPACE, { JCRSessionWrapper session ->

    def repoPath = "/sites/${SITE_KEY}/contents/modules-repository".toString()
    if (!session.nodeExists(repoPath)) {
        throw new RepositoryException("No modules-repository in '${WORKSPACE}': ${repoPath}")
    }
    log("set ${PROPERTY} — site='${SITE_KEY}' workspace='${WORKSPACE}' mode=${MODE} dryRun=${DRY_RUN}")

    def changedPaths = [] as Set
    MAPPING.each { String path, String reviewed, String target ->
        def from = MODE == 'apply' ? reviewed : target
        def to   = MODE == 'apply' ? target : reviewed
        def nodePath = "${repoPath}/${path}".toString()
        if (!session.nodeExists(nodePath)) {
            stats.missing++
            log("  ! missing, skipped: ${path}")
            return
        }
        JCRNodeWrapper node = session.getNode(nodePath)
        def current = node.hasProperty(PROPERTY) ? node.getProperty(PROPERTY).getString() : ''
        if (current == to) {
            stats.alreadySet++
            return
        }
        if (current != from) {
            stats.changedSince++
            log("  ! changed since the review, left as is: ${path} holds '${current}'")
            return
        }
        if (!DRY_RUN) {
            if (to) {
                node.setProperty(PROPERTY, to)
            } else {
                node.getProperty(PROPERTY).remove()
            }
        }
        changedPaths << nodePath
        stats.changed++
    }

    if (DRY_RUN) {
        log("\nDRY-RUN: discarding session (no changes persisted)")
    } else if (changedPaths) {
        JCRObservationManager.setAllEventListenersDisabled(Boolean.TRUE)
        try {
            session.save()
        } finally {
            JCRObservationManager.setAllEventListenersDisabled(Boolean.FALSE)
        }
        CacheHelper.flushOutputCachesForPaths(changedPaths, false)
        log("\nsaved ${WORKSPACE} workspace (event listeners disabled), flushed the render cache of ${changedPaths.size()} entries")
    }

    log("\n${MAPPING.size()} entries: ${DRY_RUN ? 'would change' : 'changed'} ${stats.changed}, already set ${stats.alreadySet}, " +
        "changed since the review ${stats.changedSince}, missing ${stats.missing}")
    report.toString()
} as JCRCallback)
