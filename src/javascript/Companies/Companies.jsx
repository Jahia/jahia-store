import React, {useEffect, useState} from 'react';
import PropTypes from 'prop-types';
import {useLazyQuery, useMutation, useQuery} from '@apollo/client';
import {useTranslation} from 'react-i18next';
import {
    Banner,
    Button,
    Field,
    Input,
    Loader,
    Typography
} from '@jahia/moonstone';
import styles from './Companies.scss';
import {DELETE_COMPANY, GET_COMPANIES, SAVE_COMPANY, SEARCH_GROUPS} from './Companies.gql';

const EMPTY = {id: null, name: '', groupIds: [], groups: [], gitUrlPrefixes: []};

/** The values of one list of a company, each with a control that removes it. */
function Values({values, color, removeLabel, onRemove}) {
    return (
        <div className={styles.companies_chips}>
            {values.length === 0 && !onRemove && <span className={styles.companies_none}>-</span>}
            {values.map(value => (
                <span
                    key={value}
                    className={`${styles.companies_value} ${color === 'accent' ? styles.companies_value_accent : ''}`}
                    data-company-value={value}
                >
                    <span>{value}</span>
                    {onRemove && (
                        <button
                            type="button"
                            className={styles.companies_value_remove}
                            aria-label={`${removeLabel} ${value}`}
                            onClick={() => onRemove(value)}
                        >
                            ×
                        </button>
                    )}
                </span>
            ))}
        </div>
    );
}

Values.propTypes = {
    values: PropTypes.arrayOf(PropTypes.string).isRequired,
    color: PropTypes.string,
    removeLabel: PropTypes.string,
    onRemove: PropTypes.func
};

/** A list of free values of the form: the ones entered, and an input that adds one. */
function ValueList({id, label, helper, placeholder, addLabel, removeLabel, values, onChange}) {
    const [draft, setDraft] = useState('');
    const add = () => {
        const value = draft.trim();
        if (value && !values.includes(value)) {
            onChange([...values, value]);
        }

        setDraft('');
    };

    return (
        <Field id={id} label={label} helper={helper}>
            <Values values={values} removeLabel={removeLabel} onRemove={value => onChange(values.filter(v => v !== value))}/>
            <div className={styles.companies_add_row}>
                <div className={styles.companies_add_input}>
                    <Input
                        id={id}
                        value={draft}
                        placeholder={placeholder}
                        onChange={e => setDraft(e.target.value)}
                        onKeyDown={e => {
                            if (e.key === 'Enter') {
                                e.preventDefault();
                                add();
                            }
                        }}
                    />
                </div>
                <Button type="button" variant="secondary" label={addLabel} isDisabled={!draft.trim()} data-company-add={id} onClick={add}/>
            </div>
        </Field>
    );
}

ValueList.propTypes = {
    id: PropTypes.string.isRequired,
    label: PropTypes.string.isRequired,
    helper: PropTypes.string,
    placeholder: PropTypes.string,
    addLabel: PropTypes.string.isRequired,
    removeLabel: PropTypes.string.isRequired,
    values: PropTypes.arrayOf(PropTypes.string).isRequired,
    onChange: PropTypes.func.isRequired
};

/** The Jahia groups of a company: the ones chosen, and a search of the groups of Jahia that adds one. */
function GroupList({siteKey, values, onChange, t}) {
    const [term, setTerm] = useState('');
    const [search, {data, loading, error}] = useLazyQuery(SEARCH_GROUPS, {fetchPolicy: 'network-only'});
    const found = data && data.forge && data.forge.searchPrincipals;
    const run = () => term.trim() && search({variables: {siteKey, searchTerm: term.trim()}});

    return (
        <Field id="company-groups" label={t('companies.groups.label')} helper={t('companies.groups.helper')}>
            <Values
                values={values}
                color="accent"
                removeLabel={t('companies.remove')}
                onRemove={value => onChange(values.filter(v => v !== value))}
            />
            <div className={styles.companies_add_row}>
                <div className={styles.companies_add_input}>
                    <Input
                        id="company-groups"
                        value={term}
                        placeholder={t('companies.groups.placeholder')}
                        onChange={e => setTerm(e.target.value)}
                        onKeyDown={e => {
                            if (e.key === 'Enter') {
                                e.preventDefault();
                                run();
                            }
                        }}
                    />
                </div>
                <Button
                    type="button"
                    variant="secondary"
                    label={loading ? t('label.loading') : t('companies.groups.search')}
                    isDisabled={loading || !term.trim()}
                    data-company-search-groups=""
                    onClick={run}
                />
            </div>
            {error && <div role="alert" data-company-search-error=""><Typography variant="caption">{error.message}</Typography></div>}
            {!error && found && found.length === 0 && <Typography variant="caption">{t('companies.groups.none')}</Typography>}
            {found && found.length > 0 && (
                <div className={styles.companies_results}>
                    {found.filter(group => !values.includes(group.name)).map(group => (
                        <Button
                            key={group.name}
                            type="button"
                            variant="outlined"
                            size="small"
                            label={`+ ${group.displayName || group.name}`}
                            data-company-group={group.name}
                            onClick={() => onChange([...values, group.name])}
                        />
                    ))}
                </div>
            )}
        </Field>
    );
}

