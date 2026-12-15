/**
 * True once React has hydrated a server-rendered element. React then attaches a
 * `__reactProps$…` key to each DOM node that it owns.
 *
 * A component of the store that exposes no "ready" marker needs this check before a click or
 * a keystroke: a click before hydration reaches no handler, and typed text is lost when React
 * takes over an input.
 */
export function isHydrated(element: HTMLElement): boolean {
    return Object.keys(element).some(key => key.startsWith('__reactProps'));
}
