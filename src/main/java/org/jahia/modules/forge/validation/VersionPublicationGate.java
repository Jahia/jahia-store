package org.jahia.modules.forge.validation;

import org.jahia.services.content.JCRStoreService;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Reference;

/** Registers {@link VersionPublicationValidator} on the version type while the module runs. */
@Component(immediate = true)
public class VersionPublicationGate {

    static final String VERSION_TYPE = "jnt:forgeModuleVersion";

    @Reference
    private ValidationService validationService;

    @Activate
    public void activate() {
        JCRStoreService.getInstance().addValidator(VERSION_TYPE, VersionPublicationValidator.class);
    }

    @Deactivate
    public void deactivate() {
        JCRStoreService.getInstance().removeValidator(VERSION_TYPE);
    }
}
