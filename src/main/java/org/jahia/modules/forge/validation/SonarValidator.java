package org.jahia.modules.forge.validation;

import org.osgi.service.component.annotations.Component;

/**
 * The code quality check, backed by a SonarQube analysis. The analysis is not wired yet: every
 * version passes, and the comment says so.
 */
@Component(service = ModuleValidator.class, immediate = true, property = "forge.validator=quality")
public class SonarValidator implements ModuleValidator {

    public static final String KEY = "quality";

    @Override
    public String getKey() {
        return KEY;
    }

    @Override
    public String getLabel() {
        return "Code quality";
    }

    @Override
    public String getDescription() {
        return "The quality gate of the archive: bugs, code smells and duplication.";
    }

    @Override
    public int getOrder() {
        return 10;
    }

    @Override
    public ValidationResult validate(ModuleArtifact artifact) {
        return ValidationResult.approved("Quality gate passed. The analysis of the archive is not wired yet: every version passes this check.");
    }
}
