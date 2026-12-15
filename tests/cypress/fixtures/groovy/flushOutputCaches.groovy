// Flushes the HTML output caches, so that the next render reads the current configuration.
// The fragment cache key of the store header does not include the login URL: a change of the
// login URL shows in the header only after this flush (see docs/MFA-SIGN-IN.md of jahia-store-template).
// Result: "FLUSHED", or "SCRIPT_ERROR=..." on failure.
import org.jahia.services.cache.CacheHelper

def result
try {
    CacheHelper.flushOutputCaches(true)
    result = "FLUSHED"
} catch (Throwable t) {
    result = "SCRIPT_ERROR=" + t.getClass().getName() + ": " + t.getMessage()
}
setResult(result)
