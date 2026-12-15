/**
 * Stamp the window, act, and wait until the stamp is gone: a reload replaces the window, and
 * a DOM node would detach mid-navigation.
 */
export function waitForReload(action: () => void, timeout = 30000): void {
    cy.window().then(w => {
        (w as unknown as {__beforeReload?: boolean}).__beforeReload = true;
    });
    action();
    cy.window({timeout}).should(w => {
        expect((w as unknown as {__beforeReload?: boolean}).__beforeReload, 'the page reloaded').to.be.undefined;
    });
}
