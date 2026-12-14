import {gql} from '@apollo/client';

const COMPANY_FIELDS = `
    id
    name
    groupIds
    groups
    gitUrlPrefixes
`;

export const GET_COMPANIES = gql`
    query ForgeCompanies($siteKey: String!) {
        forge {
            companies(siteKey: $siteKey) {
                ${COMPANY_FIELDS}
            }
        }
    }
`;

export const SAVE_COMPANY = gql`
    mutation SaveForgeCompany(
        $siteKey: String!
        $id: String
        $name: String!
        $groupIds: [String]
        $groups: [String]
        $gitUrlPrefixes: [String]
    ) {
        forge {
            saveCompany(
                siteKey: $siteKey
                id: $id
                name: $name
                groupIds: $groupIds
                groups: $groups
                gitUrlPrefixes: $gitUrlPrefixes
            ) {
                ${COMPANY_FIELDS}
            }
        }
    }
`;

export const DELETE_COMPANY = gql`
    mutation DeleteForgeCompany($siteKey: String!, $id: String!) {
        forge {
            deleteCompany(siteKey: $siteKey, id: $id)
        }
    }
`;

export const SEARCH_GROUPS = gql`
    query SearchForgeGroups($siteKey: String!, $searchTerm: String!) {
        forge {
            searchPrincipals(siteKey: $siteKey, searchTerm: $searchTerm, type: GROUP) {
                name
                displayName
            }
        }
    }
`;
