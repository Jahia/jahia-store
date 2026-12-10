// Runs again the patch 01-moduleStatusCategories that the jahia-store bundle ships, as Jahia runs it at startup.
// Result: "RAN", or "SCRIPT_ERROR=..." on failure.
import org.jahia.osgi.BundleUtils
import org.slf4j.LoggerFactory

def result
try {
    def bundle = BundleUtils.getBundleBySymbolicName('jahia-store', null)
    def patch = bundle.getEntry('META-INF/patches/groovy/01-moduleStatusCategories.started.groovy').getText('UTF-8')
    def binding = new Binding([log: LoggerFactory.getLogger('01-moduleStatusCategories')])
    new GroovyShell(getClass().getClassLoader(), binding).evaluate(patch)
    result = 'RAN'
} catch (Throwable t) {
    result = 'SCRIPT_ERROR=' + t.getClass().getName() + ': ' + t.getMessage()
}
setResult(result)