GroupList.propTypes = {
    siteKey: PropTypes.string.isRequired,
    values: PropTypes.arrayOf(PropTypes.string).isRequired,
    onChange: PropTypes.func.isRequired,
    t: PropTypes.func.isRequired
};

/**
 * The companies of a store, for an administrator of its settings: the list, and a form that
 * creates a company or updates one (jahia-store docs/companies.md).
 */
export function Companies({siteKey}) {
    const {t} = useTranslation('jahia-store');
    const [edited, setEdited] = useState(null);
    const [status, setStatus] = useState(null);

    useEffect(() => {
        const prev = document.title;
        document.title = `${t('companies.title')} — ${siteKey} — Jahia`;
        return () => {
            document.title = prev;
        };
    }, [siteKey, t]);

    const {data, loading, error} = useQuery(GET_COMPANIES, {variables: {siteKey}, fetchPolicy: 'network-only'});
    const refetchQueries = [{query: GET_COMPANIES, variables: {siteKey}}];
    const [saveCompany, {loading: saving}] = useMutation(SAVE_COMPANY, {refetchQueries, awaitRefetchQueries: true});
    const [deleteCompany] = useMutation(DELETE_COMPANY, {refetchQueries, awaitRefetchQueries: true});

    const fail = err => {
        console.error(err);
        setStatus({type: 'danger', message: err && err.message ? err.message : t('errors.update.failed')});
    };

    const save = async () => {
        try {
            await saveCompany({
                variables: {
                    siteKey,
                    id: edited.id,
                    name: edited.name,
                    groupIds: edited.groupIds,
                    groups: edited.groups,
                    gitUrlPrefixes: edited.gitUrlPrefixes
                }
            });
            setStatus({type: 'success', message: t('companies.saved', {name: edited.name})});
            setEdited(null);
        } catch (err) {
            fail(err);
        }
    };

    const remove = async company => {
        if (!window.confirm(t('companies.delete.confirm', {name: company.name}))) {
            return;
        }

        try {
            const result = await deleteCompany({variables: {siteKey, id: company.id}});
            if (!(result.data && result.data.forge && result.data.forge.deleteCompany)) {
                setStatus({type: 'danger', message: t('companies.notDeleted', {name: company.name})});
                return;
            }

            setStatus({type: 'success', message: t('companies.deleted', {name: company.name})});
            if (edited && edited.id === company.id) {
                setEdited(null);
            }
        } catch (err) {
            fail(err);
        }
    };

    if (loading) {
        return <Loader size="big"/>;
    }

    if (error) {
        return <Banner variant="danger" title={t('errors.load.failed')}>{error.message}</Banner>;
    }

    const companies = (data && data.forge && data.forge.companies) || [];

    return (
        <div className={styles.companies_root} data-store-companies="">
            <div className={styles.companies_header}>
                <Typography variant="title" component="h2">{t('companies.title')} - {siteKey}</Typography>
                <Button
                    type="button"
                    variant="primary"
                    label={t('companies.add')}
                    isDisabled={Boolean(edited)}
                    data-company-new=""
                    onClick={() => {
                        setStatus(null);
                        setEdited({...EMPTY});
                    }}
                />
            </div>
            <div className={styles.companies_container}>
                <Typography className={styles.companies_intro}>{t('companies.intro')}</Typography>
                {status && (
                    <div role={status.type === 'danger' ? 'alert' : 'status'} data-company-status={status.type}>
                        <Banner variant={status.type} title={status.message}/>
                    </div>
                )}

                {edited && (
                    <div className={styles.companies_panel}>
                        <form
                            className={styles.companies_form}
                            data-company-form={edited.id || 'new'}
                            onSubmit={e => {
                                e.preventDefault();
                                save();
                            }}
                        >
                            <Typography variant="heading" component="h3">
                                {edited.id ? t('companies.edit', {name: edited.name}) : t('companies.add')}
                            </Typography>
                            <Field id="company-name" label={t('companies.name.label')}>
                                <Input
                                    id="company-name"
                                    value={edited.name}
                                    onChange={e => setEdited({...edited, name: e.target.value})}
                                />
                            </Field>
                            <ValueList
                                id="company-groupIds"
                                label={t('companies.groupIds.label')}
                                helper={t('companies.groupIds.helper')}
                                placeholder="org.example.modules"
                                addLabel={t('companies.addValue')}
                                removeLabel={t('companies.remove')}
                                values={edited.groupIds}
                                onChange={groupIds => setEdited({...edited, groupIds})}
                            />
                            <GroupList
                                siteKey={siteKey}
                                values={edited.groups}
                                t={t}
                                onChange={groups => setEdited({...edited, groups})}
                            />
                            <ValueList
                                id="company-gitUrlPrefixes"
                                label={t('companies.gitUrlPrefixes.label')}
                                helper={t('companies.gitUrlPrefixes.helper')}
                                placeholder="https://github.com/Example"
                                addLabel={t('companies.addValue')}
                                removeLabel={t('companies.remove')}
                                values={edited.gitUrlPrefixes}
                                onChange={gitUrlPrefixes => setEdited({...edited, gitUrlPrefixes})}
                            />
                            <div className={styles.companies_actions}>
                                <Button
                                    type="submit"
                                    variant="primary"
                                    label={saving ? t('label.saving') : t('label.save')}
                                    isDisabled={saving || !edited.name.trim()}
                                    data-company-save=""
                                />
                                <Button type="button" variant="ghost" label={t('label.cancel')} onClick={() => setEdited(null)}/>
                            </div>
                        </form>
                    </div>
                )}

                {companies.length === 0 ? (
                    <div className={`${styles.companies_panel} ${styles.companies_empty}`}>
                        <Typography variant="heading" component="h3">{t('companies.empty.title')}</Typography>
                        <Typography>{t('companies.empty.message')}</Typography>
                    </div>
                ) : (
                    <div className={styles.companies_panel}>
                        <table className={styles.companies_table}>
                            <thead>
                                <tr>
                                    <th scope="col">{t('companies.name.label')}</th>
                                    <th scope="col">{t('companies.groupIds.label')}</th>
                                    <th scope="col">{t('companies.groups.label')}</th>
                                    <th scope="col">{t('companies.gitUrlPrefixes.label')}</th>
                                    <th scope="col"><span className={styles.companies_hidden}>{t('companies.actions')}</span></th>
                                </tr>
                            </thead>
                            <tbody>
                                {companies.map(company => (
                                    <tr key={company.id} data-company={company.id}>
                                        <th scope="row">{company.name}</th>
                                        <td><Values values={company.groupIds}/></td>
                                        <td><Values values={company.groups} color="accent"/></td>
                                        <td><Values values={company.gitUrlPrefixes}/></td>
                                        <td>
                                            <div className={`${styles.companies_actions} ${styles.companies_row_actions}`}>
                                                <Button
                                                    type="button"
                                                    variant="secondary"
                                                    size="small"
                                                    label={t('companies.update')}
                                                    data-company-edit=""
                                                    onClick={() => {
                                                        setStatus(null);
                                                        setEdited({
                                                            id: company.id,
                                                            name: company.name,
                                                            groupIds: [...company.groupIds],
                                                            groups: [...company.groups],
                                                            gitUrlPrefixes: [...company.gitUrlPrefixes]
                                                        });
                                                    }}
                                                />
                                                <Button
                                                    type="button"
                                                    variant="ghost"
                                                    color="danger"
                                                    size="small"
                                                    label={t('companies.delete.label')}
                                                    data-company-delete=""
                                                    onClick={() => remove(company)}
                                                />
                                            </div>
                                        </td>
                                    </tr>
                                ))}
                            </tbody>
                        </table>
                    </div>
                )}
            </div>
        </div>
    );
}

Companies.propTypes = {
    siteKey: PropTypes.string.isRequired
};

export default Companies;
