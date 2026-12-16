package org.jahia.modules.forge.graphql;

import org.jahia.modules.graphql.provider.dxm.DataFetchingException;
import org.jahia.services.usermanager.JahiaUserManagerService;
import org.jahia.services.usermanager.JahiaUser;
import org.jahia.services.content.JCRSessionFactory;
import javax.jcr.RepositoryException;
import java.util.ArrayList;
import java.util.List;
import org.jahia.modules.forge.company.Companies;
import org.jahia.modules.forge.company.Company;

/** The companies of a store, read and written by an administrator of the store settings. */
public final class CompanyExtension {

    private static final String PERMISSION = "siteAdminForgeSettings";
    private static final String FAILURE = "Company management failed for site ";

    private CompanyExtension() {
    }

    public static List<GqlCompany> list(String siteKey) {
        return ForgeSiteAccess.executeAsSystemForSite(siteKey, PERMISSION, FAILURE, session -> {
            List<GqlCompany> companies = new ArrayList<>();
            for (Company company : Companies.list(session, siteKey)) {
                companies.add(new GqlCompany(company));
            }
            return companies;
        });
    }

    /** The groups of the caller that a company of the store names. */
    public static List<GqlCompanyGroup> mine(String siteKey) {
        ForgeSettingsMutationExtension.validateSiteKey(siteKey);
        List<GqlCompanyGroup> groups = new ArrayList<>();
        JahiaUser caller = JCRSessionFactory.getInstance().getCurrentUser();
        if (caller == null || JahiaUserManagerService.isGuest(caller)) {
            return groups;
        }
        try {
            for (Companies.Membership membership : Companies.memberships(siteKey, caller.getUsername())) {
                groups.add(new GqlCompanyGroup(membership.getGroup(), membership.getCompany().getId(), membership.getCompany().getName()));
            }
        } catch (RepositoryException e) {
            throw new ForgeSettingsException(FAILURE + siteKey, e);
        }
        return groups;
    }

    public static GqlCompany save(String siteKey, String id, String name, List<String> groupIds, List<String> groups,
                                  List<String> gitUrlPrefixes) {
        try {
            return ForgeSiteAccess.executeAsSystemForSite(siteKey, PERMISSION, FAILURE, session -> {
                Company company = Companies.save(session, siteKey, id, name, groupIds, groups, gitUrlPrefixes);
                Companies.mirror(siteKey, company);
                return new GqlCompany(company);
            });
        } catch (IllegalArgumentException e) {
            // A refusal the caller reads: the reason reaches the page, which a plain runtime exception does not.
            throw new DataFetchingException(e.getMessage());
        }
    }

    public static Boolean delete(String siteKey, String id) {
        try {
            return ForgeSiteAccess.executeAsSystemForSite(siteKey, PERMISSION, FAILURE, session -> Companies.delete(session, siteKey, id));
        } catch (IllegalArgumentException e) {
            // A refusal the caller reads: the reason reaches the page, which a plain runtime exception does not.
            throw new DataFetchingException(e.getMessage());
        }
    }
}
