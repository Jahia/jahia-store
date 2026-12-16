package org.jahia.modules.forge.graphql;

import graphql.annotations.annotationTypes.GraphQLDescription;
import graphql.annotations.annotationTypes.GraphQLField;
import graphql.annotations.annotationTypes.GraphQLName;
import graphql.annotations.annotationTypes.GraphQLNonNull;

import java.util.List;

/**
 * Write side of the Private App Store GraphQL surface, reached through the single
 * {@code forge} field on the root Mutation (see {@link ForgeMutationExtension}):
 * {@code mutation { forge { updateSettings(siteKey: "...", settings: {...}) { ... } } }}.
 *
 * <p>Grouping every store mutation under one namespace replaces the previous set of fields
 * (updateForgeSettings, setRootCategory, addForgeCategory, ...) that flattened straight onto
 * the global Mutation type. Each field here delegates to the focused logic holder for its
 * concern; the authorization and validation live there.
 */
@GraphQLName("ForgeMutation")
@GraphQLDescription("Private App Store mutations")
public class ForgeMutation {

    @GraphQLField
    @GraphQLName("updateSettings")
    @GraphQLDescription("Create or update the forge settings for a site")
    public GqlForgeSettings updateSettings(
            @GraphQLName("siteKey") @GraphQLNonNull final String siteKey,
            @GraphQLName("settings") @GraphQLNonNull @GraphQLDescription("Connection + branding fields") final ForgeSettingsInput settings) {
        return ForgeSettingsMutationExtension.updateForgeSettings(siteKey, settings);
    }

    @GraphQLField
    @GraphQLName("registerGitModule")
    @GraphQLDescription("Register a git-backed module: the repository is read first, and one that fails the store.json contract is refused with the reason")
    public GqlGitModule registerGitModule(
            @GraphQLName("siteKey") @GraphQLNonNull final String siteKey,
            @GraphQLName("gitUrl") @GraphQLNonNull @GraphQLDescription("The HTTP URL of the repository") final String gitUrl,
            @GraphQLName("branch") @GraphQLDescription("The branch that holds store.json; the branch of the store settings, or the default branch of the repository, when absent") final String branch) {
        return GitModuleMutationExtension.register(siteKey, gitUrl, branch);
    }

    @GraphQLField
    @GraphQLName("unregisterGitModule")
    @GraphQLDescription("Remove the registration of a git-backed module. The repository is untouched.")
    public Boolean unregisterGitModule(
            @GraphQLName("siteKey") @GraphQLNonNull final String siteKey,
            @GraphQLName("name") @GraphQLNonNull final String name) {
        return GitModuleMutationExtension.unregister(siteKey, name);
    }

    @GraphQLField
    @GraphQLName("refreshGitModule")
    @GraphQLDescription("Read the repository of a git-backed module again, now. The previous reading stays when the repository cannot be read.")
    public Boolean refreshGitModule(
            @GraphQLName("siteKey") @GraphQLNonNull final String siteKey,
            @GraphQLName("name") @GraphQLNonNull final String name,
            @GraphQLName("version") @GraphQLDescription("A version whose archive the store downloads again, and validates again in full; none when absent") final String version) {
        return GitModuleMutationExtension.refresh(siteKey, name, version);
    }

    @GraphQLField
    @GraphQLName("requestValidation")
    @GraphQLDescription("Validate a version of a module, now: every registered check runs and the record replaces the previous one. For the owner of the module or a store administrator.")
    public GqlValidation requestValidation(
            @GraphQLName("siteKey") @GraphQLNonNull final String siteKey,
            @GraphQLName("moduleName") @GraphQLNonNull final String moduleName,
            @GraphQLName("version") @GraphQLNonNull final String version) {
        return ValidationExtension.request(siteKey, moduleName, version);
    }

    @GraphQLField
    @GraphQLName("answerValidationCheck")
    @GraphQLDescription("Answer a check of a version that waits for a human: the JSON the prompt asks for, or a text whose first word is approved, rejected or review. For a store administrator.")
    public GqlValidation answerValidationCheck(
            @GraphQLName("siteKey") @GraphQLNonNull final String siteKey,
            @GraphQLName("moduleName") @GraphQLNonNull final String moduleName,
            @GraphQLName("version") @GraphQLNonNull final String version,
            @GraphQLName("check") @GraphQLNonNull @GraphQLDescription("The key of the check") final String check,
            @GraphQLName("answer") @GraphQLNonNull final String answer) {
        return ValidationExtension.answer(siteKey, moduleName, version, check, answer);
    }

