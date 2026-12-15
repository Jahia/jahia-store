package org.jahia.modules.forge.validation;

import org.osgi.service.component.annotations.Component;

/**
 * The code review check, run by a Cortex session on the archive. Until a service runs it, an
 * administrator gives the prompt to Cortex and pastes its answer.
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
        return "A review of what the archive ships, against the conventions of a Jahia module.";
    }

    @Override
    public int getOrder() {
        return 20;
    }
}
