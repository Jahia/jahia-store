package org.jahia.modules.forge.validation;

import org.osgi.service.component.annotations.Component;

/**
 * The code review check, run by a Cortex session on the archive and on what the repository
 * states for the version, such as its notes: the documentation of a module is part of its code.
 * Until a service runs it, an administrator gives the prompt to Cortex and pastes its answer.
 */
@Component(service = ModuleValidator.class, immediate = true, property = "forge.validator=code-review")
public class CortexReviewValidator extends PromptValidator {

    public static final String KEY = "code-review";

    public CortexReviewValidator() {
        super("/validation/code-review-prompt.md");
    }

    @Override
    public String getKey() {
        return KEY;
    }

    @Override
    public String getLabel() {
        return "Code review";
    }

    @Override
    public String getDescription() {
        return "A review of what the archive ships and of what the version states, such as its notes, against the conventions of a Jahia module.";
    }

    /** The review covers what the version states beside its archive, so a change of the version asks for it again. */
    @Override
    public boolean isAboutArtifact() {
        return false;
    }

    @Override
    public int getOrder() {
        return 20;
    }
}
