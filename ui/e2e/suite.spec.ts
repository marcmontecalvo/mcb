import { test, expect, type Page } from "@playwright/test";

const noSideScroll = (page: Page) =>
  page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth);

/** The players a team has and its room, for a match of red against blue in an arena
 * that holds eight teams of 32. */
const teams = (red: number, blue: number, green = 0) =>
  [`Red ${red}/32`, `Blue ${blue}/32`, `Green ${green}/32`]
    .concat(["Yellow", "Purple", "Aqua", "Orange", "White"].map((t) => `${t} 0/32`))
    .join(" · ");

async function pick(page: Page, section: string, mission: string) {
  await page.locator(".pick-card", { hasText: section }).click();
  await page.locator(".pick-card", { hasText: mission }).click();
  await expect(page.getByRole("heading", { level: 2, name: mission })).toBeVisible();
}

test("choose, set up, save, check, start and follow a mixed list", async ({
  page,
}, info) => {
  const errors: string[] = [];
  page.on("pageerror", (error) => errors.push(error.message));
  await page.goto("/");
  await expect(page.getByRole("heading", { name: "Send the bot on missions" })).toBeVisible();
  await expect(page.getByText("127.0.0.1:25565")).toBeVisible();
  await pick(page, "Big jobs", "Gather");
  await page.getByText("More settings").click();
  await page.locator("#preset").selectOption("careful");
  await page.getByLabel("Seeds (optional)", { exact: true }).fill("11, 12");
  await page.getByLabel("Times to run", { exact: true }).fill("2");
  await page.getByRole("button", { name: "+ Add another mission" }).click();
  await pick(page, "Skills", "Crafting");
  await expect(page.getByLabel("Seeds (optional)", { exact: true })).toHaveCount(0);
  await expect(page.locator(".run-item")).toHaveCount(2);
  const resolving = page.waitForResponse((r) => r.url().endsWith("/api/resolve"));
  await page.getByRole("button", { name: "Check run list" }).click();
  const queue = await (await resolving).json();
  expect(queue.jobs).toHaveLength(5);
  expect(queue.jobs[0].run_config.body.awareness.horizontal_radius_blocks).toBe(48);
  await page.getByText("Saved sets").click();
  await page.getByLabel("Name (to save this list for later)").fill(`${info.project.name} suite`);
  const saving = page.waitForResponse(
    (r) => r.url().endsWith("/api/suites") && r.request().method() === "POST",
  );
  await page.getByRole("button", { name: "Save set" }).click();
  const saved = await (await saving).json();
  expect(saved.entries).toHaveLength(2);
  expect(saved.entries[0].preset).toBe("careful");
  expect(saved.entries[0].overrides ?? {}).not.toHaveProperty("schema_version");
  await page.reload();
  await page.getByText("Saved sets").click();
  await page.getByLabel("Load a saved set").selectOption(saved.id);
  await page.getByRole("button", { name: "Load set", exact: true }).click();
  await expect(page.getByLabel("Seeds (optional)", { exact: true })).toHaveValue("11, 12");
  await page.locator(".queue-actions").getByRole("button", { name: /Start$/ }).click();
  await expect(page.getByRole("heading", { name: "Live activity" })).toBeVisible();
  await expect(page.locator(".live").first()).toContainText("running");
  await expect(page.locator(".watch-steps")).toContainText("127.0.0.1:25575");
  await page.reload();
  await page.getByRole("button", { name: /Live activity/ }).click();
  await expect(page.locator(".live").first()).toContainText("running");
  await page.getByRole("button", { name: "Stop after current batch" }).click();
  await expect(page.getByText("Stop requested after current batch")).toBeVisible();
  await page.getByRole("button", { name: "Cancel current run (cleanup first)" }).click();
  await expect(page.getByText("Fixture cancellation requested")).toBeVisible();
  expect(await noSideScroll(page)).toBe(true);
  await page.screenshot({ path: info.outputPath("activity.png"), fullPage: true });
  expect(errors).toEqual([]);
});

