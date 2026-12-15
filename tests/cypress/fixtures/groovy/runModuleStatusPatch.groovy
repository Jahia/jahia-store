// Runs again the patch 01-moduleStatuses that the deployed jahia-store-template ships, on a thread with no current
// user, as at a module start, so a status reaches the live workspace only through the publication of the patch.
// Result: "RAN", "PATCH_ERROR=..." with the errors that the patch logged or a user that it left on the thread, or
// "SCRIPT_ERROR=..." on failure.
import org.jahia.osgi.FrameworkService
import org.jahia.services.content.JCRSessionFactory
import org.osgi.framework.Bundle
import org.slf4j.LoggerFactory
import org.slf4j.helpers.MessageFormatter

def result
def logger = LoggerFactory.getLogger('01-moduleStatuses')
List<String> errors = []
// The patch logs a store that it cannot change or publish and goes on, so the fixture keeps each error to report it.
def patchLog = new Expando(
        info: { String message, Object... args -> logger.info(message, args) },
        error: { String message, Object... args ->
            errors << MessageFormatter.arrayFormat(message, args).message
            logger.error(message, args)
        })
def sessionFactory = JCRSessionFactory.getInstance()
def previousUser = sessionFactory.getCurrentUser()
try {
    def bundle = FrameworkService.getBundleContext().getBundles().find {
        it.symbolicName == 'jahia-store-template' && it.state == Bundle.ACTIVE
    }
    def patch = bundle.getEntry('META-INF/patches/groovy/01-moduleStatuses.started.groovy').getText('UTF-8')
    sessionFactory.setCurrentUser(null)
    new GroovyShell(getClass().getClassLoader(), new Binding([log: patchLog])).evaluate(patch)
    if (sessionFactory.getCurrentUser() != null) {
        errors << 'the patch left a user on the thread'
    }
    result = errors ? 'PATCH_ERROR=' + errors.join(' | ') : 'RAN'
} catch (Throwable t) {
    result = 'SCRIPT_ERROR=' + t.getClass().getName() + ': ' + t.getMessage()
} finally {
    sessionFactory.setCurrentUser(previousUser)
}
setResult(result)
