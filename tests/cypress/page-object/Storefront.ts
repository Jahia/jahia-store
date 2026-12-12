/**
 * The home of the storefront: the grid of the published modules, with its text search and its
 * category filter. The state of both lives in the address of the page.
 */
export class Storefront {
    /** The grid, narrowed by the search terms and by the categories given, each by its identifier. */
    static visit(siteKey: string, filter: {terms?: string; categories?: string[]} = {}): Storefront {
        const query = new URLSearchParams();
        if (filter.terms) {
            query.append('src_terms', filter.terms);
        }

        for (const category of filter.categories || []) {
            query.append('category', category);
        }

        cy.visit(`/cms/render/live/en/sites/${siteKey}/home.html?${query.toString()}`);
        cy.get('[data-forge-filter]', {timeout: 20000}).should('exist');
        return new Storefront();
    }

    expectModule(title: string): Storefront {
        cy.contains('[data-forge-card]', title).should('be.visible');
        return this;
    }

    expectNoModule(title: string): Storefront {
        cy.contains('[data-forge-card]', title).should('not.exist');
        return this;
    }

    /** The filter offers the category, by its identifier. */
    expectCategory(uuid: string): Storefront {
        cy.get(`[data-forge-filter] input[name="category"][value="${uuid}"]`).should('exist');
        return this;
    }
}
