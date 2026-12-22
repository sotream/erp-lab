// Playwright helper for the shared Select (a combobox button, not a native <select>). Typed structurally so this
// package needs no Playwright dependency.
type Loc = {
  click(): Promise<void>;
  page(): { getByRole(role: 'option', o: { name: string | RegExp; exact?: boolean }): Loc };
};

/** Open the Select and click the option with this accessible name (a string matches the whole name). */
export async function pick(trigger: Loc, option: string | RegExp): Promise<void> {
  await trigger.click();
  await trigger.page().getByRole('option', { name: option, exact: true }).click();
}
