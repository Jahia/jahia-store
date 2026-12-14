package org.jahia.modules.forge.graphql;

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

    public static GqlCompany save(String siteKey, String id, String name, List<String> groupIds, List<String> groups,
                                  List<String> gitUrlPrefixes) {
        try {
            return ForgeSiteAccess.executeAsSystemForSite(siteKey, PERMISSION, FAILURE, session ->
                    new GqlCompany(Companies.save(session, siteKey, id, name, groupIds, groups, gitUrlPrefixes)));
        } catch (IllegalArgumentException e) {
            throw new ForgeSettingsException(e.getMessage(), e);
        }
    }

    public static Boolean delete(String siteKey, String id) {
        return ForgeSiteAccess.executeAsSystemForSite(siteKey, PERMISSION, FAILURE, session -> Companies.delete(session, siteKey, id));
    }
}