test("an arena match: PvP with a friend, then PvE with my own waves", async ({
  page,
}, info) => {
  const errors: string[] = [];
  page.on("pageerror", (error) => errors.push(error.message));
  const start = page.locator(".queue-actions").getByRole("button", { name: /Start$/ });
  async function checked() {
    const resolving = page.waitForResponse((r) => r.url().endsWith("/api/resolve"));
    await page.getByRole("button", { name: "Check run list" }).click();
    const [job] = (await (await resolving).json()).jobs;
    return job.run_config.run;
  }
  await page.goto("/");
  await pick(page, "Arenas and combat", "Arena");
  await page.getByLabel("Arena", { exact: true }).selectOption("vault");
  await expect(page.getByText("/tp @s -325 82 -56")).toBeVisible();
  // Every built-in map has starts for teams, so each offers every game.
  await expect(page.getByLabel("Game", { exact: true }).locator("option")).toHaveText([
    "PvE",
    "PvP",
    "Kill race",
  ]);
  await page.getByLabel("Arena", { exact: true }).selectOption("duel");
  await expect(page.getByText("Not built yet: the arena server builds it")).toBeVisible();
  await expect(page.getByLabel("Game", { exact: true }).locator("option")).toHaveText([
    "PvE",
    "PvP",
    "Kill race",
  ]);
  // PvP: fresh PvP defaults to mob-free, explicitly chosen hazards are preserved, and the friend added is made an operator.
  await page.getByLabel("Game", { exact: true }).selectOption({ label: "PvP" });
  await expect(page.getByLabel("Waves", { exact: true })).toHaveValue("");
  await expect(page.locator(".run-item").first()).toContainText("PvP");
  await expect(page.locator(".run-item").first()).toContainText("No mob waves");
  await page.getByLabel("Waves", { exact: true }).selectOption("mixed-10");
  await expect(page.getByLabel("Waves", { exact: true })).toHaveValue("mixed-10");
  await page.getByLabel("Waves", { exact: true }).selectOption({ label: "No mob waves" });
  await expect(page.locator(".run-item").first()).toContainText("No mob waves");
  await page.getByLabel("New player's Minecraft name").fill("Ann");
  await page.getByRole("button", { name: "+ Add player" }).click();
  await expect(page.locator(".team-counts")).toHaveText(teams(1, 1));
  await page.getByLabel("Ann is an operator").check();
  await expect(page.getByLabel("MCBot is an operator")).toBeDisabled();
  expect(await checked()).toMatchObject({
    arena: "duel",
    game: "teams",
    waves: null,
    custom_waves: null,
    roster: [
      { name: "MCBot", team: "red", op: false },
      { name: "Ann", team: "blue", op: true },
    ],
  });
  // Another bot: "+ Add a bot" names the next free one, puts it on the smallest team
  // and never makes it an operator. Taking it out frees its name again.
  await page.getByRole("button", { name: "+ Add a bot (MCBot2)" }).click();
  await expect(page.locator(".team-counts")).toHaveText(teams(1, 1, 1));
  await expect(page.getByLabel("MCBot2 is an operator")).toBeDisabled();
  expect(await checked()).toMatchObject({
    roster: [
      { name: "MCBot", team: "red", op: false },
      { name: "Ann", team: "blue", op: true },
      { name: "MCBot2", team: "green", op: false },
    ],
  });
  await page.getByRole("button", { name: "Remove MCBot2" }).click();
  await expect(page.getByRole("button", { name: "+ Add a bot (MCBot2)" })).toBeVisible();
  // Both on one team is no team game: Start waits until it is fixed.
  await page.getByLabel("Ann team").selectOption("red");
  await expect(page.getByText("A team game needs players on at least two teams.")).toBeVisible();
  await expect(start).toBeDisabled();
  // PvE: one side against the waves, no teams.
  await page.getByLabel("Game", { exact: true }).selectOption({ label: "PvE" });
  await expect(page.locator(".team-counts")).toHaveCount(0);
  await page.getByLabel("Arena", { exact: true }).selectOption("vault");
  await page.getByLabel("Waves", { exact: true }).selectOption({ label: "Make my own waves…" });
  await page.getByLabel("Wave 1 mob 1").selectOption("skeleton");
  await page.getByRole("button", { name: "+ Add a wave" }).click();
  await page.getByLabel("Wave 2 mob 1").selectOption("creeper");
  await page.getByLabel("Wave 2 how many Creeper").fill("2");
  await page.getByText("More settings").click();
  await page.getByRole("checkbox", { name: /^Potions/ }).uncheck();
  await page.getByLabel("Weapon material").selectOption("diamond");
  await expect(page.locator(".run-item small")).toContainText("skeleton*3,creeper*2");
  expect(await checked()).toMatchObject({
    arena: "vault",
    game: "waves",
    waves: null,
    custom_waves: "skeleton*3,creeper*2",
    roster: [
      { name: "MCBot", team: null, op: false },
      { name: "Ann", team: null, op: true },
    ],
    kit: "sword+axe+spear+bow+trident+shield+armor+food",
    weapon_material: "diamond",
    armor_material: null,
  });
  // Ticking "keep what they carry" clears the rest of the kit.
  await page.getByRole("checkbox", { name: /^Keep what they carry/ }).check();
  await expect(page.getByRole("checkbox", { name: /^Sword/ })).not.toBeChecked();
  // Removing every wave blocks Start instead of sending an empty list.
  await page.getByRole("button", { name: "Remove wave" }).first().click();
  await page.getByRole("button", { name: "Remove wave" }).first().click();
  await expect(page.getByText("Add at least one mob.")).toBeVisible();
  await expect(page.locator(".queue-actions").getByRole("button", { name: /Start$/ })).toBeDisabled();
  expect(await noSideScroll(page)).toBe(true);
  await page.screenshot({ path: info.outputPath("arena.png"), fullPage: true });
  expect(errors).toEqual([]);
});

