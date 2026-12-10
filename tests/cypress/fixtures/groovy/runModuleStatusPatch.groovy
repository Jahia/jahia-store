// Runs again the patch 01-moduleStatusCategories that the jahia-store bundle ships, on a thread with no current user,
// as at a module start, so a category reaches the live workspace only through the publication of the patch.
// Result: "RAN", or "SCRIPT_ERROR=..." on failure.
import org.jahia.osgi.BundleUtils
import org.jahia.services.content.JCRSessionFactory
import org.slf4j.LoggerFactory

def result
def sessionFactory = JCRSessionFactory.getInstance()
def previousUser = sessionFactory.getCurrentUser()
try {
    def bundle = BundleUtils.getBundleBySymbolicName('jahia-store', null)
    def patch = bundle.getEntry('META-INF/patches/groovy/01-moduleStatusCategories.started.groovy').getText('UTF-8')
    def binding = new Binding([log: LoggerFactory.getLogger('01-moduleStatusCategories')])
    sessionFactory.setCurrentUser(null)
    new GroovyShell(getClass().getClassLoader(), binding).evaluate(patch)
    result = 'RAN'
} catch (Throwable t) {
    result = 'SCRIPT_ERROR=' + t.getClass().getName() + ': ' + t.getMessage()
} finally {
    sessionFactory.setCurrentUser(previousUser)
}
setResult(result)
