package org.jahia.modules.forge.graphql;

import graphql.annotations.annotationTypes.GraphQLDescription;
import graphql.annotations.annotationTypes.GraphQLField;
import graphql.annotations.annotationTypes.GraphQLName;

@GraphQLName("ForgeCompanyGroup")
@GraphQLDescription("A group of the caller that a company of the store names: what the caller registers a module for")
public class GqlCompanyGroup {

    private final String group;
    private final String companyId;
    private final String companyName;

    public GqlCompanyGroup(String group, String companyId, String companyName) {
        this.group = group;
        this.companyId = companyId;
        this.companyName = companyName;
    }

    @GraphQLField
    public String getGroup() {
        return group;
    }

    @GraphQLField
    public String getCompanyId() {
        return companyId;
    }

    @GraphQLField
    public String getCompanyName() {
        return companyName;
    }
}