test("an arena match: pick who is here instead of typing their names", async ({
  page,
}, info) => {
  const errors: string[] = [];
  page.on("pageerror", (error) => errors.push(error.message));
  await page.goto("/");
  await pick(page, "Arenas and combat", "Arena");
  await page.getByLabel("Arena", { exact: true }).selectOption("duel");
  await page.getByLabel("Game", { exact: true }).selectOption({ label: "PvP" });
  await page.getByLabel("Waves", { exact: true }).selectOption({ label: "No mob waves" });
  const picker = page.locator(".roster-picker");
  // The two people online are offered, then the second bot that is online (MCBot is
  // in the match already); a fake player that is none of our bots is not.
  await expect(picker.locator(".choice strong")).toHaveText(["Dad_", "Son_", "MCBot2"]);
  await expect(picker.locator(".choice", { hasText: "MCBot2" })).toContainText("a bot");
  await expect(page.getByLabel("MCBot2 will be an operator")).toHaveCount(0);
  await expect(page.getByLabel("Label MCBot2", { exact: true })).toHaveCount(0);
  // "+ Add a bot" sits right under the match's players, above Who's here.
  const addBot = page.getByRole("button", { name: "+ Add a bot (MCBot2)" });
  const box = async (selector: string) => (await page.locator(selector).boundingBox())!;
  expect((await addBot.boundingBox())!.y).toBeLessThan((await box(".roster-picker")).y);
  expect((await addBot.boundingBox())!.y).toBeGreaterThan((await page.locator(".roster-rows").first().boundingBox())!.y);
  // A label and a pin are kept for next time.
  await page.getByLabel("Label Son_", { exact: true }).click();
  await page.getByLabel("Label for Son_").fill("Son");
  await page.getByLabel("Label for Son_").press("Enter");
  await expect(picker.locator(".choice", { hasText: "Son_" })).toContainText("Son");
  await page.getByLabel("Pin Son_", { exact: true }).click();
  await expect(page.getByLabel("Unpin Son_", { exact: true })).toBeVisible();
  await expect(picker.locator(".choice").first()).toContainText("Son_"); // pinned: first
  // One click puts each on a team; the Op box is ticked first for the son.
  const resolving = page.waitForResponse((r) => r.url().endsWith("/api/resolve"));
  await page.getByLabel("Son_ will be an operator").check();
  await page.getByLabel("Add Son_ to Blue").click();
  await page.getByLabel("Add Dad_ to Red").click();
  await expect(page.locator(".team-counts")).toHaveText(teams(2, 1));
  await page.getByLabel("Add MCBot2 to Blue").click(); // the online bot, one click too
  await expect(page.locator(".team-counts")).toHaveText(teams(2, 2));
  await expect(picker).toContainText("Everyone listed here is already in the match.");
  await page.getByRole("button", { name: "Check run list" }).click();
  const [job] = (await (await resolving).json()).jobs;
  expect(job.run_config.run.roster).toEqual([
    { name: "MCBot", team: "red", op: false },
    { name: "Son_", team: "blue", op: true },
    { name: "Dad_", team: "red", op: false },
    { name: "MCBot2", team: "blue", op: false },
  ]);
  // Taken out of the match, they are offered again; a name typed by hand can be saved.
  await page.getByLabel("Remove Son_", { exact: true }).click();
  await expect(picker.locator(".choice", { hasText: "Son_" })).toContainText("Son");
  await page.getByLabel("New player's Minecraft name").fill("Ann");
  await page.getByRole("button", { name: "Save name" }).click();
  await expect(picker.locator(".choice", { hasText: "Ann" })).toBeVisible();
  await expect(page.getByLabel("New player's Minecraft name")).toHaveValue("");
  await page.getByLabel("Refresh who is online").click();
  await expect(picker.locator(".choice")).toHaveCount(2); // Son_ and Ann (Dad_ plays)
  expect(await noSideScroll(page)).toBe(true);
  await page.screenshot({ path: info.outputPath("roster.png"), fullPage: true });
  // Forgetting a saved name leaves the person who is online.
  await page.getByLabel("Forget Ann", { exact: true }).click();
  await expect(picker.locator(".choice", { hasText: "Ann" })).toHaveCount(0);
  await page.getByLabel("Forget Son_", { exact: true }).click();
  await expect(page.getByLabel("Forget Son_", { exact: true })).toHaveCount(0);
  await expect(picker.locator(".choice strong")).toHaveText(["Son_"]);
  expect(errors).toEqual([]);
});