    @GraphQLField
    @GraphQLName("invalidateVersion")
    @GraphQLDescription("Reject a version whatever its checks say, with a reason, and withdraw it from the public. For a store administrator.")
    public GqlValidation invalidateVersion(
            @GraphQLName("siteKey") @GraphQLNonNull final String siteKey,
            @GraphQLName("moduleName") @GraphQLNonNull final String moduleName,
            @GraphQLName("version") @GraphQLNonNull final String version,
            @GraphQLName("reason") @GraphQLNonNull final String reason) {
        return ValidationExtension.invalidate(siteKey, moduleName, version, reason);
    }

    @GraphQLField
    @GraphQLName("saveCompany")
    @GraphQLDescription("Create a company of a store, or update the one of the given id. Each group gets access to the node of the company, and a group that left loses it. For an administrator of the store settings.")
    public GqlCompany saveCompany(
            @GraphQLName("siteKey") @GraphQLNonNull final String siteKey,
            @GraphQLName("id") @GraphQLDescription("The id of the company to update; none to create one") final String id,
            @GraphQLName("name") @GraphQLNonNull final String name,
            @GraphQLName("groupIds") @GraphQLDescription("The Maven group ids of the git-backed modules a member may register") final List<String> groupIds,
            @GraphQLName("groups") @GraphQLDescription("The names of the Jahia groups whose members belong to the company") final List<String> groups,
            @GraphQLName("gitUrlPrefixes") @GraphQLDescription("The prefixes of the git URLs a member may register") final List<String> gitUrlPrefixes) {
        return CompanyExtension.save(siteKey, id, name, groupIds, groups, gitUrlPrefixes);
    }

    @GraphQLField
    @GraphQLName("deleteCompany")
    @GraphQLDescription("Remove a company of a store. For an administrator of the store settings.")
    public Boolean deleteCompany(
            @GraphQLName("siteKey") @GraphQLNonNull final String siteKey,
            @GraphQLName("id") @GraphQLNonNull final String id) {
        return CompanyExtension.delete(siteKey, id);
    }

    @GraphQLField
    @GraphQLName("setRootCategory")
    @GraphQLDescription("Set the site's root category: a category under /sites/systemsite/categories, or that node itself")
    public Boolean setRootCategory(
            @GraphQLName("siteKey") @GraphQLNonNull final String siteKey,
            @GraphQLName("rootCategoryUuid") @GraphQLNonNull final String rootCategoryUuid) {
        return CategorySettingsMutationExtension.setRootCategory(siteKey, rootCategoryUuid);
    }

    @GraphQLField
    @GraphQLName("addCategory")
    @GraphQLDescription("Create a jnt:category node under the site's root category, returning its UUID")
    public String addCategory(
            @GraphQLName("siteKey") @GraphQLNonNull final String siteKey,
            @GraphQLName("name") @GraphQLNonNull final String name) {
        return CategorySettingsMutationExtension.addForgeCategory(siteKey, name);
    }

    @GraphQLField
    @GraphQLName("updateCategoryTitles")
    @GraphQLDescription("Set per-language jcr:title on a category. Blank/null title removes the translation.")
    public Boolean updateCategoryTitles(
            @GraphQLName("siteKey") @GraphQLNonNull final String siteKey,
            @GraphQLName("uuid") @GraphQLNonNull final String uuid,
            @GraphQLName("titles") @GraphQLNonNull final List<InputCategoryTitle> titles) {
        return CategorySettingsMutationExtension.updateForgeCategoryTitles(siteKey, uuid, titles);
    }

    @GraphQLField
    @GraphQLName("deleteCategory")
    @GraphQLDescription("Delete a category node by UUID")
    public Boolean deleteCategory(
            @GraphQLName("siteKey") @GraphQLNonNull final String siteKey,
            @GraphQLName("uuid") @GraphQLNonNull final String uuid) {
        return CategorySettingsMutationExtension.deleteForgeCategory(siteKey, uuid);
    }

    @GraphQLField
    @GraphQLName("grantRole")
    @GraphQLDescription("Grant a role to a principal on the site node")
    public Boolean grantRole(
            @GraphQLName("siteKey") @GraphQLNonNull final String siteKey,
            @GraphQLName("role") @GraphQLNonNull final String role,
            @GraphQLName("principalName") @GraphQLNonNull final String principalName,
            @GraphQLName("principalType") @GraphQLNonNull final PrincipalType principalType) {
        return ManageRolesMutationExtension.grantSiteRole(siteKey, role, principalName, principalType);
    }

    @GraphQLField
    @GraphQLName("revokeRole")
    @GraphQLDescription("Revoke a single role from a principal on the site node. Leaves other roles untouched.")
    public Boolean revokeRole(
            @GraphQLName("siteKey") @GraphQLNonNull final String siteKey,
            @GraphQLName("role") @GraphQLNonNull final String role,
            @GraphQLName("principalName") @GraphQLNonNull final String principalName,
            @GraphQLName("principalType") @GraphQLNonNull final PrincipalType principalType) {
        return ManageRolesMutationExtension.revokeSiteRole(siteKey, role, principalName, principalType);
    }
}
