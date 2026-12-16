package org.jahia.modules.forge.graphql;

import graphql.annotations.annotationTypes.GraphQLDescription;
import graphql.annotations.annotationTypes.GraphQLField;
import graphql.annotations.annotationTypes.GraphQLName;

/** The registration of a git-backed module, as the GraphQL API shows it. */
@GraphQLName("GitModule")
@GraphQLDescription("A module whose description, versions and artefacts a git repository holds")
public class GqlGitModule {

    private final String name;
    private final String gitUrl;
    private final String registeredBy;
    private final String path;
    private final String mountStatus;

    private final String company;
    private final String companyGroup;

    @GraphQLField
    @GraphQLDescription("The id of the company whose folder holds the data of the module; none for the folder of the store")
    public String getCompany() {
        return company;
    }

    @GraphQLField
    @GraphQLDescription("The group of the company the module was registered for")
    public String getCompanyGroup() {
        return companyGroup;
    }

    /**
     * @param company      the company whose folder holds the data of the module, or null
     * @param companyGroup the group of the company the module was registered for, or null
     */
    public GqlGitModule(String name, String gitUrl, String registeredBy, String path, String mountStatus, String company,
                        String companyGroup) {
        this.name = name;
        this.gitUrl = gitUrl;
        this.registeredBy = registeredBy;
        this.path = path;
        this.mountStatus = mountStatus;
        this.company = company;
        this.companyGroup = companyGroup;
    }

    @GraphQLField
    @GraphQLDescription("The module name, which is the node name under modules-repository")
    public String getName() {
        return name;
    }

    @GraphQLField
    @GraphQLDescription("The HTTP URL of the repository")
    public String getGitUrl() {
        return gitUrl;
    }

    @GraphQLField
    @GraphQLDescription("The user the module is registered for, who the module reads as its creator")
    public String getRegisteredBy() {
        return registeredBy;
    }

    @GraphQLField
    @GraphQLDescription("The JCR path the module is served at")
    public String getPath() {
        return path;
    }

    @GraphQLField
    @GraphQLDescription("The mount status Jahia reports: mounted, unmounted, waiting or error")
    public String getMountStatus() {
        return mountStatus;
    }
}