test("the arena wizard starts from the last match, and one click brings it back", async ({
  page,
}) => {
  const errors: string[] = [];
  page.on("pageerror", (error) => errors.push(error.message));
  // The saved roster as the dashboard serves it after a match was started.
  const book = {
    players: [
      { name: "Dad_", label: "Dad", pinned: true, uses: 3, last_used: "2026-11-24T12:00:00Z" },
    ],
    bot: "MCBot",
    last_match: {
      at: "2026-11-24T12:00:00Z",
      arena: "duel",
      game: "teams",
      waves: null,
      custom_waves: null,
      roster: [
        { name: "MCBot", team: "red", op: false },
        { name: "Dad_", team: "blue", op: true },
      ],
    },
  };
  await page.route("**/api/roster", (route) =>
    route.request().method() === "GET" ? route.fulfill({ json: book }) : route.continue(),
  );
  await page.goto("/");
  await pick(page, "Arenas and combat", "Arena");
  // Nothing was chosen, and the wizard already holds last time's match.
  await expect(page.getByLabel("Arena", { exact: true })).toHaveValue("duel");
  await expect(page.getByLabel("Game", { exact: true })).toHaveValue("teams");
  await expect(page.locator(".team-counts")).toHaveText(teams(1, 1));
  await expect(page.getByLabel("Dad_ is an operator")).toBeChecked();
  await expect(page.getByLabel("Dad_ team")).toHaveValue("blue");
  await expect(page.getByText("Same as last time.")).toBeVisible();
  // Change the game: the teams go; one click brings last time back.
  await page.getByLabel("Game", { exact: true }).selectOption({ label: "PvE" });
  await expect(page.locator(".team-counts")).toHaveCount(0);
  await page.getByRole("button", { name: "Same as last time" }).click();
  await expect(page.getByLabel("Game", { exact: true })).toHaveValue("teams");
  await expect(page.getByLabel("Dad_ team")).toHaveValue("blue");
  await expect(page.getByText("Same as last time.")).toBeVisible();
  expect(errors).toEqual([]);
});

