import React, {useEffect, useState} from 'react';
import {useLazyQuery, useMutation, useQuery} from '@apollo/client';
import {useTranslation} from 'react-i18next';
import {Button, Field, Header, Input, LayoutContent, Paper} from '@jahia/moonstone';
import styles from './ManageRoles.module.scss';
import {
    GET_MANAGE_ROLES_SETTINGS,
    GRANT_SITE_ROLE,
    REVOKE_SITE_ROLE,
    SEARCH_FORGE_PRINCIPALS
} from './ManageRoles.gql';

export function ManageRoles({siteKey}) {
    const {t} = useTranslation('jahia-store');

    const [openRole, setOpenRole] = useState(null);
    const [searchTerm, setSearchTerm] = useState('');
    const [searchType, setSearchType] = useState('USER');
    const [status, setStatus] = useState(null);
    const [statusMessage, setStatusMessage] = useState('');

    useEffect(() => {
        const prev = document.title;
        document.title = `${t('roles.title')} — ${siteKey} — Jahia`;
        return () => {
            document.title = prev;
        };
    }, [siteKey, t]);

    const {data, loading, error} = useQuery(GET_MANAGE_ROLES_SETTINGS, {
        variables: {siteKey},
        fetchPolicy: 'network-only'
    });

    const refetchQueries = [{query: GET_MANAGE_ROLES_SETTINGS, variables: {siteKey}}];
    const [grantRole] = useMutation(GRANT_SITE_ROLE, {refetchQueries});
    const [revokeRole] = useMutation(REVOKE_SITE_ROLE, {refetchQueries});
    const [searchPrincipals, {data: searchData, loading: searching}] = useLazyQuery(SEARCH_FORGE_PRINCIPALS, {
        fetchPolicy: 'network-only'
    });

    const reportSuccess = key => {
        setStatus('success');
        setStatusMessage(t(key));
    };

    const reportError = err => {
        console.error(err);
        setStatus('error');
        setStatusMessage(err && err.message ? err.message : t('errors.update.failed'));
    };

    const handleSearch = () => {
        if (!searchTerm.trim()) {
            return;
        }

        searchPrincipals({variables: {siteKey, searchTerm: searchTerm.trim(), type: searchType}});
    };

    const handleGrant = async principal => {
        try {
            await grantRole({
                variables: {
                    siteKey,
                    role: openRole,
                    principalName: principal.name,
                    principalType: principal.type
                }
            });
            reportSuccess('roles.success.granted');
            setOpenRole(null);
            setSearchTerm('');
        } catch (err) {
            reportError(err);
        }
    };

    const handleRevoke = async (role, member) => {
        const confirmed = window.confirm(t('roles.revoke.confirm', {
            principal: member.displayName || member.name,
            role
        }));
        if (!confirmed) {
            return;
        }

        try {
            await revokeRole({
                variables: {
                    siteKey,
                    role,
                    principalName: member.name,
                    principalType: member.type
                }
            });
            reportSuccess('roles.success.revoked');
        } catch (err) {
            reportError(err);
        }
    };

    const header = <Header title={`${t('roles.title')} — ${siteKey}`}/>;

    if (loading) {
        return (
            <LayoutContent hasPadding className={styles.roles_layout} header={header}>
                <div className={styles.roles_loading}>{t('label.loading')}</div>
            </LayoutContent>
        );
    }

    if (error) {
        return (
            <LayoutContent hasPadding className={styles.roles_layout} header={header}>
                <Paper className={styles.roles_card}>
                    <div className={styles.roles_error} role="alert">
                        {t('errors.load.failed')}: {error.message}
                    </div>
                </Paper>
            </LayoutContent>
        );
    }

    const settings = data && data.forge && data.forge.manageRolesSettings;
    if (!settings) {
        return (
            <LayoutContent hasPadding className={styles.roles_layout} header={header}>
                <Paper className={styles.roles_card}>
                    <div className={styles.roles_error} role="alert">{t('errors.load.failed')}</div>
                </Paper>
            </LayoutContent>
        );
    }

    return (
        <LayoutContent hasPadding className={styles.roles_layout} header={header}>
            {status === 'success' && (
                <div className={`${styles.roles_alert} ${styles.success}`} role="status">{statusMessage}</div>
            )}
            {status === 'error' && (
                <div className={`${styles.roles_alert} ${styles.error}`} role="alert">{statusMessage}</div>
            )}

            {settings.roles.map(roleEntry => (
                <Paper key={roleEntry.role} className={styles.roles_card}>
                    <h2 className={styles.roles_role_title}>
                        {t(`roles.names.${roleEntry.role}`, {defaultValue: roleEntry.role})}
                    </h2>

                    {roleEntry.members.length === 0 ? (
                        <div className={styles.roles_empty}>{t('roles.empty')}</div>
                    ) : (
                        <ul className={styles.roles_members}>
                            {roleEntry.members.map(member => (
                                <li key={`${member.type}:${member.name}`} className={styles.roles_member}>
                                    <span>
                                        {member.displayName || member.name}
                                        <span className={styles.roles_member_type}>{member.type}</span>
                                    </span>
                                    <Button
                                        type="button"
                                        label={t('label.revoke')}
                                        variant="outlined"
                                        color="danger"
                                        size="small"
                                        onClick={() => handleRevoke(roleEntry.role, member)}
                                    />
                                </li>
                            ))}
                        </ul>
                    )}

                    {openRole === roleEntry.role ? (
                        <div>
                            <div className={styles.roles_add_row}>
                                <div className={styles.roles_type_toggle}>
                                    <Button
                                        type="button"
                                        label={t('roles.search.users')}
                                        variant={searchType === 'USER' ? 'default' : 'ghost'}
                                        size="big"
                                        onClick={() => setSearchType('USER')}
                                    />
                                    <Button
                                        type="button"
                                        label={t('roles.search.groups')}
                                        variant={searchType === 'GROUP' ? 'default' : 'ghost'}
                                        size="big"
                                        onClick={() => setSearchType('GROUP')}
                                    />
                                </div>
                                <div className={styles.roles_add_search}>
                                    <Field label={t('roles.search.label')} id={`search-${roleEntry.role}`}>
                                        <Input
                                            id={`search-${roleEntry.role}`}
                                            size="big"
                                            className={styles.roles_input}
                                            placeholder={t('roles.search.placeholder')}
                                            value={searchTerm}
                                            onChange={e => setSearchTerm(e.target.value)}
                                            onKeyDown={e => e.key === 'Enter' && handleSearch()}
                                        />
                                    </Field>
                                </div>
                                <Button
                                    type="button"
                                    label={searching ? t('label.loading') : t('roles.search.action')}
                                    size="big"
                                    isDisabled={searching || !searchTerm.trim()}
                                    onClick={handleSearch}
                                />
                                <Button
                                    type="button"
                                    label={t('label.cancel')}
                                    variant="ghost"
                                    size="big"
                                    onClick={() => {
                                        setOpenRole(null);
                                        setSearchTerm('');
                                    }}
                                />
                            </div>
                            {searchData && searchData.forge && searchData.forge.searchPrincipals && searchData.forge.searchPrincipals.length > 0 ? (
                                <ul className={styles.roles_search_results}>
                                    {searchData.forge.searchPrincipals.map(p => (
                                        <li
                                            key={`${p.type}:${p.name}`}
                                            className={styles.roles_search_result}
                                            role="button"
                                            tabIndex={0}
                                            onClick={() => handleGrant(p)}
                                            onKeyDown={e => {
                                                if (e.key === 'Enter' || e.key === ' ') {
                                                    e.preventDefault();
                                                    handleGrant(p);
                                                }
                                            }}
                                        >
                                            {p.displayName || p.name} <span className={styles.roles_member_type}>{p.type}</span>
                                        </li>
                                    ))}
                                </ul>
                            ) : (searchData && (
                                <div className={styles.roles_empty}>{t('roles.search.noResults')}</div>
                            ))}
                        </div>
                    ) : (
                        <Button
                            type="button"
                            label={t('roles.addMember')}
                            size="big"
                            onClick={() => {
                                setOpenRole(roleEntry.role);
                                setSearchTerm('');
                            }}
                        />
                    )}
                </Paper>
            ))}
        </LayoutContent>
    );
}

export default ManageRoles;
