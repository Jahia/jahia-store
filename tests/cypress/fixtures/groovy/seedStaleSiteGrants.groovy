// Writes `reader` ACL entries on a site for users that do not exist, through the Java API, which checks
// nothing. It stands in for an entry the store wrote before SEC-1016, or one whose user was deleted later.
// Replacements: SITE_PLACEHOLDER (the site key),
//               NAMES_PLACEHOLDER (user names separated by spaces).
// Result: "SEEDED=<the names written, separated by spaces>", or "SCRIPT_ERROR=..." on failure.
import org.jahia.services.content.JCRCallback
import org.jahia.services.content.JCRSessionWrapper
import org.jahia.services.content.JCRTemplate

def result
try {
    String[] names = "NAMES_PLACEHOLDER".trim().split("\\s+")
    JCRTemplate.getInstance().doExecuteWithSystemSessionAsUser(null, "default", null, new JCRCallback<Object>() {
        Object doInJCR(JCRSessionWrapper session) {
            def site = session.getNode("/sites/SITE_PLACEHOLDER")
            names.each { name -> site.grantRoles("u:" + name, ["reader"] as Set) }
            session.save()
            return null
        }
    })
    result = "SEEDED=" + names.join(" ")
} catch (Throwable t) {
    result = "SCRIPT_ERROR=" + t.getClass().getName() + ": " + t.getMessage()
}
setResult(result)