test("an arena match: rename a bot and it plays under its new name", async ({ page }, info) => {
  const errors: string[] = [];
  page.on("pageerror", (error) => errors.push(error.message));
  await page.goto("/");
  await pick(page, "Arenas and combat", "Arena");
  await page.getByLabel("Arena", { exact: true }).selectOption("duel");
  await page.getByLabel("Game", { exact: true }).selectOption({ label: "PvP" });
  await page.getByLabel("Waves", { exact: true }).selectOption({ label: "No mob waves" });
  await page.getByRole("button", { name: "+ Add a bot (MCBot2)" }).click();
  // The pencil by a bot's name opens its new name; Rename keeps it.
  await page.getByRole("button", { name: "Rename MCBot2", exact: true }).click();
  await page.getByLabel("New name for MCBot2").fill("Rex");
  await page.getByRole("button", { name: "Rename", exact: true }).click();
  const rows = page.locator(".roster-row .who strong");
  await expect(rows).toHaveText(["MCBot", "Rex"]);
  await expect(page.getByLabel("Rex is an operator")).toBeDisabled();
  // The renamed bot is still a bot: the next one is MCBot3, and Who's here does
  // not offer MCBot2 (the same bot, online under its old name).
  await expect(page.getByRole("button", { name: "+ Add a bot (MCBot3)" })).toBeVisible();
  await expect(page.locator(".roster-picker .choice strong")).toHaveText(["Dad_", "Son_"]);
  const resolving = page.waitForResponse((r) => r.url().endsWith("/api/resolve"));
  await page.getByRole("button", { name: "Check run list" }).click();
  const [job] = (await (await resolving).json()).jobs;
  expect(job.run_config.run.roster.map((p: { name: string }) => p.name)).toEqual(["MCBot", "Rex"]);
  // A name another bot has is refused, and says why.
  await page.getByRole("button", { name: "Rename Rex", exact: true }).click();
  await page.getByLabel("New name for Rex").fill("MCBot");
  await page.getByRole("button", { name: "Rename", exact: true }).click();
  await expect(page.locator(".bot-rename .field-error")).toContainText("MCBot is already another bot's name");
  expect(await noSideScroll(page)).toBe(true);
  await page.screenshot({ path: info.outputPath("rename.png"), fullPage: true });
  // Back to its slot name, for the tests after this one.
  await page.getByLabel("New name for Rex").fill("MCBot2");
  await page.getByRole("button", { name: "Rename", exact: true }).click();
  await expect(rows).toHaveText(["MCBot", "MCBot2"]);
  expect(errors).toEqual([]);
});

test("every tab renders after switching back and forth", async ({ page }) => {
  const errors: string[] = [];
  page.on("pageerror", (error) => errors.push(error.message));
  await page.goto("/");
  for (let round = 0; round < 2; round++) {
    await page.getByRole("button", { name: /Live activity/ }).click();
    await expect(page.getByRole("heading", { name: "Where to watch" })).toBeVisible();
    await page.getByRole("button", { name: /History & builds/ }).click();
    await expect(page.getByRole("heading", { name: "House builds" })).toBeVisible();
    await page.getByRole("button", { name: /Run something/ }).click();
    await expect(page.getByRole("heading", { name: "What do you want to test?" })).toBeVisible();
  }
  expect(errors).toEqual([]);
});

