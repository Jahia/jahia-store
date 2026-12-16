package org.jahia.modules.forge.graphql;

import graphql.annotations.annotationTypes.GraphQLDescription;
import graphql.annotations.annotationTypes.GraphQLField;
import graphql.annotations.annotationTypes.GraphQLName;
import java.util.List;
import org.jahia.modules.forge.company.Company;

@GraphQLName("ForgeCompany")
@GraphQLDescription("A company of a store: the group ids, the groups and the git URL prefixes it allows")
public class GqlCompany {

    private final Company company;

    public GqlCompany(Company company) {
        this.company = company;
    }

    @GraphQLField
    @GraphQLDescription("The name of the node of the company, which a mutation takes")
    public String getId() {
        return company.getId();
    }

    @GraphQLField
    public String getName() {
        return company.getName();
    }

    @GraphQLField
    @GraphQLDescription("The Maven group ids of the git-backed modules a member of the company may register")
    public List<String> getGroupIds() {
        return company.getGroupIds();
    }

    @GraphQLField
    @GraphQLDescription("The names of the Jahia groups whose members belong to the company")
    public List<String> getGroups() {
        return company.getGroups();
    }

    @GraphQLField
    @GraphQLDescription("The prefixes of the git URLs a member of the company may register")
    public List<String> getGitUrlPrefixes() {
        return company.getGitUrlPrefixes();
    }
}
