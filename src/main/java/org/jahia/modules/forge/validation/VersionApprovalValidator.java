package org.jahia.modules.forge.validation;

import org.osgi.service.component.annotations.Component;

/**
 * The approval of the version itself, apart from its archive: what a repository states for a
 * version, such as its notes and its requirements, is shown by the store, so a store administrator
 * approves it. A version the store holds itself changes through the store only, and passes.
 */
@Component(service = ModuleValidator.class, immediate = true, property = "forge.validator=version")
public class VersionApprovalValidator implements ModuleValidator {

    public static final String KEY = "version";

    @Override
    public String getKey() {
        return KEY;
    }

    @Override
    public String getLabel() {
        return "Version";
    }

    @Override
    public String getDescription() {
        return "What the version states beside its archive, such as its notes: a store administrator approves it.";
    }

    @Override
    public int getOrder() {
        return 40;
    }

    @Override
    public boolean isAboutArtifact() {
        return false;
    }

    @Override
    public ValidationResult validate(ModuleArtifact artifact) {
        if (artifact.getFingerprint() == null) {
            return ValidationResult.approved("The store holds the version itself.");
        }
        return ValidationResult.review(null, "Waiting for a store administrator to approve what the repository states for the version.");
    }
}