test("saved runs are found, named and held side by side", async ({ page }) => {
  await page.goto("/");
  await page.getByRole("button", { name: /History & builds/ }).click();
  await page.getByRole("button", { name: "Saved runs" }).click();
  await page.getByLabel("Find runs").fill("cabin 3 bots");
  await expect(page.locator("tbody tr")).toHaveCount(1);
  await page.getByRole("button", { name: /^Name 1205/ }).click();
  await page.getByLabel("Name", { exact: true }).fill("bigger crew");
  await page.getByRole("button", { name: "Save", exact: true }).click();
  await expect(page.getByText("bigger crew")).toBeVisible();
  await page.getByLabel("Compare 1205-120000").check();
  await page.getByRole("button", { name: "Compare (1)" }).click();
  const table = page.locator("table.compare");
  await expect(table.locator("thead")).toContainText("bigger crew");
  await expect(table.getByRole("row", { name: /^bots/ })).toHaveText(/1.*3/);
  await expect(table.getByRole("row", { name: /^whole run/ })).toHaveText(/15:00.*10:00/);
  expect(await noSideScroll(page)).toBe(true);
});

test("invalid seeds block the list; keyboard navigation still works", async ({ page }) => {
  await page.goto("/");
  await pick(page, "Big jobs", "Gather");
  await page.getByLabel("Seeds (optional)", { exact: true }).fill("not a seed");
  await expect(page.getByRole("button", { name: "Check run list" })).toBeDisabled();
  await page.getByLabel("Seeds (optional)", { exact: true }).fill("13");
  await expect(page.getByRole("button", { name: "Check run list" })).toBeEnabled();
  await page.getByLabel("Seeds (optional)", { exact: true }).focus();
  await page.keyboard.press("Tab");
  await expect(page.getByLabel("Times to run", { exact: true })).toBeFocused();
  expect(await noSideScroll(page)).toBe(true);
});

test("create a custom arena kit and manage versioned scenarios with side-swap", async ({
  page,
}) => {
  const errors: string[] = [];
  page.on("pageerror", (error) => errors.push(error.message));
  await page.goto("/");

  // Arena kits tab: inspect starter classes, duplicate Fighter, rename and save, persist across reload
  await page.getByRole("button", { name: /Arena kits/ }).click();
  await expect(page.getByRole("heading", { name: "Arena kits" })).toBeVisible();
  await expect(page.getByText("Starter Classes")).toBeVisible();
  await page.getByRole("button", { name: "Duplicate" }).first().click();
  await expect(page.getByLabel("Kit name")).toHaveValue("Fighter Copy");
  await page.getByLabel("Kit name").fill("Vanguard I");
  await page.getByRole("button", { name: "Save Changes" }).click();
  await expect(page.getByText('Saved kit "Vanguard I".')).toBeVisible();
  await page.reload();
  await page.getByRole("button", { name: /Arena kits/ }).click();
  await expect(page.getByText("Vanguard I")).toBeVisible();

  // History -> Scenarios & comparison: save baseline, duplicate + edit 1 factor, swap sides
  await page.getByRole("button", { name: /History & builds/ }).click();
  await page.getByRole("button", { name: "Scenarios & comparison" }).click();
  await page.getByRole("button", { name: "+ Save new scenario" }).click();
  await page.getByLabel("Scenario name").fill("Crossroads Baseline");
  await page.getByRole("button", { name: "Save scenario" }).click();
  await expect(page.getByText('Saved scenario "Crossroads Baseline" (v1).')).toBeVisible();

  await page.getByRole("button", { name: "Duplicate & edit" }).first().click();
  await page.getByLabel("Variant name").fill("Crossroads Archer");
  await page.getByLabel("New value").fill("archer");
  await page.getByLabel("Factor note").fill("Switch global kit to archer");
  await page.getByRole("button", { name: "Create variant" }).click();
  await expect(page.getByText(/Created variant "Crossroads Archer"/)).toBeVisible();

  await page.getByRole("button", { name: "Swap sides" }).first().click();
  await expect(page.getByText(/Created side-swapped scenario/)).toBeVisible();
  expect(await noSideScroll(page)).toBe(true);
  expect(errors).toEqual([]);
});

