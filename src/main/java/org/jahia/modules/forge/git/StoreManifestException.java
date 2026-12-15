package org.jahia.modules.forge.git;

/**
 * A repository that fails the contract of docs/git-backed-modules.md. The message names what
 * fails, so a registration can show it to the contributor as it is.
 */
public class StoreManifestException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public StoreManifestException(String message) {
        super(message);
    }

    public StoreManifestException(String message, Throwable cause) {
        super(message, cause);
    }
}
