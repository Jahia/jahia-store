// Deletes the per-site configurations of mfa-factors-extensions, which 43-mfaSignIn writes to
// enable TOTP on its test site. The deletion of a site does not remove them.
// Result: "DELETED=<count>", or "SCRIPT_ERROR=..." on failure.
import org.jahia.osgi.BundleUtils
import org.osgi.service.cm.ConfigurationAdmin

def result
try {
    def configurationAdmin = BundleUtils.getOsgiService(ConfigurationAdmin.class, null)
    def configurations = configurationAdmin.listConfigurations("(service.factoryPid=org.jahia.modules.mfa.extensions.site)") ?: []
    configurations.each { it.delete() }
    result = "DELETED=" + configurations.size()
} catch (Throwable t) {
    result = "SCRIPT_ERROR=" + t.getClass().getName() + ": " + t.getMessage()
}
setResult(result)