test("the live map draws the ground with everyone on it, for each server", async ({
  page,
}, info) => {
  const errors: string[] = [];
  page.on("pageerror", (error) => errors.push(error.message));
  await page.goto("/");
  await page.getByRole("button", { name: /Live activity/ }).click();
  await page.getByRole("button", { name: "Lab server", exact: true }).click();
  const map = page.locator(".live-map");
  await expect(map.getByText("Dad_")).toBeVisible();
  await expect(map.getByText("MCBot")).toBeVisible();
  const colorAt = (part: number) =>
    page.locator("canvas.live-ground").evaluate((canvas: HTMLCanvasElement, at) => {
      const spot = Math.floor(canvas.width * at);
      return [...canvas.getContext("2d")!.getImageData(spot, spot, 1, 1).data];
    }, part);
  await expect(page.locator("canvas.live-ground")).toBeVisible();
  await expect.poll(async () => (await colorAt(0.1))[2]).toBeGreaterThan(150); // the pond
  expect((await colorAt(0.6))[1]).toBeGreaterThan(140); // the grass
  await expect(page.locator(".live-table")).toContainText("100, 64, -41");
  await expect(map.locator("figcaption")).toHaveText("128 blocks across");
  await page.getByLabel("Follow").selectOption("MCBot");
  await page.getByLabel("Size").selectOption("512");
  await expect(map.locator("figcaption")).toHaveText("512 blocks across");
  await expect(page.locator("canvas.live-ground")).toBeVisible();
  expect(await noSideScroll(page)).toBe(true);
  await page.screenshot({ path: info.outputPath("map.png"), fullPage: true });
  await page.getByRole("button", { name: "Play server", exact: true }).click();
  await expect(page.getByText("The play server is off.")).toBeVisible();
  expect(errors).toEqual([]);
});

test("a start position is filled in with where I stand", async ({ page }) => {
  await page.goto("/");
  await pick(page, "Big jobs", "Gather");
  await page.getByText("More settings").click();
  await page.getByRole("button", { name: "Use my position" }).first().click();
  await expect(page.getByText("Where Dad_ stands now.")).toBeVisible();
  const resolving = page.waitForResponse((r) => r.url().endsWith("/api/resolve"));
  await page.getByRole("button", { name: "Check run list" }).click();
  const [job] = (await (await resolving).json()).jobs;
  expect(job.run_config.run.start).toEqual([100, 64, -41]);
});

test("finished runs and house builds are compared on the History page", async ({ page }, info) => {
  const errors: string[] = [];
  page.on("pageerror", (error) => errors.push(error.message));
  await page.goto("/");
  await page.getByRole("button", { name: /History & builds/ }).click();
  const compare = page.getByRole("button", { name: /^Compare/ });
  await expect(compare).toBeDisabled();
  await page.getByRole("checkbox", { name: /^Compare Gather/ }).nth(0).check();
  await expect(compare).toBeDisabled(); // one run is nothing to compare
  await page.getByRole("checkbox", { name: /^Compare Gather/ }).nth(1).check();
  await compare.click();
  const time = page.getByRole("row", { name: /^Median time of the successes/ });
  await expect(time).toContainText("15 game s");
  await expect(time.locator("td.better")).toContainText("10 game s");
  await page.getByText("Each attempt").click();
  await expect(page.getByText("Seed 7")).toBeVisible();
  await page.getByRole("button", { name: "Close comparison" }).click();
  await expect(time).toHaveCount(0);
  const slower = page.getByRole("row", { name: /15 min 0 s/ }).first();
  await expect(slower.locator("td.worse")).toContainText("Total time: 15 min 0 s, was 10 min 0 s");
  await slower.click();
  await expect(page.getByText("Worse than the earlier run")).toBeVisible();
  await expect(page.locator(".build-compare")).toContainText("(+50%)");
  expect(await noSideScroll(page)).toBe(true);
  await page.screenshot({ path: info.outputPath("compare.png"), fullPage: true });
  expect(errors).toEqual([]);
});
